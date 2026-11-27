package app.reelay.server

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.util.Log
import app.reelay.domain.model.HistoryEntry
import app.reelay.domain.model.LibraryItem
import app.reelay.domain.model.PlayerState
import app.reelay.domain.model.ServerState
import app.reelay.domain.model.ServerStatus
import app.reelay.domain.model.UploadProgress
import app.reelay.domain.player.PlayerEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Starts / stops the embedded web server and publishes its status. Independent of any Activity:
 * the foreground service owns its lifetime.
 */
class ServerManager(
    context: Context,
    private val deps: ServerDependencies,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
    private val mutex = Mutex()
    private val hub = WebSocketHub(scope)
    private val tracker = UploadTracker(scope)
    private val uploadHandler = UploadHandler(deps.library, deps.settings, deps.player, tracker)
    private val assets = StaticAssets(appContext.assets)

    private var server: RemoteHttpServer? = null
    private val jobs = mutableListOf<Job>()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val _status = MutableStateFlow(ServerStatus())
    val status: StateFlow<ServerStatus> = _status.asStateFlow()
    val uploads: StateFlow<List<UploadProgress>> = tracker.uploads

    init {
        hub.snapshot = {
            listOf(
                message("state", ApiJson.encodeToString(PlayerState.serializer(), deps.player.state.value)),
                message("library", ApiJson.encodeToString(ListSerializer(LibraryItem.serializer()), deps.library.items.value)),
                message("recent", ApiJson.encodeToString(ListSerializer(HistoryEntry.serializer()), deps.history.entries.value)),
                message("uploads", ApiJson.encodeToString(ListSerializer(UploadProgress.serializer()), tracker.uploads.value)),
            )
        }
    }

    suspend fun start() = mutex.withLock {
        if (server?.isAlive == true) return@withLock
        val requested = deps.settings.settings.value.serverPort
        _status.value = ServerStatus(ServerState.STARTING, requestedPort = requested)
        val started = withContext(Dispatchers.IO) { bind(requested) }
        if (started == null) {
            _status.value = ServerStatus(
                ServerState.ERROR,
                requestedPort = requested,
                error = "Couldn't open port $requested or the next 10 ports. Choose another port in Settings.",
            )
            return@withLock
        }
        server = started
        startObservers()
        registerNetworkCallback()
        _status.value = ServerStatus(
            ServerState.RUNNING,
            port = started.listeningPort,
            requestedPort = requested,
            addresses = localAddresses(),
            connectedClients = hub.count.value,
        )
        Log.i(TAG, "Web remote listening on ${_status.value.url ?: "port ${started.listeningPort}"}")
    }

    suspend fun stop() = mutex.withLock {
        jobs.forEach { it.cancel() }
        jobs.clear()
        unregisterNetworkCallback()
        hub.closeAll()
        withContext(Dispatchers.IO) { server?.stop() }
        server = null
        _status.value = ServerStatus(ServerState.STOPPED)
    }

    suspend fun restart() {
        stop()
        start()
    }

    private fun bind(requested: Int): RemoteHttpServer? {
        val candidates = (listOf(requested) + (1..10).map { requested + it }).filter { it in 1024..65535 }
        for (port in candidates) {
            val candidate = RemoteHttpServer(port, deps, assets, hub, uploadHandler, scope)
            try {
                candidate.start(SOCKET_TIMEOUT_MS, true)
                return candidate
            } catch (e: IOException) {
                Log.w(TAG, "Port $port unavailable: ${e.message}")
            }
        }
        return null
    }

    @OptIn(FlowPreview::class)
    private fun startObservers() {
        jobs += scope.launch {
            deps.player.state.sample(STATE_SAMPLE_MS).collect {
                hub.broadcast(message("state", ApiJson.encodeToString(PlayerState.serializer(), it)))
            }
        }
        jobs += scope.launch {
            deps.library.items.drop(1).collect {
                hub.broadcast(message("library", ApiJson.encodeToString(ListSerializer(LibraryItem.serializer()), it)))
            }
        }
        jobs += scope.launch {
            deps.history.entries.drop(1).collect {
                hub.broadcast(message("recent", ApiJson.encodeToString(ListSerializer(HistoryEntry.serializer()), it)))
            }
        }
        jobs += scope.launch {
            tracker.uploads.drop(1).collect {
                hub.broadcast(message("uploads", ApiJson.encodeToString(ListSerializer(UploadProgress.serializer()), it)))
            }
        }
        jobs += scope.launch {
            deps.player.events.collect { event ->
                if (event is PlayerEvent.Message) {
                    val payload = buildJsonObject {
                        put("message", event.text)
                        put("error", event.isError)
                    }
                    hub.broadcast(message("toast", payload.toString()))
                }
            }
        }
        jobs += scope.launch {
            hub.count.collect { n -> _status.update { it.copy(connectedClients = n) } }
        }
        // Disconnect dashboards whose pairing was revoked (or that never paired once a PIN becomes required).
        jobs += scope.launch {
            combine(deps.settings.settings.map { it.requirePin }.distinctUntilChanged(), deps.pairing.devices) { pin, devices ->
                pin to devices.map { it.id }.toSet()
            }.collect { (pinRequired, validIds) ->
                if (pinRequired) hub.closeWhere { it.deviceId == null || it.deviceId !in validIds }
            }
        }
        // Apply a new port immediately.
        jobs += scope.launch {
            deps.settings.settings.map { it.serverPort }.distinctUntilChanged().drop(1).collect {
                scope.launch { restart() }
            }
        }
    }

    private fun registerNetworkCallback() {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refreshAddresses()
            override fun onLost(network: Network) = refreshAddresses()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refreshAddresses()
        }
        try {
            connectivity.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't watch network changes", e)
        }
    }

    private fun unregisterNetworkCallback() {
        networkCallback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    private fun refreshAddresses() {
        scope.launch {
            val addresses = withContext(Dispatchers.IO) { localAddresses() }
            _status.update { if (it.state == ServerState.RUNNING) it.copy(addresses = addresses) else it }
        }
    }

    /** IPv4 addresses on the local network, preferring the active network (Ethernet or Wi-Fi). */
    private fun localAddresses(): List<String> {
        val fromActive = runCatching {
            connectivity.activeNetwork?.let { connectivity.getLinkProperties(it) }?.linkAddresses
                ?.mapNotNull { (it.address as? Inet4Address)?.takeIf { a -> !a.isLoopbackAddress }?.hostAddress }
        }.getOrNull().orEmpty()
        val fromInterfaces = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { iface ->
                    when {
                        iface.name.startsWith("eth") -> 0
                        iface.name.startsWith("wlan") -> 1
                        else -> 2
                    }
                }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress && (it.isSiteLocalAddress || it.isLinkLocalAddress || NetworkGuard.isLocalPeer(it.hostAddress)) }
                .mapNotNull { it.hostAddress }
        }.getOrNull().orEmpty()
        return (fromActive + fromInterfaces).distinct()
    }

    private fun message(type: String, dataJson: String) = """{"type":"$type","data":$dataJson}"""

    private companion object {
        const val TAG = "ServerManager"
        /** Idle connections are closed after this; WebSockets stay alive through ping/pong. */
        const val SOCKET_TIMEOUT_MS = 45_000
        const val STATE_SAMPLE_MS = 200L
    }
}
