package io.syncserve.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.syncserve.app.R
import io.syncserve.app.data.AppConfig

/**
 * Settings: engine run conditions, storage access and about.
 *
 * The signature of [onConditionsChange] matches how [SyncServeAppUi]
 * wires it: the screen only describes the update, the caller applies it to
 * [AppConfig] and nudges the engine service to re-evaluate its conditions.
 */
@Composable
fun SettingsScreen(
    conditions: AppConfig.RunConditions,
    onConditionsChange: (((AppConfig.RunConditions) -> AppConfig.RunConditions)) -> Unit,
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_section_run),
                    style = MaterialTheme.typography.titleMedium,
                )
                ToggleRow(
                    title = stringResource(R.string.settings_start_on_boot),
                    description = stringResource(R.string.settings_start_on_boot_desc),
                    checked = conditions.startOnBoot,
                    onChecked = {
                        onConditionsChange { it.copy(startOnBoot = !it.startOnBoot) }
                    },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_charging_only),
                    description = stringResource(R.string.settings_charging_only_desc),
                    checked = conditions.chargingOnly,
                    onChecked = {
                        onConditionsChange { it.copy(chargingOnly = !it.chargingOnly) }
                    },
                )
                ToggleRow(
                    title = stringResource(R.string.settings_unmetered_only),
                    description = stringResource(R.string.settings_unmetered_only_desc),
                    checked = conditions.unmeteredOnly,
                    onChecked = {
                        onConditionsChange { it.copy(unmeteredOnly = !it.unmeteredOnly) }
                    },
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_section_storage),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(R.string.settings_storage_desc),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            if (hasAllFilesAccess(context)) {
                                R.string.settings_storage_ok
                            } else {
                                R.string.settings_storage_missing
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (hasAllFilesAccess(context)) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (!hasAllFilesAccess(context)) {
                        Button(onClick = { openStorageSettings(context) }) {
                            Text(stringResource(R.string.settings_storage_grant))
                        }
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_section_about),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(R.string.settings_about_tagline),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = stringResource(R.string.settings_version, appVersion(context)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onChecked: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
        Switch(checked = checked, onCheckedChange = { onChecked() })
    }
}

/**
 * On Android 11+ this is "All files access" (MANAGE_EXTERNAL_STORAGE);
 * on Android 8-10 the legacy WRITE_EXTERNAL_STORAGE runtime permission.
 */
private fun hasAllFilesAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
    }

private fun openStorageSettings(context: Context) {
    val uri = Uri.parse("package:${context.packageName}")
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri)
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

private fun appVersion(context: Context): String {
    val pm = context.packageManager
    return try {
        val versionName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0L),
            ).versionName
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0).versionName
        }
        versionName ?: "?"
    } catch (_: Exception) {
        "?"
    }
}
