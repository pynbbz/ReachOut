package com.pynbbz.reachout.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.pynbbz.reachout.ReachOutApp
import com.pynbbz.reachout.data.PermissionChecker
import com.pynbbz.reachout.data.PermissionSnapshot
import com.pynbbz.reachout.domain.AppSettings
import com.pynbbz.reachout.domain.BeeperChatSummary
import com.pynbbz.reachout.domain.Direction
import com.pynbbz.reachout.domain.LastContactResult
import com.pynbbz.reachout.domain.LookupQuery
import com.pynbbz.reachout.domain.Normalizers
import com.pynbbz.reachout.domain.PersonRecord
import com.pynbbz.reachout.domain.SchemaEndpointReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LookupFormState(
    val query: String = "",
    val phone: String = "",
    val direction: Direction = Direction.ANY,
    val includeCalls: Boolean = true,
    val includeSms: Boolean = true,
    val includeGroups: Boolean = false,
    val connectedCallsOnly: Boolean = true,
    val noCache: Boolean = false
)

data class ReachOutUiState(
    val permissions: PermissionSnapshot = PermissionSnapshot(
        beeperReadGranted = false,
        callLogGranted = false,
        contactsGranted = false,
        smsGranted = false,
        beeperAppInstalled = false,
        beeperProviderResolved = false
    ),
    val schemaReports: List<SchemaEndpointReport> = emptyList(),
    val schemaRunning: Boolean = false,
    val lookupForm: LookupFormState = LookupFormState(),
    val lookupResult: LastContactResult? = null,
    val lookupRunning: Boolean = false,
    val recentBeeperChats: List<BeeperChatSummary> = emptyList(),
    val recentChatsError: String = "",
    val recentChatsLoading: Boolean = false,
    val statusMessage: String? = null
)

class ReachOutViewModel(application: Application) : AndroidViewModel(application) {

    private val container = ReachOutApp.containerFrom(application)
    private val repository = container.repository
    private val store = container.localDataStore

