package io.syncserve.app.core

import io.syncserve.app.model.Config
import io.syncserve.app.model.Connections
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live snapshot of engine data, polled from the REST API by the service
 * and collected by the Compose UI. Plays the role Syncthing-Fork fills
 * with its RestApi caches + LocalBroadcast updates.
 */
data class DashboardSnapshot(
    val myId: String? = null,
    val version: String? = null,
    val uptime: Long = 0,
    val config: Config? = null,
    val connections: Connections? = null,
    val lastUpdated: Long = 0,
)

object EngineStats {

    private val _snapshot = MutableStateFlow(DashboardSnapshot())
    val snapshot: StateFlow<DashboardSnapshot> = _snapshot.asStateFlow()

    fun publish(newSnapshot: DashboardSnapshot) {
        _snapshot.value = newSnapshot
    }
}
