package app.reelay.app

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import app.reelay.app.ui.MainActivity
import app.reelay.app.ui.player.PlayerActivity
import app.reelay.data.FileMediaLibrary
import app.reelay.data.JsonHistoryRepository
import app.reelay.data.JsonPairingRepository
import app.reelay.data.JsonSettingsRepository
import app.reelay.domain.player.PlayerEvent
import app.reelay.domain.usecase.MediaActions
import app.reelay.player.PlayerManager
import app.reelay.server.AppInfo
import app.reelay.server.ServerDependencies
import app.reelay.server.ServerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

class ReelayApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        registerActivityLifecycleCallbacks(container.foreground)
        container.navigator.start()
    }
}

/** Manual dependency graph. One instance per process. */
class AppContainer(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings = JsonSettingsRepository(app)
    val history = JsonHistoryRepository(app)
    val pairing = JsonPairingRepository(app)
    val library = FileMediaLibrary(app)

    val player = PlayerManager(
        context = app,
        settings = settings,
        history = history,
        sidecarSubtitles = library::sidecarSubtitlesFor,
        scope = scope,
        sessionActivity = PendingIntent.getActivity(
            app, 0, Intent(app, PlayerActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    )

    val actions = MediaActions(player, library, history)

    val server = ServerManager(
        context = app,
        deps = ServerDependencies(
            player = player,
            actions = actions,
            library = library,
            history = history,
            settings = settings,
            pairing = pairing,
            appInfo = AppInfo(app.getString(R.string.app_name), BuildConfig.VERSION_NAME, deviceName(app)),
        ),
        scope = scope,
    )

    val foreground = ForegroundTracker()
    val navigator = UiNavigator(app, player, foreground, scope)

    private fun deviceName(app: Application): String {
        val name = runCatching { Settings.Global.getString(app.contentResolver, "device_name") }.getOrNull()
        return name?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
    }
}

/** Tracks which activity is currently in the foreground. */
class ForegroundTracker : Application.ActivityLifecycleCallbacks {
    private var resumedRef: WeakReference<Activity>? = null
    var startedCount = 0
        private set

    val resumed: Activity? get() = resumedRef?.get()?.takeIf { !it.isFinishing }
    val isAppVisible: Boolean get() = startedCount > 0

    override fun onActivityResumed(activity: Activity) {
        resumedRef = WeakReference(activity)
    }

    override fun onActivityPaused(activity: Activity) {
        if (resumedRef?.get() === activity) resumedRef = null
    }

    override fun onActivityStarted(activity: Activity) {
        startedCount++
    }

    override fun onActivityStopped(activity: Activity) {
        startedCount = (startedCount - 1).coerceAtLeast(0)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

/**
 * Reacts to navigation requests coming from the player (e.g. the phone started a video) by bringing
 * the right screen to the front. Works no matter which screen is currently showing.
 */
class UiNavigator(
    private val app: Application,
    private val player: PlayerManager,
    private val foreground: ForegroundTracker,
    private val scope: CoroutineScope,
) {
    fun start() {
        scope.launch {
            player.events.collect { event ->
                when (event) {
                    PlayerEvent.ShowPlayer -> showPlayer()
                    PlayerEvent.GoHome -> goHome()
                    is PlayerEvent.Message -> if (foreground.isAppVisible && foreground.resumed !is PlayerActivity) {
                        Toast.makeText(app, event.text, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun showPlayer() {
        val top = foreground.resumed
        if (top is PlayerActivity) return
        val context = top ?: app
        val intent = Intent(context, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (top == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            // Android 10+ may block starting activities while the app is in the background.
            Log.w(TAG, "Couldn't bring the player to the front", e)
        }
    }

    private fun goHome() {
        val top = foreground.resumed
        if (top is MainActivity) return
        val context = top ?: app
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (top == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't open the home screen", e)
        }
        if (top is PlayerActivity) top.finish()
    }

    private companion object {
        const val TAG = "UiNavigator"
    }
}

val Activity.container: AppContainer get() = (application as ReelayApp).container
