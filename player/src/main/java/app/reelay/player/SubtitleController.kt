package app.reelay.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import app.reelay.domain.player.CommandException
import app.reelay.domain.util.FileNames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Produces the subtitle cues to draw on screen.
 *
 * - External files (SRT, VTT, ASS/SSA, TTML) are parsed with Media3's parsers and rendered here, which
 *   allows instant sync adjustment in both directions without re-buffering the video.
 * - Embedded tracks come from the player; a positive offset (delay) is applied by holding cues back.
 *   Showing embedded cues earlier is impossible because they are decoded in real time.
 *
 * Must be used from the main thread.
 */
internal class SubtitleController(
    private val player: Player,
    private val scope: CoroutineScope,
) {
    class External(
        val id: String,
        val label: String,
        val language: String?,
        val codec: String,
        val fileName: String,
        private val entries: List<CuesWithTiming>,
    ) {
        private val starts = LongArray(entries.size) { entries[it].startTimeUs }
        private val ends = LongArray(entries.size) { i ->
            val e = entries[i]
            if (e.durationUs != C.TIME_UNSET) e.startTimeUs + e.durationUs
            else entries.getOrNull(i + 1)?.startTimeUs ?: Long.MAX_VALUE
        }

        fun cuesAt(timeUs: Long): List<Cue> {
            if (entries.isEmpty() || timeUs < 0) return emptyList()
            var lo = 0
            var hi = starts.lastIndex
            var idx = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (starts[mid] <= timeUs) { idx = mid; lo = mid + 1 } else hi = mid - 1
            }
            if (idx < 0) return emptyList()
            val result = ArrayList<Cue>()
            var i = idx
            var scanned = 0
            while (i >= 0 && scanned < 64) {
                if (ends[i] > timeUs) result.addAll(0, entries[i].cues)
                i--
                scanned++
            }
            return result
        }
    }

    private val externals = mutableListOf<External>()
    private var counter = 0
    private val pendingEmbedded = ArrayDeque<Pair<Long, List<Cue>>>()
    private var tickJob: Job? = null

    var active: External? = null
        private set
    var offsetMs: Long = 0
        private set

    val externalTracks: List<External> get() = externals

    private val _cues = MutableStateFlow<List<Cue>>(emptyList())
    val cues: StateFlow<List<Cue>> = _cues.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onCues(cueGroup: CueGroup) = onEmbeddedCues(cueGroup.cues)

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                if (pendingEmbedded.isNotEmpty()) {
                    pendingEmbedded.clear()
                    if (active == null) _cues.value = emptyList()
                }
                render()
            }
        }
    }

    init {
        player.addListener(listener)
    }

    /** Clears everything tied to the current media item. */
    fun reset() {
        externals.clear()
        active = null
        offsetMs = 0
        pendingEmbedded.clear()
        _cues.value = emptyList()
        updateTicker()
    }

    suspend fun load(file: File): External {
        val parsed = withContext(Dispatchers.IO) { parse(file) }
        val external = External(
            id = "ext:${counter++}",
            label = parsed.label,
            language = parsed.language,
            codec = parsed.codec,
            fileName = file.name,
            entries = parsed.entries,
        )
        externals += external
        return external
    }

    /** Activates an external subtitle, or switches back to embedded rendering when [id] is null. */
    fun activate(id: String?) {
        active = id?.let { wanted -> externals.firstOrNull { it.id == wanted } }
        pendingEmbedded.clear()
        _cues.value = emptyList()
        render()
        updateTicker()
    }

    fun setOffset(ms: Long) {
        offsetMs = ms
        if (ms <= 0) pendingEmbedded.clear()
        render()
        updateTicker()
    }

    private fun onEmbeddedCues(cues: List<Cue>) {
        if (active != null) return
        if (offsetMs <= 0) {
            _cues.value = cues
            return
        }
        pendingEmbedded.addLast(player.currentPosition to cues)
        while (pendingEmbedded.size > 256) pendingEmbedded.removeFirst()
        render()
    }

    private fun render() {
        val external = active
        if (external != null) {
            val cues = external.cuesAt((player.currentPosition - offsetMs) * 1000)
            if (cues != _cues.value) _cues.value = cues
            return
        }
        if (offsetMs > 0) {
            val position = player.currentPosition
            var latest: List<Cue>? = null
            while (pendingEmbedded.isNotEmpty() && pendingEmbedded.first().first + offsetMs <= position) {
                latest = pendingEmbedded.removeFirst().second
            }
            if (latest != null) _cues.value = latest
        }
    }

    private fun updateTicker() {
        val needed = active != null || offsetMs > 0
        if (needed && tickJob == null) {
            tickJob = scope.launch {
                while (isActive) {
                    render()
                    delay(if (player.isPlaying) 80 else 250)
                }
            }
        } else if (!needed) {
            tickJob?.cancel()
            tickJob = null
        }
    }

    private class Parsed(val label: String, val language: String?, val codec: String, val entries: List<CuesWithTiming>)

    private fun parse(file: File): Parsed {
        val ext = FileNames.extension(file.name)
        val (mime, codec) = when (ext) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP to "SRT"
            "vtt", "webvtt" -> MimeTypes.TEXT_VTT to "WebVTT"
            "ass", "ssa" -> MimeTypes.TEXT_SSA to "SSA/ASS"
            "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML to "TTML"
            else -> throw CommandException("Unsupported subtitle format .$ext. Use SRT, VTT, ASS/SSA or TTML.", 415)
        }
        if (file.length() > MAX_SUBTITLE_BYTES) throw CommandException("Subtitle file is too large.", 413)
        val format = Format.Builder().setSampleMimeType(mime).build()
        val factory = DefaultSubtitleParserFactory()
        if (!factory.supportsFormat(format)) throw CommandException("Unsupported subtitle format.", 415)
        val bytes = normalizeEncoding(file.readBytes())
        val entries = ArrayList<CuesWithTiming>()
        try {
            val parser = factory.create(format)
            parser.parse(bytes, SubtitleParser.OutputOptions.allCues()) { entries.add(it) }
            parser.reset()
        } catch (e: Exception) {
            throw CommandException("Couldn't read the subtitle file. It may be corrupted or in an unsupported encoding.", 422)
        }
        if (entries.isEmpty()) throw CommandException("The subtitle file contains no subtitles.", 422)
        entries.sortBy { it.startTimeUs }

        val language = guessLanguage(file.name)
        val label = listOfNotNull(TrackMapper.languageName(language), codec).joinToString(" · ") + " · " +
            FileNames.prettyTitle(file.name).take(40)
        return Parsed(label, language, codec, entries)
    }

    /** "Movie.en.srt" -> "en" */
    private fun guessLanguage(name: String): String? {
        val parts = name.split('.')
        if (parts.size < 3) return null
        val candidate = parts[parts.size - 2].lowercase()
        return candidate.takeIf { it.length in 2..3 && it.all(Char::isLetter) }
    }

    /** Media3 expects UTF-8 (or a BOM). Many SRT files are Windows-1252; convert them so accents render. */
    private fun normalizeEncoding(bytes: ByteArray): ByteArray {
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if ((b0 == 0xFF && b1 == 0xFE) || (b0 == 0xFE && b1 == 0xFF)) {
                return String(bytes, Charsets.UTF_16).toByteArray(Charsets.UTF_8)
            }
        }
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return bytes.copyOfRange(3, bytes.size)
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes))
            bytes
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1252")).toByteArray(Charsets.UTF_8)
        }
    }

    private companion object {
        const val MAX_SUBTITLE_BYTES = 20L * 1024 * 1024
    }
}
