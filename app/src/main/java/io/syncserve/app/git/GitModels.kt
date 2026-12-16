package io.syncserve.app.git

/**
 * Pure data model shared by the Git server engine, the repository store
 * and the UI. No Android imports here: everything in this file is plain
 * Kotlin so the server logic can also run and be tested on the desktop JVM.
 */

/** Summary of one bare repository hosted by SyncServe. */
data class GitRepoInfo(
    val name: String,
    val description: String,
    /** Branch HEAD points at, e.g. "main". Null for an empty repo. */
    val defaultBranch: String?,
    /** Local branch names, sorted. */
    val branches: List<String>,
    val lastCommitShortId: String?,
    /** First line of the latest commit message. */
    val lastCommitMessage: String?,
    /** Epoch milliseconds of the latest commit. */
    val lastCommitTime: Long?,
    val lastCommitAuthor: String?,
    /** On-disk size of the bare repository, bytes. */
    val sizeBytes: Long,
)

/** One entry of a repository's recent history. */
data class GitCommitInfo(
    val shortId: String,
    val author: String,
    val time: Long,
    val message: String,
)

/** A Git operation currently being served (proxy for a "connected device"). */
data class GitActiveRequest(
    val id: Long,
    val address: String,
    val userAgent: String?,
    val startedAt: Long,
    /** fetch | push */
    val phase: String,
    val repository: String?,
)

/** Everything the activity monitor needs, in one append-friendly shape. */
sealed interface GitServerEvent {
    val timestamp: Long

    data class ServerStarted(
        val port: Int,
        override val timestamp: Long = System.currentTimeMillis(),
    ) : GitServerEvent

    data class ServerStopped(
        val reason: String? = null,
        override val timestamp: Long = System.currentTimeMillis(),
    ) : GitServerEvent

    data class RequestStarted(
        val request: GitActiveRequest,
        override val timestamp: Long = System.currentTimeMillis(),
    ) : GitServerEvent

    data class RequestFinished(
        val request: GitActiveRequest,
        override val timestamp: Long = System.currentTimeMillis(),
    ) : GitServerEvent

    data class FetchCompleted(
        val repository: String,
        val address: String,
        val bytesIn: Long,
        val bytesOut: Long,
        val durationMs: Long,
        override val timestamp: Long = System.currentTimeMillis(),
    ) : GitServerEvent

    data class PushCompleted(
        val repository: String,
        val address: String,
        val bytesIn: Long,
        val bytesOut: Long,
        val durationMs: Long,
        val refsUpdated: Int,
        val refsDeleted: Int,
        val refsRejected: Int,
        override val timestamp: Long = System.currentTimeMillis(),
    ) : GitServerEvent

    data class TransferFailed(
        val repository: String,
        val address: String,
        val phase: String,
        val message: String,
        override val timestamp: Long = System.currentTimeMillis(),
    ) : GitServerEvent

    data class AuthFailed(
        val address: String,
        val userAgent: String?,
        override val timestamp: Long = System.currentTimeMillis(),
    ) : GitServerEvent

    data class ServerError(
        val message: String,
        override val timestamp: Long = System.currentTimeMillis(),
    ) : GitServerEvent
}
