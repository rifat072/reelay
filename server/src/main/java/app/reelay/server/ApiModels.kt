package app.reelay.server

import app.reelay.domain.model.HistoryEntry
import app.reelay.domain.model.LibraryItem
import app.reelay.domain.model.MediaInfo
import app.reelay.domain.model.PlayerState
import app.reelay.domain.model.ResizeMode
import app.reelay.domain.model.StreamType
import app.reelay.domain.model.TrackInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val ApiJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = false
}

/** Static information about the TV app, provided by the app module. */
@Serializable
data class AppInfo(val appName: String, val version: String, val deviceName: String)

// region Requests

@Serializable
internal data class PlayRequest(
    val url: String? = null,
    val libraryId: String? = null,
    val recentId: String? = null,
    val title: String? = null,
    val type: StreamType = StreamType.AUTO,
    val headers: Map<String, String> = emptyMap(),
    val fromStart: Boolean = false,
)

@Serializable internal data class SeekRequest(val positionMs: Long? = null, val offsetMs: Long? = null)
@Serializable internal data class VolumeRequest(val volume: Int? = null, val step: Int? = null)
@Serializable internal data class MuteRequest(val muted: Boolean? = null)
@Serializable internal data class SpeedRequest(val speed: Float)
@Serializable internal data class ResizeRequest(val mode: ResizeMode? = null)
@Serializable internal data class TrackSelectRequest(val id: String, val makeDefault: Boolean = false)
@Serializable internal data class SubtitleDisableRequest(val makeDefault: Boolean = false)
@Serializable internal data class SubtitleOffsetRequest(val offsetMs: Long? = null, val deltaMs: Long? = null)
@Serializable internal data class SubtitleSizeRequest(val scale: Float? = null, val delta: Float? = null)
@Serializable internal data class IdRequest(val id: String)
@Serializable internal data class PairRequest(val pin: String, val deviceName: String? = null)
@Serializable internal data class UploadCheckRequest(val name: String, val size: Long, val subtitle: Boolean = false)

// endregion

// region Responses

@Serializable internal data class OkResponse(val ok: Boolean = true, val message: String? = null)
@Serializable internal data class ErrorResponse(val ok: Boolean = false, val error: String)
@Serializable internal data class PairResponse(val ok: Boolean = true, val token: String)
@Serializable internal data class CommandResponse(val ok: Boolean = true, val state: PlayerState)
@Serializable internal data class PlayResponse(val ok: Boolean = true, val media: MediaInfo, val state: PlayerState)

@Serializable
internal data class InfoResponse(
    val appName: String,
    val version: String,
    val deviceName: String,
    val pinRequired: Boolean,
    val authorized: Boolean,
    val maxUploadBytes: Long,
    val freeBytes: Long,
    val mediaExtensions: List<String>,
    val subtitleExtensions: List<String>,
    val speeds: List<Float>,
)

@Serializable
internal data class TracksResponse(
    val audio: List<TrackInfo>,
    val subtitles: List<TrackInfo>,
    val selectedAudioId: String?,
    val selectedSubtitleId: String?,
    val subtitlesEnabled: Boolean,
    val subtitleOffsetMs: Long,
    val subtitleScale: Float,
)

@Serializable
internal data class LibraryResponse(val items: List<LibraryItem>, val freeBytes: Long, val usedBytes: Long)

@Serializable
internal data class RecentResponse(val items: List<HistoryEntry>)

@Serializable
internal data class UploadResponse(
    val ok: Boolean = true,
    val name: String,
    val libraryId: String? = null,
    val sizeBytes: Long,
    val subtitle: TrackInfo? = null,
    val message: String? = null,
)

// endregion
