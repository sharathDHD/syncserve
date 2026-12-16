package io.syncserve.app.git

import fi.iki.elonen.NanoHTTPD
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.transport.PacketLineOut
import org.eclipse.jgit.transport.PostReceiveHook
import org.eclipse.jgit.transport.ReceiveCommand
import org.eclipse.jgit.transport.ReceivePack
import org.eclipse.jgit.transport.RefAdvertiser
import org.eclipse.jgit.transport.UploadPack
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream

/**
 * Embedded Git smart-HTTP server: the engine behind "SyncServe as a private
 * Git host".
 *
 * Any standard git client can clone, fetch and push bare repositories stored
 * by [RepositoryStore]:
 *
 *     git clone http://x:<token>@192.168.1.4:8920/notes.git
 *
 * Design notes:
 *  - Pure JVM (no Android imports) so the whole server can be compiled and
 *    smoke-tested on a desktop with a real `git` client via
 *    scripts/git/verify-server.sh.
 *  - Every request must present the pairing token as HTTP Basic auth
 *    (any username; the password is the token). The token is read through
 *    [tokenProvider] on every request so it can be rotated at runtime.
 *  - Transfers stream through pipes so large repositories do not buffer
 *    entirely in memory.
 *  - All activity is reported through [onEvent] as [GitServerEvent]s, and
 *    in-flight operations are visible via [activeRequests].
 */
