package io.syncserve.app

import android.app.Application
import io.syncserve.app.git.GitRepositories
import io.syncserve.app.git.RepositoryStore
import io.syncserve.app.service.NotificationHandler
import java.io.File

/**
 * Application entry point. Creates the notification channels before any
 * component can post a notification, and owns the process-wide
 * [RepositoryStore] shared by the Git server and the UI.
 */
class SyncServeApp : Application() {

    /** Bare Git repositories hosted by the app (app-managed storage). */
    lateinit var repositories: RepositoryStore
        private set

    override fun onCreate() {
        super.onCreate()
        NotificationHandler.ensureChannels(this)
        repositories = RepositoryStore(File(filesDir, "git-repos"))
        GitRepositories.bind(repositories)
    }
}
