package app.reelay.app.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.reelay.app.ui.components.AppIcons
import app.reelay.app.ui.components.Panel
import app.reelay.app.ui.components.ProgressLine
import app.reelay.app.ui.components.QrCode
import app.reelay.app.ui.components.SectionTitle
import app.reelay.app.ui.components.StatusDot
import app.reelay.app.ui.components.TvButton
import app.reelay.app.ui.components.TvListRow
import app.reelay.app.ui.components.formatTime
import app.reelay.app.ui.theme.Palette
import app.reelay.domain.model.FileCategory
import app.reelay.domain.model.HistoryEntry
import app.reelay.domain.model.LibraryItem
import app.reelay.domain.model.MediaKind
import app.reelay.domain.model.PlaybackStatus
import app.reelay.domain.model.ServerState
import app.reelay.domain.model.UploadStatus
import app.reelay.domain.util.FileNames

sealed interface HomeDialog {
    data object OpenUrl : HomeDialog
    data class LibraryOptions(val item: LibraryItem) : HomeDialog
    data class RecentOptions(val entry: HistoryEntry) : HomeDialog
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    viewModel: HomeViewModel,
    onToggleServer: () -> Unit,
    onOpenFilePicker: () -> Unit,
    onOpenDeviceVideos: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var dialog by remember { mutableStateOf<HomeDialog?>(null) }
    val firstFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF1B1636), Palette.Background),
                    center = androidx.compose.ui.geometry.Offset(200f, 0f),
                    radius = 1400f,
                ),
            ),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 28.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            item { Header() }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Top) {
                    RemoteCard(state, onToggleServer, Modifier.weight(1.45f))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle("Watch something")
                        TvListRow(
                            "Play a link",
                            onClick = { dialog = HomeDialog.OpenUrl },
                            subtitle = "Type a URL with the remote",
                            leading = AppIcons.Link,
                            modifier = Modifier.focusRequester(firstFocus),
                        )
                        TvListRow("Open a file", onClick = onOpenFilePicker, subtitle = "Use the system file picker", leading = AppIcons.Folder)
                        TvListRow("Videos on this TV", onClick = onOpenDeviceVideos, subtitle = "Internal storage and USB drives", leading = AppIcons.Movie)
                        TvListRow("Settings", onClick = onOpenSettings, subtitle = "Web remote, PIN, playback", leading = AppIcons.Settings)
                    }
                }
            }
            val player = state.player
            if (player.media != null) {
                item { NowPlayingCard(state, onResume = viewModel::resumeCurrent, onStop = viewModel::stopCurrent) }
            }
            val activeUploads = state.uploads
            if (activeUploads.isNotEmpty()) {
                item {
                    Column {
                        SectionTitle("Receiving from your phone")
                        activeUploads.forEach { upload ->
                            Panel(Modifier.fillMaxWidth().padding(bottom = 8.dp), padding = 18.dp) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(AppIcons.Upload, null, Modifier.size(22.dp), tint = Palette.Accent)
                                    Text(upload.name, Modifier.padding(start = 12.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        when (upload.status) {
                                            UploadStatus.RECEIVING -> "${FileNames.humanSize(upload.receivedBytes)} of ${FileNames.humanSize(upload.totalBytes)}"
                                            UploadStatus.DONE -> "Done"
                                            UploadStatus.FAILED -> upload.error ?: "Failed"
                                        },
                                        color = if (upload.status == UploadStatus.FAILED) Palette.Danger else Palette.TextMuted,
                                    )
                                }
                                ProgressLine(
                                    if (upload.totalBytes > 0) upload.receivedBytes.toFloat() / upload.totalBytes else 0f,
                                    Modifier.padding(top = 12.dp),
                                    color = if (upload.status == UploadStatus.DONE) Palette.Ok else Palette.Accent,
                                )
                            }
                        }
                    }
                }
            }
            item {
                MediaRow(
                    title = "Recently played",
                    emptyText = "Things you play will show up here so you can pick up where you left off.",
                    items = state.recent,
                    key = { it.media.id },
                ) { entry ->
                    val fraction = if (entry.durationMs > 0) entry.positionMs.toFloat() / entry.durationMs else 0f
                    MediaCard(
                        title = entry.media.title,
                        subtitle = when {
                            entry.finished -> "Watched"
                            entry.durationMs > 0 && entry.positionMs > 0 -> "${formatTime(entry.positionMs)} of ${formatTime(entry.durationMs)}"
                            entry.media.kind == MediaKind.STREAM -> "Stream"
                            else -> "Not started"
                        },
                        icon = if (entry.media.kind == MediaKind.STREAM) AppIcons.Link else AppIcons.Movie,
                        progress = if (entry.finished) null else fraction.takeIf { it > 0f },
                        onClick = { viewModel.playRecent(entry.media.id) },
                        onLongClick = { dialog = HomeDialog.RecentOptions(entry) },
                    )
                }
            }
            item {
                MediaRow(
                    title = "Library · ${state.library.size} file${if (state.library.size == 1) "" else "s"} · ${FileNames.humanSize(state.freeBytes)} free",
                    emptyText = "Upload movies from your phone or computer using the web remote. They'll appear here.",
                    items = state.library,
                    key = { it.id },
                ) { item ->
                    MediaCard(
                        title = item.title,
                        subtitle = FileNames.humanSize(item.sizeBytes) + " · " + FileNames.extension(item.id).uppercase(),
                        icon = if (item.category == FileCategory.AUDIO) AppIcons.Music else AppIcons.Movie,
                        progress = null,
                        onClick = { viewModel.playLibrary(item.id) },
                        onLongClick = { dialog = HomeDialog.LibraryOptions(item) },
                    )
                }
            }
            item {
                Text(
                    "Tip: hold OK on an item for more options.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.TextMuted,
                )
            }
        }
    }

    when (val d = dialog) {
        HomeDialog.OpenUrl -> OpenUrlDialog(
            remoteUrl = state.server.url,
            onDismiss = { dialog = null },
            onPlay = { url, type -> viewModel.playUrl(url, type) { dialog = null } },
        )
        is HomeDialog.LibraryOptions -> OptionsDialog(
            title = d.item.title,
            subtitle = "${FileNames.humanSize(d.item.sizeBytes)} · ${d.item.id}",
            options = listOf(
                DialogOption("Play", AppIcons.Play) { viewModel.playLibrary(d.item.id) },
                DialogOption("Play from beginning", AppIcons.Replay) { viewModel.playLibrary(d.item.id, fromStart = true) },
                DialogOption("Delete from TV", AppIcons.Delete, destructive = true) { viewModel.deleteLibrary(d.item.id) },
            ),
            onDismiss = { dialog = null },
        )
        is HomeDialog.RecentOptions -> OptionsDialog(
            title = d.entry.media.title,
            subtitle = if (d.entry.media.kind == MediaKind.STREAM) d.entry.media.uri else null,
            options = listOf(
                DialogOption("Resume", AppIcons.Play) { viewModel.playRecent(d.entry.media.id) },
                DialogOption("Play from beginning", AppIcons.Replay) { viewModel.playRecent(d.entry.media.id, fromStart = true) },
                DialogOption("Remove from history", AppIcons.Close, destructive = true) { viewModel.removeRecent(d.entry.media.id) },
            ),
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(52.dp)
                .background(Brush.linearGradient(listOf(Palette.Accent, Palette.Accent2)), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.Play, null, Modifier.size(28.dp), tint = Palette.OnFocus)
        }
        Column(Modifier.padding(start = 18.dp)) {
            Text("Reelay", style = MaterialTheme.typography.headlineLarge)
            Text("Play anything. Control it from your phone.", style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
        }
    }
}

