package app.reelay.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import app.reelay.domain.model.TrackInfo
import java.util.Locale

internal object TrackMapper {

    data class Mapped(
        val audio: List<TrackInfo> = emptyList(),
        val text: List<TrackInfo> = emptyList(),
        val selectedAudioId: String? = null,
        val selectedTextId: String? = null,
        val videoFormat: String? = null,
        val warning: String? = null,
    )

    fun map(tracks: Tracks): Mapped {
        val audio = mutableListOf<TrackInfo>()
        val text = mutableListOf<TrackInfo>()
        var selectedAudio: String? = null
        var selectedText: String? = null
        var video: String? = null
        var hasAudioGroup = false
        var anyAudioSupported = false
        var unsupportedAudioCodec: String? = null
        var hasVideoGroup = false
        var anyVideoSupported = false
        var unsupportedVideoCodec: String? = null

        tracks.groups.forEachIndexed { g, group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val supported = group.isTrackSupported(i)
                val selected = group.isTrackSelected(i)
                when (group.type) {
                    C.TRACK_TYPE_AUDIO -> {
                        hasAudioGroup = true
                        if (supported) anyAudioSupported = true else unsupportedAudioCodec = unsupportedAudioCodec ?: codecName(format)
                        val id = "a:$g:$i"
                        if (selected) selectedAudio = id
                        audio += TrackInfo(
                            id = id,
                            label = audioLabel(format, audio.size + 1),
                            language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED },
                            codec = codecName(format),
                            details = audioDetails(format),
                            selected = selected,
                            supported = supported,
                        )
                    }
                    C.TRACK_TYPE_TEXT -> {
                        val id = "t:$g:$i"
                        if (selected) selectedText = id
                        text += TrackInfo(
                            id = id,
                            label = textLabel(format, text.size + 1),
                            language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED },
                            codec = codecName(format),
                            details = if (format.selectionFlags and C.SELECTION_FLAG_FORCED != 0) "Forced" else null,
                            selected = selected,
                            supported = supported,
                        )
                    }
                    C.TRACK_TYPE_VIDEO -> {
                        hasVideoGroup = true
                        if (supported) anyVideoSupported = true else unsupportedVideoCodec = unsupportedVideoCodec ?: codecName(format)
                        if (selected) video = videoLabel(format)
                    }
                }
            }
        }

        val warning = when {
            hasVideoGroup && !anyVideoSupported ->
                "This device can't decode the video (${unsupportedVideoCodec ?: "unknown codec"}). Only audio will play."
            hasAudioGroup && !anyAudioSupported ->
                "This device can't decode the audio (${unsupportedAudioCodec ?: "unknown codec"}). Video will play without sound."
            else -> null
        }
        return Mapped(audio, text, selectedAudio, selectedText, video, warning)
    }

    /** Resolves an id produced by [map] back to its track group. */
    fun resolve(tracks: Tracks, id: String, type: Int): Pair<Tracks.Group, Int>? {
        val parts = id.split(':')
        if (parts.size != 3) return null
        val g = parts[1].toIntOrNull() ?: return null
        val i = parts[2].toIntOrNull() ?: return null
        val group = tracks.groups.getOrNull(g) ?: return null
        if (group.type != type || i !in 0 until group.length) return null
        return group to i
    }

    fun languageName(code: String?): String? {
        if (code.isNullOrBlank() || code == C.LANGUAGE_UNDETERMINED) return null
        val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())
        return if (name.isNullOrBlank() || name.equals(code, ignoreCase = true)) code
        else name.replaceFirstChar { it.titlecase(Locale.getDefault()) }
    }

    private fun audioLabel(format: Format, n: Int): String {
        val parts = listOfNotNull(
            format.label ?: languageName(format.language),
            codecName(format),
            channels(format.channelCount),
        ).distinct()
        return if (parts.isEmpty()) "Audio track $n" else parts.joinToString(" · ")
    }

    private fun textLabel(format: Format, n: Int): String {
        val parts = listOfNotNull(format.label ?: languageName(format.language), codecName(format)).distinct()
        return if (parts.isEmpty()) "Subtitle track $n" else parts.joinToString(" · ")
    }

    private fun audioDetails(format: Format): String? {
        val parts = mutableListOf<String>()
        if (format.sampleRate != Format.NO_VALUE) parts += "${format.sampleRate / 1000.0} kHz".replace(".0 ", " ")
        if (format.bitrate != Format.NO_VALUE && format.bitrate > 0) parts += "${format.bitrate / 1000} kbps"
        return parts.joinToString(" · ").ifEmpty { null }
    }

    private fun videoLabel(format: Format): String {
        val parts = mutableListOf<String>()
        if (format.width != Format.NO_VALUE && format.height != Format.NO_VALUE) parts += "${format.width}×${format.height}"
        codecName(format)?.let { parts += it }
        if (format.frameRate != Format.NO_VALUE.toFloat() && format.frameRate > 0) parts += "%.0f fps".format(format.frameRate)
        return parts.joinToString(" · ")
    }

    private fun channels(count: Int): String? = when (count) {
        Format.NO_VALUE, 0 -> null
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "${count}ch"
    }

    fun codecName(format: Format): String? {
        val mime = if (format.sampleMimeType == "application/x-media3-cues") format.codecs else format.sampleMimeType
        return when (mime?.lowercase()) {
            null -> null
            "audio/mp4a-latm" -> "AAC"
            "audio/ac3" -> "Dolby Digital"
            "audio/eac3" -> "Dolby Digital+"
            "audio/eac3-joc" -> "Dolby Atmos"
            "audio/ac4" -> "AC-4"
            "audio/true-hd" -> "TrueHD"
            "audio/vnd.dts" -> "DTS"
            "audio/vnd.dts.hd", "audio/vnd.dts.hd;profile=lbr" -> "DTS-HD"
            "audio/vnd.dts.uhd;profile=p2" -> "DTS:X"
            "audio/mpeg" -> "MP3"
            "audio/mpeg-l2" -> "MP2"
            "audio/opus" -> "Opus"
            "audio/vorbis" -> "Vorbis"
            "audio/flac" -> "FLAC"
            "audio/alac" -> "ALAC"
            "audio/raw" -> "PCM"
            "application/x-subrip" -> "SRT"
            "text/x-ssa" -> "SSA/ASS"
            "text/vtt" -> "WebVTT"
            "application/ttml+xml" -> "TTML"
            "application/pgs" -> "PGS"
            "application/vobsub" -> "VobSub"
            "application/dvbsubs" -> "DVB"
            "application/cea-608", "application/cea-708" -> "CC"
            "application/x-quicktime-tx3g" -> "TX3G"
            "video/avc" -> "H.264"
            "video/hevc" -> "HEVC"
            "video/av01" -> "AV1"
            "video/x-vnd.on2.vp9" -> "VP9"
            "video/x-vnd.on2.vp8" -> "VP8"
            "video/mpeg2" -> "MPEG-2"
            "video/dolby-vision" -> "Dolby Vision"
            else -> mime.substringAfter('/').uppercase().take(12)
        }
    }
}
