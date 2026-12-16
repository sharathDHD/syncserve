package io.syncserve.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import io.syncserve.app.core.EngineStateBus
import io.syncserve.app.core.ServiceState
import io.syncserve.app.service.SyncthingService
import io.syncserve.app.ui.SyncServeAppUi
import io.syncserve.app.ui.theme.SyncServeTheme

/**
 * Single-activity Compose host. All screens are composables; the engine
 * lives in [SyncthingService], not here, so syncing continues when the
 * activity is swiped away - just like Syncthing-Fork.
 */
class MainActivity : ComponentActivity() {

    /**
     * Modern permission flow: registered before onStart per the
     * ActivityResultContracts contract (the deprecated
     * ActivityCompat.requestPermissions must not be used anymore).
     */
    private val requestNotificationsPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* result unused */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermission()
        ensureEngineStarted()
        setContent {
            SyncServeTheme {
                SyncServeAppUi()
            }
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestNotificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** Starts the engine unless it is already running or was paused on purpose. */
    private fun ensureEngineStarted() {
        if (EngineStateBus.state.value == ServiceState.INIT ||
            EngineStateBus.state.value == ServiceState.ERROR
        ) {
            SyncthingService.start(this)
        }
    }
}
