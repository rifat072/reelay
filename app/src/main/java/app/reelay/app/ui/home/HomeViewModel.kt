package app.reelay.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.reelay.app.AppContainer
import app.reelay.domain.model.AppSettings
import app.reelay.domain.model.HistoryEntry
import app.reelay.domain.model.LibraryItem
import app.reelay.domain.model.PairedDevice
import app.reelay.domain.model.PlayerState
import app.reelay.domain.model.ServerStatus
import app.reelay.domain.model.StreamType
import app.reelay.domain.model.UploadProgress
import app.reelay.domain.player.CommandException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val server: ServerStatus = ServerStatus(),
    val settings: AppSettings = AppSettings(),
    val player: PlayerState = PlayerState(),
    val recent: List<HistoryEntry> = emptyList(),
    val library: List<LibraryItem> = emptyList(),
    val uploads: List<UploadProgress> = emptyList(),
    val pairedDevices: List<PairedDevice> = emptyList(),
    val freeBytes: Long = 0,
)

class HomeViewModel(private val c: AppContainer) : ViewModel() {

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    val state: StateFlow<HomeUiState> = combine(
        combine(c.server.status, c.settings.settings, c.player.state, c.history.entries, c.library.items) { server, settings, player, recent, library ->
            HomeUiState(server, settings, player, recent, library)
        },
        c.server.uploads,
        c.pairing.devices,
    ) { base, uploads, devices ->
        base.copy(uploads = uploads, pairedDevices = devices, freeBytes = c.library.freeSpaceBytes())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun playUrl(url: String, type: StreamType, onSuccess: () -> Unit) = run {
        c.actions.playUrl(url, type = type)
        onSuccess()
    }

    fun playLibrary(id: String, fromStart: Boolean = false) = run { c.actions.playLibraryItem(id, fromStart) }
    fun playRecent(id: String, fromStart: Boolean = false) = run { c.actions.playRecent(id, fromStart) }
    fun playDeviceUri(uri: String, title: String) = run { c.actions.playDeviceUri(uri, title) }
    fun deleteLibrary(id: String) = run {
        c.actions.deleteLibraryItem(id)
        _messages.tryEmit("Deleted")
    }
    fun removeRecent(id: String) = run { c.history.remove(id) }
    fun resumeCurrent() = run {
        c.player.resume()
        c.player.requestShowPlayer()
    }
    fun stopCurrent() = run { c.player.stop() }
    fun refreshLibrary() = run { c.library.refresh() }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CommandException) {
                _messages.tryEmit(e.message ?: "Something went wrong")
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Something went wrong")
            }
        }
    }
}
