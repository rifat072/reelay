package app.reelay.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Material icon paths, defined locally to avoid pulling in the large icon artifact. */
object AppIcons {
    private fun icon(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .apply { paths.forEach { addPath(PathParser().parsePathString(it).toNodes(), fill = SolidColor(Color.Black)) } }
            .build()

    val Play by lazy { icon("play", "M8,5.14v13.72a1,1 0,0 0,1.52 0.85l10.6,-6.86a1,1 0,0 0,0 -1.7L9.52,4.29A1,1 0,0 0,8 5.14z") }
    val Pause by lazy { icon("pause", "M7,5h3.5v14H7zM13.5,5H17v14h-3.5z") }
    val Stop by lazy { icon("stop", "M6,6h12v12H6z") }
    val Next by lazy { icon("next", "M6,18l8.5,-6L6,6v12zM16,6v12h2V6h-2z") }
    val Previous by lazy { icon("prev", "M6,6h2v12H6zm3.5,6l8.5,6V6z") }
    val FastForward by lazy { icon("ff", "M4,18l8.5,-6L4,6v12zm9,-12v12l8.5,-6L13,6z") }
    val Rewind by lazy { icon("rw", "M11,18V6l-8.5,6 8.5,6zm0.5,-6l8.5,6V6l-8.5,6z") }
    val VolumeUp by lazy { icon("vol", "M3,9v6h4l5,5V4L7,9H3zm13.5,3A4.5,4.5 0,0 0,14 7.97v8.05A4.5,4.5 0,0 0,16.5 12zM14,3.23v2.06a7,7 0,0 1,0 13.42v2.06A9,9 0,0 0,14 3.23z") }
    val VolumeOff by lazy { icon("mute", "M16.5,12A4.5,4.5 0,0 0,14 7.97v2.21l2.45,2.45c0.03,-0.2 0.05,-0.41 0.05,-0.63zm2.5,0c0,0.94 -0.2,1.82 -0.54,2.64l1.51,1.51A8.8,8.8 0,0 0,21 12a9,9 0,0 0,-7 -8.77v2.06A7,7 0,0 1,19 12zM4.27,3L3,4.27 7.73,9H3v6h4l5,5v-6.73l4.25,4.25c-0.67,0.52 -1.42,0.93 -2.25,1.18v2.06a9,9 0,0 0,3.69 -1.81L19.73,21 21,19.73l-9,-9L4.27,3zM12,4L9.91,6.09 12,8.18V4z") }
    val Subtitles by lazy { icon("subs", "M20,4H4a2,2 0,0 0,-2 2v12a2,2 0,0 0,2 2h16a2,2 0,0 0,2 -2V6a2,2 0,0 0,-2 -2zM4,12h4v2H4v-2zm10,6H4v-2h10v2zm6,0h-4v-2h4v2zm0,-4H10v-2h10v2z") }
    val Audio by lazy { icon("audio", "M12,3v9.28A4.5,4.5 0,1 0,15 16.5V7h4V3h-7z") }
    val Speed by lazy { icon("speed", "M20.38,8.57l-1.23,1.85a8,8 0,0 1,-0.22 7.58H5.07A8,8 0,0 1,15.58 6.85l1.85,-1.23A10,10 0,0 0,3.35 19a2,2 0,0 0,1.72 1h13.85a2,2 0,0 0,1.74 -1a10,10 0,0 0,-0.27 -10.44zM10.59,15.41a2,2 0,0 0,2.83 0l5.66,-8.49 -8.49,5.66a2,2 0,0 0,0 2.83z") }
    val Aspect by lazy { icon("aspect", "M19,12h-2v3h-3v2h5v-5zM7,9h3V7H5v5h2V9zM21,3H3a2,2 0,0 0,-2 2v14a2,2 0,0 0,2 2h18a2,2 0,0 0,2 -2V5a2,2 0,0 0,-2 -2zM21,19.01H3V4.99h18v14.02z") }
    val Link by lazy { icon("link", "M3.9,12A3.1,3.1 0,0 1,7 8.9h4V7H7a5,5 0,0 0,0 10h4v-1.9H7A3.1,3.1 0,0 1,3.9 12zM8,13h8v-2H8v2zM17,7h-4v1.9h4a3.1,3.1 0,0 1,0 6.2h-4V17h4a5,5 0,0 0,0 -10z") }
    val Folder by lazy { icon("folder", "M10,4H4a2,2 0,0 0,-2 2v12a2,2 0,0 0,2 2h16a2,2 0,0 0,2 -2V8a2,2 0,0 0,-2 -2h-8l-2,-2z") }
    val Movie by lazy { icon("movie", "M18,4l2,4h-3l-2,-4h-2l2,4h-3l-2,-4H8l2,4H7L5,4H4a2,2 0,0 0,-2 2v12a2,2 0,0 0,2 2h16a2,2 0,0 0,2 -2V4h-4z") }
    val Music by lazy { icon("music", "M12,3v10.55A4,4 0,1 0,14 17V7h4V3h-6z") }
    val Settings by lazy { icon("settings", "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z") }
    val Wifi by lazy { icon("wifi", "M1,9l2,2c4.97,-4.97 13.03,-4.97 18,0l2,-2C16.93,2.93 7.08,2.93 1,9zm8,8l3,3 3,-3c-1.65,-1.66 -4.34,-1.66 -6,0zm-4,-4l2,2c2.76,-2.76 7.24,-2.76 10,0l2,-2C15.14,9.14 8.87,9.14 5,13z") }
    val Upload by lazy { icon("upload", "M9,16h6v-6h4l-7,-7 -7,7h4zm-4,2h14v2H5z") }
    val Delete by lazy { icon("delete", "M6,19a2,2 0,0 0,2 2h8a2,2 0,0 0,2 -2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z") }
    val Close by lazy { icon("close", "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z") }
    val Check by lazy { icon("check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z") }
    val History by lazy { icon("history", "M13,3a9,9 0,0 0,-9 9H1l3.89,3.89 0.07,0.14L9,12H6a7,7 0,1 1,2.05 4.95l-1.42,1.42A9,9 0,1 0,13 3zm-1,5v5l4.28,2.54 0.72,-1.21 -3.5,-2.08V8H12z") }
    val Replay by lazy { icon("replay", "M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6 -6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8 -3.58,-8 -8,-8z") }
    val Error by lazy { icon("error", "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zm1,15h-2v-2h2v2zm0,-4h-2V7h2v6z") }
    val Back by lazy { icon("back", "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z") }
    val Home by lazy { icon("home", "M10,20v-6h4v6h5v-8h3L12,3 2,12h3v8z") }
    val Tv by lazy { icon("tv", "M21,3H3a2,2 0,0 0,-2 2v12a2,2 0,0 0,2 2h5v2h8v-2h5a2,2 0,0 0,2 -2V5a2,2 0,0 0,-2 -2zm0,14H3V5h18v12z") }
}
