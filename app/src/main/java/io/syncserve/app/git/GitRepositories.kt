package io.syncserve.app.git

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI-facing manager around [RepositoryStore]: exposes the repository
 * listing as a StateFlow, runs store operations on the IO dispatcher and
 * reports long-running imports through [busy] so screens can show
 * progress. Repository management never requires the server to run -
 * browsing, creating, importing and deleting work with sharing off.
 */
object GitRepositories {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var store: RepositoryStore? = null

    private val _repos = MutableStateFlow<List<GitRepoInfo>>(emptyList())
    val repos: StateFlow<List<GitRepoInfo>> = _repos.asStateFlow()

    /** Non-null while a long operation (import) is running. */
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    /** Binds the shared store once from the Application. */
    fun bind(repositoryStore: RepositoryStore) {
        if (store === repositoryStore) return
        store = repositoryStore
        refresh()
    }

    fun refresh() {
        val current = store ?: return
        scope.launch { _repos.value = current.list() }
    }

    /** Creates an empty bare repository; runs on IO. */
    fun create(name: String, description: String, onDone: (Boolean) -> Unit = {}) {
        val current = store ?: return
        scope.launch {
            val created = current.create(name, description)
            _repos.value = current.list()
            withContext(Dispatchers.Main) { onDone(created != null) }
        }
    }

    /**
     * Imports an existing remote as a bare mirror (`git clone --bare`).
     * Can take a while; [busy] reports "import:<name>" meanwhile.
     */
    fun importFromUrl(name: String, url: String, onDone: (Boolean) -> Unit = {}) {
        val current = store ?: return
        scope.launch {
            _busy.value = "import:$name"
            try {
                val imported = current.importFromUrl(url, name)
                _repos.value = current.list()
                withContext(Dispatchers.Main) { onDone(imported != null) }
            } finally {
                _busy.value = null
            }
        }
    }

    /** Deletes a repository and everything in it; runs on IO. */
    fun delete(name: String, onDone: () -> Unit = {}) {
        val current = store ?: return
        scope.launch {
            current.delete(name)
            _repos.value = current.list()
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    /** Recent commits of one repository, suspending; null when unknown. */
    suspend fun commits(name: String, branch: String? = null, limit: Int = 20): List<GitCommitInfo>? =
        withContext(Dispatchers.IO) {
            store?.commits(name, branch, limit)
        }

    /** Full summary of one repository, suspending. */
    suspend fun summary(name: String): GitRepoInfo? = withContext(Dispatchers.IO) {
        store?.summary(name)
    }

    /**
     * The clone URL a git client should use, e.g.
     * `http://x:TOKEN@192.168.1.4:8920/notes.git`. The token rides in the
     * password slot so git never prompts for credentials.
     */
    fun cloneUrl(host: String, port: Int, token: String, repoName: String): String =
        "http://x:$token@$host:$port/$repoName.git"

    /** The pairing base URL shown in the QR code. */
    fun pairingUrl(host: String, port: Int, token: String): String =
        "http://x:$token@$host:$port/"
}
