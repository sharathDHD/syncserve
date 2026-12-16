package io.syncserve.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.syncserve.app.R
import io.syncserve.app.core.DashboardSnapshot
import io.syncserve.app.core.ServiceState
import io.syncserve.app.util.Util

@Composable
fun DashboardScreen(
    state: ServiceState,
    snapshot: DashboardSnapshot,
    errorMessage: String?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StatusCard(state, errorMessage)
        DeviceIdCard(deviceId = snapshot.myId)
        EngineInfoCard(snapshot)
        ActionsRow(state, onStart, onStop, onRestart)
    }
}

@Composable
private fun StatusCard(state: ServiceState, errorMessage: String?) {
    val (labelRes, color) = when (state) {
        ServiceState.ACTIVE -> R.string.state_active to MaterialTheme.colorScheme.primary
        ServiceState.STARTING -> R.string.state_starting to MaterialTheme.colorScheme.tertiary
        ServiceState.ERROR -> R.string.state_error to MaterialTheme.colorScheme.error
        ServiceState.DISABLED, ServiceState.INIT ->
            R.string.state_disabled to MaterialTheme.colorScheme.outline
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .background(color, CircleShape)
                )
                Spacer(Modifier.width(12.dp))
                Text(stringResource(labelRes), style = MaterialTheme.typography.titleMedium)
            }
            if (errorMessage != null) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun DeviceIdCard(deviceId: String?) {
    val clipboard = LocalClipboardManager.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.dashboard_device_id),
                style = MaterialTheme.typography.titleMedium,
            )
            if (deviceId == null) {
                Text(
                    text = stringResource(R.string.state_starting),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            } else {
                Text(
                    text = deviceId,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 4.dp),
                )
                TextButton(
                    onClick = { clipboard.setText(AnnotatedString(deviceId)) }
                ) {
                    Text(stringResource(R.string.action_copy))
                }
            }
        }
    }
}

@Composable
private fun EngineInfoCard(snapshot: DashboardSnapshot) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.dashboard_engine),
                style = MaterialTheme.typography.titleMedium,
            )
            InfoRow(
                label = stringResource(R.string.dashboard_version),
                value = snapshot.version ?: "-",
            )
            InfoRow(
                label = stringResource(R.string.dashboard_uptime),
                value = Util.formatDuration(snapshot.uptime),
            )
            InfoRow(
                label = stringResource(R.string.tab_folders),
                value = (snapshot.config?.folders?.size ?: 0).toString(),
            )
            InfoRow(
                label = stringResource(R.string.tab_devices),
                value = snapshot.config?.devices.orEmpty()
                    .count { it.deviceID != snapshot.myId }.toString(),
            )
            snapshot.connections?.let { connections ->
                InfoRow(
                    label = stringResource(R.string.dashboard_downloaded),
                    value = Util.formatBytes(connections.total.inBytesTotal),
                )
                InfoRow(
                    label = stringResource(R.string.dashboard_uploaded),
                    value = Util.formatBytes(connections.total.outBytesTotal),
                )
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ActionsRow(
    state: ServiceState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = onStart,
            enabled = state == ServiceState.DISABLED || state == ServiceState.ERROR,
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Text(stringResource(R.string.action_start))
        }
        OutlinedButton(
            onClick = onRestart,
            enabled = state != ServiceState.STARTING,
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Filled.Refresh, contentDescription = null)
            Text(stringResource(R.string.action_restart))
        }
        OutlinedButton(
            onClick = onStop,
            enabled = state == ServiceState.ACTIVE || state == ServiceState.STARTING,
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Filled.Stop, contentDescription = null)
            Text(stringResource(R.string.action_stop))
        }
    }
}
