package app.reelay.app.ui.device

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.reelay.app.ui.components.AppIcons
import app.reelay.app.ui.components.TvButton
import app.reelay.app.ui.components.TvListRow
import app.reelay.app.ui.components.formatTime
import app.reelay.app.ui.theme.Palette
import app.reelay.domain.util.FileNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class DeviceVideo(val uri: String, val title: String, val sizeBytes: Long, val durationMs: Long, val folder: String?)

/** Lists videos indexed by Android (internal storage and mounted USB drives). Plays them in place, no copying. */
@Composable
fun DeviceVideosScreen(onBack: () -> Unit, onPlay: (DeviceVideo) -> Unit) {
    val context = LocalContext.current
    val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) }
    var videos by remember { mutableStateOf<List<DeviceVideo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val backFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { backFocus.requestFocus() }
        if (!granted) runCatching { launcher.launch(permission) }
    }
    LaunchedEffect(granted) {
        if (granted) {
            try {
                videos = withContext(Dispatchers.IO) { queryVideos(context) }
            } catch (e: Exception) {
                error = "Couldn't read this TV's video library: ${e.message}"
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 96.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 18.dp)) {
                TvButton(onClick = onBack, icon = AppIcons.Back, modifier = Modifier.focusRequester(backFocus))
                Text("Videos on this TV", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(start = 20.dp))
            }
        }
        when {
            !granted -> item {
                TvListRow(
                    title = "Allow access to videos",
                    subtitle = "Needed to list videos stored on this TV and on USB drives.",
                    leading = AppIcons.Folder,
                    onClick = { runCatching { launcher.launch(permission) } },
                )
            }
            error != null -> item { Text(error!!, color = Palette.Danger) }
            videos == null -> item { Text("Loading…", color = Palette.TextMuted) }
            videos!!.isEmpty() -> item {
                Text(
                    "No videos found. Copy videos to the TV or a USB drive, or send them from your phone with the web remote.",
                    color = Palette.TextMuted,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            else -> items(videos!!, key = { it.uri }) { video ->
                TvListRow(
                    title = video.title,
                    subtitle = listOfNotNull(
                        video.folder,
                        if (video.durationMs > 0) formatTime(video.durationMs) else null,
                        FileNames.humanSize(video.sizeBytes),
                    ).joinToString(" · "),
                    leading = AppIcons.Movie,
                    onClick = { onPlay(video) },
                )
            }
        }
    }
}

private fun queryVideos(context: Context): List<DeviceVideo> {
    val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }
    val projection = arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
    )
    val result = mutableListOf<DeviceVideo>()
    context.contentResolver.query(collection, projection, null, null, "${MediaStore.Video.Media.DATE_MODIFIED} DESC")?.use { cursor ->
        val id = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
        val name = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
        val size = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
        val duration = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
        val bucket = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
        while (cursor.moveToNext()) {
            val uri = ContentUris.withAppendedId(collection, cursor.getLong(id))
            val displayName = cursor.getString(name) ?: "Video"
            result += DeviceVideo(
                uri = uri.toString(),
                title = FileNames.prettyTitle(displayName),
                sizeBytes = cursor.getLong(size),
                durationMs = cursor.getLong(duration),
                folder = cursor.getString(bucket),
            )
        }
    }
    return result
}
