package com.pynbbz.reachout.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pynbbz.reachout.domain.AppSettings
import com.pynbbz.reachout.provider.ReachOutProvider

@Composable
fun SettingsTab(
    settings: AppSettings,
    viewModel: ReachOutViewModel
) {
    val clipboard = LocalClipboardManager.current
    var newPackage by remember { mutableStateOf("") }
    var minCallDurText by remember(settings.defaultMinCallDurationSec) {
        mutableStateOf(settings.defaultMinCallDurationSec.toString())
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Caller Allowlist
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "ContentProvider Caller Allowlist",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Only this app, packages listed below, and optionally ADB shell (UID 2000) may query content://${ReachOutProvider.AUTHORITY}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                settings.allowedCallerPackages.forEach { pkg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = pkg,
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.removeAllowedCallerPackage(pkg) }) {
                            Text("Remove", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newPackage,
                        onValueChange = { newPackage = it },
                        label = { Text("Add package name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            viewModel.addAllowedCallerPackage(newPackage)
                            newPackage = ""
                        },
                        enabled = newPackage.isNotBlank()
                    ) {
                        Text("Add")
                    }
                }

                HorizontalDivider()

                ToggleRow(
                    label = "Allow ADB shell queries (UID 2000)",
                    checked = settings.allowAdbShellQueries,
                    onCheckedChange = { enabled ->
                        viewModel.updateSettings { it.copy(allowAdbShellQueries = enabled) }
                    }
                )
            }
        }

        // BroadcastReceiver mode
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "BroadcastReceiver Mode (Secondary)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Off by default. Requires matching the shared token below in ACTION_QUERY extras.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ToggleRow(
                    label = "Enable ReachOutReceiver",
                    checked = settings.broadcastReceiverEnabled,
                    onCheckedChange = { enabled ->
                        viewModel.updateSettings { it.copy(broadcastReceiverEnabled = enabled) }
                    }
                )
                Text(
                    text = "Token: ${settings.broadcastToken.ifBlank { "(generating...)" }}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(settings.broadcastToken))
                            viewModel.showMessage("Token copied")
                        },
                        enabled = settings.broadcastToken.isNotBlank()
                    ) {
                        Text("Copy token")
                    }
                    OutlinedButton(onClick = { viewModel.regenerateBroadcastToken() }) {
                        Text("Regenerate token")
                    }
                }
            }
        }

        // Default query behavior
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Default Query Options",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                ToggleRow(
                    label = "connected_calls_only (duration > 0)",
                    checked = settings.defaultConnectedCallsOnly,
                    onCheckedChange = { v ->
                        viewModel.updateSettings { it.copy(defaultConnectedCallsOnly = v) }
                    }
                )
                ToggleRow(
                    label = "include_missed (missed/rejected/voicemail)",
                    checked = settings.defaultIncludeMissed,
                    onCheckedChange = { v ->
                        viewModel.updateSettings { it.copy(defaultIncludeMissed = v) }
                    }
                )
                ToggleRow(
                    label = "expand_contacts (phones & nicknames)",
                    checked = settings.defaultExpandContacts,
                    onCheckedChange = { v ->
                        viewModel.updateSettings { it.copy(defaultExpandContacts = v) }
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = minCallDurText,
                        onValueChange = { v -> minCallDurText = v.filter { it.isDigit() } },
                        label = { Text("Default min_call_duration_sec") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val sec = minCallDurText.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
                            minCallDurText = sec.toString()
                            viewModel.updateSettings { it.copy(defaultMinCallDurationSec = sec) }
                            viewModel.showMessage("Default min_call_duration_sec set to ${sec}s")
                        }
                    ) {
                        Text("Save")
                    }
                }
            }
        }

        // Copyable Tasker & ADB snippets (Tasker 6.8.2-beta verified)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Tasker 6.8.2-beta & ADB Quick Copy",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                CopyableSnippet(
                    label = "SQL Query URI (/last_contact)",
                    value = "content://${ReachOutProvider.AUTHORITY}/${ReachOutProvider.PATH_LAST_CONTACT}",
                    onCopy = {
                        clipboard.setText(AnnotatedString(it))
                        viewModel.showMessage("URI copied")
                    }
                )

                CopyableSnippet(
                    label = "Selection & newline-separated Selection Parameters",
                    value = "Selection: query = ? AND direction = ?\nSelection Parameters (one per line):\n%friend\n%direction\nOrder By: (leave blank)\nOutput Column Divider: |||",
                    copyPayload = "query = ? AND direction = ?",
                    onCopy = {
                        clipboard.setText(AnnotatedString(it))
                        viewModel.showMessage("Selection copied")
                    }
                )

                CopyableSnippet(
                    label = "URI query alternative (with Variable Convert -> URL Encode)",
                    value = "content://${ReachOutProvider.AUTHORITY}/${ReachOutProvider.PATH_LAST_CONTACT}?query=%friend_enc&direction=%direction",
                    onCopy = {
                        clipboard.setText(AnnotatedString(it))
                        viewModel.showMessage("URI query template copied")
                    }
                )

                CopyableSnippet(
                    label = "Single-query stale contacts (per-person cadence)",
                    value = "content://${ReachOutProvider.AUTHORITY}/${ReachOutProvider.PATH_STALE_CONTACTS}?older_than_days=14&direction=out&only_saved_people=true&use_person_cadence=true",
                    onCopy = {
                        clipboard.setText(AnnotatedString(it))
                        viewModel.showMessage("Stale contacts URI copied")
                    }
                )

                CopyableSnippet(
                    label = "ADB verification command",
                    value = "adb shell content query --uri \"content://${ReachOutProvider.AUTHORITY}/${ReachOutProvider.PATH_LAST_CONTACT}?query=Sam\"",
                    onCopy = {
                        clipboard.setText(AnnotatedString(it))
                        viewModel.showMessage("ADB command copied")
                    }
                )
            }
        }
    }
}

@Composable
private fun CopyableSnippet(
    label: String,
    value: String,
    copyPayload: String = value,
    onCopy: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { onCopy(copyPayload) }) {
                Text("Copy")
            }
        }
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
