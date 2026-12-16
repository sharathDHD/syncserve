package io.syncserve.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.syncserve.app.R
import io.syncserve.app.core.DashboardSnapshot
import io.syncserve.app.model.Device
import io.syncserve.app.util.Util

@Composable
fun DevicesScreen(
    snapshot: DashboardSnapshot,
    onTogglePaused: (deviceId: String, paused: Boolean) -> Unit,
) {
    val myId = snapshot.myId
    val devices = snapshot.config?.devices.orEmpty()
        .filter { it.deviceID != myId }
    if (devices.isEmpty()) {
        EmptyState(text = stringResource(R.string.devices_empty))
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(devices, key = { it.deviceID }) { device ->
            DeviceCard(
                device = device,
                connected = snapshot.connections?.connections
                    ?.get(device.deviceID)?.connected == true,
                onTogglePaused = onTogglePaused,
            )
        }
    }
}

@Composable
private fun DeviceCard(
    device: Device,
    connected: Boolean,
    onTogglePaused: (String, Boolean) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(12.dp)
                            .background(
                                if (connected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                                CircleShape,
                            )
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = device.name.ifBlank { Util.shortDeviceId(device.deviceID) },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Text(
                    text = stringResource(
                        if (connected) R.string.device_connected
                        else R.string.device_disconnected
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                text = device.deviceID,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (device.paused) stringResource(R.string.folder_paused) else "",
                    style = MaterialTheme.typography.bodySmall,
                )
                Switch(
                    checked = !device.paused,
                    onCheckedChange = { checked -> onTogglePaused(device.deviceID, !checked) },
                )
            }
        }
    }
}
