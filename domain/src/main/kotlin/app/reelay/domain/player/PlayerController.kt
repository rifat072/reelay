package app.reelay.domain.player

import app.reelay.domain.model.MediaInfo
import app.reelay.domain.model.PlayerState
import app.reelay.domain.model.ResizeMode
import app.reelay.domain.model.TrackInfo
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The single source of truth for playback. Both the TV interface and the web API talk to the
 * same implementation, so they always observe and control identical state.
 *
 * All commands are safe to call from any thread / coroutine; implementations hop to the player thread.
 * Commands throw [CommandException] with a user-facing message when they cannot be performed.
 */
interface PlayerController {
    val state: StateFlow<PlayerState>
    val events: SharedFlow<PlayerEvent>

    suspend fun load(media: MediaInfo, queue: List<MediaInfo> = listOf(media), startPositionMs: Long? = null)
    suspend fun resume()
    suspend fun pause()
    suspend fun togglePlayPause()
    suspend fun stop()
    suspend fun retry()
    suspend fun next()
    suspend fun previous()

    suspend fun seekTo(positionMs: Long)
    suspend fun seekBy(deltaMs: Long)

    /** [percent] in 0..100 */
    suspend fun setVolume(percent: Int)
    /** Moves the volume by [steps] device steps (positive = louder). */
    suspend fun stepVolume(steps: Int)
    /** null toggles. */
    suspend fun setMuted(muted: Boolean?)
    suspend fun setSpeed(speed: Float)
    /** null cycles to the next mode. */
    suspend fun setResizeMode(mode: ResizeMode?)

    suspend fun selectAudioTrack(id: String, makeDefault: Boolean = false)
    suspend fun selectSubtitleTrack(id: String, makeDefault: Boolean = false)
    suspend fun disableSubtitles(makeDefault: Boolean = false)
    suspend fun addExternalSubtitle(file: File, select: Boolean = true): TrackInfo
    suspend fun setSubtitleOffset(offsetMs: Long)
    suspend fun setSubtitleScale(scale: Float)

    /** Asks the TV UI to show the player / go back to the home screen. */
    fun requestShowPlayer()
    suspend fun goHome()

    companion object {
        val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        const val MIN_SUBTITLE_SCALE = 0.5f
        const val MAX_SUBTITLE_SCALE = 2.5f
        const val MAX_SUBTITLE_OFFSET_MS = 600_000L
    }
}

sealed interface PlayerEvent {
    /** New media was loaded; the TV should show the player. */
    data object ShowPlayer : PlayerEvent
    /** The TV should return to its home screen. */
    data object GoHome : PlayerEvent
    data class Message(val text: String, val isError: Boolean = false) : PlayerEvent
}

/** A command could not be executed. [message] is suitable for end users. */
class CommandException(message: String, val httpStatus: Int = 400) : Exception(message)
