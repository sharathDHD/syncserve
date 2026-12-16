package io.syncserve.app.service

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Launches and supervises the native Syncthing engine shipped as
 * `libsyncthingnative.so` inside the APK. This is the Kotlin counterpart of
 * Syncthing-Fork's `SyncthingRunnable`.
 *
 * The engine is an unmodified Go binary from the Syncthing project; it is
 * executed as a child process and controlled exclusively through its REST
 * API. No engine source code lives in this repository.
 */
class EngineProcess(private val context: Context) {

    private var process: Process? = null

    /** The bundled engine binary, if present in the APK's native libraries. */
    val binaryFile: File?
        get() = File(context.applicationInfo.nativeLibraryDir, BINARY_NAME)
            .takeIf { it.exists() }

    val isRunning: Boolean
        get() = process?.isAlive == true

    /**
     * Runs `syncthing generate` once so the engine creates its default
     * config.xml, including a random GUI API key that we parse out later
     * (see [io.syncserve.app.util.ConfigXml]).
     */
    fun generateConfig(homeDir: File): Boolean {
        val binary = binaryFile ?: run {
            Log.w(TAG, "Engine binary missing - cannot generate config")
            return false
        }
        return try {
            val generateProcess = ProcessBuilder(
                binary.absolutePath, "generate", "--home", homeDir.absolutePath
            ).redirectErrorStream(true).start()
            if (!generateProcess.waitFor(GENERATE_TIMEOUT_S, TimeUnit.SECONDS)) {
                // A wedged engine must never hang service startup forever.
                generateProcess.destroyForcibly()
                runCatching { generateProcess.waitFor() }
                Log.e(TAG, "Config generation timed out after ${GENERATE_TIMEOUT_S}s")
                return false
            }
            // Read only after the bounded wait: `generate` output is tiny
            // (a couple of lines), so it always fits the OS pipe buffer and
            // reading before waitFor could block past the timeout forever.
            val output = generateProcess.inputStream.bufferedReader().use { it.readText() }
            if (output.isNotBlank()) Log.i(TAG, "[engine-generate] $output")
            generateProcess.exitValue() == 0
        } catch (e: Exception) {
            Log.e(TAG, "Config generation failed", e)
            false
        }
    }

    /**
     * Starts the engine as a child process. Its REST API becomes available
     * a few seconds later; poll [RestApi.health] until then.
     *
     * Syncthing 2.x removed the legacy top-level flags (`-home`, `-no-browser`,
     * ...); the engine is now started through the `serve` subcommand:
     * `libsyncthingnative.so serve --home <dir> --no-browser --no-restart
     * --no-upgrade`.
     *
     * @param onExit invoked with the engine's exit code when the process ends.
     */
    fun start(homeDir: File, onExit: (Int) -> Unit) {
        check(!isRunning) { "Engine is already running" }
        val binary = binaryFile ?: error(
            "Engine binary libsyncthingnative.so not found. " +
                "See the README section 'Bundling the engine' for instructions."
        )

        val engine = ProcessBuilder(
            binary.absolutePath,
            "serve",
            "--home", homeDir.absolutePath,
            "--no-browser",
            "--no-restart",
            "--no-upgrade"
        )
            .apply {
                environment()["HOME"] = homeDir.absolutePath
                environment()["STNOBROWSER"] = "1"
                environment()["STNOUPGRADE"] = "1"
            }
            .redirectErrorStream(true)
            .start()

        process = engine

        thread(name = THREAD_LOG) {
            try {
                BufferedReader(InputStreamReader(engine.inputStream)).useLines { lines ->
                    lines.forEach { line -> Log.i(TAG, "[engine] $line") }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Engine log stream closed: ${e.message}")
            }
        }

        thread(name = THREAD_EXIT) {
            val exitCode = engine.waitFor()
            runCatching { engine.inputStream.close() }
            onExit(exitCode)
        }
    }

    /** Politely terminates the engine (SIGTERM) and, if needed, kills it. */
    fun stop() {
        val engine = process ?: return
        runCatching {
            if (engine.isAlive) {
                engine.destroy()
                if (!engine.waitFor(TERMINATION_TIMEOUT_S, TimeUnit.SECONDS)) {
                    engine.destroyForcibly()
                    // Bounded even in the pathological case where the kernel
                    // refuses to reap the child; we do not want to block the
                    // service shutdown path forever.
                    runCatching { engine.waitFor(TERMINATION_TIMEOUT_S, TimeUnit.SECONDS) }
                }
            }
        }
    }

    companion object {
        private const val TAG = "EngineProcess"
        private const val BINARY_NAME = "libsyncthingnative.so"
        private const val THREAD_LOG = "syncserve-engine-log"
        private const val THREAD_EXIT = "syncserve-engine-exit"
        private const val TERMINATION_TIMEOUT_S = 5L

        /** Upper bound for the one-shot `generate` run on first start. */
        private const val GENERATE_TIMEOUT_S = 30L
    }
}
