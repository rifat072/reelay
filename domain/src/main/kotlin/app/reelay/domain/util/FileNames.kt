package app.reelay.domain.util

import app.reelay.domain.model.FileCategory

object FileNames {
    val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "avi", "ts", "m2ts", "mts", "3gp", "flv", "mpg", "mpeg", "ogv", "wmv",
    )
    val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "mka")
    val SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "webvtt", "ass", "ssa", "ttml", "dfxp")

    private const val MAX_NAME_LENGTH = 150
    private const val FORBIDDEN = "<>:\"|?*/\\"

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun categoryOf(name: String): FileCategory? = when (extension(name)) {
        in VIDEO_EXTENSIONS -> FileCategory.VIDEO
        in AUDIO_EXTENSIONS -> FileCategory.AUDIO
        in SUBTITLE_EXTENSIONS -> FileCategory.SUBTITLE
        else -> null
    }

    /**
     * Turns an untrusted client supplied name into a safe, flat file name.
     * Strips any directory components, control characters and reserved characters.
     * Returns null when nothing usable is left.
     */
    fun sanitize(raw: String): String? {
        var name = raw.replace('\\', '/').substringAfterLast('/')
        name = name.filter { !it.isISOControl() && it !in FORBIDDEN && it != ' ' && it != ' ' }
        name = name.trim().trim('.').trim()
        if (name.isEmpty()) return null
        if (name.length > MAX_NAME_LENGTH) {
            val ext = extension(name)
            val base = name.substringBeforeLast('.')
            name = if (ext.isNotEmpty() && ext.length < 10) base.take(MAX_NAME_LENGTH - ext.length - 1).trim() + "." + ext
            else name.take(MAX_NAME_LENGTH)
        }
        if (name == "." || name == "..") return null
        return name
    }

    /** "The.Movie_2024.1080p.mkv" -> "The Movie 2024 1080p" */
    fun prettyTitle(fileName: String): String {
        val base = if (extension(fileName).isNotEmpty()) fileName.substringBeforeLast('.') else fileName
        val cleaned = base.replace('_', ' ').replace('.', ' ').replace(Regex("\\s+"), " ").trim()
        return cleaned.ifEmpty { fileName }
    }

    fun humanSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = bytes / 1024.0
        var i = 0
        while (value >= 1024 && i < units.lastIndex) { value /= 1024; i++ }
        return if (value >= 100) "%.0f %s".format(value, units[i]) else "%.1f %s".format(value, units[i])
    }
}
