package app.reelay.domain.usecase

import app.reelay.domain.model.FileCategory
import app.reelay.domain.model.LibraryItem
import app.reelay.domain.model.MediaInfo
import app.reelay.domain.model.MediaKind
import app.reelay.domain.model.StreamType
import app.reelay.domain.player.CommandException
import app.reelay.domain.player.PlayerController
import app.reelay.domain.repository.HistoryRepository
import app.reelay.domain.repository.MediaLibrary
import app.reelay.domain.util.MediaUris

/**
 * Cross-cutting media operations used identically by the TV interface and the web API.
 */
class MediaActions(
    private val player: PlayerController,
    private val library: MediaLibrary,
    private val history: HistoryRepository,
) {
    suspend fun playUrl(
        rawUrl: String,
        title: String? = null,
        type: StreamType = StreamType.AUTO,
        headers: Map<String, String> = emptyMap(),
        fromStart: Boolean = false,
    ): MediaInfo {
        val parsed = MediaUris.parseRemoteUrl(rawUrl)
        val effectiveType = if (type == StreamType.AUTO) MediaUris.inferStreamType(parsed.url) else type
        val media = MediaInfo(
            id = MediaUris.idForUrl(parsed.url),
            title = title?.trim()?.takeIf { it.isNotEmpty() }?.take(200) ?: MediaUris.titleFromUrl(parsed.url),
            uri = parsed.url,
            kind = MediaKind.STREAM,
            streamType = effectiveType,
            headers = MediaUris.sanitizeHeaders(parsed.headers + headers),
        )
        player.load(media, listOf(media), if (fromStart) 0L else null)
        return media
    }

    suspend fun playLibraryItem(id: String, fromStart: Boolean = false): MediaInfo {
        val item = library.find(id) ?: throw CommandException("That file is no longer in the library.", 404)
        val queue = library.items.value.filter { it.category != FileCategory.SUBTITLE }.mapNotNull(::libraryMedia)
        val media = libraryMedia(item) ?: throw CommandException("That file could not be opened.", 404)
        player.load(media, queue.ifEmpty { listOf(media) }, if (fromStart) 0L else null)
        return media
    }

    suspend fun playRecent(mediaId: String, fromStart: Boolean = false): MediaInfo {
        val entry = history.find(mediaId) ?: throw CommandException("That item is no longer in your history.", 404)
        val media = entry.media
        if (media.kind == MediaKind.LIBRARY) {
            val libraryId = media.libraryId
            if (libraryId == null || library.find(libraryId) == null) {
                history.remove(mediaId)
                throw CommandException("That file was deleted from the library.", 404)
            }
            return playLibraryItem(libraryId, fromStart)
        }
        player.load(media, listOf(media), if (fromStart || entry.finished) 0L else null)
        return media
    }

    /** Plays a file picked on the TV (content:// or file:// uri). */
    suspend fun playDeviceUri(uri: String, title: String): MediaInfo {
        val media = MediaInfo(
            id = "device:" + MediaUris.sha256(uri).take(20),
            title = title,
            uri = uri,
            kind = MediaKind.DEVICE,
            streamType = StreamType.PROGRESSIVE,
        )
        player.load(media)
        return media
    }

    suspend fun deleteLibraryItem(id: String) {
        val item = library.find(id) ?: throw CommandException("File not found.", 404)
        if (player.state.value.media?.libraryId == item.id) player.stop()
        if (!library.delete(item.id)) throw CommandException("Could not delete the file.", 500)
        history.remove(libraryMediaId(item.id))
    }

    fun libraryMedia(item: LibraryItem): MediaInfo? {
        val file = library.fileFor(item.id) ?: return null
        return MediaInfo(
            id = libraryMediaId(item.id),
            title = item.title,
            uri = file.toURI().toString(),
            kind = MediaKind.LIBRARY,
            streamType = StreamType.PROGRESSIVE,
            libraryId = item.id,
        )
    }

    companion object {
        fun libraryMediaId(libraryId: String) = "lib:$libraryId"
    }
}
