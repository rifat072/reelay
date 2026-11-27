package app.reelay.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.reelay.app.AppContainer
import app.reelay.app.BuildConfig
import app.reelay.app.ui.components.AppIcons
import app.reelay.app.ui.components.SectionTitle
import app.reelay.app.ui.components.TogglePill
import app.reelay.app.ui.components.TvButton
import app.reelay.app.ui.components.TvListRow
import app.reelay.app.ui.theme.Palette
import app.reelay.data.generatePin
import app.reelay.domain.model.AppSettings
import app.reelay.domain.util.FileNames
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(container: AppContainer, onBack: () -> Unit, onMessage: (String) -> Unit) {
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val devices by container.pairing.devices.collectAsStateWithLifecycle()
    val server by container.server.status.collectAsStateWithLifecycle()
    val library by container.library.items.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    fun update(transform: (AppSettings) -> AppSettings) = scope.launch { container.settings.update(transform) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 96.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 18.dp)) {
                TvButton(onClick = onBack, icon = AppIcons.Back, modifier = Modifier.focusRequester(firstFocus))
                Text("Settings", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(start = 20.dp))
            }
        }

        item { SectionTitle("Web remote", Modifier.padding(top = 8.dp)) }
        item {
            ToggleRow("Start web remote automatically", "Turn on the server whenever the app opens", settings.serverAutoStart) {
                update { it.copy(serverAutoStart = !it.serverAutoStart) }
            }
        }
        item {
            TvListRow(
                title = "Port",
                subtitle = "Press OK to change. Used if free; otherwise the next free port is picked." +
                    (server.port?.let { " Currently using $it." } ?: ""),
                onClick = {
                    val choices = AppSettings.PORT_CHOICES
                    val next = choices[(choices.indexOf(settings.serverPort) + 1).mod(choices.size)]
                    update { it.copy(serverPort = next) }
                },
                trailing = { Value(settings.serverPort.toString()) },
            )
        }
        item {
            ToggleRow("Require PIN to pair", "Phones must enter the PIN shown on the TV before they can control it", settings.requirePin) {
                update { it.copy(requirePin = !it.requirePin) }
            }
        }
        item {
            TvListRow(
                title = "Generate a new PIN",
                subtitle = "Existing paired devices stay paired",
                onClick = {
                    val pin = generatePin()
                    update { it.copy(pin = pin) }
                    onMessage("New PIN: $pin")
                },
                trailing = { Value(settings.pin) },
            )
        }

        item { SectionTitle("Paired devices", Modifier.padding(top = 18.dp)) }
        if (devices.isEmpty()) {
            item { Text("No paired devices yet.", color = Palette.TextMuted, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)) }
        } else {
            items(devices, key = { it.id }) { device ->
                TvListRow(
                    title = device.name,
                    subtitle = "${device.address} · last seen ${formatDate(device.lastSeenAt)} · press OK to revoke",
                    leading = AppIcons.Tv,
                    onClick = {
                        scope.launch { container.pairing.revoke(device.id) }
                        onMessage("Revoked ${device.name}")
                    },
                    trailing = { Value("Revoke") },
                )
            }
            item {
                TvListRow(
                    title = "Disconnect all devices",
                    subtitle = "Every phone will need the PIN again",
                    leading = AppIcons.Close,
                    onClick = {
                        scope.launch { container.pairing.revokeAll() }
                        onMessage("All devices disconnected")
                    },
                )
            }
        }

        item { SectionTitle("Playback", Modifier.padding(top = 18.dp)) }
        item {
            ToggleRow("Resume where I left off", "Continue from the last position when replaying something", settings.resumePlayback) {
                update { it.copy(resumePlayback = !it.resumePlayback) }
            }
        }
        item {
            ToggleRow("Play next file automatically", "When playing from the library", settings.autoPlayNext) {
                update { it.copy(autoPlayNext = !it.autoPlayNext) }
            }
        }
        item {
            val sizes = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
            TvListRow(
                title = "Subtitle size",
                subtitle = "Press OK to change",
                onClick = {
                    val next = sizes.firstOrNull { it > settings.subtitleScale + 0.01f } ?: sizes.first()
                    update { it.copy(subtitleScale = next) }
                },
                trailing = { Value("${(settings.subtitleScale * 100).toInt()}%") },
            )
        }
        item {
            TvListRow(
                title = "Default audio language",
                subtitle = "Choose “Use as default” in the player's audio menu to change. Press OK to clear.",
                onClick = { update { it.copy(preferredAudioLanguage = null) } },
                trailing = { Value(languageName(settings.preferredAudioLanguage) ?: "Automatic") },
            )
        }
        item {
            TvListRow(
                title = "Default subtitle language",
                subtitle = "Subtitles turn on automatically in this language. Press OK to clear.",
                onClick = { update { it.copy(preferredSubtitleLanguage = null) } },
                trailing = { Value(languageName(settings.preferredSubtitleLanguage) ?: "Off") },
            )
        }

        item { SectionTitle("Storage", Modifier.padding(top = 18.dp)) }
        item {
            TvListRow(
                title = "Maximum upload size",
                subtitle = "Press OK to change",
                onClick = {
                    val choices = AppSettings.UPLOAD_LIMIT_CHOICES_GB
                    val next = choices[(choices.indexOf(settings.maxUploadGb) + 1).mod(choices.size)]
                    update { it.copy(maxUploadGb = next) }
                },
                trailing = { Value("${settings.maxUploadGb} GB") },
            )
        }
        item {
            TvListRow(
                title = "Media library",
                subtitle = "${library.size} files · ${FileNames.humanSize(library.sumOf { it.sizeBytes })} used · " +
                    "${FileNames.humanSize(container.library.freeSpaceBytes())} free",
                leading = AppIcons.Folder,
                onClick = { scope.launch { container.library.refresh() } },
            )
        }
        item {
            TvListRow(
                title = "Clear recently played",
                subtitle = "Also forgets resume positions",
                leading = AppIcons.History,
                onClick = {
                    scope.launch { container.history.clear() }
                    onMessage("History cleared")
                },
            )
        }

        item { SectionTitle("About", Modifier.padding(top = 18.dp)) }
        item {
            Column(Modifier.widthIn(max = 900.dp).padding(start = 4.dp)) {
                Text("Reelay ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Playback by AndroidX Media3. The web remote is only reachable from your local network.",
                    color = Palette.TextMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onToggle: () -> Unit) {
    TvListRow(title = title, subtitle = subtitle, onClick = onToggle, trailing = { TogglePill(checked) })
}

@Composable
private fun Value(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

private fun formatDate(ts: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ts))

private fun languageName(code: String?): String? = code?.let {
    Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).ifBlank { it }.replaceFirstChar { c -> c.uppercase() }
}
