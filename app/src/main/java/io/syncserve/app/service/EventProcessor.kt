package io.syncserve.app.service

import android.util.Log
import io.syncserve.app.data.AppConfig
import io.syncserve.app.model.Event
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Long-polls the engine's /rest/events endpoint and forwards every event
 * to a handler, remembering the last seen event id across restarts.
 * Counterpart of Syncthing-Fork's EventProcessor.
 */
class EventProcessor(
    private val api: RestApi,
    private val appConfig: AppConfig,
) {

    private var job: Job? = null

    fun start(scope: CoroutineScope, onEvent: (Event) -> Unit) {
        stop()
        job = scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    val events = api.events(appConfig.lastEventId)
                    if (events == null) {
                        // Engine not reachable (yet) - back off briefly.
                        delay(ERROR_BACKOFF_MS)
                        continue
                    }
                    if (events.isNotEmpty()) {
                        appConfig.lastEventId = events.last().id
                        events.forEach { event ->
                            runCatching { onEvent(event) }
                                .onFailure {
                                    Log.w(TAG, "Event handler failed for ${event.type}", it)
                                }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "Event poll failed: ${e.message}")
                    delay(ERROR_BACKOFF_MS)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    companion object {
        private const val TAG = "EventProcessor"
        private const val ERROR_BACKOFF_MS = 5_000L
    }
}
