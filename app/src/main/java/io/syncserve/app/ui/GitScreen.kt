package io.syncserve.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.syncserve.app.R
import io.syncserve.app.SyncServeApp
import io.syncserve.app.data.AppConfig
import io.syncserve.app.git.GitActiveRequest
import io.syncserve.app.git.GitRepoInfo
import io.syncserve.app.git.GitRepositories
import io.syncserve.app.git.GitServerController
import io.syncserve.app.git.GitServerEvent
import io.syncserve.app.git.Qr
import io.syncserve.app.git.RepositoryStore
import io.syncserve.app.util.Util
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/** Number of events rendered in the activity monitor. */
private const val EVENTS_SHOWN = 30

/**
 * The Git tab: everything "SyncServe as a private Git host" needs.
 *
 * Three sections, all user-driven:
 *  - Sharing: start/stop the embedded smart HTTP server on demand; it
n *    never starts by itself. While running, shows the pairing URL and QR.
 *  - Repositories: create, import, browse and delete bare repositories.
 *  - Activity: in-flight operations and the event log (fetches, pushes,
 *    rejected clients).
 */
@Composable
fun GitScreen() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val runtime by GitServerController.state.collectAsState()
    val activeRequests by GitServerController.activeRequests.collectAsState()
    val events by GitServerController.events.collectAsState()
    val repos by GitRepositories.repos.collectAsState()
    val busy by GitRepositories.busy.collectAsState()

    val appConfig = remember { AppConfig(context) }
    val store = remember { (context.applicationContext as SyncServeApp).repositories }

    // One-tick-per-second clock so in-flight operation durations update.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    // Refresh the listing every time the tab opens; repository management
    // works with sharing off, so this is not tied to the server state.
    LaunchedEffect(Unit) { GitRepositories.refresh() }

    val running = runtime.state == GitServerController.State.RUNNING
    val host = remember(runtime.state) { Util.localIpv4Address() }
    val port = if (runtime.port != 0) runtime.port else appConfig.gitPort
    val token = appConfig.gitToken
    val pairingUrl = host?.let { GitRepositories.pairingUrl(it, port, token) }

    var showQr by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    var confirmRegenerate by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader(stringResource(R.string.git_section_sharing))
        SharingCard(
            runtime = runtime,
            pairingUrl = pairingUrl,
            onStart = { GitServerController.start(context) },
            onStop = { GitServerController.stop(context) },
            onShowQr = { showQr = true },
            onRegenerate = { confirmRegenerate = true },
            onCopy = { url -> clipboard.setText(AnnotatedString(url)) },
        )

        SectionHeader(stringResource(R.string.git_section_repositories))
        busy?.let { work ->
            LinearProgressIndicator(Modifier.fillMaxWidth())
            if (work.startsWith("import:")) {
                Text(
                    text = stringResource(R.string.git_importing, work.removePrefix("import:")),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (repos.isEmpty() && busy == null) {
            Text(
                text = stringResource(R.string.git_repos_empty),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        repos.forEach { repo ->
            RepoCard(
                repo = repo,
                cloneUrl = host?.let { GitRepositories.cloneUrl(it, port, token, repo.name) },
                onCopy = { url -> clipboard.setText(AnnotatedString(url)) },
                onDelete = { confirmDelete = repo.name },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { showCreate = true },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Text(stringResource(R.string.git_new_repo))
            }
            OutlinedButton(
                onClick = { showImport = true },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.CloudDownload, contentDescription = null)
                Text(stringResource(R.string.git_import_repo))
            }
        }

        SectionHeader(stringResource(R.string.git_section_activity))
        ActivityCard(activeRequests = activeRequests, events = events, now = now)
    }

    if (showQr && pairingUrl != null) {
        QrDialog(url = pairingUrl, onDismiss = { showQr = false })
    }
    if (showCreate) {
        CreateRepoDialog(
            store = store,
            existing = repos.map { it.name }.toSet(),
            onDismiss = { showCreate = false },
            onCreate = { name, description ->
                GitRepositories.create(name, description) { ok ->
                    if (ok) showCreate = false
                }
            },
        )
    }
    if (showImport) {
        ImportRepoDialog(
            store = store,
            existing = repos.map { it.name }.toSet(),
            onDismiss = { showImport = false },
            onImport = { name, url ->
                GitRepositories.importFromUrl(name, url) { ok ->
                    if (ok) showImport = false
                }
            },
        )
    }
    confirmDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.git_delete_confirm_title)) },
            text = { Text(stringResource(R.string.git_delete_confirm_text, name)) },
            confirmButton = {
                TextButton(onClick = {
                    GitRepositories.delete(name) {}
                    confirmDelete = null
                }) {
                    Text(
                        text = stringResource(R.string.git_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) {
                    Text(stringResource(R.string.git_cancel))
                }
            },
        )
    }
    if (confirmRegenerate) {
        AlertDialog(
            onDismissRequest = { confirmRegenerate = false },
            title = { Text(stringResource(R.string.git_token_regenerate)) },
            text = { Text(stringResource(R.string.git_token_regenerate_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    appConfig.regenerateGitToken()
                    confirmRegenerate = false
                }) {
                    Text(
                        text = stringResource(R.string.git_token_regenerate),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRegenerate = false }) {
                    Text(stringResource(R.string.git_cancel))
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(text = title, style = MaterialTheme.typography.titleMedium)
}

// -------------------------------------------------------------------------
// Sharing
// -------------------------------------------------------------------------

@Composable
private fun SharingCard(
    runtime: GitServerController.RuntimeState,
    pairingUrl: String?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onShowQr: () -> Unit,
    onRegenerate: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val label = when (runtime.state) {
        GitServerController.State.RUNNING -> stringResource(R.string.git_state_running, runtime.port)
        GitServerController.State.STARTING -> stringResource(R.string.git_state_starting)
        GitServerController.State.ERROR -> stringResource(R.string.git_state_error)
        GitServerController.State.STOPPED -> stringResource(R.string.git_state_stopped)
    }
    val statusColor = when (runtime.state) {
        GitServerController.State.RUNNING -> MaterialTheme.colorScheme.primary
        GitServerController.State.STARTING -> MaterialTheme.colorScheme.tertiary
        GitServerController.State.ERROR -> MaterialTheme.colorScheme.error
        GitServerController.State.STOPPED -> MaterialTheme.colorScheme.outline
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(12.dp)
                        .background(statusColor, CircleShape)
                )
                Spacer(Modifier.width(12.dp))
                Text(text = label, style = MaterialTheme.typography.titleMedium)
            }
            runtime.message?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            when {
                runtime.state == GitServerController.State.RUNNING && pairingUrl != null -> {
                    Text(
                        text = stringResource(R.string.git_pairing_url_hint),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = pairingUrl,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onCopy(pairingUrl) }) {
                            Text(stringResource(R.string.action_copy))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onShowQr) {
                            Icon(Icons.Filled.QrCode2, contentDescription = null)
                            Text(stringResource(R.string.git_show_qr))
                        }
                        TextButton(onClick = onRegenerate) {
                            Text(stringResource(R.string.git_token_regenerate))
                        }
                    }
                }

                runtime.state == GitServerController.State.RUNNING ->
                    // Server up but the phone has no LAN address to share.
                    Text(
                        text = stringResource(R.string.git_no_lan),
                        style = MaterialTheme.typography.bodySmall,
                    )

                runtime.state == GitServerController.State.STOPPED ->
                    Text(
                        text = stringResource(R.string.git_sharing_hint),
                        style = MaterialTheme.typography.bodySmall,
                    )

                else -> Unit
            }
            if (runtime.state == GitServerController.State.STOPPED ||
                runtime.state == GitServerController.State.ERROR
            ) {
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Text(stringResource(R.string.git_start_sharing))
                }
            } else {
                OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Stop, contentDescription = null)
                    Text(stringResource(R.string.git_stop_sharing))
                }
            }
        }
    }
}