@Composable
private fun RemoteCard(state: HomeUiState, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val server = state.server
    val url = server.url
    val settings = state.settings
    Panel(modifier) {
        Row {
            if (url != null) {
                val qrTarget = if (settings.requirePin) "$url/?pair=${settings.pin}" else "$url/"
                QrCode(qrTarget, size = 168.dp)
            } else {
                Box(
                    Modifier.size(168.dp).background(Palette.SurfaceHigh, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Wifi, null, Modifier.size(56.dp), tint = Palette.TextMuted)
                }
            }
            Column(Modifier.padding(start = 26.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(
                        when (server.state) {
                            ServerState.RUNNING -> Palette.Ok
                            ServerState.STARTING -> Palette.Warn
                            ServerState.ERROR -> Palette.Danger
                            ServerState.STOPPED -> Palette.TextMuted
                        },
                    )
                    Text(
                        "WEB REMOTE · " + when (server.state) {
                            ServerState.RUNNING -> "ON"
                            ServerState.STARTING -> "STARTING"
                            ServerState.ERROR -> "ERROR"
                            ServerState.STOPPED -> "OFF"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.TextMuted,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                when {
                    url != null -> {
                        Text(url.removePrefix("http://"), style = MaterialTheme.typography.headlineMedium, color = Palette.Accent2, fontWeight = FontWeight.Bold)
                        Text(
                            "Scan the code, or open this address in a browser on any phone or computer on the same network.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Palette.TextMuted,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    server.state == ServerState.RUNNING -> Text(
                        "Connect the TV to Wi-Fi or Ethernet to use the web remote (port ${server.port}).",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Palette.Warn,
                    )
                    server.state == ServerState.ERROR -> Text(server.error ?: "Couldn't start.", color = Palette.Danger, style = MaterialTheme.typography.bodyLarge)
                    else -> Text(
                        "Turn on the web remote to paste links and send files from your phone.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Palette.TextMuted,
                    )
                }
                if (server.isRunning && server.requestedPort != null && server.port != server.requestedPort) {
                    Text(
                        "Port ${server.requestedPort} was busy, using ${server.port}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Warn,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (server.isRunning) {
                    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                        if (settings.requirePin) {
                            Column {
                                Text("PAIRING PIN", style = MaterialTheme.typography.labelSmall, color = Palette.TextMuted)
                                Text(settings.pin, fontSize = 26.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                            }
                        }
                        Column {
                            Text("CONNECTED", style = MaterialTheme.typography.labelSmall, color = Palette.TextMuted)
                            Text(
                                "${server.connectedClients} device${if (server.connectedClients == 1) "" else "s"}",
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                }
                TvButton(
                    onClick = onToggle,
                    text = if (server.isRunning || server.state == ServerState.STARTING) "Stop web remote" else "Start web remote",
                    icon = if (server.isRunning) AppIcons.Stop else AppIcons.Play,
                    primary = !server.isRunning,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun NowPlayingCard(state: HomeUiState, onResume: () -> Unit, onStop: () -> Unit) {
    val player = state.player
    val media = player.media ?: return
    Column {
        SectionTitle("Now playing")
        Panel(Modifier.fillMaxWidth(), padding = 20.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(media.title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        when (player.status) {
                            PlaybackStatus.PLAYING -> "Playing"
                            PlaybackStatus.PAUSED -> "Paused"
                            PlaybackStatus.BUFFERING -> "Buffering"
                            PlaybackStatus.ENDED -> "Ended"
                            PlaybackStatus.ERROR -> player.error ?: "Error"
                            PlaybackStatus.IDLE -> "Stopped"
                        } + if (player.durationMs > 0) " · ${formatTime(player.positionMs)} / ${formatTime(player.durationMs)}" else "",
                        color = if (player.status == PlaybackStatus.ERROR) Palette.Danger else Palette.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (player.durationMs > 0) {
                        ProgressLine(player.positionMs.toFloat() / player.durationMs, Modifier.padding(top = 12.dp, end = 24.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton(onClick = onResume, text = "Resume", icon = AppIcons.Play, primary = true)
                    TvButton(onClick = onStop, text = "Stop", icon = AppIcons.Stop)
                }
            }
        }
    }
}

@Composable
private fun <T> MediaRow(
    title: String,
    emptyText: String,
    items: List<T>,
    key: (T) -> Any,
    card: @Composable (T) -> Unit,
) {
    Column {
        SectionTitle(title)
        if (items.isEmpty()) {
            Panel(Modifier.fillMaxWidth(), padding = 20.dp) {
                Text(emptyText, color = Palette.TextMuted, style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
            ) {
                items(items, key = key) { card(it) }
            }
        }
    }
}

@Composable
private fun MediaCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    progress: Float?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.width(260.dp).height(148.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Palette.SurfaceHigh,
            contentColor = Palette.Text,
            focusedContainerColor = Palette.SurfaceHigher,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(3.dp, Palette.Focus), shape = RoundedCornerShape(18.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.07f),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.linearGradient(listOf(Palette.Accent.copy(alpha = 0.22f), Color.Transparent))),
        )
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Icon(icon, null, Modifier.size(26.dp), tint = Palette.Accent2)
            Spacer(Modifier.weight(1f))
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (progress != null) ProgressLine(progress, Modifier.padding(top = 8.dp))
        }
    }
}
