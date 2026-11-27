package app.reelay.server

import android.util.Log
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoWSD
import fi.iki.elonen.NanoWSD.WebSocketFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Keeps track of connected dashboards and pushes updates to them. Every client has its own bounded
 * outbox and sender coroutine so a slow or sleeping phone can never stall the others.
 */
internal class WebSocketHub(private val scope: CoroutineScope) {

    private val clients = CopyOnWriteArraySet<Client>()
    private val _count = MutableStateFlow(0)
    val count: StateFlow<Int> = _count.asStateFlow()

    /** Supplies the messages a freshly connected client needs to render everything. */
    var snapshot: () -> List<String> = { emptyList() }

    fun broadcast(message: String) {
        clients.forEach { it.enqueue(message) }
    }

    fun closeWhere(predicate: (Client) -> Boolean) {
        clients.filter(predicate).forEach { it.closeQuietly("Access revoked") }
    }

    fun closeAll() {
        clients.forEach { it.closeQuietly("Server stopping") }
        clients.clear()
        _count.value = 0
    }

    inner class Client(handshake: IHTTPSession, val deviceId: String?) : NanoWSD.WebSocket(handshake) {
        private val outbox = Channel<String>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        private val writeLock = Any()
        private var sender: Job? = null
        private var pinger: Job? = null

        override fun onOpen() {
            clients += this
            _count.value = clients.size
            snapshot().forEach(::enqueue)
            sender = scope.launch(Dispatchers.IO) {
                for (message in outbox) {
                    try {
                        synchronized(writeLock) { send(message) }
                    } catch (e: IOException) {
                        closeQuietly("Write failed")
                        break
                    }
                }
            }
            // Browsers answer pings automatically, even in background tabs, which keeps the socket alive.
            pinger = scope.launch(Dispatchers.IO) {
                while (isActive) {
                    delay(PING_INTERVAL_MS)
                    try {
                        synchronized(writeLock) { ping(PING_PAYLOAD) }
                    } catch (e: IOException) {
                        closeQuietly("Ping failed")
                        break
                    }
                }
            }
        }

        override fun onClose(code: WebSocketFrame.CloseCode?, reason: String?, initiatedByRemote: Boolean) {
            clients -= this
            _count.value = clients.size
            outbox.close()
            sender?.cancel()
            pinger?.cancel()
        }

        override fun onMessage(message: WebSocketFrame) {
            if (message.textPayload == "ping") enqueue("""{"type":"pong"}""")
        }

        override fun onPong(pong: WebSocketFrame?) = Unit

        override fun onException(exception: IOException?) {
            Log.d(TAG, "WebSocket closed: ${exception?.message}")
        }

        fun enqueue(message: String) {
            outbox.trySend(message)
        }

        fun closeQuietly(reason: String) {
            try {
                close(WebSocketFrame.CloseCode.NormalClosure, reason, false)
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val TAG = "WebSocketHub"
        const val PING_INTERVAL_MS = 15_000L
        val PING_PAYLOAD = "tvp".toByteArray()
    }
}
