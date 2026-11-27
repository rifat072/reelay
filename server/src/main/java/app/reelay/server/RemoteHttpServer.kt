package app.reelay.server

import android.content.res.AssetManager
import android.util.Log
import app.reelay.domain.player.CommandException
import app.reelay.domain.player.PlayerController
import app.reelay.domain.repository.HistoryRepository
import app.reelay.domain.repository.MediaLibrary
import app.reelay.domain.repository.PairingRepository
import app.reelay.domain.repository.SettingsRepository
import app.reelay.domain.usecase.MediaActions
import app.reelay.domain.util.FileNames
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoWSD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Everything the server needs from the rest of the app — interfaces only, no UI. */
class ServerDependencies(
    val player: PlayerController,
    val actions: MediaActions,
    val library: MediaLibrary,
    val history: HistoryRepository,
    val settings: SettingsRepository,
    val pairing: PairingRepository,
    val appInfo: AppInfo,
)

internal class RemoteHttpServer(
    port: Int,
    private val deps: ServerDependencies,
    private val assets: StaticAssets,
    private val hub: WebSocketHub,
    private val uploads: UploadHandler,
    private val scope: CoroutineScope,
) : NanoWSD(null, port) {

    private val pinLimiter = PinAttemptLimiter()
    private val player get() = deps.player

    override fun openWebSocket(handshake: IHTTPSession): WebSocket =
        hub.Client(handshake, deps.pairing.validate(tokenOf(handshake))?.id)

    override fun serve(session: IHTTPSession): Response = try {
        val host = session.headers["host"]
        when {
            !NetworkGuard.isLocalPeer(session.remoteIpAddress) ->
                errorResponse(403, "Access is only allowed from the local network.")
            !NetworkGuard.isAllowedHost(host) ->
                errorResponse(403, "Open the remote using the TV's IP address.")
            isWebsocketRequested(session) -> when {
                session.uri != "/ws" -> errorResponse(404, "Not found.")
                !NetworkGuard.isSameOrigin(session.headers["origin"], host) -> errorResponse(403, "Cross-origin connection refused.")
                !isAuthorized(session) -> errorResponse(401, "Pairing required.")
                else -> super.serve(session)
            }
            session.method != Method.GET && session.method != Method.HEAD &&
                !NetworkGuard.isSameOrigin(session.headers["origin"], host) ->
                errorResponse(403, "Cross-origin requests are not allowed.")
            else -> route(session)
        }
    } catch (e: ApiError) {
        errorResponse(e.code, e.message ?: "Error")
    } catch (e: CommandException) {
        errorResponse(e.httpStatus, e.message ?: "Error")
    } catch (e: TimeoutCancellationException) {
        errorResponse(503, "The TV didn't respond in time. Try again.")
    } catch (e: Exception) {
        Log.e(TAG, "Request ${session.method} ${session.uri} failed", e)
        errorResponse(500, "Something went wrong on the TV: ${e.message ?: e.javaClass.simpleName}")
    }

    private fun route(s: IHTTPSession): Response {
        val path = s.uri.trimEnd('/').ifEmpty { "/" }
        val method = s.method

        if (!path.startsWith("/api/")) {
            if (method != Method.GET && method != Method.HEAD) return errorResponse(405, "Method not allowed.")
            return assets.serve(path) ?: errorResponse(404, "Not found.")
        }

        // Public endpoints.
        when (path) {
            "/api/info" -> return info(s)
            "/api/pair" -> return pair(s)
        }
        if (!isAuthorized(s)) return errorResponse(401, "Pairing required. Enter the PIN shown on the TV.")

        if (method == Method.GET) return when (path) {
            "/api/session" -> ok()
            "/api/status" -> jsonResponse(app.reelay.domain.model.PlayerState.serializer(), player.state.value)
            "/api/tracks" -> tracks()
            "/api/library" -> library()
            "/api/recent" -> jsonResponse(RecentResponse.serializer(), RecentResponse(deps.history.entries.value))
            else -> errorResponse(404, "Unknown endpoint.")
        }

        if (method == Method.DELETE && path.startsWith("/api/library/")) {
            val id = URLDecoder.decode(path.removePrefix("/api/library/"), "UTF-8")
            return command { deps.actions.deleteLibraryItem(id) }
        }

        if (method != Method.POST) return errorResponse(405, "Method not allowed.")
        return when (path) {
            "/api/play" -> play(s)
            "/api/pause" -> command { player.pause() }
            "/api/toggle" -> command { player.togglePlayPause() }
            "/api/stop" -> command { player.stop() }
            "/api/retry" -> command { player.retry() }
            "/api/next" -> command { player.next() }
            "/api/previous" -> command { player.previous() }
            "/api/seek" -> {
                val req = s.bodyAs(SeekRequest.serializer())
                command {
                    when {
                        req.positionMs != null -> player.seekTo(req.positionMs)
                        req.offsetMs != null -> player.seekBy(req.offsetMs)
                        else -> throw ApiError(400, "Provide positionMs or offsetMs.")
                    }
                }
            }
            "/api/volume" -> {
                val req = s.bodyAs(VolumeRequest.serializer())
                command {
                    when {
                        req.volume != null -> player.setVolume(req.volume)
                        req.step != null -> player.stepVolume(req.step)
                        else -> throw ApiError(400, "Provide volume (0-100) or step.")
                    }
                }
            }
            "/api/mute" -> {
                val req = s.optionalBodyAs(MuteRequest.serializer())
                command { player.setMuted(req?.muted) }
            }
            "/api/speed" -> {
                val req = s.bodyAs(SpeedRequest.serializer())
                command { player.setSpeed(req.speed) }
            }
            "/api/resize" -> {
                val req = s.optionalBodyAs(ResizeRequest.serializer())
                command { player.setResizeMode(req?.mode) }
            }
            "/api/audio/select" -> {
                val req = s.bodyAs(TrackSelectRequest.serializer())
                command { player.selectAudioTrack(req.id, req.makeDefault) }
            }
            "/api/subtitle/select" -> {
                val req = s.bodyAs(TrackSelectRequest.serializer())
                command { player.selectSubtitleTrack(req.id, req.makeDefault) }
            }
            "/api/subtitle/disable" -> {
                val req = s.optionalBodyAs(SubtitleDisableRequest.serializer())
                command { player.disableSubtitles(req?.makeDefault ?: false) }
            }
            "/api/subtitle/offset" -> {
                val req = s.bodyAs(SubtitleOffsetRequest.serializer())
                command {
                    when {
                        req.offsetMs != null -> player.setSubtitleOffset(req.offsetMs)
                        req.deltaMs != null -> player.setSubtitleOffset(player.state.value.subtitleOffsetMs + req.deltaMs)
                        else -> throw ApiError(400, "Provide offsetMs or deltaMs.")
                    }
                }
            }
            "/api/subtitle/size" -> {
                val req = s.bodyAs(SubtitleSizeRequest.serializer())
                command {
                    when {
                        req.scale != null -> player.setSubtitleScale(req.scale)
                        req.delta != null -> player.setSubtitleScale(player.state.value.subtitleScale + req.delta)
                        else -> throw ApiError(400, "Provide scale or delta.")
                    }
                }
            }
            "/api/subtitle/upload" -> uploads.handle(s, subtitleOnly = true)
            "/api/upload" -> uploads.handle(s, subtitleOnly = false)
            "/api/upload/check" -> {
                val req = s.bodyAs(UploadCheckRequest.serializer())
                val (name, category) = uploads.validate(req.name, req.size, req.subtitle)
                rawJson(
                    buildJsonObject {
                        put("ok", true)
                        put("name", name)
                        put("category", category.name)
                    }.toString(),
                )
            }
            "/api/library/delete" -> {
                val req = s.bodyAs(IdRequest.serializer())
                command { deps.actions.deleteLibraryItem(req.id) }
            }
            "/api/recent/remove" -> {
                val req = s.bodyAs(IdRequest.serializer())
                command { deps.history.remove(req.id) }
            }
            "/api/ui/home" -> command { player.goHome() }
            "/api/ui/player" -> command { player.requestShowPlayer() }
            else -> errorResponse(404, "Unknown endpoint.")
        }
    }

    private fun play(s: IHTTPSession): Response {
        val req = s.optionalBodyAs(PlayRequest.serializer())
        if (req == null || (req.url.isNullOrBlank() && req.libraryId == null && req.recentId == null)) {
            return command { player.resume() }
        }
        val media = runCommand {
            when {
                !req.url.isNullOrBlank() -> deps.actions.playUrl(req.url, req.title, req.type, req.headers, req.fromStart)
                req.libraryId != null -> deps.actions.playLibraryItem(req.libraryId, req.fromStart)
                else -> deps.actions.playRecent(req.recentId!!, req.fromStart)
            }
        }
        return jsonResponse(PlayResponse.serializer(), PlayResponse(media = media, state = player.state.value))
    }

    private fun info(s: IHTTPSession): Response {
        val settings = deps.settings.settings.value
        return jsonResponse(
            InfoResponse.serializer(),
            InfoResponse(
                appName = deps.appInfo.appName,
                version = deps.appInfo.version,
                deviceName = deps.appInfo.deviceName,
                pinRequired = settings.requirePin,
                authorized = isAuthorized(s),
                maxUploadBytes = settings.maxUploadBytes,
                freeBytes = deps.library.freeSpaceBytes(),
                mediaExtensions = (FileNames.VIDEO_EXTENSIONS + FileNames.AUDIO_EXTENSIONS).sorted(),
                subtitleExtensions = FileNames.SUBTITLE_EXTENSIONS.sorted(),
                speeds = PlayerController.SPEEDS,
            ),
        )
    }

    private fun pair(s: IHTTPSession): Response {
        if (s.method != Method.POST) return errorResponse(405, "Use POST.")
        val ip = s.remoteIpAddress
        val locked = pinLimiter.lockRemainingMs(ip)
        if (locked > 0) return errorResponse(429, "Too many wrong attempts. Try again in ${(locked + 999) / 1000} seconds.")
        val req = s.bodyAs(PairRequest.serializer())
        val settings = deps.settings.settings.value
        if (settings.requirePin && !constantTimeEquals(req.pin.trim(), settings.pin)) {
            pinLimiter.recordFailure(ip)
            return errorResponse(401, "Incorrect PIN. Check the PIN shown on the TV.")
        }
        pinLimiter.recordSuccess(ip)
        val name = req.deviceName?.takeIf { it.isNotBlank() } ?: NetworkGuard.deviceNameFromUserAgent(s.headers["user-agent"])
        val token = runBlocking { deps.pairing.pair(name, ip) }
        return jsonResponse(PairResponse.serializer(), PairResponse(token = token))
    }

    private fun tracks(): Response {
        val st = player.state.value
        return jsonResponse(
            TracksResponse.serializer(),
            TracksResponse(st.audioTracks, st.subtitleTracks, st.selectedAudioId, st.selectedSubtitleId, st.subtitlesEnabled, st.subtitleOffsetMs, st.subtitleScale),
        )
    }

    private fun library(): Response = jsonResponse(
        LibraryResponse.serializer(),
        LibraryResponse(deps.library.items.value, deps.library.freeSpaceBytes(), deps.library.usedBytes()),
    )

    private fun isAuthorized(s: IHTTPSession): Boolean {
        if (!deps.settings.settings.value.requirePin) return true
        val device = deps.pairing.validate(tokenOf(s)) ?: return false
        val ip = s.remoteIpAddress
        scope.launch { deps.pairing.touch(device.id, ip) }
        return true
    }

    private fun tokenOf(s: IHTTPSession): String? =
        s.headers["authorization"]?.removePrefix("Bearer ")?.trim()?.takeIf { it.isNotEmpty() }
            ?: s.headers["x-auth-token"]
            ?: s.parameters["token"]?.firstOrNull()

    private fun <T> runCommand(block: suspend () -> T): T = runBlocking { withTimeout(COMMAND_TIMEOUT_MS) { block() } }

    private fun command(block: suspend () -> Unit): Response {
        runCommand(block)
        return jsonResponse(CommandResponse.serializer(), CommandResponse(state = player.state.value))
    }

    private fun ok() = jsonResponse(OkResponse.serializer(), OkResponse())

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    private companion object {
        const val TAG = "RemoteHttpServer"
        const val COMMAND_TIMEOUT_MS = 15_000L
    }
}

