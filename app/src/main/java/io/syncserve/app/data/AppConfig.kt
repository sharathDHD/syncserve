package io.syncserve.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Small settings store persisted in SharedPreferences and mirrored as
 * [StateFlow]s so Compose can react to changes. Plays the role of
 * Syncthing-Fork's AppPrefs.
 */
class AppConfig(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** Engine-related run conditions configurable from the settings screen. */
    data class RunConditions(
        val startOnBoot: Boolean = true,
        val chargingOnly: Boolean = false,
        val unmeteredOnly: Boolean = false,
    )

    private val _runConditions = MutableStateFlow(loadRunConditions())
    val runConditions: StateFlow<RunConditions> = _runConditions.asStateFlow()

    fun updateRunConditions(update: (RunConditions) -> RunConditions) {
        val next = update(_runConditions.value)
        _runConditions.value = next
        prefs.edit()
            .putBoolean(PREF_START_ON_BOOT, next.startOnBoot)
            .putBoolean(PREF_CHARGING_ONLY, next.chargingOnly)
            .putBoolean(PREF_UNMETERED_ONLY, next.unmeteredOnly)
            .apply()
    }

    private fun loadRunConditions(): RunConditions = RunConditions(
        startOnBoot = prefs.getBoolean(PREF_START_ON_BOOT, true),
        chargingOnly = prefs.getBoolean(PREF_CHARGING_ONLY, false),
        unmeteredOnly = prefs.getBoolean(PREF_UNMETERED_ONLY, false),
    )

    /** API key of the local Syncthing engine, discovered on first start. */
    var apiKey: String?
        get() = prefs.getString(PREF_API_KEY, null)
        set(value) = prefs.edit().putString(PREF_API_KEY, value).apply()

    /** Highest event id seen by the EventProcessor; survives restarts. */
    var lastEventId: Long
        get() = prefs.getLong(PREF_LAST_EVENT_ID, 0)
        set(value) = prefs.edit().putLong(PREF_LAST_EVENT_ID, value).apply()

    // ------------------------------------------------------------------
    // Git hosting
    // ------------------------------------------------------------------

    /** Port the embedded Git server listens on. */
    var gitPort: Int
        get() = prefs.getInt(PREF_GIT_PORT, DEFAULT_GIT_PORT)
        set(value) = prefs.edit().putInt(PREF_GIT_PORT, value).apply()

    /**
     * Pairing token for the Git server; generated once, shown via the
     * pairing QR code. Regenerating revokes every previously shared URL.
     */
    val gitToken: String
        get() {
            prefs.getString(PREF_GIT_TOKEN, null)?.let { return it }
            val token = generateToken()
            prefs.edit().putString(PREF_GIT_TOKEN, token).apply()
            return token
        }

    fun regenerateGitToken() {
        prefs.edit().putString(PREF_GIT_TOKEN, generateToken()).apply()
    }

    private fun generateToken(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val FILE_NAME = "syncserve_prefs"
        private const val PREF_START_ON_BOOT = "start_on_boot"
        private const val PREF_CHARGING_ONLY = "run_on_charging_only"
        private const val PREF_UNMETERED_ONLY = "run_on_unmetered_only"
        private const val PREF_API_KEY = "engine_api_key"
        private const val PREF_LAST_EVENT_ID = "last_event_id"
        private const val PREF_GIT_PORT = "git_server_port"
        private const val PREF_GIT_TOKEN = "git_server_token"

        const val DEFAULT_GIT_PORT = 8920
        private const val TOKEN_BYTES = 16
    }
}
