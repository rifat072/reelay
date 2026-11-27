package app.reelay.app.ui.player

import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.reelay.app.ui.components.AppIcons
import app.reelay.app.ui.components.Panel
import app.reelay.app.ui.components.TvButton
import app.reelay.app.ui.components.TvListRow
import app.reelay.app.ui.components.formatTime
import app.reelay.app.ui.theme.Palette
import app.reelay.domain.model.PlaybackStatus
import app.reelay.domain.model.PlayerState
import app.reelay.domain.model.ResizeMode
import app.reelay.domain.player.PlayerController
import kotlinx.coroutines.delay

private enum class PlayerPanel { AUDIO, SUBTITLES, SPEED, VOLUME }

private val SIDE_PANEL_WIDTH = 440.dp

private val MEDIA_KEYS = setOf(
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_NEXT,
    KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_STOP,
)
private val CENTER_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

/** Seek step grows the longer a direction key is held. */
private fun scrubStep(repeatCount: Int): Long = when {
    repeatCount < 6 -> 10_000L
    repeatCount < 20 -> 30_000L
    else -> 60_000L
}

@Composable
fun PlayerScreen(vm: PlayerViewModel, onExit: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val cues by vm.cues.collectAsStateWithLifecycle()
    val remoteUrl by vm.remoteUrl.collectAsStateWithLifecycle()

    var controlsVisible by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf<PlayerPanel?>(null) }
    var interaction by remember { mutableLongStateOf(0L) }
    var scrubTarget by remember { mutableStateOf<Long?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val rootFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val consumedDowns = remember { mutableSetOf<Int>() }
    val hasError = state.error != null

    fun showControls() {
        controlsVisible = true
        interaction++
    }

    fun scrubBy(delta: Long) {
        if (!state.isSeekable) {
            message = "This stream can't be seeked"
            return
        }
        val base = scrubTarget ?: state.positionMs
        val max = if (state.durationMs > 0) state.durationMs else Long.MAX_VALUE
        scrubTarget = (base + delta).coerceIn(0, max)
        interaction++
    }

    LaunchedEffect(vm) { vm.messages.collect { message = it } }
    LaunchedEffect(message) {
        if (message != null) {
            delay(3_500)
            message = null
        }
    }

    // Auto-hide the overlay while playing.
    LaunchedEffect(controlsVisible, panel, interaction, state.status) {
        if (controlsVisible && panel == null && state.status == PlaybackStatus.PLAYING) {
            delay(5_000)
            controlsVisible = false
        }
    }

    // Commit scrubbing after the user stops pressing.
    LaunchedEffect(scrubTarget) {
        val target = scrubTarget ?: return@LaunchedEffect
        delay(700)
        vm.seekTo(target)
        delay(250)
        scrubTarget = null
    }

    // Move focus to the right place whenever the visible layer changes.
    LaunchedEffect(controlsVisible, panel, hasError) {
        if (panel != null) return@LaunchedEffect
        delay(30)
        runCatching {
            when {
                hasError -> retryFocus.requestFocus()
                controlsVisible -> playFocus.requestFocus()
                else -> rootFocus.requestFocus()
            }
        }
    }

    BackHandler {
        when {
            panel != null -> panel = null
            controlsVisible && state.status == PlaybackStatus.PLAYING && !hasError -> controlsVisible = false
            else -> {
                vm.stop()
                onExit()
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                val code = native.keyCode
                val down = event.type == KeyEventType.KeyDown
                if (down) interaction++

                if (code in MEDIA_KEYS) {
                    if (down && native.repeatCount == 0) {
                        when (code) {
                            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                                vm.togglePlayPause()
                                showControls()
                            }
                            KeyEvent.KEYCODE_MEDIA_NEXT -> vm.next()
                            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> vm.previous()
                            KeyEvent.KEYCODE_MEDIA_STOP -> {
                                vm.stop()
                                onExit()
                            }
                        }
                    }
                    if (down && code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) scrubBy(scrubStep(native.repeatCount))
                    if (down && code == KeyEvent.KEYCODE_MEDIA_REWIND) scrubBy(-scrubStep(native.repeatCount))
                    return@onPreviewKeyEvent true
                }

                if (!down && consumedDowns.remove(code)) return@onPreviewKeyEvent true
                if (panel != null || hasError || controlsVisible) return@onPreviewKeyEvent false

                // Overlay hidden: the remote acts directly on playback.
                when (code) {
                    in CENTER_KEYS -> {
                        if (down && native.repeatCount == 0) {
                            vm.togglePlayPause()
                            showControls()
                            consumedDowns += code
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) scrubBy(-scrubStep(native.repeatCount)); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) scrubBy(scrubStep(native.repeatCount)); true }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (down) {
                            showControls()
                            consumedDowns += code
                        }
                        true
                    }
                    else -> false
                }
            }
            .focusRequester(rootFocus)
            .focusable(),
    ) {
        VideoSurface(vm, state.resizeMode)
        SubtitleLayer(
            cues,
            state.subtitleScale,
            raised = controlsVisible && panel == null,
            // Keep subtitles readable in the visible part of the video while a side panel is open.
            modifier = Modifier.padding(end = if (panel != null) SIDE_PANEL_WIDTH else 0.dp),
        )

        if (state.media != null && state.videoFormat == null && state.status in setOf(PlaybackStatus.PLAYING, PlaybackStatus.PAUSED)) {
            AudioOnlyArt(state)
        }
        if (state.status == PlaybackStatus.BUFFERING) {
            Spinner(Modifier.align(Alignment.Center).size(72.dp))
        }

        AnimatedVisibility(
            visible = controlsVisible && panel == null && !hasError,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(250)),
        ) {
            ControlsOverlay(
                state = state,
                scrubTarget = scrubTarget,
                remoteUrl = remoteUrl,
                playFocus = playFocus,
                onScrub = ::scrubBy,
                vm = vm,
                onOpenPanel = { panel = it },
            )
        }

        // Compact seek bar shown while scrubbing with the overlay hidden.
        AnimatedVisibility(
            visible = !controlsVisible && scrubTarget != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                    .padding(horizontal = 48.dp, vertical = 28.dp),
            ) {
                SeekBar(scrubTarget ?: state.positionMs, state.durationMs, state.bufferedPositionMs, focused = true)
                Row(Modifier.padding(top = 10.dp)) {
                    Text(formatTime(scrubTarget ?: state.positionMs), style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Spacer(Modifier.weight(1f))
                    Text(formatTime(state.durationMs), style = MaterialTheme.typography.titleMedium, color = Palette.TextMuted)
                }
            }
        }

        AnimatedVisibility(
            visible = panel != null,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            when (panel) {
                PlayerPanel.AUDIO -> AudioPanel(state, vm)
                PlayerPanel.SUBTITLES -> SubtitlePanel(state, vm, remoteUrl)
                PlayerPanel.SPEED -> SpeedPanel(state, vm)
                PlayerPanel.VOLUME -> VolumePanel(state, vm)
                null -> Unit
            }
        }

        if (hasError) {
            ErrorOverlay(state, retryFocus, onRetry = vm::retry, onExit = {
                vm.stop()
                onExit()
            })
        }

        message?.let {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 32.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xEE262B38))
                    .padding(horizontal = 22.dp, vertical = 14.dp),
            ) {
                Text(it, style = MaterialTheme.typography.titleSmall, color = Color.White)
            }
        }
    }
}

