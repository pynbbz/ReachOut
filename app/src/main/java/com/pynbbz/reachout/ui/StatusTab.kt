package com.pynbbz.reachout.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pynbbz.reachout.data.PermissionChecker
import com.pynbbz.reachout.domain.SchemaEndpointReport

@Composable
fun StatusTab(
    uiState: ReachOutUiState,
    viewModel: ReachOutViewModel
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Beeper environment status
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Beeper Provider Status",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedButton(onClick = { viewModel.refreshPermissions() }) {
                        Text("Refresh")
                    }
                }
                StatusLine(
                    label = "com.beeper.android installed",
                    ok = uiState.permissions.beeperAppInstalled
                )
                StatusLine(
                    label = "content://com.beeper.api resolves",
                    ok = uiState.permissions.beeperProviderResolved
                )
            }
        }

        // Permissions card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Local Read-Only Permissions",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                PermissionRow(
                    title = "Beeper READ_PERMISSION",
                    subtitle = PermissionChecker.PERMISSION_BEEPER_READ,
                    granted = uiState.permissions.beeperReadGranted,
                    onRequest = { permissionLauncher.launch(PermissionChecker.PERMISSION_BEEPER_READ) }
                )
                HorizontalDivider()
                PermissionRow(
                    title = "Call Log",
                    subtitle = "READ_CALL_LOG",
                    granted = uiState.permissions.callLogGranted,
                    onRequest = { permissionLauncher.launch(PermissionChecker.PERMISSION_CALL_LOG) }
                )
                HorizontalDivider()
                PermissionRow(
                    title = "Contacts",
                    subtitle = "READ_CONTACTS (phone & nickname expansion)",
                    granted = uiState.permissions.contactsGranted,
                    onRequest = { permissionLauncher.launch(PermissionChecker.PERMISSION_CONTACTS) }
                )
                HorizontalDivider()
                PermissionRow(
                    title = "SMS (optional)",
                    subtitle = "READ_SMS (metadata only, never reads bodies)",
                    granted = uiState.permissions.smsGranted,
                    onRequest = { permissionLauncher.launch(PermissionChecker.PERMISSION_SMS) }
                )
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open Android App Info")
                }
            }
        }

        // Schema Inspector card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Beeper Schema Inspector",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Analyzes full /chats timestamp order, protocols, and pagination, then samples /messages?roomIds=<id>&limit=25 across up to 10 recent one-to-one rooms spanning distinct protocols. Never reads messagePreview, text_content, image_path, video_path, or reactions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.runSchemaInspector() },
                        enabled = !uiState.schemaRunning,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (uiState.schemaRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .width(16.dp)
                                    .height(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Inspecting...")
                        } else {
                            Text("Run Schema Inspector")
                        }
                    }

                    if (uiState.schemaReports.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                val text = viewModel.buildSchemaReportText()
                                clipboard.setText(AnnotatedString(text))
                                viewModel.showMessage("Schema report copied to clipboard")
                            }
                        ) {
                            Text("Copy report")
                        }
                    }
                }

                uiState.schemaReports.forEach { report ->
                    HorizontalDivider()
                    SchemaReportBlock(report)
                }
            }
        }
    }
}

@Composable
private fun StatusLine(label: String, ok: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = if (ok) "YES" else "NO",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onRequest: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (granted) {
            Text(
                text = "Granted",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
        } else {
            OutlinedButton(onClick = onRequest) {
                Text("Request")
            }
        }
    }
}

@Composable
private fun SchemaReportBlock(report: SchemaEndpointReport) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = report.endpoint,
            style = MaterialTheme.typography.labelLarge,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Rows: ${report.rowCount} | Timestamp: ${report.sampleTimestampFormat}",
            style = MaterialTheme.typography.bodySmall
        )
        if (report.columnNames.isNotEmpty()) {
            Text(
                text = "Columns: ${report.columnNames.joinToString(", ")}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
        }
        if (report.columnTypes.isNotEmpty()) {
            Text(
                text = "Types: ${report.columnTypes.entries.joinToString(", ") { "${it.key}=${it.value}" }}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (report.protocolValues.isNotEmpty()) {
            Text(
                text = "Protocols: ${report.protocolValues.joinToString(", ")}",
                style = MaterialTheme.typography.bodySmall
            )
        }
        report.notes.forEach { note ->
            Text(
                text = "- $note",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (report.error.isNotEmpty()) {
            Text(
                text = "Error: ${report.error}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}
