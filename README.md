# Reach Out Bridge

**Reach Out Bridge** is a standalone, strictly offline Android companion app (Kotlin + Jetpack Compose + Material 3) that calculates when you last messaged, texted, or called a friend across **Beeper Android**, **Carrier Call Log**, and **SMS**, and exposes local results to **Tasker**.

---

## Privacy & Safety Guarantees

- **Zero network access:** `android.permission.INTERNET` is intentionally absent from `AndroidManifest.xml`. All queries and storage remain 100% on-device.
- **Read-only external access:** Beeper (`content://com.beeper.api`), Call Log, Contacts, and SMS are strictly read-only. The app never inserts, updates, or deletes rows in external providers.
- **No message body access:** Message body/text/preview columns are never requested, read, logged, stored, displayed, or returned. SMS queries use a metadata-only projection (`address`, `date`, `type`). Beeper message queries read only `timestamp` and `isSentByMe`.
- **Schema Inspector safety:** When probing unknown Beeper cursors, only `cursor.columnNames`, inferred `Cursor.getType(i)` values, timestamp magnitude/format, protocol names, and row counts are inspected.
- **Caller authentication:** `ReachOutProvider` verifies `Binder.getCallingUid()` on every `query()` and allows only the app itself, packages in the user-editable allowlist (default: `net.dinglisch.android.taskerm`), and optionally ADB shell (`UID 2000`). `ReachOutReceiver` is disabled by default and requires a constant-time verified random token.
- **Resource safety:** Every external `ContentResolver.query()` is wrapped in `try/catch` (`SecurityException`, `IllegalArgumentException`, `SQLiteException`) and every `Cursor` is closed via `.use {}`.

---

## Architecture

Package root: `com.pynbbz.reachout`

- `domain/` — Pure Kotlin models and business logic (JVM unit-tested):
  - `Models.kt` — `PersonRecord`, `AppSettings`, `LookupQuery`, `StaleContactsQuery`, `InteractionEvent`, `LastContactResult`, `BreakdownEntry`, `SchemaEndpointReport`.
  - `Normalizers.kt` — Unicode NFD accent-stripping name/alias normalizer, trailing-10-digit phone normalizer, and token matching.
  - `TimestampParser.kt` — `parseTimestampToMillis(cursor, colIndex)` handling Unix seconds, Unix milliseconds, `Int`/`Long`/`Double`/`String`, and ISO-8601 `Instant`/`OffsetDateTime`.
  - `TimeFormatter.kt` — `elapsed_seconds`, `days_int`, and concise `elapsed_human` formatting.
  - `ResultMerger.kt` — Direction filtering, deterministic same-second tie-breaking (`beeper` > `call_log` > `sms`), and per-channel `breakdown_json` generation.
  - `QueryParamParser.kt` — Whitelisted, SQL-injection-safe parser for URI query strings and `selection`/`selectionArgs`.
- `data/` — Device data sources and local persistence:
  - `BeeperSchemaAdapter.kt` — Isolated adapter for `content://com.beeper.api` with defensive column resolution, 15-second `/chats` in-memory cache, limit fallback (`500` -> `100`), direction search expansion (`25` -> `100`), and Schema Inspector.
  - `ContactsAdapter.kt` — Phone number and nickname expansion via `ContactsContract`.
  - `CallLogAdapter.kt` — Call Log queries with normalized phone matching, `CACHED_NAME` fallback (only when zero phones exist), connected-call (`duration > 0`), and missed-call filtering.
  - `SmsAdapter.kt` — Metadata-only SMS fallback (`Telephony.Sms.CONTENT_URI`).
  - `LocalDataStore.kt` — Preferences DataStore + `kotlinx.serialization` JSON store for people/aliases and settings.
  - `ReachOutRepository.kt` — Coordinates lookups and `/stale_contacts` evaluation on `Dispatchers.IO`.
- `provider/ReachOutProvider.kt` — Exported read-only `ContentProvider` (`content://com.pynbbz.reachout.provider`) serving `/last_contact`, `/stale_contacts`, and `/schema`.
- `receiver/ReachOutReceiver.kt` — Opt-in token-authenticated `BroadcastReceiver` (`ACTION_QUERY` -> `ACTION_RESULT`) using `goAsync()` and an 8-second coroutine timeout.
- `ui/` — Single-activity Jetpack Compose Material 3 UI with 4 compact tabs: **Status**, **Lookup**, **People**, and **Settings**.

---

## Permissions

Declared in `app/src/main/AndroidManifest.xml`:

| Permission | Purpose | Required? |
|---|---|---|
| `com.beeper.android.permission.READ_PERMISSION` | Read chat/message metadata from `content://com.beeper.api` | Recommended |
| `android.permission.READ_CALL_LOG` | Read call dates, types, numbers, and durations | Recommended |
| `android.permission.READ_CONTACTS` | Expand friend names into phone numbers and nicknames | Recommended |
| `android.permission.READ_SMS` | Read SMS dates, addresses, and directions (never bodies) | Optional |

---

## Adapting `BeeperSchemaAdapter` if Beeper Changes Its Experimental Schema

Because `content://com.beeper.api` is experimental, all Beeper URI paths, query parameters, and column candidate lists are isolated in:

`app/src/main/java/com/pynbbz/reachout/data/BeeperSchemaAdapter.kt`

If Beeper renames a column or changes URI behavior:

1. Open **Reach Out Bridge -> Status** and tap **Run Schema Inspector** (then **Copy report**).
2. Compare the reported `Columns` and `Types` against the candidate lists in `BeeperSchemaAdapter.companion`:
   - `/chats`: `CHAT_ROOM_ID_CANDIDATES`, `CHAT_TITLE_CANDIDATES`, `CHAT_PROTOCOL_CANDIDATES`, `CHAT_TIMESTAMP_CANDIDATES`, `CHAT_SENDER_ENTITY_ID_CANDIDATES`, `CHAT_ONE_TO_ONE_CANDIDATES`.
   - `/messages`: `MSG_TIMESTAMP_CANDIDATES`, `MSG_IS_SENT_BY_ME_CANDIDATES`, `MSG_SENDER_ENTITY_ID_CANDIDATES`, `MSG_ROOM_ID_CANDIDATES`.
3. Add any new column name to the front of the corresponding candidate list. Resolution checks exact case-sensitive matches first, then case-insensitive matches.
4. If Beeper changes its `/chats` or `/messages` URI path or query parameter names (`limit`, `roomIds`), update `CHATS_PATH`, `MESSAGES_PATH`, `queryChatsWithLimit()`, and `queryRoomMessages()`.
5. If Beeper changes timestamp encoding, check `sampleTimestampFormat` in the inspector output and update `TimestampParser.kt`.

---

## Building and Testing

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`.

For Tasker integration instructions, see [TASKER_SETUP.md](TASKER_SETUP.md).