@Composable
private fun VideoSurface(vm: PlayerViewModel, resizeMode: ResizeMode) {
    AndroidView(
        factory = { context ->
            PlayerView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                useController = false
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(false)
                subtitleView?.visibility = View.GONE
                isFocusable = false
                isFocusableInTouchMode = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                player = vm.exoPlayer
            }
        },
        update = { view ->
            view.resizeMode = when (resizeMode) {
                ResizeMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                ResizeMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                ResizeMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
        },
        onRelease = { it.player = null },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun SubtitleLayer(cues: List<androidx.media3.common.text.Cue>, scale: Float, raised: Boolean, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            SubtitleView(context).apply {
                setApplyEmbeddedStyles(true)
                setApplyEmbeddedFontSizes(false)
                setStyle(
                    CaptionStyleCompat(
                        android.graphics.Color.WHITE,
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                        CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                        android.graphics.Color.BLACK,
                        null,
                    ),
                )
            }
        },
        update = { view ->
            // Positioned text cues (TTML/WebVTT) ignore the bottom padding; while the controls are up,
            // drop their vertical position so they stack above the controls instead of hiding behind them.
            view.setCues(
                if (!raised) cues else cues.map { cue ->
                    if (cue.bitmap == null && cue.line != androidx.media3.common.text.Cue.DIMEN_UNSET) {
                        cue.buildUpon()
                            .setLine(androidx.media3.common.text.Cue.DIMEN_UNSET, androidx.media3.common.text.Cue.TYPE_UNSET)
                            .setLineAnchor(androidx.media3.common.text.Cue.TYPE_UNSET)
                            .build()
                    } else cue
                },
            )
            view.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale)
            // Keep subtitles clear of the seek bar and buttons while the overlay is visible.
            view.setBottomPaddingFraction(if (raised) 0.32f else SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION)
        },
        modifier = modifier.fillMaxSize(),
    )
}

