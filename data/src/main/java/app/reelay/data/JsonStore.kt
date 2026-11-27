package app.reelay.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

internal val StoreJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * Tiny persistent store for small documents. Reads once at startup, keeps the value in memory
 * and writes atomically (temp file + rename) on every change.
 */
internal class JsonStore<T>(
    private val file: File,
    private val serializer: KSerializer<T>,
    default: () -> T,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(load(default))
    val state: StateFlow<T> = _state.asStateFlow()

    private fun load(default: () -> T): T {
        if (file.exists()) {
            try {
                return StoreJson.decodeFromString(serializer, file.readText())
            } catch (e: Exception) {
                Log.w(TAG, "Corrupted store ${file.name}, resetting", e)
            }
        }
        return default().also { runCatching { write(it) } }
    }

    suspend fun update(transform: (T) -> T): T = mutex.withLock {
        val current = _state.value
        val next = transform(current)
        if (next != current) {
            _state.value = next
            withContext(Dispatchers.IO) {
                try {
                    write(next)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to persist ${file.name}", e)
                }
            }
        }
        next
    }

    private fun write(value: T) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(StoreJson.encodeToString(serializer, value))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private companion object {
        const val TAG = "JsonStore"
    }
}
