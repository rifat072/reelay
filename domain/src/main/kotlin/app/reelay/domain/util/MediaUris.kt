package app.reelay.domain.util

import app.reelay.domain.model.StreamType
import app.reelay.domain.player.CommandException
import java.net.URLDecoder
import java.security.MessageDigest

object MediaUris {
    private val REMOTE_URL = Regex("^(https?|rtsp)://[^\\s/?#@]+(@[^\\s/?#]+)?([/?#].*)?$", RegexOption.IGNORE_CASE)
    private val GENERIC_SEGMENTS = setOf(
        "index", "playlist", "master", "manifest", "stream", "video", "live", "chunklist", "mono", "main", "media",
        "hls", "dash", "play", "watch", "output", "prog_index",
    )

    data class ParsedUrl(val url: String, val headers: Map<String, String>)

    /**
     * Validates a user supplied remote URL. Supports the Kodi style "url|Header=Value&Other=Value" suffix
     * for passing HTTP headers. Throws [CommandException] with a friendly message when invalid.
     */
    fun parseRemoteUrl(raw: String): ParsedUrl {
        val input = raw.trim()
        if (input.isEmpty()) throw CommandException("Please enter a URL.")
        if (input.length > 16_384) throw CommandException("That URL is too long.")

        var url = input
        val headers = linkedMapOf<String, String>()
        val pipe = input.indexOf('|')
        if (pipe > 0) {
            url = input.substring(0, pipe).trim()
            input.substring(pipe + 1).split('&').forEach { part ->
                val eq = part.indexOf('=')
                if (eq > 0) {
                    val key = decode(part.substring(0, eq)).trim()
                    val value = decode(part.substring(eq + 1)).trim()
                    if (isValidHeaderName(key)) headers[key] = value
                }
            }
        }
        url = url.replace(" ", "%20")
        if (!url.contains("://")) {
            throw CommandException("The link must start with http://, https:// or rtsp://")
        }
        val scheme = url.substringBefore("://").lowercase()
        if (scheme !in setOf("http", "https", "rtsp")) {
            throw CommandException("Unsupported link type \"$scheme://\". Use http, https or rtsp links.")
        }
        if (!REMOTE_URL.matches(url)) throw CommandException("That doesn't look like a valid URL.")
        return ParsedUrl(url, headers)
    }

    fun sanitizeHeaders(headers: Map<String, String>): Map<String, String> =
        headers.entries
            .filter { isValidHeaderName(it.key.trim()) && it.value.none { c -> c == '\r' || c == '\n' } }
            .take(20)
            .associate { it.key.trim() to it.value.trim() }

    private fun isValidHeaderName(name: String) =
        name.isNotEmpty() && name.length < 100 && name.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    /** Best effort format detection from the URL. Returns AUTO when the URL gives no hint. */
    fun inferStreamType(url: String): StreamType {
        val lower = url.lowercase()
        if (lower.startsWith("rtsp://")) return StreamType.RTSP
        val path = lower.substringBefore('#').substringBefore('?')
        val query = lower.substringBefore('#').substringAfter('?', "")
        return when {
            path.endsWith(".m3u8") || path.endsWith(".m3u") -> StreamType.HLS
            path.endsWith(".mpd") -> StreamType.DASH
            query.contains("m3u8") || path.contains("/hls/") -> StreamType.HLS
            query.contains(".mpd") || query.contains("format=mpd") -> StreamType.DASH
            else -> StreamType.AUTO
        }
    }

    fun titleFromUrl(url: String): String {
        val withoutScheme = url.substringAfter("://")
        val host = withoutScheme.substringBefore('/').substringBefore('?').substringAfter('@').substringBefore(':')
        val path = withoutScheme.substringAfter('/', "").substringBefore('?').substringBefore('#')
        val segments = path.split('/').filter { it.isNotBlank() }.map { decode(it) }
        for (segment in segments.asReversed()) {
            val title = FileNames.prettyTitle(segment)
            if (title.lowercase() !in GENERIC_SEGMENTS && title.any { it.isLetter() } && title.length > 1) return title
        }
        return host.ifEmpty { "Stream" }
    }

    fun idForUrl(url: String): String = "url:" + sha256(url).take(20)

    fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (_: Exception) {
        value
    }
}
