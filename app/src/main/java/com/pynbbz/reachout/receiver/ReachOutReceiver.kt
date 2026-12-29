package com.pynbbz.reachout.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pynbbz.reachout.ReachOutApp
import com.pynbbz.reachout.domain.AppSettings
import com.pynbbz.reachout.domain.LastContactResult
import com.pynbbz.reachout.domain.QueryParamParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

class ReachOutReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_QUERY = "com.pynbbz.reachout.ACTION_QUERY"
        const val ACTION_RESULT = "com.pynbbz.reachout.ACTION_RESULT"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_REQUEST_ID = "request_id"
        private const val QUERY_TIMEOUT_MS = 8_000L

        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        internal fun constantTimeEquals(expected: String, actual: String?): Boolean {
            if (expected.isEmpty() || actual.isNullOrEmpty()) return false
            val a = expected.toByteArray(StandardCharsets.UTF_8)
            val b = actual.toByteArray(StandardCharsets.UTF_8)
            return MessageDigest.isEqual(a, b)
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null || intent.action != ACTION_QUERY) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val container = ReachOutApp.containerFrom(appContext)

        receiverScope.launch {
            try {
                val settings = container.localDataStore.getSettingsSnapshot()

                // Disabled by default unless explicitly turned on in Settings
                if (!settings.broadcastReceiverEnabled) return@launch

                val suppliedToken = intent.getStringExtra(EXTRA_TOKEN)
                if (!constantTimeEquals(settings.broadcastToken, suppliedToken)) {
                    return@launch
                }

                val params = extractParamsFromIntent(intent)
                val lookupQuery = QueryParamParser.toLookupQuery(params, settings)
                val requestId = intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty()

                val result = withTimeoutOrNull(QUERY_TIMEOUT_MS) {
                    container.repository.lookupLastContact(lookupQuery)
                } ?: LastContactResult.error(
                    contactQuery = lookupQuery.query.ifEmpty { lookupQuery.phones.joinToString(",") },
                    message = "Lookup timed out after ${QUERY_TIMEOUT_MS}ms"
                )

                val replyIntent = buildResultIntent(result, requestId)
                appContext.sendBroadcast(replyIntent)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun extractParamsFromIntent(intent: Intent): Map<String, String> {
        val extras = intent.extras ?: return emptyMap()
        val params = LinkedHashMap<String, String>()
        for (key in QueryParamParser.LAST_CONTACT_KEYS) {
            if (!extras.containsKey(key)) continue
            @Suppress("DEPRECATION")
            val raw = extras.get(key) ?: continue
            params[key] = raw.toString()
        }
        return params
    }

    private fun buildResultIntent(result: LastContactResult, requestId: String): Intent {
        return Intent(ACTION_RESULT).apply {
            setPackage(AppSettings.DEFAULT_TASKER_PACKAGE)
            putExtra("found", if (result.found) 1 else 0)
            putExtra("contact_query", result.contactQuery)
            putExtra("matched_title", result.matchedTitle)
            putExtra("source", result.source.wireValue)
            putExtra("protocol", result.protocol)
            putExtra("direction", result.direction.wireValue)
            putExtra("last_ts_sec", result.lastTsSec)
            putExtra("last_ts_ms", result.lastTsMs)
            putExtra("elapsed_seconds", result.elapsedSeconds)
            putExtra("days_int", result.daysInt)
            putExtra("elapsed_human", result.elapsedHuman)
            putExtra("room_id", result.roomId)
            putExtra("phone_number", result.phoneNumber)
            putExtra("duration_sec", result.durationSec)
            putExtra("direction_search_exhausted", if (result.directionSearchExhausted) 1 else 0)
            putExtra("error", result.error)
            putExtra("breakdown_json", result.breakdownJson)
            putExtra(EXTRA_REQUEST_ID, requestId)
        }
    }
}