@Composable
private fun ControlsOverlay(
    state: PlayerState,
    scrubTarget: Long?,
    remoteUrl: String?,
    playFocus: FocusRequester,
    onScrub: (Long) -> Unit,
    vm: PlayerViewModel,
    onOpenPanel: (PlayerPanel) -> Unit,
) {
    val media = state.media ?: return
    Box(Modifier.fillMaxSize()) {
        // Top: title and details.
        Column(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)))
                .padding(start = 48.dp, end = 48.dp, top = 32.dp, bottom = 48.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    media.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (remoteUrl != null) {
                    Text(
                        "Remote: ${remoteUrl.removePrefix("http://")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.TextMuted,
                        modifier = Modifier.padding(start = 24.dp),
                    )
                }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.isLive) Chip("LIVE", Palette.Danger, Color.White)
                Chip(statusLabel(state.status), Color.White.copy(alpha = 0.14f), Color.White)
                state.videoFormat?.let { Chip(it, Color.White.copy(alpha = 0.10f), Palette.TextMuted) }
                if (state.speed != 1f) Chip("${formatSpeed(state.speed)} speed", Palette.Accent.copy(alpha = 0.3f), Color.White)
                if (state.resizeMode != ResizeMode.FIT) Chip(resizeLabel(state.resizeMode), Color.White.copy(alpha = 0.10f), Palette.TextMuted)
            }
            state.warning?.let {
                Text(it, color = Palette.Warn, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp))
            }
        }

        // Bottom: progress and buttons.
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f))))
                .padding(start = 48.dp, end = 48.dp, top = 72.dp, bottom = 32.dp),
        ) {
            val position = scrubTarget ?: state.positionMs
            if (!state.isLive || state.isSeekable) {
                var barFocused by remember { mutableStateOf(false) }
                SeekBar(
                    positionMs = position,
                    durationMs = state.durationMs,
                    bufferedMs = state.bufferedPositionMs,
                    focused = barFocused,
                    modifier = Modifier
                        .onFocusChanged { barFocused = it.isFocused }
                        .onKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                            val repeat = event.nativeKeyEvent.repeatCount
                            when (event.nativeKeyEvent.keyCode) {
                                KeyEvent.KEYCODE_DPAD_LEFT -> { onScrub(-scrubStep(repeat)); true }
                                KeyEvent.KEYCODE_DPAD_RIGHT -> { onScrub(scrubStep(repeat)); true }
                                else -> false
                            }
                        }
                        .focusable(enabled = state.isSeekable),
                )
                Row(Modifier.padding(top = 10.dp, bottom = 18.dp)) {
                    Text(formatTime(position), style = MaterialTheme.typography.titleSmall, color = Color.White)
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (state.durationMs > 0) "-${formatTime(state.durationMs - position)}  ·  ${formatTime(state.durationMs)}" else "--:--",
                        style = MaterialTheme.typography.titleSmall,
                        color = Palette.TextMuted,
                    )
                }
            } else {
                Spacer(Modifier.height(12.dp))
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton(onClick = vm::previous, icon = AppIcons.Previous)
                TvButton(onClick = { vm.seekBy(-10_000) }, icon = AppIcons.Rewind, enabled = state.isSeekable)
                TvButton(
                    onClick = vm::togglePlayPause,
                    icon = when (state.status) {
                        PlaybackStatus.PLAYING, PlaybackStatus.BUFFERING -> AppIcons.Pause
                        PlaybackStatus.ENDED -> AppIcons.Replay
                        else -> AppIcons.Play
                    },
                    primary = true,
                    modifier = Modifier.focusRequester(playFocus),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(18.dp),
                    shape = RoundedCornerShape(50),
                )
                TvButton(onClick = { vm.seekBy(10_000) }, icon = AppIcons.FastForward, enabled = state.isSeekable)
                TvButton(onClick = vm::next, icon = AppIcons.Next, enabled = state.hasNext)
                Spacer(Modifier.weight(1f))
                TvButton(onClick = { onOpenPanel(PlayerPanel.AUDIO) }, icon = AppIcons.Audio, text = "Audio")
                TvButton(
                    onClick = { onOpenPanel(PlayerPanel.SUBTITLES) },
                    icon = AppIcons.Subtitles,
                    text = "Subtitles",
                    selected = state.subtitlesEnabled,
                )
                TvButton(onClick = { onOpenPanel(PlayerPanel.SPEED) }, text = formatSpeed(state.speed), selected = state.speed != 1f)
                TvButton(onClick = vm::cycleResize, icon = AppIcons.Aspect)
                TvButton(
                    onClick = { onOpenPanel(PlayerPanel.VOLUME) },
                    icon = if (state.muted) AppIcons.VolumeOff else AppIcons.VolumeUp,
                )
            }
        }
    }
}