/** Serves the dashboard bundled in assets/web. */
internal class StaticAssets(private val assets: AssetManager) {
    private val cache = ConcurrentHashMap<String, ByteArray>()

    fun serve(path: String): NanoHTTPD.Response? {
        val name = if (path == "/" || path == "/index.html") "index.html" else path.removePrefix("/")
        if (name.isEmpty() || name.contains("..") || name.contains('/') || name.contains('\\')) return null
        val bytes = cache[name] ?: runCatching { assets.open("web/$name").use { it.readBytes() } }.getOrNull()
            ?.also { cache[name] = it } ?: return null
        val mime = when (name.substringAfterLast('.')) {
            "html" -> "text/html; charset=utf-8"
            "js" -> "application/javascript; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "webmanifest", "json" -> "application/manifest+json"
            else -> "application/octet-stream"
        }
        return NanoHTTPD.newFixedLengthResponse(HttpStatus(200), mime, ByteArrayInputStream(bytes), bytes.size.toLong()).apply {
            addHeader("Cache-Control", if (name == "index.html") "no-cache" else "public, max-age=300")
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader("X-Frame-Options", "DENY")
            addHeader(
                "Content-Security-Policy",
                "default-src 'self'; connect-src 'self' ws: wss:; img-src 'self' data:; style-src 'self'; script-src 'self'; frame-ancestors 'none'",
            )
        }
    }
}
