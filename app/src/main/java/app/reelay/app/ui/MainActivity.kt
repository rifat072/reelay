package app.reelay.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.reelay.app.AppContainer
import app.reelay.app.container
import app.reelay.app.service.RemoteServerService
import app.reelay.app.ui.device.DeviceVideosScreen
import app.reelay.app.ui.home.HomeScreen
import app.reelay.app.ui.home.HomeViewModel
import app.reelay.app.ui.settings.SettingsScreen
import app.reelay.app.ui.theme.Palette
import app.reelay.app.ui.theme.ReelayTheme
import app.reelay.domain.model.ServerState

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = container
        if (savedInstanceState == null && c.settings.settings.value.serverAutoStart && c.server.status.value.state == ServerState.STOPPED) {
            RemoteServerService.start(this)
        }
        setContent {
            ReelayTheme {
                Box(Modifier.fillMaxSize().background(Palette.Background)) {
                    MainNavigation(c)
                }
            }
        }
    }
}

private enum class Screen { HOME, SETTINGS, DEVICE_VIDEOS }

@Composable
private fun MainNavigation(container: AppContainer) {
    val context = LocalContext.current
    var screen by rememberSaveable { mutableScreen() }
    val homeViewModel: HomeViewModel = viewModel { HomeViewModel(container) }
    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }

    LaunchedEffect(homeViewModel) { homeViewModel.messages.collect { toast(it) } }

    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            homeViewModel.playDeviceUri(uri.toString(), displayName(context, uri))
        }
    }
    val getContent = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) homeViewModel.playDeviceUri(uri.toString(), displayName(context, uri))
    }

    BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }

    when (screen) {
        Screen.HOME -> {
            val state by homeViewModel.state.collectAsStateWithLifecycle()
            HomeScreen(
                state = state,
                viewModel = homeViewModel,
                onToggleServer = {
                    val status = state.server.state
                    if (status == ServerState.RUNNING || status == ServerState.STARTING) RemoteServerService.stop(context)
                    else RemoteServerService.start(context)
                },
                onOpenFilePicker = {
                    // Many Android TV devices ship without a document picker; fall back gracefully.
                    try {
                        openDocument.launch(arrayOf("video/*", "audio/*"))
                    } catch (_: ActivityNotFoundException) {
                        try {
                            getContent.launch("video/*")
                        } catch (_: ActivityNotFoundException) {
                            toast("This TV has no file picker. Use “Videos on this TV” or send files from your phone.")
                        }
                    }
                },
                onOpenDeviceVideos = { screen = Screen.DEVICE_VIDEOS },
                onOpenSettings = { screen = Screen.SETTINGS },
            )
        }
        Screen.SETTINGS -> SettingsScreen(container, onBack = { screen = Screen.HOME }, onMessage = toast)
        Screen.DEVICE_VIDEOS -> DeviceVideosScreen(
            onBack = { screen = Screen.HOME },
            onPlay = { homeViewModel.playDeviceUri(it.uri, it.title) },
        )
    }
}

private fun mutableScreen() = androidx.compose.runtime.mutableStateOf(Screen.HOME)

private fun displayName(context: android.content.Context, uri: Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.let { app.reelay.domain.util.FileNames.prettyTitle(it) } ?: uri.lastPathSegment ?: "Video"
