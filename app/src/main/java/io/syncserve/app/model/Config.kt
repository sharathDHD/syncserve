package io.syncserve.app.model

import kotlinx.serialization.Serializable

/**
 * Typed, read-friendly view of the engine's REST configuration
 * (`GET /rest/config`). Fields intentionally cover only what the UI shows;
 * unknown JSON keys are ignored on decode. Mutating calls in
 * [io.syncserve.app.service.RestApi] go through raw JSON patching so that
 * unknown fields are never dropped on write-back.
 */
@Serializable
data class Config(
    val folders: List<Folder> = emptyList(),
    val devices: List<Device> = emptyList(),
)

@Serializable
data class Folder(
    val id: String = "",
    val label: String = "",
    val path: String = "",
    /** sendreceive | sendonly | receiveonly */
    val type: String = "sendreceive",
    val paused: Boolean = false,
    val devices: List<SharedWithDevice> = emptyList(),
    val rescanIntervalS: Int = 3600,
)

@Serializable
data class SharedWithDevice(
    val deviceID: String = "",
    val introducedBy: String = "",
)

@Serializable
data class Device(
    val deviceID: String = "",
    val name: String = "",
    val addresses: List<String> = emptyList(),
    val paused: Boolean = false,
)
