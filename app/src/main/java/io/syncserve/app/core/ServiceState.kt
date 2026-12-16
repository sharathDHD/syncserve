package io.syncserve.app.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lifecycle states of the embedded Syncthing engine.
 * Mirrors the state machine of Syncthing-Fork's SyncthingService.
 */
enum class ServiceState {
    /** The engine is not running and no start has been requested. */
    DISABLED,

    /** The service is up and preparing the engine environment. */
    INIT,

    /** The engine process is starting; waiting for its REST API to answer. */
    STARTING,

    /** The engine is running and reachable through its REST API. */
    ACTIVE,

    /** The engine process exited unexpectedly or failed to start. */
    ERROR,
}

/**
 * Process-wide bus publishing engine state changes from the service layer
 * to the UI layer. Compose screens collect these flows reactively.
 */
object EngineStateBus {

    private val _state = MutableStateFlow(ServiceState.INIT)
    val state: StateFlow<ServiceState> = _state.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun publish(newState: ServiceState) {
        _state.value = newState
        if (newState != ServiceState.ERROR) _error.value = null
    }

    fun publishError(message: String) {
        _state.value = ServiceState.ERROR
        _error.value = message
    }
}
