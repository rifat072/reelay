package app.reelay.app.ui.player

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.reelay.app.AppContainer
import app.reelay.app.container
import app.reelay.app.ui.theme.ReelayTheme
import app.reelay.domain.model.PlaybackStatus
import app.reelay.domain.model.ResizeMode
import app.reelay.domain.player.CommandException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Full-screen playback. The ExoPlayer instance lives in [app.reelay.player.PlayerManager], not here. */
class PlayerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = container
        if (c.player.state.value.media == null) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setContent {
            ReelayTheme {
                val vm: PlayerViewModel = viewModel { PlayerViewModel(c) }
                PlayerScreen(vm, onExit = ::finish)
            }
        }

        // Leave the player when playback is stopped (from the TV or from a phone).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                c.player.state.map { it.media == null }.distinctUntilChanged().collect { stopped ->
                    if (stopped) finish()
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // The user pressed Home or switched apps: pause like any TV player does.
        if (!isChangingConfigurations && !isFinishing) {
            val c = container
            c.scope.launch { runCatching { c.player.pause() } }
        }
    }
}

class PlayerViewModel(private val c: AppContainer) : ViewModel() {
    val exoPlayer get() = c.player.player
    val state = c.player.state
    val cues = c.player.cues
    val remoteUrl: StateFlow<String?> = c.server.status.map { it.url }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), c.server.status.value.url)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    val isPlaying get() = state.value.status == PlaybackStatus.PLAYING || state.value.status == PlaybackStatus.BUFFERING

    fun togglePlayPause() = run { c.player.togglePlayPause() }
    fun seekTo(ms: Long) = run { c.player.seekTo(ms) }
    fun seekBy(ms: Long) = run { c.player.seekBy(ms) }
    fun stop() = run { c.player.stop() }
    fun retry() = run { c.player.retry() }
    fun next() = run { c.player.next() }
    fun previous() = run { c.player.previous() }
    fun setSpeed(speed: Float) = run { c.player.setSpeed(speed) }
    fun cycleResize() = run { c.player.setResizeMode(null) }
    fun setResize(mode: ResizeMode) = run { c.player.setResizeMode(mode) }
    fun toggleMute() = run { c.player.setMuted(null) }
    fun stepVolume(steps: Int) = run { c.player.stepVolume(steps) }
    fun selectAudio(id: String, makeDefault: Boolean = false) = run { c.player.selectAudioTrack(id, makeDefault) }
    fun selectSubtitle(id: String, makeDefault: Boolean = false) = run { c.player.selectSubtitleTrack(id, makeDefault) }
    fun disableSubtitles(makeDefault: Boolean = false) = run { c.player.disableSubtitles(makeDefault) }
    fun adjustSubtitleOffset(deltaMs: Long) = run { c.player.setSubtitleOffset(state.value.subtitleOffsetMs + deltaMs) }
    fun resetSubtitleOffset() = run { c.player.setSubtitleOffset(0) }
    fun adjustSubtitleScale(delta: Float) = run { c.player.setSubtitleScale(state.value.subtitleScale + delta) }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CommandException) {
                _messages.tryEmit(e.message ?: "Not possible right now")
            }
        }
    }
}
