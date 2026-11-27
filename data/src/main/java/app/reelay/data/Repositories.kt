package app.reelay.data

import android.content.Context
import app.reelay.domain.model.AppSettings
import app.reelay.domain.model.HistoryEntry
import app.reelay.domain.model.MediaInfo
import app.reelay.domain.model.PairedDevice
import app.reelay.domain.repository.HistoryRepository
import app.reelay.domain.repository.PairingRepository
import app.reelay.domain.repository.SettingsRepository
import app.reelay.domain.util.MediaUris
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.security.SecureRandom
import android.util.Base64
import java.util.UUID

private fun storeDir(context: Context) = File(context.filesDir, "store").apply { mkdirs() }
private val random = SecureRandom()

fun generatePin(): String = (0 until 4).joinToString("") { random.nextInt(10).toString() }

class JsonSettingsRepository(context: Context) : SettingsRepository {
    private val store = JsonStore(File(storeDir(context), "settings.json"), AppSettings.serializer()) {
        AppSettings(pin = generatePin())
    }
    override val settings: StateFlow<AppSettings> = store.state

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.update { current ->
            val next = transform(current)
            next.copy(
                serverPort = next.serverPort.coerceIn(1024, 65535),
                pin = next.pin.filter(Char::isDigit).take(8).ifEmpty { generatePin() },
                subtitleScale = next.subtitleScale.coerceIn(0.5f, 2.5f),
                maxUploadGb = next.maxUploadGb.coerceIn(1, 500),
            )
        }
    }
}

class JsonHistoryRepository(context: Context) : HistoryRepository {
    private val store = JsonStore(File(storeDir(context), "history.json"), ListSerializer(HistoryEntry.serializer())) { emptyList() }
    override val entries: StateFlow<List<HistoryEntry>> = store.state

    override suspend fun recordPlayback(media: MediaInfo, positionMs: Long, durationMs: Long) {
        store.update { list ->
            val existing = list.firstOrNull { it.media.id == media.id }
            val finished = durationMs > 0 && positionMs >= durationMs - finishedThreshold(durationMs)
            val entry = HistoryEntry(
                media = media,
                lastPlayedAt = System.currentTimeMillis(),
                positionMs = positionMs.coerceAtLeast(0),
                durationMs = if (durationMs > 0) durationMs else existing?.durationMs ?: 0,
                finished = finished,
            )
            (listOf(entry) + list.filter { it.media.id != media.id }).take(MAX_ENTRIES)
        }
    }

    override suspend fun markFinished(mediaId: String) {
        store.update { list -> list.map { if (it.media.id == mediaId) it.copy(finished = true, positionMs = it.durationMs) else it } }
    }

    override fun resumePositionFor(mediaId: String): Long? {
        val entry = entries.value.firstOrNull { it.media.id == mediaId } ?: return null
        if (entry.finished || entry.positionMs < MIN_RESUME_MS) return null
        if (entry.durationMs > 0 && entry.positionMs > entry.durationMs - finishedThreshold(entry.durationMs)) return null
        return entry.positionMs
    }

    override fun find(mediaId: String): HistoryEntry? = entries.value.firstOrNull { it.media.id == mediaId }

    override suspend fun remove(mediaId: String) {
        store.update { list -> list.filter { it.media.id != mediaId } }
    }

    override suspend fun clear() {
        store.update { emptyList() }
    }

    /** Close enough to the end to count as watched: the last 5%, at most 20 seconds (credits). */
    private fun finishedThreshold(durationMs: Long) = minOf(FINISHED_THRESHOLD_MS, durationMs / 20)

    private companion object {
        const val MAX_ENTRIES = 30
        const val MIN_RESUME_MS = 5_000L
        const val FINISHED_THRESHOLD_MS = 20_000L
    }
}

class JsonPairingRepository(context: Context) : PairingRepository {
    private val store = JsonStore(File(storeDir(context), "pairing.json"), ListSerializer(PairedDevice.serializer())) { emptyList() }
    override val devices: StateFlow<List<PairedDevice>> = store.state

    override suspend fun pair(name: String, address: String): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        val token = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val now = System.currentTimeMillis()
        val device = PairedDevice(
            id = UUID.randomUUID().toString(),
            tokenHash = MediaUris.sha256(token),
            name = name.take(60).ifBlank { "Web browser" },
            address = address,
            pairedAt = now,
            lastSeenAt = now,
        )
        store.update { list -> (list + device).takeLast(MAX_DEVICES) }
        return token
    }

    override fun validate(token: String?): PairedDevice? {
        if (token.isNullOrBlank() || token.length > 200) return null
        val hash = MediaUris.sha256(token)
        return devices.value.firstOrNull { it.tokenHash == hash }
    }

    override suspend fun touch(deviceId: String, address: String) {
        val now = System.currentTimeMillis()
        val device = devices.value.firstOrNull { it.id == deviceId } ?: return
        if (now - device.lastSeenAt < 60_000 && device.address == address) return
        store.update { list -> list.map { if (it.id == deviceId) it.copy(lastSeenAt = now, address = address) else it } }
    }

    override suspend fun revoke(deviceId: String) {
        store.update { list -> list.filter { it.id != deviceId } }
    }

    override suspend fun revokeAll() {
        store.update { emptyList() }
    }

    private companion object {
        const val MAX_DEVICES = 20
    }
}
