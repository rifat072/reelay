package app.reelay.domain.model

import kotlinx.serialization.Serializable

/** High level playback status shared by the TV UI and the web remote. */
@Serializable
enum class PlaybackStatus { IDLE, BUFFERING, PLAYING, PAUSED, ENDED, ERROR }

/** How the video is fitted into the screen. */
@Serializable
enum class ResizeMode { FIT, FILL, ZOOM }

/** Where a piece of media came from. */
@Serializable
enum class MediaKind { STREAM, LIBRARY, DEVICE }

/** Explicit stream format hint. AUTO lets the player infer it from the URL / content. */
@Serializable
enum class StreamType { AUTO, HLS, DASH, PROGRESSIVE, RTSP }

@Serializable
data class MediaInfo(
    /** Stable identifier, used for resume positions and history. */
    val id: String,
    val title: String,
    val uri: String,
    val kind: MediaKind,
    val streamType: StreamType = StreamType.AUTO,
    /** Extra HTTP headers (e.g. Referer, User-Agent) required by some streams. */
    val headers: Map<String, String> = emptyMap(),
    /** File name inside the media library, when [kind] is LIBRARY. */
    val libraryId: String? = null,
)

@Serializable
data class TrackInfo(
    val id: String,
    val label: String,
    val language: String? = null,
    val codec: String? = null,
    val details: String? = null,
    val selected: Boolean = false,
    val supported: Boolean = true,
    val external: Boolean = false,
)

@Serializable
data class PlayerState(
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val media: MediaInfo? = null,
    val positionMs: Long = 0,
    /** 0 when unknown. */
    val durationMs: Long = 0,
    val bufferedPositionMs: Long = 0,
    val isLive: Boolean = false,
    val isSeekable: Boolean = false,
    /** 0..100 */
    val volume: Int = 100,
    val muted: Boolean = false,
    val speed: Float = 1f,
    val audioTracks: List<TrackInfo> = emptyList(),
    val subtitleTracks: List<TrackInfo> = emptyList(),
    val selectedAudioId: String? = null,
    val selectedSubtitleId: String? = null,
    val subtitlesEnabled: Boolean = false,
    val subtitleOffsetMs: Long = 0,
    /** True when the active subtitle is embedded and a negative offset was requested (only delays are possible). */
    val subtitleSyncLimited: Boolean = false,
    val subtitleScale: Float = 1f,
    val resizeMode: ResizeMode = ResizeMode.FIT,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val videoFormat: String? = null,
    val error: String? = null,
    val warning: String? = null,
    /** Wall clock time (ms) at which this snapshot was taken, used by clients to interpolate position. */
    val updatedAt: Long = 0,
) {
    val hasMedia: Boolean get() = media != null
}

@Serializable
enum class FileCategory { VIDEO, AUDIO, SUBTITLE }

@Serializable
data class LibraryItem(
    /** The file name; unique inside the library directory. */
    val id: String,
    val title: String,
    val sizeBytes: Long,
    val modifiedAt: Long,
    val category: FileCategory,
)

@Serializable
data class HistoryEntry(
    val media: MediaInfo,
    val lastPlayedAt: Long,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val finished: Boolean = false,
)

@Serializable
enum class UploadStatus { RECEIVING, DONE, FAILED }

@Serializable
data class UploadProgress(
    val id: String,
    val name: String,
    val totalBytes: Long,
    val receivedBytes: Long,
    val status: UploadStatus,
    val error: String? = null,
    val startedAt: Long,
)

@Serializable
data class PairedDevice(
    val id: String,
    val tokenHash: String,
    val name: String,
    val address: String,
    val pairedAt: Long,
    val lastSeenAt: Long,
)

@Serializable
data class AppSettings(
    val serverAutoStart: Boolean = true,
    val serverPort: Int = DEFAULT_PORT,
    val requirePin: Boolean = true,
    val pin: String = "",
    val maxUploadGb: Int = 20,
    val resumePlayback: Boolean = true,
    val autoPlayNext: Boolean = true,
    val preferredAudioLanguage: String? = null,
    val preferredSubtitleLanguage: String? = null,
    val subtitleScale: Float = 1f,
) {
    val maxUploadBytes: Long get() = maxUploadGb.toLong() * 1024L * 1024L * 1024L

    companion object {
        const val DEFAULT_PORT = 8080
        val PORT_CHOICES = listOf(8080, 8081, 8090, 8888, 9000, 9090)
        val UPLOAD_LIMIT_CHOICES_GB = listOf(2, 5, 10, 20, 50, 100)
    }
}

@Serializable
enum class ServerState { STOPPED, STARTING, RUNNING, ERROR }

@Serializable
data class ServerStatus(
    val state: ServerState = ServerState.STOPPED,
    val port: Int? = null,
    val requestedPort: Int? = null,
    val addresses: List<String> = emptyList(),
    val error: String? = null,
    val connectedClients: Int = 0,
) {
    val url: String? get() = if (state == ServerState.RUNNING && port != null) addresses.firstOrNull()?.let { "http://$it:$port" } else null
    val isRunning: Boolean get() = state == ServerState.RUNNING
}