    val people: StateFlow<List<PersonRecord>> = store.peopleFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val settings: StateFlow<AppSettings> = store.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings()
    )

    private val _uiState = MutableStateFlow(ReachOutUiState())
    val uiState: StateFlow<ReachOutUiState> = _uiState.asStateFlow()

    init {
        refreshPermissions()
        viewModelScope.launch {
            val s = store.getSettingsSnapshot()
            _uiState.update { state ->
                state.copy(
                    lookupForm = state.lookupForm.copy(
                        connectedCallsOnly = s.defaultConnectedCallsOnly
                    )
                )
            }
        }
    }

    fun refreshPermissions() {
        val snap = PermissionChecker.snapshot(getApplication())
        _uiState.update { it.copy(permissions = snap) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun runSchemaInspector() {
        viewModelScope.launch {
            _uiState.update { it.copy(schemaRunning = true) }
            val reports = repository.inspectBeeperSchema()
            _uiState.update {
                it.copy(
                    schemaReports = reports,
                    schemaRunning = false
                )
            }
        }
    }

    fun buildSchemaReportText(): String {
        val state = _uiState.value
        val perms = state.permissions
        return buildString {
            appendLine("=== Reach Out Bridge Schema Inspector Report ===")
            appendLine("com.beeper.android installed: ${perms.beeperAppInstalled}")
            appendLine("content://com.beeper.api resolves: ${perms.beeperProviderResolved}")
            appendLine("Permissions -> Beeper=${perms.beeperReadGranted}, CallLog=${perms.callLogGranted}, Contacts=${perms.contactsGranted}, SMS=${perms.smsGranted}")
            appendLine()
            for (rep in state.schemaReports) {
                appendLine("Endpoint: ${rep.endpoint}")
                appendLine("  Row count: ${rep.rowCount}")
                if (rep.columnNames.isNotEmpty()) {
                    appendLine("  Columns (${rep.columnNames.size}): ${rep.columnNames.joinToString(", ")}")
                }
                if (rep.columnTypes.isNotEmpty()) {
                    appendLine("  Types: ${rep.columnTypes.entries.joinToString(", ") { "${it.key}:${it.value}" }}")
                }
                if (rep.sampleTimestampFormat.isNotBlank() && rep.sampleTimestampFormat != "n/a") {
                    appendLine("  Timestamp format: ${rep.sampleTimestampFormat}")
                }
                if (rep.protocolValues.isNotEmpty()) {
                    appendLine("  Protocols observed: ${rep.protocolValues.joinToString(", ")}")
                }
                if (rep.notes.isNotEmpty()) {
                    rep.notes.forEach { appendLine("  Note: $it") }
                }
                if (rep.error.isNotEmpty()) {
                    appendLine("  Error: ${rep.error}")
                }
                appendLine()
            }
        }
    }

    fun updateLookupForm(transform: (LookupFormState) -> LookupFormState) {
        _uiState.update { it.copy(lookupForm = transform(it.lookupForm)) }
    }

    fun runLookup() {
        val form = _uiState.value.lookupForm
        val currentSettings = settings.value
        viewModelScope.launch {
            _uiState.update { it.copy(lookupRunning = true) }
            val result = repository.lookupLastContact(
                LookupQuery(
                    query = form.query.trim(),
                    phones = Normalizers.parseCommaSeparatedPhones(form.phone),
                    direction = form.direction,
                    includeGroups = form.includeGroups,
                    includeCalls = form.includeCalls,
                    includeSms = form.includeSms,
                    connectedCallsOnly = form.connectedCallsOnly,
                    includeMissed = currentSettings.defaultIncludeMissed,
                    minCallDurationSec = currentSettings.defaultMinCallDurationSec,
                    expandContacts = currentSettings.defaultExpandContacts,
                    noCache = form.noCache
                )
            )
            _uiState.update {
                it.copy(
                    lookupResult = result,
                    lookupRunning = false
                )
            }
        }
    }

    fun excludeRoomFromLookup(roomId: String, fallbackTitle: String) {
        val currentResult = _uiState.value.lookupResult
        val nameForRecord = _uiState.value.lookupForm.query.trim().ifEmpty { fallbackTitle }
        viewModelScope.launch {
            val res = store.addExcludedRoomId(
                roomId = roomId,
                personId = currentResult?.matchedPersonId,
                fallbackName = nameForRecord
            )
            res.onSuccess { person ->
                showMessage("Excluded room for '${person.canonicalName}'")
                runLookup()
            }.onFailure { err ->
                showMessage(err.message ?: "Failed to exclude room")
            }
        }
    }

    fun savePerson(record: PersonRecord, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            val res = store.upsertPerson(record)
            res.onSuccess {
                showMessage("Saved '${it.canonicalName}'")
                onSuccess()
            }.onFailure { err ->
                showMessage(err.message ?: "Failed to save person")
            }
        }
    }

    fun deletePerson(personId: String, name: String) {
        viewModelScope.launch {
            store.deletePerson(personId)
            showMessage("Deleted '$name'")
        }
    }

    fun exportPeopleToUri(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val jsonText = store.exportPeopleJson()
                    val resolver = getApplication<Application>().contentResolver
                    val stream = resolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Unable to open destination file")
                    stream.bufferedWriter(Charsets.UTF_8).use { writer ->
                        writer.write(jsonText)
                    }
                    store.getPeopleSnapshot().size
                }
            }
            result.onSuccess { count ->
                showMessage("Exported $count saved people to JSON")
            }.onFailure { err ->
                showMessage("Export failed: ${err.message ?: "unknown error"}")
            }
        }
    }

    fun importPeopleFromUri(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    val stream = resolver.openInputStream(uri)
                        ?: throw IllegalStateException("Unable to open selected file")
                    val rawJson = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    store.importPeopleJson(rawJson).getOrThrow()
                }
            }
            result.onSuccess { count ->
                showMessage("Imported $count people from JSON")
            }.onFailure { err ->
                showMessage("Import failed: ${err.message ?: "invalid JSON"}")
            }
        }
    }

    fun loadRecentDirectBeeperChats() {
        viewModelScope.launch {
            _uiState.update { it.copy(recentChatsLoading = true, recentChatsError = "") }
            val snap = repository.getRecentDirectBeeperChats(noCache = true)
            _uiState.update {
                it.copy(
                    recentBeeperChats = snap.chats,
                    recentChatsError = snap.error,
                    recentChatsLoading = false
                )
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            store.updateSettings(transform)
        }
    }

    fun addAllowedCallerPackage(pkg: String) {
        val clean = pkg.trim()
        if (clean.isEmpty()) return
        updateSettings { s ->
            s.copy(allowedCallerPackages = (s.allowedCallerPackages + clean).distinct())
        }
    }

    fun removeAllowedCallerPackage(pkg: String) {
        updateSettings { s ->
            s.copy(allowedCallerPackages = s.allowedCallerPackages.filterNot { it == pkg })
        }
    }

    fun regenerateBroadcastToken() {
        viewModelScope.launch {
            store.regenerateBroadcastToken()
            showMessage("Generated new BroadcastReceiver token")
        }
    }
}
