package io.syncserve.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.syncserve.app.R
import io.syncserve.app.core.DashboardSnapshot
import io.syncserve.app.model.Folder

@Composable
fun FoldersScreen(
    snapshot: DashboardSnapshot,
    onTogglePaused: (folderId: String, paused: Boolean) -> Unit,
) {
    val folders = snapshot.config?.folders.orEmpty()
    if (folders.isEmpty()) {
        EmptyState(text = stringResource(R.string.folders_empty))
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(folders, key = { it.id }) { folder ->
            FolderCard(folder, onTogglePaused)
        }
    }
}

@Composable
private fun FolderCard(
    folder: Folder,
    onTogglePaused: (String, Boolean) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = folder.label.ifBlank { folder.id },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = folder.path,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AssistChip(
                    onClick = {},
                    label = {
                        Text(
                            when (folder.type) {
                                "sendonly" -> stringResource(R.string.folder_type_sendonly)
                                "receiveonly" -> stringResource(R.string.folder_type_receiveonly)
                                else -> stringResource(R.string.folder_type_sendreceive)
                            }
                        )
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (folder.paused) {
                        Text(stringResource(R.string.folder_paused))
                        Spacer(Modifier.width(8.dp))
                    }
                    Switch(
                        checked = !folder.paused,
                        onCheckedChange = { checked -> onTogglePaused(folder.id, !checked) },
                    )
                }
            }
        }
    }
}

@Composable
fun EmptyState(text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
