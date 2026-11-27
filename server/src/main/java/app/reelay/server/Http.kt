package app.reelay.server

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.InetAddress

/** An HTTP error with a user facing message. */
internal class ApiError(val code: Int, message: String) : Exception(message)

internal class HttpStatus(private val code: Int) : Response.IStatus {
    override fun getDescription(): String = "$code ${REASONS[code] ?: "Status"}"
    override fun getRequestStatus(): Int = code

    private companion object {
        val REASONS = mapOf(
            101 to "Switching Protocols", 200 to "OK", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden",
            404 to "Not Found", 405 to "Method Not Allowed", 409 to "Conflict", 411 to "Length Required",
            413 to "Payload Too Large", 415 to "Unsupported Media Type", 422 to "Unprocessable Entity",
            429 to "Too Many Requests", 500 to "Internal Server Error", 503 to "Service Unavailable",
            507 to "Insufficient Storage",
        )
    }
}

internal fun <T> jsonResponse(serializer: KSerializer<T>, value: T, code: Int = 200): Response =
    rawJson(ApiJson.encodeToString(serializer, value), code)

internal fun rawJson(body: String, code: Int = 200): Response =
    NanoHTTPD.newFixedLengthResponse(HttpStatus(code), "application/json; charset=utf-8", body).apply {
        addHeader("Cache-Control", "no-store")
        addHeader("X-Content-Type-Options", "nosniff")
    }

internal fun errorResponse(code: Int, message: String): Response =
    jsonResponse(ErrorResponse.serializer(), ErrorResponse(error = message), code)

internal val IHTTPSession.contentLength: Long?
    get() = headers["content-length"]?.trim()?.toLongOrNull()

/** Reads a small JSON body. Never use for uploads. */
internal fun IHTTPSession.readBody(maxBytes: Int = 64 * 1024): String {
    val length = contentLength ?: 0L
    if (length <= 0) return ""
    if (length > maxBytes) throw ApiError(413, "Request body is too large.")
    val contentType = headers["content-type"].orEmpty()
    if (!contentType.contains("application/json", ignoreCase = true)) {
        throw ApiError(415, "Requests must use Content-Type: application/json.")
    }
    val buffer = ByteArray(length.toInt())
    var read = 0
    while (read < buffer.size) {
        val n = inputStream.read(buffer, read, buffer.size - read)
        if (n < 0) throw IOException("Connection closed while reading request")
        read += n
    }
    return String(buffer, Charsets.UTF_8)
}

internal fun <T> IHTTPSession.bodyAs(serializer: KSerializer<T>): T {
    val text = readBody()
    if (text.isBlank()) throw ApiError(400, "Missing request body.")
    return try {
        ApiJson.decodeFromString(serializer, text)
    } catch (e: SerializationException) {
        throw ApiError(400, "Invalid request: ${e.message?.lineSequence()?.firstOrNull() ?: "malformed JSON"}")
    } catch (e: IllegalArgumentException) {
        throw ApiError(400, "Invalid request.")
    }
}

internal fun <T> IHTTPSession.optionalBodyAs(serializer: KSerializer<T>): T? {
    val text = readBody()
    if (text.isBlank() || text.trim() == "{}") return null
    return try {
        ApiJson.decodeFromString(serializer, text)
    } catch (e: Exception) {
        throw ApiError(400, "Invalid request.")
    }
}

/** Protections that keep the server local-only and immune to drive-by attacks from web pages. */
internal object NetworkGuard {
    private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    /** Only private, link-local, loopback (and CGNAT / ULA) peers may talk to the server. */
    fun isLocalPeer(ip: String?): Boolean {
        if (ip.isNullOrBlank()) return false
        val address = try {
            if (!ip.contains(':') && !IPV4.matches(ip)) return false
            InetAddress.getByName(ip)
        } catch (_: Exception) {
            return false
        }
        if (address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress) return true
        val bytes = address.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            return b0 == 100 && b1 in 64..127 // carrier grade NAT (e.g. Tailscale)
        }
        return (bytes[0].toInt() and 0xFE) == 0xFC // IPv6 unique local
    }

    /**
     * Rejects requests addressed to a DNS name (except localhost / mDNS). This defeats DNS rebinding,
     * where a malicious site points its own hostname at the TV's IP.
     */
    fun isAllowedHost(hostHeader: String?): Boolean {
        if (hostHeader.isNullOrBlank()) return true
        val host = if (hostHeader.startsWith("[")) return true else hostHeader.substringBefore(':').lowercase()
        return host == "localhost" || IPV4.matches(host) || host.endsWith(".local")
    }

    /** Browsers attach Origin to cross-site requests; it must match the host we are serving. */
    fun isSameOrigin(origin: String?, hostHeader: String?): Boolean {
        if (origin == null) return true
        if (hostHeader == null) return false
        return origin.substringAfter("://", "").trimEnd('/').equals(hostHeader, ignoreCase = true)
    }

    fun deviceNameFromUserAgent(ua: String?): String {
        if (ua == null) return "Web browser"
        val os = when {
            "iPhone" in ua -> "iPhone"
            "iPad" in ua -> "iPad"
            "Android" in ua -> "Android"
            "Windows" in ua -> "Windows"
            "Macintosh" in ua || "Mac OS" in ua -> "Mac"
            "CrOS" in ua -> "Chromebook"
            "Linux" in ua -> "Linux"
            else -> null
        }
        val browser = when {
            "Edg/" in ua -> "Edge"
            "Firefox/" in ua || "FxiOS" in ua -> "Firefox"
            "CriOS" in ua || "Chrome/" in ua -> "Chrome"
            "Safari/" in ua -> "Safari"
            else -> null
        }
        return listOfNotNull(browser, os?.let { "on $it" }).joinToString(" ").ifEmpty { "Web browser" }
    }
}

/** Locks an address out for a while after repeated wrong PINs. */
internal class PinAttemptLimiter {
    private data class Entry(var failures: Int, var lockedUntil: Long)

    private val entries = HashMap<String, Entry>()

    @Synchronized
    fun lockRemainingMs(ip: String): Long {
        val entry = entries[ip] ?: return 0
        return (entry.lockedUntil - System.currentTimeMillis()).coerceAtLeast(0)
    }

    @Synchronized
    fun recordFailure(ip: String) {
        val entry = entries.getOrPut(ip) { Entry(0, 0) }
        entry.failures++
        if (entry.failures >= MAX_FAILURES) {
            entry.lockedUntil = System.currentTimeMillis() + LOCK_MS * (entry.failures - MAX_FAILURES + 1)
        }
    }

    @Synchronized
    fun recordSuccess(ip: String) {
        entries.remove(ip)
    }

    private companion object {
        const val MAX_FAILURES = 5
        const val LOCK_MS = 30_000L
    }
}
