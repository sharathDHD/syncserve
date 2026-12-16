package io.syncserve.app.git

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import java.io.File
import java.io.IOException

/**
 * Owns the directory of bare Git repositories that SyncServe serves
 * ("app-managed storage"). All operations are pure Kotlin/JGit - no
 * Android imports - so the whole store can be unit-tested on the desktop.
 *
 * Repository layout on disk:
 * ```
 * <root>/
 *   myrepo/            <- bare repository (the folder IS the git dir)
 *     HEAD, config, description, objects/, refs/ ...
 * ```
 *
 * Names are restricted to `[A-Za-z0-9][A-Za-z0-9._-]*`; because "/" is not
 * a legal name character and names cannot start with a dot, path traversal
 * out of [root] is impossible.
 */
class RepositoryStore(val root: File) {

    init {
        root.mkdirs()
    }

    // ------------------------------------------------------------------
    // Naming
    // ------------------------------------------------------------------

    /** Whether [name] is a syntactically valid repository name. */
    fun isValidName(name: String): Boolean = NAME_REGEX.matches(name)

    /** Normalizes a client-supplied name: strips an optional ".git" suffix. */
    fun normalize(name: String): String = name.removeSuffix(DOT_GIT)

    fun exists(name: String): Boolean =
        isValidName(name) && File(root, name).isDirectory && File(root, "$name/HEAD").isFile

    /** Repository directory, or null if the name is invalid. */
    fun directory(name: String): File? =
        if (isValidName(name)) File(root, name) else null

    // ------------------------------------------------------------------
    // Open / close
    // ------------------------------------------------------------------

    /**
     * Opens the bare repository [name]. The caller must close() it.
     * Returns null for unknown or unreadable repositories.
     */
    fun open(name: String): Repository? {
        if (!exists(name)) return null
        return try {
            FileRepositoryBuilder()
                .setGitDir(File(root, name))
                .setMustExist(true)
                .build()
        } catch (_: IOException) {
            null
        }
    }

    // ------------------------------------------------------------------
    // CRUD
    // ------------------------------------------------------------------

    /**
     * Creates a new empty bare repository with HEAD pointing at
     * [defaultBranch] ("main", like modern git).
     */
    fun create(name: String, description: String, defaultBranch: String = "main"): GitRepoInfo? {
        if (!isValidName(name) || exists(name)) return null
        val dir = File(root, name)
        return try {
            Git.init()
                .setDirectory(dir)
                .setBare(true)
                .setInitialBranch(defaultBranch)
                .call()
                .use { }
            if (description.isNotBlank()) {
                File(dir, "description").writeText(description)
            }
            summary(name)
        } catch (_: Exception) {
            dir.deleteRecursively()
            null
        }
    }

    /** Deletes a repository and everything in it. */
    fun delete(name: String): Boolean {
        val dir = directory(name) ?: return false
        if (!dir.isDirectory || !File(dir, "HEAD").isFile) return false
        return dir.deleteRecursively()
    }

    /**
     * Imports an existing remote repository as a bare mirror
     * (`git clone --bare`). Blocks until the clone finishes; callers are
     * expected to run this off the main thread.
     */
    fun importFromUrl(url: String, name: String): GitRepoInfo? {
        if (!isValidName(name) || exists(name)) return null
        val dir = File(root, name)
        return try {
            Git.cloneRepository()
                .setURI(url)
                .setDirectory(dir)
                .setBare(true)
                .setCloneAllBranches(true)
                .call()
                .use { }
            summary(name)
        } catch (_: Exception) {
            dir.deleteRecursively()
            null
        }
    }

    // ------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------

    /**
     * Lists all hosted repositories, sorted by name. A repository that
     * cannot be read (corrupt layout) is skipped instead of breaking the
     * whole listing.
     */
    fun list(): List<GitRepoInfo> =
        root.listFiles { f: File -> f.isDirectory && File(f, "HEAD").isFile }
            .orEmpty()
            .mapNotNull { it.name.takeIf { n -> isValidName(n) } }
            .mapNotNull { name -> runCatching { summary(name) }.getOrNull() }
            .sortedBy { it.name.lowercase() }

    /** Full summary of one repository, or null when it does not exist. */
    fun summary(name: String): GitRepoInfo? = open(name)?.use { repo ->
        GitRepoInfo(
            name = name,
            description = readDescription(repo),
            defaultBranch = repo.branch,
            branches = branchNames(repo),
            lastCommitShortId = null,
            lastCommitMessage = null,
            lastCommitTime = null,
            lastCommitAuthor = null,
            sizeBytes = directorySize(repo.directory),
        ).let { base ->
            val last = lastCommit(repo, repo.resolve(Constants.HEAD))
            base.copy(
                lastCommitShortId = last?.shortId,
                lastCommitMessage = last?.message,
                lastCommitTime = last?.time,
                lastCommitAuthor = last?.author,
            )
        }
    }

    /**
     * Recent commits of one branch (or HEAD), newest first, up to [limit].
     * Returns null when the repository or branch does not exist; an empty
     * list for an unborn branch.
     */
    fun commits(name: String, branch: String? = null, limit: Int = 20): List<GitCommitInfo>? {
        val repo = open(name) ?: return null
        return try {
            val id = if (branch == null) {
                repo.resolve(Constants.HEAD)
            } else {
                repo.resolve(Constants.R_HEADS + branch)
            } ?: return emptyList()
            RevWalk(repo).use { walk ->
                walk.markStart(walk.parseCommit(id))
                walk.iterator().asSequence()
                    .take(limit)
                    .map { it.toInfo() }
                    .toList()
            }
        } finally {
            repo.close()
        }
    }

    /** All branch names, sorted. */
    private fun branchNames(repo: Repository): List<String> =
        repo.refDatabase.getRefsByPrefix(Constants.R_HEADS)
            .map { it.name.removePrefix(Constants.R_HEADS) }
            .sorted()

    /** Latest commit reachable from [id], or null (e.g. unborn HEAD). */
    private fun lastCommit(repo: Repository, id: ObjectId?): GitCommitInfo? {
        if (id == null) return null
        return try {
            RevWalk(repo).use { walk -> walk.parseCommit(id).toInfo() }
        } catch (_: IOException) {
            null
        }
    }

    private fun RevCommit.toInfo() = GitCommitInfo(
        shortId = abbreviate(SHORT_ID_LENGTH).name(),
        author = authorIdent.name,
        time = commitTime * 1000L,
        message = shortMessage,
    )

    private fun readDescription(repo: Repository): String {
        val file = File(repo.directory, "description")
        if (!file.isFile) return ""
        return runCatching { file.readText().trim() }.getOrDefault("")
    }

    /** Recursive size of a directory, in bytes. */
    private fun directorySize(dir: File): Long {
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(dir)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) stack.addLast(child) else total += child.length()
            }
        }
        return total
    }

    companion object {
        /**
         * Repository names must start with an alphanumeric character and may
         * then contain letters, digits, '.', '_' and '-'. No '/' (so no
         * traversal) and no leading '.' (so no "..", no ".git").
         */
        private val NAME_REGEX = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
        private const val DOT_GIT = ".git"
        private const val SHORT_ID_LENGTH = 7
    }
}
