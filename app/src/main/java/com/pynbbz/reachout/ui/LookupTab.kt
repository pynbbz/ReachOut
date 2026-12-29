package com.pynbbz.reachout.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pynbbz.reachout.domain.Direction
import com.pynbbz.reachout.domain.InteractionSource
import com.pynbbz.reachout.domain.LastContactResult
import com.pynbbz.reachout.domain.ProtocolLabels
import com.pynbbz.reachout.domain.TimeFormatter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val LOCAL_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LookupTab(
    uiState: ReachOutUiState,
    viewModel: ReachOutViewModel
) {
    val form = uiState.lookupForm

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Manual Contact Lookup",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                OutlinedTextField(
                    value = form.query,
                    onValueChange = { v -> viewModel.updateLookupForm { it.copy(query = v) } },
                    label = { Text("Friend name or alias") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = form.phone,
                    onValueChange = { v -> viewModel.updateLookupForm { it.copy(phone = v) } },
                    label = { Text("Phone (optional, comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(text = "Direction", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Direction.ANY, Direction.OUT, Direction.IN).forEach { dir ->
                        FilterChip(
                            selected = form.direction == dir,
                            onClick = { viewModel.updateLookupForm { it.copy(direction = dir) } },
                            label = { Text(dir.wireValue) }
                        )
                    }
                }

                ToggleRow(
                    label = "Include Call Log",
                    checked = form.includeCalls,
                    onCheckedChange = { c -> viewModel.updateLookupForm { it.copy(includeCalls = c) } }
                )
                ToggleRow(
                    label = "Include SMS",
                    checked = form.includeSms,
                    onCheckedChange = { c -> viewModel.updateLookupForm { it.copy(includeSms = c) } }
                )
                ToggleRow(
                    label = "Include Group Chats",
                    checked = form.includeGroups,
                    onCheckedChange = { c -> viewModel.updateLookupForm { it.copy(includeGroups = c) } }
                )
                ToggleRow(
                    label = "Connected Calls Only (duration > 0)",
                    checked = form.connectedCallsOnly,
                    onCheckedChange = { c -> viewModel.updateLookupForm { it.copy(connectedCallsOnly = c) } }
                )
                ToggleRow(
                    label = "Bypass 60s /chats cache",
                    checked = form.noCache,
                    onCheckedChange = { c -> viewModel.updateLookupForm { it.copy(noCache = c) } }
                )

                Button(
                    onClick = { viewModel.runLookup() },
                    enabled = !uiState.lookupRunning && (form.query.isNotBlank() || form.phone.isNotBlank()),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (uiState.lookupRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .width(16.dp)
                                .height(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Searching...")
                    } else {
                        Text("Run Lookup")
                    }
                }
            }
        }

        uiState.lookupResult?.let { result ->
            WinningResultCard(result = result)
            if (result.warnings.isNotEmpty() || result.error.isNotEmpty() || result.directionSearchExhausted) {
                DiagnosticsCard(result = result)
            }
            if (result.allEvents.isNotEmpty()) {
                BreakdownCard(
                    result = result,
                    onExcludeRoom = { roomId, title ->
                        viewModel.excludeRoomFromLookup(roomId, title)
                    }
                )
            }
        }
    }
}

@Composable
private fun WinningResultCard(result: LastContactResult) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (result.found) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = if (result.found) "Latest Interaction" else "No Matching Interaction",
                style = MaterialTheme.typography.labelLarge
            )
            if (result.found) {
                val channel = ProtocolLabels.friendlyLabel(result.protocol, result.source)
                Text(
                    text = "${result.elapsedHuman} via $channel (${result.direction.wireValue})",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                val formattedDate = Instant.ofEpochMilli(result.lastTsMs)
                    .atZone(ZoneId.systemDefault())
                    .format(LOCAL_TIME_FMT)
                Text(
                    text = "Matched: ${result.matchedTitle} | Days: ${result.daysInt} | $formattedDate",
                    style = MaterialTheme.typography.bodySmall
                )
                if (result.roomId.isNotEmpty()) {
                    Text(
                        text = "Room ID: ${result.roomId}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (result.phoneNumber.isNotEmpty()) {
                    val durSuffix = if (result.durationSec > 0) " (${result.durationSec}s)" else ""
                    Text(
                        text = "Phone: ${result.phoneNumber}$durSuffix",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            } else {
                Text(
                    text = "No matching Beeper chats, calls, or SMS found for '${result.contactQuery}'.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsCard(result: LastContactResult) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Warnings & Diagnostics",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            if (result.directionSearchExhausted) {
                Text(
                    text = "direction_search_exhausted=1: No matching message for the requested direction within the last 100 messages of at least one room.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (result.error.isNotEmpty()) {
                Text(
                    text = "Error: ${result.error}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            result.warnings.forEach { warn ->
                Text(
                    text = "- $warn",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun BreakdownCard(
    result: LastContactResult,
    onExcludeRoom: (roomId: String, title: String) -> Unit
) {
    val nowMs = System.currentTimeMillis()
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Matched Events (${result.allEvents.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            result.allEvents.take(30).forEachIndexed { idx, ev ->
                if (idx > 0) HorizontalDivider()
                val elapsed = TimeFormatter.formatElapsedHuman(
                    TimeFormatter.computeElapsedSeconds(ev.timestampMs, nowMs)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val channelLabel = ProtocolLabels.friendlyLabel(ev.protocol, ev.source)
                        Text(
                            text = "$channelLabel (${ev.direction.wireValue}) - $elapsed",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = buildString {
                                append(ev.matchedTitle)
                                if (ev.phoneNumber.isNotEmpty()) append(" | ${ev.phoneNumber}")
                                if (ev.durationSec > 0) append(" | ${ev.durationSec}s")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (ev.roomId.isNotEmpty()) {
                            Text(
                                text = ev.roomId,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (ev.source == InteractionSource.BEEPER && ev.roomId.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(onClick = { onExcludeRoom(ev.roomId, ev.matchedTitle) }) {
                            Text("Exclude")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