class GitSmartHttpServer(
    private val port: Int,
    private val store: RepositoryStore,
    private val tokenProvider: () -> String,
    private val onEvent: (GitServerEvent) -> Unit,
) {

    private var http: NanoHTTPD? = null
    private val active = ConcurrentHashMap<Long, GitActiveRequest>()
    private val requestIds = AtomicLong(0)
    private val packExecutor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "syncserve-git-pack").apply { isDaemon = true }
    }

    /** The port actually bound (differs from [port] when port 0 was given). */
    var listeningPort: Int = 0
        private set

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    fun startServer() {
        check(http == null) { "server already started" }
        val handler = object : NanoHTTPD("0.0.0.0", port) {
            override fun serve(session: IHTTPSession): Response =
                this@GitSmartHttpServer.handle(session)
        }
        handler.start(NANO_HTTP_TIMEOUT_MS, false)
        http = handler
        listeningPort = handler.listeningPort
        onEvent(GitServerEvent.ServerStarted(listeningPort))
    }

    fun stopServer(reason: String? = null) {
        val handler = http ?: return
        http = null
        active.clear()
        runCatching { handler.stop() }
        packExecutor.shutdown()
        runCatching {
            packExecutor.awaitTermination(2, TimeUnit.SECONDS)
        }
        onEvent(GitServerEvent.ServerStopped(reason))
    }

    /** Git operations currently in flight, oldest first. */
    fun activeRequests(): List<GitActiveRequest> =
        active.values.sortedBy { it.startedAt }

    // ------------------------------------------------------------------
    // Routing
    // ------------------------------------------------------------------

    private fun handle(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val path = session.uri.trimEnd('/')
        val method = session.method

        // Unauthenticated health probe (used by verify-server.sh).
        if (path == "/api/ping" && method == NanoHTTPD.Method.GET) {
            return text(NanoHTTPD.Response.Status.OK, "pong")
        }

        if (!authorized(session)) {
            onEvent(
                GitServerEvent.AuthFailed(
                    address = session.remoteIpAddress ?: "unknown",
                    userAgent = session.headers["user-agent"],
                )
            )
            return unauthorized()
        }

        val segments = path.trimStart('/').split('/')
        if (segments.size < 2) {
            return text(NanoHTTPD.Response.Status.NOT_FOUND, "not found\n")
        }
        val repoName = store.normalize(
            try {
                URLDecoder.decode(segments[0], "UTF-8")
            } catch (_: Exception) {
                segments[0]
            }
        )
        val gitPath = segments.subList(1, segments.size).joinToString("/")

        return when {
            gitPath == "info/refs" && method == NanoHTTPD.Method.GET ->
                infoRefs(session, repoName)

            gitPath == "git-upload-pack" && method == NanoHTTPD.Method.POST ->
                rpc(session, repoName, isReceive = false)

            gitPath == "git-receive-pack" && method == NanoHTTPD.Method.POST ->
                rpc(session, repoName, isReceive = true)

            else -> text(NanoHTTPD.Response.Status.NOT_FOUND, "not found: $path\n")
        }
    }

    // ------------------------------------------------------------------
    // info/refs (v0 ref advertisement)
    // ------------------------------------------------------------------

    private fun infoRefs(
        session: NanoHTTPD.IHTTPSession,
        repoName: String,
    ): NanoHTTPD.Response {
        val service = session.parameters["service"]?.firstOrNull()
            ?: return text(NanoHTTPD.Response.Status.BAD_REQUEST, "missing 'service' parameter\n")
        if (service != "git-upload-pack" && service != "git-receive-pack") {
            return text(NanoHTTPD.Response.Status.BAD_REQUEST, "unknown service: $service\n")
        }

        val repo = store.open(repoName)
            ?: return text(NanoHTTPD.Response.Status.NOT_FOUND, "repository not found: $repoName\n")

        return try {
            val body = ByteArrayOutputStream()
            val pckOut = PacketLineOut(body)
            val adv = RefAdvertiser.PacketLineOutRefAdvertiser(pckOut)

            // Smart HTTP v0 preamble: "# service=..." pkt-line, then flush.
            pckOut.writeString("# service=$service\n")
            pckOut.end()

            // Note: we always speak protocol v0. The v2 negotiation needs
            // extraParameters propagated into the POST handler as well; v0
            // is the safe universally-supported choice.
            if (service == "git-receive-pack") {
                val rp = ReceivePack(repo)
                rp.setBiDirectionalPipe(false)
                rp.sendAdvertisedRefs(adv)
            } else {
                val up = UploadPack(repo)
                up.setBiDirectionalPipe(false)
                up.sendAdvertisedRefs(adv)
            }

            val mime =
                if (service == "git-receive-pack") {
                    "application/x-git-receive-pack-advertisement"
                } else {
                    "application/x-git-upload-pack-advertisement"
                }
            val bytes = body.toByteArray()
            NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.OK, mime,
                ByteArrayInputStream(bytes), bytes.size.toLong(),
            ).apply { noCache() }
        } finally {
            repo.close()
        }
    }

    // ------------------------------------------------------------------
    // git-upload-pack / git-receive-pack (stateless-rpc POST)
    // ------------------------------------------------------------------

    private fun rpc(
        session: NanoHTTPD.IHTTPSession,
        repoName: String,
        isReceive: Boolean,
    ): NanoHTTPD.Response {
        val repo = store.open(repoName)
            ?: return text(NanoHTTPD.Response.Status.NOT_FOUND, "repository not found: $repoName\n")

        val requestId = requestIds.incrementAndGet()
        val clientAddress = session.remoteIpAddress ?: "unknown"
        val userAgent = session.headers["user-agent"]
        val phase = if (isReceive) "push" else "fetch"
        val request = GitActiveRequest(
            id = requestId,
            address = clientAddress,
            userAgent = userAgent,
            startedAt = System.currentTimeMillis(),
            phase = phase,
            repository = repoName,
        )
        active[requestId] = request
        onEvent(GitServerEvent.RequestStarted(request))

        // Buffer the request body so the pack thread owns a stable copy
        // (NanoHTTPD's session stream is tied to the connection thread).
        val contentLength = session.headers["content-length"]?.toLongOrNull() ?: -1L
        val rawBody = readAll(session.inputStream, contentLength, session.headers["content-encoding"])
        val bodyIn = rawBody.inputStream()
        val pipedIn = PipedInputStream(PIPE_BUFFER_BYTES)
        val pipedOut = PipedOutputStream(pipedIn)
        val startedAt = System.currentTimeMillis()

        packExecutor.execute {
            var bytesOut = 0L
            var updated = 0
            var deleted = 0
            var rejected = 0
            var errorMessage: String? = null
            try {
                if (isReceive) {
                    val counting = CountingOutputStream(pipedOut)
                    val rp = ReceivePack(repo)
                    rp.setBiDirectionalPipe(false)
                    rp.setPostReceiveHook(object : PostReceiveHook {
                        override fun onPostReceive(
                            rp: ReceivePack,
                            commands: Collection<ReceiveCommand>,
                        ) {
                            for (cmd in commands) {
                                when (cmd.result) {
                                    ReceiveCommand.Result.OK -> when (cmd.type) {
                                        ReceiveCommand.Type.DELETE -> deleted++
                                        else -> updated++
                                    }
                                    ReceiveCommand.Result.REJECTED_OTHER_REASON,
                                    ReceiveCommand.Result.REJECTED_NONFASTFORWARD,
                                    ReceiveCommand.Result.REJECTED_NODELETE,
                                    ReceiveCommand.Result.REJECTED_MISSING_OBJECT,
                                    -> rejected++
                                    else -> {}
                                }
                            }
                        }
                    })
                    rp.receive(bodyIn, counting, null)
                    bytesOut = counting.count
                } else {
                    val counting = CountingOutputStream(pipedOut)
                    val up = UploadPack(repo)
                    up.setBiDirectionalPipe(false)
                    up.upload(bodyIn, counting, null)
                    bytesOut = counting.count
                }
                pipedOut.flush()
            } catch (e: Exception) {
                errorMessage = e.message ?: e.javaClass.simpleName
            } finally {
                closeQuietly(repo)
                runCatching { bodyIn.close() }
                runCatching { pipedOut.close() }
                active.remove(requestId)
                val duration = System.currentTimeMillis() - startedAt
                val finished = request.copy(startedAt = request.startedAt) // stable copy
                onEvent(GitServerEvent.RequestFinished(finished))
                if (errorMessage == null) {
                    if (isReceive) {
                        onEvent(
                            GitServerEvent.PushCompleted(
                                repository = repoName,
                                address = clientAddress,
                                bytesIn = 0,
                                bytesOut = bytesOut,
                                durationMs = duration,
                                refsUpdated = updated,
                                refsDeleted = deleted,
                                refsRejected = rejected,
                            )
                        )
                    } else {
                        onEvent(
                            GitServerEvent.FetchCompleted(
                                repository = repoName,
                                address = clientAddress,
                                bytesIn = 0,
                                bytesOut = bytesOut,
                                durationMs = duration,
                            )
                        )
                    }
                } else {
                    onEvent(
                        GitServerEvent.TransferFailed(
                            repository = repoName,
                            address = clientAddress,
                            phase = phase,
                            message = errorMessage ?: "unknown error",
                        )
                    )
                }
            }
        }

        val mime =
            if (isReceive) {
                "application/x-git-receive-pack-result"
            } else {
                "application/x-git-upload-pack-result"
            }
        return NanoHTTPD.newChunkedResponse(
            NanoHTTPD.Response.Status.OK, mime, pipedIn,
        ).apply { noCache() }
    }

    // ------------------------------------------------------------------
    // Auth & helpers
    // ------------------------------------------------------------------

    private fun authorized(session: NanoHTTPD.IHTTPSession): Boolean {
        val header = session.headers["authorization"] ?: return false
        if (!header.startsWith("Basic ", ignoreCase = true)) return false
        val decoded = try {
            String(
                Base64.getDecoder().decode(header.substring(6).trim()),
                StandardCharsets.UTF_8,
            )
        } catch (_: IllegalArgumentException) {
            return false
        }
        val idx = decoded.indexOf(':')
        if (idx < 0) return false
        val user = decoded.substring(0, idx)
        val pass = decoded.substring(idx + 1)
        val token = tokenProvider()
        // Accept the token as the password (canonical clone URL format
        // http://x:<token>@host/...) or as the username (http://<token>@host/...
        // after git's password prompt).
        return constantTimeEquals(pass, token) || constantTimeEquals(user, token)
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var result = 0
        for (i in a.indices) result = result or (a[i].code xor b[i].code)
        return result == 0
    }

    /**
     * Reads exactly [contentLength] bytes (or, when unknown, until EOF)
     * from the raw session stream, decompressing gzip when requested.
     * Returns the body as a ByteArray so the pack thread gets a stable
     * snapshot independent of the connection thread.
     */
    private fun readAll(
        raw: InputStream,
        contentLength: Long,
        contentEncoding: String?,
    ): ByteArray {
        val encoding = contentEncoding?.lowercase(Locale.ROOT)
        val source: InputStream =
            if (encoding == "gzip" || encoding == "x-gzip") GZIPInputStream(raw) else raw
        val out = ByteArrayOutputStream(
            if (contentLength in 0..Int.MAX_VALUE) contentLength.toInt() else 8192
        )
        if (contentLength > 0) {
            var remaining = contentLength
            val buf = ByteArray(8192)
            while (remaining > 0) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = source.read(buf, 0, toRead)
                if (n < 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
        } else {
            val buf = ByteArray(8192)
            while (true) {
                val n = source.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_BUFFERED_BODY) break
            }
        }
        return out.toByteArray()
    }

    private fun unauthorized(): NanoHTTPD.Response =
        NanoHTTPD.newFixedLengthResponse(
            NanoHTTPD.Response.Status.UNAUTHORIZED,
            "text/plain; charset=utf-8",
            "unauthorized\n",
        ).apply {
            addHeader("WWW-Authenticate", "Basic realm=\"SyncServe Git\"")
        }

    private fun text(status: NanoHTTPD.Response.Status, body: String): NanoHTTPD.Response =
        NanoHTTPD.newFixedLengthResponse(status, "text/plain; charset=utf-8", body)

    private fun NanoHTTPD.Response.noCache() {
        addHeader("Cache-Control", "no-cache, max-age=0, must-revalidate")
        addHeader("Expires", "Fri, 01 Jan 1980 00:00:00 GMT")
        addHeader("Pragma", "no-cache")
    }

    /** Counts bytes written so push/fetch events can report volume. */
    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            count += len
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }

    companion object {
        private const val NANO_HTTP_TIMEOUT_MS = 5000
        private const val PIPE_BUFFER_BYTES = 64 * 1024

        /** Hard cap for request bodies without a Content-Length header. */
        private const val MAX_BUFFERED_BODY = 256 * 1024 * 1024
    }
}

/** Closes a JGit repository, ignoring errors (e.g. double close). */
internal fun closeQuietly(repo: Repository) {
    runCatching { repo.close() }
}
