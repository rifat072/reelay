package app.reelay.domain.repository

import app.reelay.domain.model.AppSettings
import app.reelay.domain.model.FileCategory
import app.reelay.domain.model.HistoryEntry
import app.reelay.domain.model.LibraryItem
import app.reelay.domain.model.MediaInfo
import app.reelay.domain.model.PairedDevice
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.IOException

interface SettingsRepository {
    val settings: StateFlow<AppSettings>
    suspend fun update(transform: (AppSettings) -> AppSettings)
}

interface HistoryRepository {
    /** Most recent first. */
    val entries: StateFlow<List<HistoryEntry>>
    suspend fun recordPlayback(media: MediaInfo, positionMs: Long, durationMs: Long)
    suspend fun markFinished(mediaId: String)
    fun resumePositionFor(mediaId: String): Long?
    fun find(mediaId: String): HistoryEntry?
    suspend fun remove(mediaId: String)
    suspend fun clear()
}

interface PairingRepository {
    val devices: StateFlow<List<PairedDevice>>
    /** Creates a paired device and returns its secret session token. */
    suspend fun pair(name: String, address: String): String
    fun validate(token: String?): PairedDevice?
    suspend fun touch(deviceId: String, address: String)
    suspend fun revoke(deviceId: String)
    suspend fun revokeAll()
}

/** A file being received. Data is written to [partFile] and moved to its final name by [commit]. */
interface UploadTarget {
    val partFile: File
    val displayName: String
    /** Moves the finished upload into place and returns the final file. */
    @Throws(IOException::class)
    fun commit(): File
    fun abort()
}

interface MediaLibrary {
    /** Playable media (video + audio) sorted by title. */
    val items: StateFlow<List<LibraryItem>>
    val mediaDirectory: File
    val subtitleDirectory: File

    suspend fun refresh()
    fun find(id: String): LibraryItem?
    /** Resolves a library id to a file, guaranteeing it lives inside the library directory. */
    fun fileFor(id: String): File?
    suspend fun delete(id: String): Boolean
    fun freeSpaceBytes(): Long
    fun usedBytes(): Long
    /** [name] must already be sanitized. */
    fun createUploadTarget(name: String, category: FileCategory): UploadTarget
    fun sidecarSubtitlesFor(media: MediaInfo): List<File>
}