@Composable
private fun QrDialog(url: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Card {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val bitmap = remember(url) { Qr.bitmap(url, 512) }
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.size(264.dp),
                )
                Text(
                    text = stringResource(R.string.git_pairing_url_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = url,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

// -------------------------------------------------------------------------
// Repositories
// -------------------------------------------------------------------------

@Composable
private fun RepoCard(
    repo: GitRepoInfo,
    cloneUrl: String?,
    onCopy: (String) -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = repo.name, style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onDelete) {
                    Text(
                        text = stringResource(R.string.git_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (repo.description.isNotBlank()) {
                Text(
                    text = repo.description,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repo.defaultBranch?.let { branch ->
                    AssistChip(onClick = {}, label = { Text(branch) })
                }
                Text(
                    text = Util.formatBytes(repo.sizeBytes),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }
            if (repo.lastCommitMessage != null) {
                Text(
                    text = stringResource(R.string.git_last_commit),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
                Text(
                    text = "${repo.lastCommitShortId} ${repo.lastCommitMessage}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = "${repo.lastCommitAuthor.orEmpty()} - ${formatTime(repo.lastCommitTime ?: 0L)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    text = stringResource(R.string.git_empty_repo),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            if (cloneUrl != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = cloneUrl,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onCopy(cloneUrl) }) {
                        Text(stringResource(R.string.action_copy))
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateRepoDialog(
    store: RepositoryStore,
    existing: Set<String>,
    onDismiss: () -> Unit,
    onCreate: (name: String, description: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }

    val normalized = store.normalize(name.trim())
    val nameValid = store.isValidName(normalized)
    val nameFree = normalized !in existing
    val canCreate = normalized.isNotEmpty() && nameValid && nameFree

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.git_new_repo)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.git_repo_name)) },
                    singleLine = true,
                    isError = name.isNotBlank() && !nameValid,
                    supportingText = {
                        when {
                            name.isNotBlank() && !nameValid ->
                                Text(stringResource(R.string.git_repo_name_invalid))
                            !nameFree && normalized.isNotEmpty() ->
                                Text(stringResource(R.string.git_repo_name_taken))
                            else -> Unit
                        }
                    },
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.git_repo_description)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(normalized, description.trim()) },
                enabled = canCreate,
            ) {
                Text(stringResource(R.string.git_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.git_cancel))
            }
        },
    )
}

@Composable
private fun ImportRepoDialog(
    store: RepositoryStore,
    existing: Set<String>,
    onDismiss: () -> Unit,
    onImport: (name: String, url: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    val normalized = store.normalize(name.trim())
    val nameValid = store.isValidName(normalized)
    val nameFree = normalized !in existing
    val urlValid = url.trim().let { it.startsWith("http://") || it.startsWith("https://") }
    val canImport = normalized.isNotEmpty() && nameValid && nameFree && urlValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.git_import_repo)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.git_import_url)) },
                    singleLine = true,
                    isError = url.isNotBlank() && !urlValid,
                    supportingText = {
                        when {
                            url.isNotBlank() && !urlValid ->
                                Text(stringResource(R.string.git_import_url_invalid))
                            else ->
                                Text(stringResource(R.string.git_import_url_hint))
                        }
                    },
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.git_repo_name)) },
                    singleLine = true,
                    isError = name.isNotBlank() && !nameValid,
                    supportingText = {
                        when {
                            name.isNotBlank() && !nameValid ->
                                Text(stringResource(R.string.git_repo_name_invalid))
                            !nameFree && normalized.isNotEmpty() ->
                                Text(stringResource(R.string.git_repo_name_taken))
                            else -> Unit
                        }
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onImport(normalized, url.trim()) },
                enabled = canImport,
            ) {
                Text(stringResource(R.string.git_import))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.git_cancel))
            }
        },
    )
}

