package io.syncserve.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.syncserve.app.data.AppConfig

/** Restarts the engine after boot when the user opted in. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!AppConfig(context).runConditions.value.startOnBoot) return
        SyncthingService.start(context)
    }
}
