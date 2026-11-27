package app.reelay.app.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.reelay.app.ui.components.AppIcons
import app.reelay.app.ui.components.Panel
import app.reelay.app.ui.components.TvButton
import app.reelay.app.ui.components.TvListRow
import app.reelay.app.ui.theme.Palette
import app.reelay.domain.model.StreamType

@Composable
fun OpenUrlDialog(remoteUrl: String?, onDismiss: () -> Unit, onPlay: (String, StreamType) -> Unit) {
    var url by remember { mutableStateOf("https://") }
    var type by remember { mutableStateOf(StreamType.AUTO) }
    var fieldFocused by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }

    Dialog(onDismissRequest = onDismiss) {
        Panel(Modifier.width(720.dp), padding = 28.dp) {
            Text("Play a link", style = MaterialTheme.typography.headlineSmall)
            Text(
                if (remoteUrl != null) "Typing on a TV is slow — you can also paste links from your phone at ${remoteUrl.removePrefix("http://")}"
                else "Enter a direct video link, an HLS (.m3u8) or DASH (.mpd) stream.",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.TextMuted,
                modifier = Modifier.padding(top = 6.dp, bottom = 18.dp),
            )
            BasicTextField(
                value = url,
                onValueChange = { url = it },
                singleLine = true,
                textStyle = TextStyle(color = Palette.Text, fontSize = 20.sp),
                cursorBrush = SolidColor(Palette.Accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { onPlay(url, type) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(fieldFocus)
                    .onFocusChanged { fieldFocused = it.isFocused }
                    .background(Palette.SurfaceHigh, RoundedCornerShape(14.dp))
                    .border(
                        BorderStroke(if (fieldFocused) 3.dp else 1.dp, if (fieldFocused) Palette.Focus else Palette.Border),
                        RoundedCornerShape(14.dp),
                    )
                    .padding(horizontal = 18.dp, vertical = 16.dp),
            )
            Text("Format", style = MaterialTheme.typography.labelMedium, color = Palette.TextMuted, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(StreamType.AUTO to "Auto", StreamType.HLS to "HLS", StreamType.DASH to "DASH", StreamType.PROGRESSIVE to "File").forEach { (t, label) ->
                    TvButton(onClick = { type = t }, text = label, selected = type == t)
                }
            }
            Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton(onClick = { onPlay(url, type) }, text = "Play", icon = AppIcons.Play, primary = true)
                TvButton(onClick = onDismiss, text = "Cancel")
            }
        }
    }
}

data class DialogOption(val label: String, val icon: ImageVector, val destructive: Boolean = false, val action: () -> Unit)

@Composable
fun OptionsDialog(title: String, subtitle: String?, options: List<DialogOption>, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Dialog(onDismissRequest = onDismiss) {
        Panel(Modifier.width(520.dp), padding = 26.dp) {
            Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 2)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
            }
            Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                options.forEachIndexed { i, option ->
                    TvListRow(
                        title = option.label,
                        leading = option.icon,
                        onClick = {
                            onDismiss()
                            option.action()
                        },
                        modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                    )
                }
                TvListRow(title = "Cancel", leading = AppIcons.Back, onClick = onDismiss)
            }
        }
    }
}
