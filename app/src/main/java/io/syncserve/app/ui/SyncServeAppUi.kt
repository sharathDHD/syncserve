package io.syncserve.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.syncserve.app.R
import io.syncserve.app.core.EngineStateBus
import io.syncserve.app.core.EngineStats
import io.syncserve.app.data.AppConfig
import io.syncserve.app.service.SyncthingService

private enum class Tab(
    @StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    DASHBOARD(R.string.tab_dashboard, Icons.Filled.Dashboard),
    FOLDERS(R.string.tab_folders, Icons.Filled.Folder),
    DEVICES(R.string.tab_devices, Icons.Filled.Devices),
    GIT(R.string.tab_git, Icons.Filled.Dns),
    SETTINGS(R.string.tab_settings, Icons.Filled.Settings),
}

/** Root composable: bottom navigation hosting the main screens. */
@Composable
fun SyncServeAppUi() {
    val context = LocalContext.current
    val engineState by EngineStateBus.state.collectAsState()
    val snapshot by EngineStats.snapshot.collectAsState()
    val appConfig = remember { AppConfig(context) }
    val runConditions by appConfig.runConditions.collectAsState()
    var selectedTab by rememberSaveable { mutableStateOf(0) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(stringResource(tab.labelRes)) },
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (Tab.entries[selectedTab]) {
                Tab.DASHBOARD -> DashboardScreen(
                    state = engineState,
                    snapshot = snapshot,
                    errorMessage = EngineStateBus.error.collectAsState().value,
                    onStart = { SyncthingService.start(context) },
                    onStop = { SyncthingService.stop(context) },
                    onRestart = { SyncthingService.restart(context) },
                )
                Tab.FOLDERS -> FoldersScreen(
                    snapshot = snapshot,
                    onTogglePaused = { folderId, paused ->
                        SyncthingService.instance?.setFolderPaused(folderId, paused)
                    },
                )
                Tab.DEVICES -> DevicesScreen(
                    snapshot = snapshot,
                    onTogglePaused = { deviceId, paused ->
                        SyncthingService.instance?.setDevicePaused(deviceId, paused)
                    },
                )
                Tab.GIT -> GitScreen()
                Tab.SETTINGS -> SettingsScreen(
                    conditions = runConditions,
                    onConditionsChange = { update ->
                        appConfig.updateRunConditions(update)
                        SyncthingService.instance?.reevaluateRunConditions()
                    },
                )
            }
        }
    }
}
