package app.reelay.player

import android.app.PendingIntent
import android.content.Context
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import app.reelay.domain.model.MediaInfo
import app.reelay.domain.model.PlaybackStatus
import app.reelay.domain.model.PlayerState
import app.reelay.domain.model.ResizeMode
import app.reelay.domain.model.StreamType
import app.reelay.domain.model.TrackInfo
import app.reelay.domain.player.CommandException
import app.reelay.domain.player.PlayerController
import app.reelay.domain.player.PlayerEvent
import app.reelay.domain.repository.HistoryRepository
import app.reelay.domain.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Owns the single ExoPlayer instance and exposes it through [PlayerController].
 * Both the TV UI and the web server drive playback exclusively through this class.
 *
 * Must be constructed on the main thread. Every public command hops to the main thread itself.
 */
class PlayerManager(
    context: Context,
    private val settings: SettingsRepository,
    private val history: HistoryRepository,
    private val sidecarSubtitles: (MediaInfo) -> List<File>,
    private val scope: CoroutineScope,
    sessionActivity: PendingIntent? = null,
) : PlayerController {

    @Volatile
    private var activeHeaders: Map<String, String> = emptyMap()

    /** The underlying player, exposed for attaching a video surface. Do not control it directly. */
    val player: ExoPlayer = PlayerFactory.create(context.applicationContext) { activeHeaders }

    private val subtitles = SubtitleController(player, scope)
    private val volume = VolumeController(context.applicationContext, player) { publish() }
    private val session: MediaSession = MediaSession.Builder(context.applicationContext, player)
        .setId("reelay")
        .apply { sessionActivity?.let(::setSessionActivity) }
        .build()

    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<PlayerEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<PlayerEvent> = _events.asSharedFlow()

    /** Subtitle cues to draw on top of the video. */
    val cues: StateFlow<List<Cue>> = subtitles.cues

    private var queue: List<MediaInfo> = emptyList()
    private var index = -1
    private var current: MediaInfo? = null
    private var error: String? = null
    private var resizeMode = ResizeMode.FIT
    private var triedFormatFallback = false
    private var mappedTracks = TrackMapper.Mapped()

    /** Track selection is applied asynchronously; report the requested track until the player confirms it. */
    private var pendingAudioId: String? = null
    private var pendingTextId: String? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish()

        override fun onTracksChanged(tracks: Tracks) {
            mappedTracks = TrackMapper.map(tracks)
            pendingAudioId = null
            pendingTextId = null
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) onEnded()
            if (playbackState == Player.STATE_READY) error = null
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) saveProgress()
        }

        override fun onPlayerError(e: PlaybackException) = handleError(e)
    }

    init {
        player.addListener(listener)
        scope.launch {
            settings.settings.map { it.subtitleScale }.distinctUntilChanged().collect { publish() }
        }
        scope.launch {
            var ticks = 0
            while (isActive) {
                delay(1_000)
                if (current != null) {
                    publish()
                    if (player.isPlaying && ++ticks % 10 == 0) saveProgress()
                }
            }
        }
    }

    // region Commands

    override suspend fun load(media: MediaInfo, queue: List<MediaInfo>, startPositionMs: Long?) = onMain {
        saveProgress()
        this.queue = queue.ifEmpty { listOf(media) }
        index = this.queue.indexOfFirst { it.id == media.id }.let { if (it < 0) { this.queue = listOf(media); 0 } else it }
        triedFormatFallback = false
        startItem(media, startPositionMs)
        _events.tryEmit(PlayerEvent.ShowPlayer)
    }

    override suspend fun resume() = onMain {
        requireMedia()
        when {
            error != null -> retryInternal()
            player.playbackState == Player.STATE_ENDED -> { player.seekToDefaultPosition(); player.play() }
            else -> player.play()
        }
        publish()
    }

    override suspend fun pause() = onMain {
        requireMedia()
        player.pause()
        publish()
    }

    override suspend fun togglePlayPause() = onMain {
        requireMedia()
        when {
            error != null -> retryInternal()
            player.playbackState == Player.STATE_ENDED -> { player.seekToDefaultPosition(); player.play() }
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
        publish()
    }

    override suspend fun stop() = onMain {
        saveProgress()
        player.stop()
        player.clearMediaItems()
        current = null
        queue = emptyList()
        index = -1
        error = null
        activeHeaders = emptyMap()
        mappedTracks = TrackMapper.Mapped()
        subtitles.reset()
        publish()
    }

    override suspend fun retry() = onMain {
        requireMedia()
        retryInternal()
    }

    override suspend fun next() = onMain {
        requireMedia()
        if (index + 1 >= queue.size) throw CommandException("There is no next item.", 409)
        saveProgress()
        index++
        startItem(queue[index], null)
    }

    override suspend fun previous() = onMain {
        requireMedia()
        if (player.currentPosition > 5_000 || index <= 0) {
            player.seekTo(0)
        } else {
            saveProgress()
            index--
            startItem(queue[index], null)
        }
        publish()
    }

    override suspend fun seekTo(positionMs: Long) = onMain {
        requireMedia()
        if (!player.isCurrentMediaItemSeekable) throw CommandException("This stream can't be seeked.", 409)
        val duration = player.duration
        val target = if (duration != C.TIME_UNSET && duration > 0) positionMs.coerceIn(0, duration) else positionMs.coerceAtLeast(0)
        player.seekTo(target)
        publish()
    }

    override suspend fun seekBy(deltaMs: Long) = onMain {
        requireMedia()
        if (!player.isCurrentMediaItemSeekable) throw CommandException("This stream can't be seeked.", 409)
        val duration = player.duration
        val target = player.currentPosition + deltaMs
        player.seekTo(if (duration != C.TIME_UNSET && duration > 0) target.coerceIn(0, duration) else target.coerceAtLeast(0))
        publish()
    }

    override suspend fun setVolume(percent: Int) = onMain {
        volume.set(percent)
        if (volume.muted && percent > 0) volume.setMuted(false)
        publish()
    }

    override suspend fun stepVolume(steps: Int) = onMain {
        volume.step(steps)
        if (volume.muted && steps > 0) volume.setMuted(false)
        publish()
    }

    override suspend fun setMuted(muted: Boolean?) = onMain {
        volume.setMuted(muted ?: !volume.muted)
        publish()
    }

    override suspend fun setSpeed(speed: Float) = onMain {
        if (speed.isNaN() || speed < 0.25f || speed > 4f) throw CommandException("Speed must be between 0.25x and 4x.")
        player.playbackParameters = PlaybackParameters(speed)
        publish()
    }

    override suspend fun setResizeMode(mode: ResizeMode?) = onMain {
        resizeMode = mode ?: ResizeMode.entries[(resizeMode.ordinal + 1) % ResizeMode.entries.size]
        publish()
    }

    override suspend fun selectAudioTrack(id: String, makeDefault: Boolean) = onMain {
        requireMedia()
        val (group, trackIndex) = TrackMapper.resolve(player.currentTracks, id, C.TRACK_TYPE_AUDIO)
            ?: throw CommandException("That audio track is no longer available.", 404)
        if (!group.isTrackSupported(trackIndex)) {
            throw CommandException("This TV can't decode that audio format (${TrackMapper.codecName(group.getTrackFormat(trackIndex)) ?: "unknown"}).", 422)
        }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .build()
        pendingAudioId = id
        if (makeDefault) {
            val language = group.getTrackFormat(trackIndex).language
            scope.launch { settings.update { it.copy(preferredAudioLanguage = language) } }
        }
        publish()
    }

    override suspend fun selectSubtitleTrack(id: String, makeDefault: Boolean) = onMain {
        requireMedia()
        var language: String?
        if (id.startsWith("ext:")) {
            val external = subtitles.externalTracks.firstOrNull { it.id == id }
                ?: throw CommandException("That subtitle is no longer available.", 404)
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            subtitles.activate(external.id)
            language = external.language
        } else {
            val (group, trackIndex) = TrackMapper.resolve(player.currentTracks, id, C.TRACK_TYPE_TEXT)
                ?: throw CommandException("That subtitle track is no longer available.", 404)
            subtitles.activate(null)
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
                .build()
            pendingTextId = id
            language = group.getTrackFormat(trackIndex).language
        }
        if (makeDefault && language != null) {
            scope.launch { settings.update { it.copy(preferredSubtitleLanguage = language) } }
        }
        publish()
    }

    override suspend fun disableSubtitles(makeDefault: Boolean) = onMain {
        subtitles.activate(null)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        if (makeDefault) scope.launch { settings.update { it.copy(preferredSubtitleLanguage = null) } }
        publish()
    }

    override suspend fun addExternalSubtitle(file: File, select: Boolean): TrackInfo = onMainValue {
        val mediaId = requireMedia().id
        val external = subtitles.load(file)
        if (current?.id != mediaId) throw CommandException("Playback changed while loading the subtitle.", 409)
        if (select) selectSubtitleTrack(external.id)
        publish()
        external.toTrackInfo(select)
    }

    override suspend fun setSubtitleOffset(offsetMs: Long) = onMain {
        val max = PlayerController.MAX_SUBTITLE_OFFSET_MS
        subtitles.setOffset(offsetMs.coerceIn(-max, max))
        publish()
    }

    override suspend fun setSubtitleScale(scale: Float) {
        if (scale.isNaN()) throw CommandException("Invalid subtitle size.")
        settings.update {
            it.copy(subtitleScale = scale.coerceIn(PlayerController.MIN_SUBTITLE_SCALE, PlayerController.MAX_SUBTITLE_SCALE))
        }
    }

    override fun requestShowPlayer() {
        if (current != null) _events.tryEmit(PlayerEvent.ShowPlayer)
    }

    override suspend fun goHome() = onMain {
        if (current != null) player.pause()
        saveProgress()
        _events.tryEmit(PlayerEvent.GoHome)
        publish()
    }

    // endregion

    // region Internals

    private fun startItem(media: MediaInfo, startPositionMs: Long?, typeOverride: StreamType? = null) {
        current = media
        error = null
        activeHeaders = media.headers
        mappedTracks = TrackMapper.Mapped()
        pendingAudioId = null
        pendingTextId = null
        subtitles.reset()

        val prefs = settings.settings.value
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setPreferredAudioLanguage(prefs.preferredAudioLanguage)
            .setPreferredTextLanguage(prefs.preferredSubtitleLanguage)
            .build()

        val start = startPositionMs ?: if (prefs.resumePlayback) history.resumePositionFor(media.id) else null
        player.setMediaItem(PlayerFactory.mediaItem(media, typeOverride), start ?: 0L)
        player.prepare()
        player.play()

        scope.launch { history.recordPlayback(media, start ?: 0L, 0L) }
        loadSidecarSubtitles(media)
        publish()
    }

    /** Auto-attaches "Movie.srt" style subtitles that sit next to a library file. */
    private fun loadSidecarSubtitles(media: MediaInfo) {
        scope.launch {
            val files = withContext(Dispatchers.IO) { runCatching { sidecarSubtitles(media) }.getOrDefault(emptyList()) }
            files.forEachIndexed { i, file ->
                if (current?.id != media.id) return@launch
                try {
                    val external = subtitles.load(file)
                    if (i == 0 && current?.id == media.id && settings.settings.value.preferredSubtitleLanguage == null) {
                        selectSubtitleTrack(external.id)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't load sidecar subtitle ${file.name}", e)
                }
            }
            publish()
        }
    }

    private fun handleError(e: PlaybackException) {
        val media = current ?: return
        Log.w(TAG, "Playback error for ${media.uri}: ${e.errorCodeName}", e)
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            player.seekToDefaultPosition()
            player.prepare()
            return
        }
        // Links without an extension are often HLS playlists; give that a try before failing.
        if (!triedFormatFallback && media.streamType == StreamType.AUTO && media.uri.startsWith("http", ignoreCase = true) &&
            e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        ) {
            triedFormatFallback = true
            Log.i(TAG, "Retrying ${media.uri} as HLS")
            startItem(media, player.currentPosition, StreamType.HLS)
            return
        }
        error = PlaybackErrors.describe(e)
        saveProgress()
        publish()
        _events.tryEmit(PlayerEvent.Message(error!!, isError = true))
    }

    private fun retryInternal() {
        error = null
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
        publish()
    }

    private fun onEnded() {
        val media = current ?: return
        scope.launch { history.markFinished(media.id) }
        if (settings.settings.value.autoPlayNext && index + 1 < queue.size) {
            index++
            startItem(queue[index], null)
        }
    }

    private fun saveProgress() {
        val media = current ?: return
        if (player.isCurrentMediaItemLive) return
        val position = player.currentPosition
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        scope.launch { history.recordPlayback(media, position, duration) }
    }

    private fun requireMedia(): MediaInfo = current ?: throw CommandException("Nothing is playing.", 409)

    private fun status(): PlaybackStatus {
        if (current == null) return PlaybackStatus.IDLE
        if (error != null) return PlaybackStatus.ERROR
        return when (player.playbackState) {
            Player.STATE_BUFFERING -> if (player.playWhenReady) PlaybackStatus.BUFFERING else PlaybackStatus.PAUSED
            Player.STATE_READY -> if (player.isPlaying) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED
            Player.STATE_ENDED -> PlaybackStatus.ENDED
            else -> PlaybackStatus.BUFFERING
        }
    }

    private fun publish() {
        val media = current
        val textDisabled = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes
        val external = subtitles.active
        val externalTracks = subtitles.externalTracks.map { it.toTrackInfo(it.id == external?.id) }
        val selectedText = (pendingTextId ?: mappedTracks.selectedTextId).takeIf { !textDisabled && external == null }
        val embeddedText = mappedTracks.text.map { it.copy(selected = it.id == selectedText) }
        val selectedSubtitle = external?.id ?: selectedText
        val selectedAudio = pendingAudioId ?: mappedTracks.selectedAudioId
        val audioTracks = mappedTracks.audio.map { it.copy(selected = it.id == selectedAudio) }
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val offset = subtitles.offsetMs

        _state.value = PlayerState(
            status = status(),
            media = media,
            positionMs = if (media == null) 0 else player.currentPosition.coerceAtLeast(0),
            durationMs = if (media == null) 0 else duration,
            bufferedPositionMs = if (media == null) 0 else player.bufferedPosition,
            isLive = media != null && player.isCurrentMediaItemLive,
            isSeekable = media != null && player.isCurrentMediaItemSeekable,
            volume = volume.percent,
            muted = volume.muted,
            speed = player.playbackParameters.speed,
            audioTracks = if (media == null) emptyList() else audioTracks,
            subtitleTracks = if (media == null) emptyList() else embeddedText + externalTracks,
            selectedAudioId = selectedAudio.takeIf { media != null },
            selectedSubtitleId = selectedSubtitle.takeIf { media != null },
            subtitlesEnabled = media != null && selectedSubtitle != null,
            subtitleOffsetMs = offset,
            subtitleSyncLimited = external == null && selectedSubtitle != null && offset < 0,
            subtitleScale = settings.settings.value.subtitleScale,
            resizeMode = resizeMode,
            hasNext = media != null && index + 1 < queue.size,
            hasPrevious = media != null && index > 0,
            videoFormat = mappedTracks.videoFormat,
            error = error,
            warning = mappedTracks.warning,
            updatedAt = System.currentTimeMillis(),
        )
    }

    private fun SubtitleController.External.toTrackInfo(selected: Boolean) = TrackInfo(
        id = id,
        label = label,
        language = language,
        codec = codec,
        details = fileName,
        selected = selected,
        external = true,
    )

    private suspend fun onMain(block: suspend () -> Unit) = withContext(Dispatchers.Main.immediate) { block() }

    private suspend fun <T> onMainValue(block: suspend () -> T): T = withContext(Dispatchers.Main.immediate) { block() }

    // endregion

    fun release() {
        session.release()
        player.release()
    }

    private companion object {
        const val TAG = "PlayerManager"
    }
}
