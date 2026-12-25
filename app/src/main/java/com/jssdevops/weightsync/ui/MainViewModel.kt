package com.jssdevops.weightsync.ui

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jssdevops.weightsync.R
import com.jssdevops.weightsync.WeightSyncApp
import com.jssdevops.weightsync.health.WriteResult
import com.jssdevops.weightsync.homey.HomeyAddress
import com.jssdevops.weightsync.homey.HomeyResult
import com.jssdevops.weightsync.homey.ScaleDevice
import com.jssdevops.weightsync.settings.AppState
import com.jssdevops.weightsync.settings.Problem
import com.jssdevops.weightsync.settings.Selection
import com.jssdevops.weightsync.settings.StoredKey
import com.jssdevops.weightsync.sync.Baseline
import com.jssdevops.weightsync.sync.Decision
import com.jssdevops.weightsync.sync.SyncDecider
import com.jssdevops.weightsync.sync.SyncScheduler
import com.jssdevops.weightsync.sync.Weighing
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface Screen {
    data class Connect(val hasSavedKey: Boolean) : Screen
    data class Choose(val scales: List<ScaleDevice>) : Screen
    data class FirstReading(val weighing: Weighing?) : Screen

    /** Daily use, or the current problem when there is one. */
    data object Home : Screen
    data object Undo : Screen
}

data class UiState(
    val screen: Screen? = null,
    val busy: Boolean = false,
    @param:StringRes val error: Int? = null,
    val undoFailed: Boolean = false,
    /** True once the person has seen a check run in this session. */
    val justChecked: Boolean = false,
    /** "Not now" hides the permission problem until the app is opened again. */
    val permissionProblemHidden: Boolean = false,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as WeightSyncApp
    private val store = app.store

    /** Null until the stored state has been read. */
    val appState: StateFlow<AppState?> = store.state.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            if (store.current().setupDone) {
                SyncScheduler.schedule(app)
                show(Screen.Home)
            } else {
                openConnect()
            }
        }
    }

    fun openConnect() {
        viewModelScope.launch { show(Screen.Connect(hasSavedKey = store.apiKey() is StoredKey.Available)) }
    }

    fun testConnection(addressText: String, keyText: String) = runBusy {
        val address = HomeyAddress.parse(addressText) ?: return@runBusy fail(R.string.error_address)
        val key = keyText.trim().ifEmpty { savedKey() } ?: return@runBusy fail(R.string.error_key_missing)
        loadScales(address, key) { store.saveConnection(address, key) }
    }

    /** Reloads the scales with the saved connection, after a scale or reading has disappeared. */
    fun chooseAgain() = runBusy {
        val address = store.current().address
        val key = savedKey()
        if (address == null || key == null) return@runBusy openConnect()
        loadScales(address, key)
        if (_ui.value.error != null) show(Screen.Connect(hasSavedKey = true), keepError = true)
    }

    private suspend fun savedKey(): String? = (store.apiKey() as? StoredKey.Available)?.value

    private suspend fun loadScales(address: HomeyAddress, key: String, onSuccess: suspend () -> Unit = {}) {
        when (val result = app.homey.scales(address, key)) {
            HomeyResult.Unreachable -> fail(R.string.error_unreachable)
            HomeyResult.KeyRejected -> fail(R.string.error_key_rejected)
            HomeyResult.NotFound, is HomeyResult.Unexpected -> fail(R.string.error_unexpected)
            is HomeyResult.Success -> {
                val scales = result.value
                    .map { it.copy(people = app.people.filter(it.people)) }
                    .filter { it.people.isNotEmpty() }
                if (scales.isEmpty()) return fail(R.string.error_no_scale)
                onSuccess()
                show(Screen.Choose(scales))
            }
        }
    }

    fun choose(scales: List<ScaleDevice>, deviceId: String, capabilityId: String) = runBusy {
        val scale = scales.first { it.id == deviceId }
        val person = scale.people.first { it.capabilityId == capabilityId }
        val selection = Selection(scale.id, scale.name, person.capabilityId, person.name)
        val previous = store.current()
        val unchanged = previous.setupDone && previous.selection?.deviceId == deviceId &&
            previous.selection.capabilityId == capabilityId
        if (unchanged) {
            // Only the connection changed, so what was already sent still counts.
            app.engine.sync()
            show(Screen.Home)
            return@runBusy
        }
        // Stops background sync until the stored weight has been reviewed.
        store.update { it.copy(selection = selection, setupDone = false, baseline = Baseline.NotSet) }
        val decision = SyncDecider.decide(person.reading, Baseline.NotSet, Instant.now())
        show(Screen.FirstReading((decision as? Decision.ReviewFirst)?.weighing))
    }

    fun finishSetup(weighing: Weighing?, send: Boolean) = runBusy {
        val baseline = weighing?.let { Baseline.Handled(it.kg) } ?: Baseline.NoWeightYet
        app.engine.finishSetup(baseline, weighing.takeIf { send })
        SyncScheduler.schedule(app)
        show(Screen.Home)
    }

    fun sync() = runBusy {
        app.engine.sync()
        _ui.update { it.copy(justChecked = true) }
    }

    fun openUndo() = show(Screen.Undo)

    fun openHome() = show(Screen.Home)

    fun undo() = runBusy {
        val removed = app.engine.undoLast() == WriteResult.SUCCESS
        if (removed) show(Screen.Home) else _ui.update { it.copy(undoFailed = true) }
    }

    fun hidePermissionProblem() = _ui.update { it.copy(permissionProblemHidden = true) }

    /** Called each time the app comes to the foreground. */
    fun onOpened() {
        _ui.update { it.copy(permissionProblemHidden = false, justChecked = false) }
        viewModelScope.launch {
            // The permission may just have been granted in Android's settings.
            if (store.current().problem == Problem.HEALTH_PERMISSION) app.engine.sync()
        }
    }

    private fun show(screen: Screen, keepError: Boolean = false) = _ui.update {
        it.copy(screen = screen, error = it.error.takeIf { keepError }, undoFailed = false)
    }

    private fun fail(@StringRes error: Int) = _ui.update { it.copy(error = error) }

    /** Ignores taps while something is running. */
    private fun runBusy(block: suspend () -> Unit) {
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }
}
