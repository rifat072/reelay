package app.reelay.server

import android.util.Log
import app.reelay.domain.model.FileCategory
import app.reelay.domain.model.UploadProgress
import app.reelay.domain.model.UploadStatus
import app.reelay.domain.player.CommandException
import app.reelay.domain.player.PlayerController
import app.reelay.domain.repository.MediaLibrary
import app.reelay.domain.repository.SettingsRepository
import app.reelay.domain.util.FileNames
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.EOFException
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Publishes progress of uploads in flight so the TV and every dashboard can show it. */
class UploadTracker(private val scope: CoroutineScope) {
    private val _uploads = MutableStateFlow<List<UploadProgress>>(emptyList())
    val uploads: StateFlow<List<UploadProgress>> = _uploads.asStateFlow()
    private val lastEmit = ConcurrentHashMap<String, Long>()

    val activeCount: Int get() = _uploads.value.count { it.status == UploadStatus.RECEIVING }

    internal fun begin(name: String, total: Long): String {
        val id = UUID.randomUUID().toString().take(8)
        _uploads.update { it + UploadProgress(id, name, total, 0, UploadStatus.RECEIVING, startedAt = System.currentTimeMillis()) }
        return id
    }

    internal fun progress(id: String, received: Long) {
        val now = System.currentTimeMillis()
        val last = lastEmit[id] ?: 0L
        if (now - last < 300) return
        lastEmit[id] = now
        update(id) { it.copy(receivedBytes = received) }
    }

    internal fun finish(id: String, name: String) = end(id) { it.copy(name = name, receivedBytes = it.totalBytes, status = UploadStatus.DONE) }

    internal fun fail(id: String, message: String) = end(id) { it.copy(status = UploadStatus.FAILED, error = message) }

    private fun end(id: String, transform: (UploadProgress) -> UploadProgress) {
        lastEmit.remove(id)
        update(id, transform)
        scope.launch {
            delay(10_000)
            _uploads.update { list -> list.filter { it.id != id } }
        }
    }

    private fun update(id: String, transform: (UploadProgress) -> UploadProgress) {
        _uploads.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }
}

/**
 * Receives raw file uploads (request body = file bytes) and streams them straight to disk in 256 KB
 * chunks, so even multi-gigabyte movies never sit in memory.
 */
internal class UploadHandler(
    private val library: MediaLibrary,
    private val settings: SettingsRepository,
    private val player: PlayerController,
    private val tracker: UploadTracker,
) {
    fun validate(rawName: String, size: Long, subtitleOnly: Boolean): Pair<String, FileCategory> {
        val name = FileNames.sanitize(rawName) ?: throw ApiError(400, "Invalid file name.")
        val category = FileNames.categoryOf(name) ?: throw ApiError(
            415,
            "Unsupported file type \".${FileNames.extension(name)}\". Upload a video (MP4, MKV, WebM, MOV, AVI, TS…), " +
                "audio file, or subtitles (SRT, VTT, ASS).",
        )
        if (subtitleOnly && category != FileCategory.SUBTITLE) throw ApiError(415, "Please choose a subtitle file (SRT, VTT, ASS, SSA or TTML).")
        if (size <= 0) throw ApiError(400, "The file is empty.")
        val limit = if (category == FileCategory.SUBTITLE) MAX_SUBTITLE_BYTES else settings.settings.value.maxUploadBytes
        if (size > limit) throw ApiError(413, "The file is larger than the upload limit (${FileNames.humanSize(limit)}).")
        val free = library.freeSpaceBytes()
        if (size + FREE_SPACE_MARGIN > free) {
            throw ApiError(507, "Not enough storage on the TV. ${FileNames.humanSize(free)} free, ${FileNames.humanSize(size)} needed.")
        }
        return name to category
    }

    fun handle(session: IHTTPSession, subtitleOnly: Boolean): Response {
        val rawName = session.parameters["name"]?.firstOrNull() ?: throw ApiError(400, "Missing file name.")
        val length = session.contentLength ?: throw ApiError(411, "Content-Length header is required.")
        val (name, category) = validate(rawName, length, subtitleOnly)

        val target = library.createUploadTarget(name, category)
        val uploadId = tracker.begin(name, length)
        val finalFile = try {
            FileOutputStream(target.partFile).use { out ->
                val input = session.inputStream
                val buffer = ByteArray(BUFFER_SIZE)
                var remaining = length
                while (remaining > 0) {
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (n < 0) throw EOFException("Upload interrupted")
                    out.write(buffer, 0, n)
                    remaining -= n
                    tracker.progress(uploadId, length - remaining)
                }
                out.flush()
            }
            target.commit()
        } catch (e: IOException) {
            target.abort()
            val message = if (e is EOFException) "Upload was interrupted." else "Upload failed: ${e.message ?: "I/O error"}"
            tracker.fail(uploadId, message)
            Log.w(TAG, "Upload of $name failed", e)
            return errorResponse(400, message).apply { closeConnection(true) }
        }
        tracker.finish(uploadId, finalFile.name)

        return runBlocking {
            library.refresh()
            if (category == FileCategory.SUBTITLE) {
                val hasMedia = player.state.value.media != null
                if (!hasMedia) {
                    return@runBlocking jsonResponse(
                        UploadResponse.serializer(),
                        UploadResponse(name = finalFile.name, sizeBytes = length, message = "Subtitle saved. Start a video, then select it."),
                    )
                }
                val track = try {
                    player.addExternalSubtitle(finalFile, select = true)
                } catch (e: CommandException) {
                    finalFile.delete()
                    return@runBlocking errorResponse(e.httpStatus, e.message ?: "Couldn't load the subtitle.")
                }
                jsonResponse(
                    UploadResponse.serializer(),
                    UploadResponse(name = finalFile.name, sizeBytes = length, subtitle = track, message = "Subtitle loaded."),
                )
            } else {
                jsonResponse(
                    UploadResponse.serializer(),
                    UploadResponse(name = finalFile.name, libraryId = finalFile.name, sizeBytes = length, message = "Upload complete."),
                )
            }
        }
    }

    private companion object {
        const val TAG = "UploadHandler"
        const val BUFFER_SIZE = 256 * 1024
        const val MAX_SUBTITLE_BYTES = 20L * 1024 * 1024
        const val FREE_SPACE_MARGIN = 200L * 1024 * 1024
    }
}
