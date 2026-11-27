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
        val raw = mime?.lowercase()?.trim() ?: return null
        // Exact match first (some DTS variants carry a profile), then ignore parameters like ";codecs=stpp".
        val base = raw.split(';', ' ', ',').first()
        return CODEC_NAMES[raw] ?: CODEC_NAMES[base]
            ?: base.substringAfter('/').removePrefix("x-").uppercase().take(12)
    }

    private val CODEC_NAMES = mapOf(
        "audio/mp4a-latm" to "AAC",
        "audio/ac3" to "Dolby Digital",
        "audio/eac3" to "Dolby Digital+",
        "audio/eac3-joc" to "Dolby Atmos",
        "audio/ac4" to "AC-4",
        "audio/true-hd" to "TrueHD",
        "audio/vnd.dts" to "DTS",
        "audio/vnd.dts.hd" to "DTS-HD",
        "audio/vnd.dts.hd;profile=lbr" to "DTS Express",
        "audio/vnd.dts.uhd;profile=p2" to "DTS:X",
        "audio/mpeg" to "MP3",
        "audio/mpeg-l2" to "MP2",
        "audio/opus" to "Opus",
        "audio/vorbis" to "Vorbis",
        "audio/flac" to "FLAC",
        "audio/alac" to "ALAC",
        "audio/raw" to "PCM",
        "application/x-subrip" to "SRT",
        "text/x-ssa" to "SSA/ASS",
        "text/vtt" to "WebVTT",
        "application/x-mp4-vtt" to "WebVTT",
        "application/ttml+xml" to "TTML",
        "application/pgs" to "PGS",
        "application/vobsub" to "VobSub",
        "application/dvbsubs" to "DVB",
        "application/cea-608" to "CC",
        "application/cea-708" to "CC",
        "application/x-mp4-cea-608" to "CC",
        "application/x-quicktime-tx3g" to "TX3G",
        "video/avc" to "H.264",
        "video/hevc" to "HEVC",
        "video/av01" to "AV1",
        "video/x-vnd.on2.vp9" to "VP9",
        "video/x-vnd.on2.vp8" to "VP8",
        "video/mpeg2" to "MPEG-2",
        "video/dolby-vision" to "Dolby Vision",
    )
}
