package io.syncserve.app.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** `GET /rest/system/connections` */
@Serializable
data class Connections(
    val connections: Map<String, Connection> = emptyMap(),
    val total: Connection = Connection(),
)

@Serializable
data class Connection(
    val at: String? = null,
    val inBytesTotal: Long = 0,
    val outBytesTotal: Long = 0,
    val connected: Boolean = false,
    val paused: Boolean = false,
    val address: String? = null,
    val clientVersion: String? = null,
    val isLocal: Boolean? = null,
    val type: String? = null,
)

/** `GET /rest/system/status` */
@Serializable
data class SystemStatus(
    val myID: String = "",
    val uptime: Long = 0,
    val alloc: Long = 0,
    val sys: Long = 0,
    val goroutines: Int = 0,
)

/** `GET /rest/system/version` */
@Serializable
data class SystemVersion(
    val version: String = "",
    val longVersion: String = "",
    val os: String = "",
)

/**
 * `GET /rest/events` entry. `data` is kept as raw JSON because its shape
 * varies per event type; handlers pick the fields they need.
 */
@Serializable
data class Event(
    val id: Long = 0,
    val globalID: Long = 0,
    val time: String? = null,
    val type: String = "",
    val data: JsonObject = JsonObject(emptyMap()),
)
