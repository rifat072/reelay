package app.reelay.data

import android.content.Context
import android.util.Log
import app.reelay.domain.model.FileCategory
import app.reelay.domain.model.LibraryItem
import app.reelay.domain.model.MediaInfo
import app.reelay.domain.repository.MediaLibrary
import app.reelay.domain.repository.UploadTarget
import app.reelay.domain.util.FileNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Media library stored in the app-specific media directory. Every path handed out is verified to live
 * inside that directory, so client supplied names can never escape it.
 */
class FileMediaLibrary(context: Context) : MediaLibrary {

    private val root: File = (context.getExternalFilesDir(null) ?: context.filesDir)
    override val mediaDirectory: File = File(root, "media").apply { mkdirs() }
    override val subtitleDirectory: File = File(root, "subtitles").apply { mkdirs() }

    private val canonicalMediaDir = mediaDirectory.canonicalFile
    private val canonicalSubtitleDir = subtitleDirectory.canonicalFile
    private val lock = Any()

    private val _items = MutableStateFlow<List<LibraryItem>>(emptyList())
    override val items: StateFlow<List<LibraryItem>> = _items.asStateFlow()

    init {
        cleanupStaleParts()
        _items.value = scan()
    }

    override suspend fun refresh() {
        val scanned = withContext(Dispatchers.IO) { scan() }
        _items.value = scanned
    }

    private fun scan(): List<LibraryItem> =
        mediaDirectory.listFiles().orEmpty()
            .filter { it.isFile && !it.name.startsWith(".") && !it.name.endsWith(PART_SUFFIX) }
            .mapNotNull { file ->
                val category = FileNames.categoryOf(file.name) ?: return@mapNotNull null
                if (category == FileCategory.SUBTITLE) return@mapNotNull null
                LibraryItem(
                    id = file.name,
                    title = FileNames.prettyTitle(file.name),
                    sizeBytes = file.length(),
                    modifiedAt = file.lastModified(),
                    category = category,
                )
            }
            .sortedBy { it.title.lowercase() }

    override fun find(id: String): LibraryItem? = _items.value.firstOrNull { it.id == id }

    override fun fileFor(id: String): File? {
        if (FileNames.sanitize(id) != id) return null
        val file = File(mediaDirectory, id).canonicalFile
        if (file.parentFile != canonicalMediaDir || !file.isFile) return null
        return file
    }

    override suspend fun delete(id: String): Boolean {
        val file = fileFor(id) ?: return false
        val deleted = withContext(Dispatchers.IO) { file.delete() }
        refresh()
        return deleted
    }

    override fun freeSpaceBytes(): Long = mediaDirectory.usableSpace

    override fun usedBytes(): Long = _items.value.sumOf { it.sizeBytes }

    override fun createUploadTarget(name: String, category: FileCategory): UploadTarget {
        val dir = if (category == FileCategory.SUBTITLE) subtitleDirectory else mediaDirectory
        val canonicalDir = if (category == FileCategory.SUBTITLE) canonicalSubtitleDir else canonicalMediaDir
        require(FileNames.sanitize(name) == name) { "Unsanitized file name" }
        val part = File(dir, ".upload-${UUID.randomUUID()}$PART_SUFFIX")
        check(part.canonicalFile.parentFile == canonicalDir) { "Invalid upload location" }
        return FileUploadTarget(part, dir, name)
    }

    private inner class FileUploadTarget(
        override val partFile: File,
        private val dir: File,
        override val displayName: String,
    ) : UploadTarget {
        override fun commit(): File = synchronized(lock) {
            val target = uniqueFile(dir, displayName)
            if (!partFile.renameTo(target)) {
                partFile.delete()
                throw IOException("Could not save the uploaded file.")
            }
            target
        }

        override fun abort() {
            partFile.delete()
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val ext = FileNames.extension(name)
        val base = if (ext.isEmpty()) name else name.substringBeforeLast('.')
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        return candidate
    }

    override fun sidecarSubtitlesFor(media: MediaInfo): List<File> {
        val libraryId = media.libraryId ?: return emptyList()
        val base = libraryId.substringBeforeLast('.').lowercase()
        return listOf(mediaDirectory, subtitleDirectory).flatMap { dir ->
            dir.listFiles().orEmpty().filter { file ->
                val name = file.name.lowercase()
                file.isFile && FileNames.categoryOf(file.name) == FileCategory.SUBTITLE &&
                    (name.substringBeforeLast('.') == base || name.startsWith("$base."))
            }
        }.sortedBy { it.name.length }
    }

    private fun cleanupStaleParts() {
        listOf(mediaDirectory, subtitleDirectory).forEach { dir ->
            dir.listFiles().orEmpty().filter { it.name.endsWith(PART_SUFFIX) }.forEach {
                Log.i(TAG, "Removing interrupted upload ${it.name}")
                it.delete()
            }
        }
    }

    private companion object {
        const val TAG = "MediaLibrary"
        const val PART_SUFFIX = ".part"
    }
}