@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, bufferedMs: Long, focused: Boolean, modifier: Modifier = Modifier) {
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val buffered = if (durationMs > 0) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val trackHeight = if (focused) 8.dp else 5.dp
    BoxWithConstraints(modifier.fillMaxWidth().height(26.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(trackHeight).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.18f)))
        Box(Modifier.fillMaxWidth(buffered).height(trackHeight).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.3f)))
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .height(trackHeight)
                .clip(RoundedCornerShape(4.dp))
                .background(if (focused) Color.White else Palette.Accent),
        )
        if (focused) {
            val thumb = 20.dp
            Box(
                Modifier
                    .offset(x = (maxWidth - thumb) * fraction)
                    .size(thumb)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

@Composable
private fun SidePanel(title: String, content: LazyListScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxHeight()
            .width(SIDE_PANEL_WIDTH)
            .background(Color(0xF0101219))
            .padding(horizontal = 28.dp, vertical = 32.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White, modifier = Modifier.padding(bottom = 18.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun rememberPanelFocus(): FocusRequester {
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(50)
        runCatching { requester.requestFocus() }
    }
    return requester
}

@Composable
private fun AudioPanel(state: PlayerState, vm: PlayerViewModel) {
    val first = rememberPanelFocus()
    SidePanel("Audio") {
        if (state.audioTracks.isEmpty()) {
            item { Text("No selectable audio tracks.", color = Palette.TextMuted, modifier = Modifier.focusRequester(first).focusable()) }
        }
        items(state.audioTracks, key = { it.id }) { track ->
            TvListRow(
                title = track.label,
                subtitle = listOfNotNull(track.details, if (!track.supported) "Not supported by this TV" else null).joinToString(" · ").ifEmpty { null },
                selected = track.selected,
                leading = if (track.selected) AppIcons.Check else AppIcons.Audio,
                onClick = { vm.selectAudio(track.id) },
                modifier = if (track.selected || track == state.audioTracks.first()) Modifier.focusRequester(first) else Modifier,
            )
        }
        val selected = state.audioTracks.firstOrNull { it.selected }
        if (selected?.language != null) {
            item {
                TvListRow(
                    title = "Use as default language",
                    subtitle = "Prefer this language for future videos",
                    leading = AppIcons.Check,
                    onClick = { vm.selectAudio(selected.id, makeDefault = true) },
                )
            }
        }
    }
}

@Composable
private fun SubtitlePanel(state: PlayerState, vm: PlayerViewModel, remoteUrl: String?) {
    val first = rememberPanelFocus()
    SidePanel("Subtitles") {
        item {
            TvListRow(
                title = "Off",
                selected = !state.subtitlesEnabled,
                leading = if (!state.subtitlesEnabled) AppIcons.Check else AppIcons.Close,
                onClick = { vm.disableSubtitles() },
                modifier = if (state.subtitleTracks.none { it.selected }) Modifier.focusRequester(first) else Modifier,
            )
        }
        items(state.subtitleTracks, key = { it.id }) { track ->
            TvListRow(
                title = track.label,
                subtitle = listOfNotNull(if (track.external) "External file" else null, track.details).joinToString(" · ").ifEmpty { null },
                selected = track.selected,
                leading = if (track.selected) AppIcons.Check else AppIcons.Subtitles,
                onClick = { vm.selectSubtitle(track.id) },
                modifier = if (track.selected) Modifier.focusRequester(first) else Modifier,
            )
        }
        if (state.subtitlesEnabled) {
            item {
                Text(
                    "Sync  ${if (state.subtitleOffsetMs > 0) "+" else ""}${"%.1f".format(state.subtitleOffsetMs / 1000f)} s",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvButton(onClick = { vm.adjustSubtitleOffset(-500) }, text = "−0.5")
                    TvButton(onClick = { vm.adjustSubtitleOffset(-100) }, text = "−0.1")
                    TvButton(onClick = { vm.adjustSubtitleOffset(100) }, text = "+0.1")
                    TvButton(onClick = { vm.adjustSubtitleOffset(500) }, text = "+0.5")
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvButton(onClick = vm::resetSubtitleOffset, text = "Reset sync")
                    Text(
                        if (state.subtitleSyncLimited) "Embedded subtitles can only be delayed" else "+ delays, − shows earlier",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.subtitleSyncLimited) Palette.Warn else Palette.TextMuted,
                    )
                }
            }
            item {
                Text(
                    "Size  ${(state.subtitleScale * 100).toInt()}%",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvButton(onClick = { vm.adjustSubtitleScale(-0.1f) }, text = "A−")
                    TvButton(onClick = { vm.adjustSubtitleScale(0.1f) }, text = "A+")
                }
            }
            val selected = state.subtitleTracks.firstOrNull { it.selected }
            if (selected?.language != null) {
                item {
                    TvListRow(
                        title = "Use as default language",
                        leading = AppIcons.Check,
                        onClick = { vm.selectSubtitle(selected.id, makeDefault = true) },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
        item {
            Text(
                if (remoteUrl != null) "Load an SRT/VTT/ASS file from your phone at ${remoteUrl.removePrefix("http://")}"
                else "Turn on the web remote to load subtitle files from your phone.",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextMuted,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}

@Composable
private fun SpeedPanel(state: PlayerState, vm: PlayerViewModel) {
    val first = rememberPanelFocus()
    SidePanel("Playback speed") {
        items(PlayerController.SPEEDS) { speed ->
            val selected = kotlin.math.abs(state.speed - speed) < 0.01f
            TvListRow(
                title = if (speed == 1f) "Normal (1×)" else formatSpeed(speed),
                selected = selected,
                leading = if (selected) AppIcons.Check else AppIcons.Speed,
                onClick = { vm.setSpeed(speed) },
                modifier = if (selected) Modifier.focusRequester(first) else Modifier,
            )
        }
    }
}

@Composable
private fun VolumePanel(state: PlayerState, vm: PlayerViewModel) {
    val first = rememberPanelFocus()
    SidePanel("Volume") {
        item {
            Text(
                if (state.muted) "Muted" else "${state.volume}%",
                style = MaterialTheme.typography.displaySmall,
                color = Color.White,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton(onClick = { vm.stepVolume(-1) }, text = "Volume −", modifier = Modifier.focusRequester(first))
                TvButton(onClick = { vm.stepVolume(1) }, text = "Volume +")
            }
        }
        item {
            TvListRow(
                title = if (state.muted) "Unmute" else "Mute",
                leading = if (state.muted) AppIcons.VolumeUp else AppIcons.VolumeOff,
                onClick = vm::toggleMute,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        item {
            Text(
                "Your TV remote's volume buttons work too.",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextMuted,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun ErrorOverlay(state: PlayerState, retryFocus: FocusRequester, onRetry: () -> Unit, onExit: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.75f)), contentAlignment = Alignment.Center) {
        Panel(Modifier.width(620.dp), padding = 32.dp) {
            Icon(AppIcons.Error, null, Modifier.size(44.dp), tint = Palette.Danger)
            Text("Can't play this", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 12.dp))
            Text(state.error.orEmpty(), style = MaterialTheme.typography.bodyLarge, color = Palette.TextMuted, modifier = Modifier.padding(top = 8.dp))
            state.media?.let {
                Text(it.title, style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            }
            Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton(onClick = onRetry, text = "Try again", icon = AppIcons.Replay, primary = true, modifier = Modifier.focusRequester(retryFocus))
                TvButton(onClick = onExit, text = "Back", icon = AppIcons.Back)
            }
        }
    }
}

@Composable
private fun AudioOnlyArt(state: PlayerState) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .size(160.dp)
                    .clip(RoundedCornerShape(36.dp))
                    .background(Brush.linearGradient(listOf(Palette.Accent, Palette.Accent2))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Music, null, Modifier.size(80.dp), tint = Palette.OnFocus)
            }
            Text(state.media?.title.orEmpty(), style = MaterialTheme.typography.headlineSmall, color = Color.White, modifier = Modifier.padding(top = 20.dp))
        }
    }
}

@Composable
private fun Spinner(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    Canvas(modifier) {
        val stroke = 6.dp.toPx()
        drawArc(
            color = Color.White.copy(alpha = 0.15f),
            startAngle = 0f, sweepAngle = 360f, useCenter = false,
            topLeft = Offset(stroke / 2, stroke / 2), size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(stroke),
        )
        drawArc(
            color = Palette.Accent,
            startAngle = angle, sweepAngle = 100f, useCenter = false,
            topLeft = Offset(stroke / 2, stroke / 2), size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun Chip(text: String, background: Color, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(background).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

private fun statusLabel(status: PlaybackStatus) = when (status) {
    PlaybackStatus.PLAYING -> "Playing"
    PlaybackStatus.PAUSED -> "Paused"
    PlaybackStatus.BUFFERING -> "Buffering"
    PlaybackStatus.ENDED -> "Ended"
    PlaybackStatus.ERROR -> "Error"
    PlaybackStatus.IDLE -> "Stopped"
}

private fun resizeLabel(mode: ResizeMode) = when (mode) {
    ResizeMode.FIT -> "Fit"
    ResizeMode.FILL -> "Stretch"
    ResizeMode.ZOOM -> "Zoom"
}

private fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}×" else "${"%.2f".format(speed).trimEnd('0')}×"
