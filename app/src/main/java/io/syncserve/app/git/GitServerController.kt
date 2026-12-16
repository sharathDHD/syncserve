package io.syncserve.app.git

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide state of the embedded Git server, the bridge between
 * [GitServerService] (producer) and the Compose UI (consumer). Mirrors
 * [io.syncserve.app.core.EngineStateBus], which does the same for the
 * Syncthing engine.
 *
 * Also owns the activity log: a bounded, newest-first event feed built
 * from [GitServerEvent]s.
 */
object GitServerController {

    /** Lifecycle of the Git server. */
    enum class State {
        /** Not running; sharing is off. */
        STOPPED,

        /** Being started; the socket is being bound and mDNS registered. */
        STARTING,

        /** Serving Git over HTTP on the reported port. */
        RUNNING,

        /** Failed to start (message available in [RuntimeState.message]). */
        ERROR,
    }

    data class RuntimeState(
        val state: State = State.STOPPED,
        val port: Int = 0,
        val message: String? = null,
    )

    private const val MAX_EVENTS = 200

    private val _state = MutableStateFlow(RuntimeState())
    val state: StateFlow<RuntimeState> = _state.asStateFlow()

    private val _activeRequests = MutableStateFlow<List<GitActiveRequest>>(emptyList())
    val activeRequests: StateFlow<List<GitActiveRequest>> = _activeRequests.asStateFlow()

    private val _events = MutableStateFlow<List<GitServerEvent>>(emptyList())
    val events: StateFlow<List<GitServerEvent>> = _events.asStateFlow()

    /** Starts the Git server (user action; never automatic). */
    fun start(context: Context) = send(context, GitServerService.ACTION_START)

    /** Stops the Git server; every connection is dropped immediately. */
    fun stop(context: Context) = send(context, GitServerService.ACTION_STOP)

    private fun send(context: Context, action: String) {
        val intent = Intent(context, GitServerService::class.java).setAction(action)
        ContextCompat.startForegroundService(context, intent)
    }

    // ------------------------------------------------------------------
    // Producer side (called by GitServerService)
    // ------------------------------------------------------------------

    fun publishState(state: RuntimeState) {
        _state.value = state
    }

    fun publishEvent(event: GitServerEvent) {
        _events.value = (listOf(event) + _events.value).take(MAX_EVENTS)
        // Cheap way to keep "connected devices" fresh: ask the engine for
        // its in-flight operations on every lifecycle event.
        _activeRequests.value = GitServerService.instance?.activeRequests().orEmpty()
    }

    fun publishActiveRequests(requests: List<GitActiveRequest>) {
        _activeRequests.value = requests
    }
}