// -------------------------------------------------------------------------
// Activity monitor
// -------------------------------------------------------------------------

@Composable
private fun ActivityCard(
    activeRequests: List<GitActiveRequest>,
    events: List<GitServerEvent>,
    now: Long,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.git_active_title),
                style = MaterialTheme.typography.titleMedium,
            )
            if (activeRequests.isEmpty()) {
                Text(
                    text = stringResource(R.string.git_no_active),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                activeRequests.forEach { request ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${request.repository ?: "-"} " +
                                stringResource(
                                    if (request.phase == "push") R.string.git_request_push
                                    else R.string.git_request_fetch
                                ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "${formatTime(request.startedAt)} (+${(now - request.startedAt) / 1000}s)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.git_events_title),
                style = MaterialTheme.typography.titleMedium,
            )
            val visibleEvents = events
                .filter { it !is GitServerEvent.RequestStarted && it !is GitServerEvent.RequestFinished }
                .take(EVENTS_SHOWN)
            if (visibleEvents.isEmpty()) {
                Text(
                    text = stringResource(R.string.git_events_empty),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                visibleEvents.forEach { event ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = formatTime(event.timestamp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.width(64.dp),
                        )
                        Text(
                            text = eventText(event),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun eventText(event: GitServerEvent): String = when (event) {
    is GitServerEvent.ServerStarted ->
        stringResource(R.string.git_event_server_started, event.port)
    is GitServerEvent.ServerStopped ->
        stringResource(R.string.git_event_server_stopped)
    is GitServerEvent.FetchCompleted ->
        stringResource(
            R.string.git_event_fetch,
            event.repository,
            event.address,
            Util.formatBytes(event.bytesOut),
        )
    is GitServerEvent.PushCompleted ->
        stringResource(
            R.string.git_event_push,
            event.repository,
            event.address,
            event.refsUpdated,
            event.refsDeleted,
        )
    is GitServerEvent.AuthFailed ->
        stringResource(R.string.git_event_auth_failed, event.address)
    is GitServerEvent.TransferFailed -> {
        val phase = stringResource(
            if (event.phase == "push") R.string.git_request_push
            else R.string.git_request_fetch
        )
        stringResource(R.string.git_event_transfer_failed, phase, event.repository, event.message)
    }
    is GitServerEvent.ServerError ->
        stringResource(R.string.git_event_error, event.message)
    is GitServerEvent.RequestStarted,
    is GitServerEvent.RequestFinished,
    -> ""
}

private fun formatTime(timestamp: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timestamp))
