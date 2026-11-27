package app.reelay.player

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.media3.common.Player
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Controls the TV's media volume. Uses the system music stream so the web slider and the TV remote
 * agree with each other; falls back to player volume on devices with fixed volume (e.g. HDMI-CEC output).
 * Mute is applied at player level so it never disturbs the system volume.
 */
internal class VolumeController(
    context: Context,
    private val player: Player,
    private val onVolumeChanged: () -> Unit,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val systemControl = !audio.isVolumeFixed
    private var appVolume = 1f

    var muted: Boolean = false
        private set

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = onVolumeChanged()
    }

    init {
        runCatching { context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer) }
    }

    private val maxSystemVolume get() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    val percent: Int
        get() = if (systemControl) {
            (audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / maxSystemVolume).roundToInt()
        } else {
            (appVolume * 100).roundToInt()
        }

    fun set(percent: Int) {
        val p = percent.coerceIn(0, 100)
        if (systemControl) {
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (p * maxSystemVolume / 100f).roundToInt(), AudioManager.FLAG_SHOW_UI)
                return
            } catch (_: SecurityException) {
                // fall through to player volume
            }
        }
        appVolume = p / 100f
        apply()
    }

    fun step(steps: Int) {
        if (steps == 0) return
        if (systemControl) {
            repeat(abs(steps).coerceAtMost(20)) {
                audio.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (steps > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI,
                )
            }
        } else {
            set(percent + steps * 5)
        }
        onVolumeChanged()
    }

    fun setMuted(value: Boolean) {
        muted = value
        apply()
    }

    private fun apply() {
        player.volume = if (muted) 0f else appVolume
        onVolumeChanged()
    }
}
