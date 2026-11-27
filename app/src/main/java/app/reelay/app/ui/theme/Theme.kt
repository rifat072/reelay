package app.reelay.app.ui.theme

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

object Palette {
    val Background = Color(0xFF0A0C10)
    val Surface = Color(0xFF12151C)
    val SurfaceHigh = Color(0xFF1B1F2A)
    val SurfaceHigher = Color(0xFF262B38)
    val Border = Color(0x1FFFFFFF)
    val Text = Color(0xFFEEF1F6)
    val TextMuted = Color(0xFF8D95A5)
    val Accent = Color(0xFF8B7CFF)
    val AccentStrong = Color(0xFF7262FF)
    val Accent2 = Color(0xFF3DD6D0)
    val Danger = Color(0xFFFF5D6C)
    val Warn = Color(0xFFFFB547)
    val Ok = Color(0xFF3DDC84)
    val Focus = Color(0xFFFFFFFF)
    val OnFocus = Color(0xFF0B0B14)
}

private val colors = darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Color.White,
    secondary = Palette.Accent2,
    onSecondary = Palette.OnFocus,
    background = Palette.Background,
    onBackground = Palette.Text,
    surface = Palette.Surface,
    onSurface = Palette.Text,
    surfaceVariant = Palette.SurfaceHigh,
    onSurfaceVariant = Palette.TextMuted,
    error = Palette.Danger,
    border = Palette.Border,
)

private val typography = Typography(
    displaySmall = TextStyle(fontSize = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineLarge = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 17.sp),
    bodyMedium = TextStyle(fontSize = 15.sp),
    bodySmall = TextStyle(fontSize = 13.sp),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
    labelSmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReelayTheme(content: @Composable () -> Unit) {
    val marginPx = with(LocalDensity.current) { FOCUS_MARGIN.toPx() }
    val bringIntoViewSpec = remember(marginPx) { FocusMarginBringIntoViewSpec(marginPx) }
    MaterialTheme(colorScheme = colors, typography = typography) {
        CompositionLocalProvider(
            // Text drawn outside a Surface would otherwise default to black on our dark background.
            LocalContentColor provides Palette.Text,
            // Focused items grow when focused; keep a margin so they are never clipped at the screen edge.
            LocalBringIntoViewSpec provides bringIntoViewSpec,
            content = content,
        )
    }
}

private val FOCUS_MARGIN = 48.dp

/** Scrolls lists just enough to show the focused item plus [marginPx] on each side. */
@OptIn(ExperimentalFoundationApi::class)
private class FocusMarginBringIntoViewSpec(private val marginPx: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val leading = offset - marginPx
        val trailing = offset + size + marginPx
        return when {
            size + 2 * marginPx > containerSize -> leading
            leading < 0f -> leading
            trailing > containerSize -> trailing - containerSize
            else -> 0f
        }
    }
}
