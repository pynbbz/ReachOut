package com.pynbbz.reachout.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pynbbz.reachout.domain.BeeperChatSummary
import com.pynbbz.reachout.domain.PersonRecord
import com.pynbbz.reachout.domain.ProtocolLabels
import java.util.UUID

@Composable
fun PeopleTab(
    people: List<PersonRecord>,
    uiState: ReachOutUiState,
    viewModel: ReachOutViewModel
) {
    var editingPerson by remember { mutableStateOf<PersonRecord?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportPeopleToUri(uri)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importPeopleFromUri(uri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Saved People (${people.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Button(
                onClick = {
                    editingPerson = null
                    showEditor = true
                }
            ) {
                Text("Add Person")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { exportLauncher.launch("reachout-people.json") },
                modifier = Modifier.weight(1f)
            ) {
                Text("Export JSON")
            }
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                modifier = Modifier.weight(1f)
            ) {
                Text("Import JSON")
            }
        }

        if (people.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "No people saved yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Add friends with their alternate chat titles, handles, phone numbers, optional cadence (days), and excluded Beeper room IDs. Used for alias expansion and /stale_contacts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(people, key = { it.id }) { person ->
                    PersonCard(
                        person = person,
                        onEdit = {
                            editingPerson = person
                            showEditor = true
                        },
                        onDelete = {
                            viewModel.deletePerson(person.id, person.canonicalName)
                        }
                    )
                }
            }
        }
    }

    if (showEditor) {
        PersonEditorDialog(
            initial = editingPerson,
            uiState = uiState,
            viewModel = viewModel,
            onDismiss = { showEditor = false },
            onSave = { updated ->
                viewModel.savePerson(updated) {
                    showEditor = false
                }
            }
        )
    }
}

@Composable
private fun PersonCard(
    person: PersonRecord,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = person.canonicalName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onEdit) { Text("Edit") }
                TextButton(onClick = onDelete) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            }
            if (person.cadenceDays != null) {
                Text(
                    text = "Cadence: every ${person.cadenceDays} days",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )
            }
            if (person.aliases.isNotEmpty()) {
                Text(
                    text = "Aliases: ${person.aliases.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (person.phones.isNotEmpty()) {
                Text(
                    text = "Phones: ${person.phones.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (person.excludedRoomIds.isNotEmpty()) {
                Text(
                    text = "Excluded rooms (${person.excludedRoomIds.size}): ${person.excludedRoomIds.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PersonEditorDialog(
    initial: PersonRecord?,
    uiState: ReachOutUiState,
    viewModel: ReachOutViewModel,
    onDismiss: () -> Unit,
    onSave: (PersonRecord) -> Unit
) {
    var canonicalName by remember(initial) { mutableStateOf(initial?.canonicalName.orEmpty()) }
    var cadenceText by remember(initial) { mutableStateOf(initial?.cadenceDays?.toString().orEmpty()) }
    var aliasesText by remember(initial) { mutableStateOf(initial?.aliases?.joinToString("\n").orEmpty()) }
    var phonesText by remember(initial) { mutableStateOf(initial?.phones?.joinToString("\n").orEmpty()) }
    var excludedText by remember(initial) { mutableStateOf(initial?.excludedRoomIds?.joinToString("\n").orEmpty()) }
    var showRoomPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Person" else "Edit Person") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = canonicalName,
                    onValueChange = { canonicalName = it },
                    label = { Text("Canonical name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = cadenceText,
                    onValueChange = { v -> cadenceText = v.filter { it.isDigit() } },
                    label = { Text("Cadence (days)") },
                    placeholder = { Text("Optional, e.g. 14") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = aliasesText,
                    onValueChange = { aliasesText = it },
                    label = { Text("Aliases (one per line or comma-separated)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phonesText,
                    onValueChange = { phonesText = it },
                    label = { Text("Phone numbers (one per line or comma-separated)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = excludedText,
                    onValueChange = { excludedText = it },
                    label = { Text("Excluded Beeper room IDs (one per line)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        viewModel.loadRecentDirectBeeperChats()
                        showRoomPicker = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Pick Beeper room")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cadence = cadenceText.trim().toIntOrNull()?.takeIf { it > 0 }
                    val record = PersonRecord(
                        id = initial?.id ?: UUID.randomUUID().toString(),
                        canonicalName = canonicalName.trim(),
                        aliases = splitLinesOrCommas(aliasesText),
                        phones = splitLinesOrCommas(phonesText),
                        excludedRoomIds = splitLinesOrCommas(excludedText),
                        cadenceDays = cadence
                    )
                    onSave(record)
                },
                enabled = canonicalName.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )

    if (showRoomPicker) {
        BeeperRoomPickerDialog(
            chats = uiState.recentBeeperChats,
            loading = uiState.recentChatsLoading,
            error = uiState.recentChatsError,
            onDismiss = { showRoomPicker = false },
            onAddAlias = { chat ->
                if (chat.title.isNotBlank()) {
                    val current = splitLinesOrCommas(aliasesText)
                    aliasesText = (current + chat.title).distinct().joinToString("\n")
                    if (canonicalName.isBlank()) canonicalName = chat.title
                }
                showRoomPicker = false
            },
            onAddExcludedRoom = { chat ->
                if (chat.roomId.isNotBlank()) {
                    val current = splitLinesOrCommas(excludedText)
                    excludedText = (current + chat.roomId).distinct().joinToString("\n")
                }
                showRoomPicker = false
            }
        )
    }
}

@Composable
private fun BeeperRoomPickerDialog(
    chats: List<BeeperChatSummary>,
    loading: Boolean,
    error: String,
    onDismiss: () -> Unit,
    onAddAlias: (BeeperChatSummary) -> Unit,
    onAddExcludedRoom: (BeeperChatSummary) -> Unit
) {
    var filter by remember { mutableStateOf("") }
    val filtered = remember(chats, filter) {
        val q = filter.trim().lowercase()
        if (q.isEmpty()) chats.take(100)
        else chats.filter {
            it.title.lowercase().contains(q) ||
                it.protocol.lowercase().contains(q) ||
                ProtocolLabels.friendlyLabel(it.protocol).lowercase().contains(q) ||
                it.roomId.lowercase().contains(q)
        }.take(100)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pick Beeper Room") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    label = { Text("Filter rooms by title or protocol") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                when {
                    loading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    error.isNotEmpty() -> {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    filtered.isEmpty() -> {
                        Text(
                            text = "No one-to-one Beeper chats available.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filtered, key = { "${it.roomId}_${it.title}" }) { chat ->
                                val label = ProtocolLabels.friendlyLabel(chat.protocol)
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = "${chat.title.ifBlank { "(untitled)" }} [$label]",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = chat.roomId,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(onClick = { onAddAlias(chat) }) {
                                            Text("Add title as alias")
                                        }
                                        TextButton(onClick = { onAddExcludedRoom(chat) }) {
                                            Text("Exclude roomId")
                                        }
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

private fun splitLinesOrCommas(raw: String): List<String> {
    return raw.split('\n', ',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
}
