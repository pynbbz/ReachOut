# Reach Out Bridge (`ReachOut`)

**Reach Out Bridge** (app drawer launcher label: **ReachOut**, `applicationId`: `com.pynbbz.reachout`) is a standalone, strictly offline Android companion app (Kotlin + Jetpack Compose + Material 3) that calculates when you last messaged, texted, or called a friend across **Beeper Android**, **Carrier Call Log**, and **SMS**, and exposes local results to **Tasker**.

---

## Privacy & Safety Guarantees

- **Zero network access:** No `INTERNET` or network permission is declared anywhere in `AndroidManifest.xml`. All queries and storage remain 100% on-device.
- **Read-only external access:** Beeper (`content://com.beeper.api`), Call Log, Contacts, and SMS are strictly read-only. The app never inserts, updates, or deletes rows in external providers.
- **Zero message content access:** Explicit safe projections omit `messagePreview`, `text_content`, `image_path`, `video_path`, and `reactions` on Beeper queries, and SMS queries request only `address`, `date`, and `type`. Even when falling back to a `null` projection after an `IllegalArgumentException`, forbidden columns are never read, logged, stored, or displayed.
- **Caller authentication:** `ReachOutProvider` verifies `Binder.getCallingUid()` on every `query()` and allows only the app itself, packages in the user-editable allowlist (default: `net.dinglisch.android.taskerm`), and optionally ADB shell (`UID 2000`). `ReachOutReceiver` is disabled by default and requires a constant-time verified random token.
- **Resource safety:** Every external `ContentResolver.query()` is wrapped in `try/catch` (`SecurityException`, `IllegalArgumentException`, `SQLiteException`) and every `Cursor` is closed via `.use {}`.

---

## Confirmed Live Beeper Schema & `BeeperSchemaAdapter`

All Beeper access is isolated in `app/src/main/java/com/pynbbz/reachout/data/BeeperSchemaAdapter.kt`:

- **Safe projections by default** (with `IllegalArgumentException` fallback to `null` projection):
  - `/chats`: `roomId`, `title`, `senderEntityId`, `protocol`, `isMuted`, `unreadCount`, `timestamp`, `oneToOne` *(omits `messagePreview`)*.
  - `/messages`: `roomId`, `senderContactId`, `timestamp`, `isSentByMe`, `isDeleted`, `type`, `displayName`, `order` *(omits `text_content`, `image_path`, `video_path`, `reactions`)*.
- **Sort-aware `/chats` pagination:**
  - Starts with `limit=500&offset=0`.
  - Stops when page 1 has `< 500` rows, or when page 1 has `500` rows and timestamps are strictly non-increasing (setting `chats_truncated_at_500 = true`).
  - If page 1 has `500` rows and is not strictly non-increasing, paginates with `offset` incremented by returned row count up to a 5,000-row safety cap (stopping on 0 rows, `< 500` rows, or 0 new `roomId`s), deduplicates by `roomId`, and sorts descending by `timestamp`.
  - Caches the `/chats` snapshot in memory for **60 seconds** (`no_cache=true` bypasses cache).
- **Defensive `/messages` row filtering:**
  - Skips deleted rows (`isDeleted` = `1`, `true`, `"1"`, or `"true"`).
  - Skips rows whose `roomId` (when present) does not equal the requested `roomId`.
  - Skips rows matching `IGNORED_MESSAGE_TYPES` (starts empty until confirmed via Schema Inspector).
  - Sorts candidate messages in memory by `timestamp` descending.
- **Schema Inspector:** Analyzes full `/chats` timestamp order (`descending`, `ascending`, or `unsorted`, out-of-order adjacent pairs, missing timestamps, newest/oldest timestamps, distinct protocols, page count, and `chats_truncated_at_500`) and samples `/messages?roomIds=<id>&limit=25` across up to 10 recent one-to-one rooms spanning distinct protocols (reporting distinct `type` counts, `isDeleted` values, per-room timestamp order, and any `roomId` mismatches).

---

## Architecture & Features

Package root: `com.pynbbz.reachout`

- `domain/` — Pure Kotlin models, normalizers, timestamp parser, timestamp order analyzer, call/stale-contact rules, people JSON codec, result merger, and whitelisted query parameter parser.
- `data/` — `BeeperSchemaAdapter`, `ContactsAdapter`, `CallLogAdapter` (supports `connected_calls_only`, `include_missed`, and `min_call_duration_sec`), `SmsAdapter`, `LocalDataStore` (DataStore JSON with per-person `cadenceDays` and backwards-compatible JSON import/export), and `ReachOutRepository`.
- `provider/ReachOutProvider.kt` — Exported read-only `ContentProvider` (`content://com.pynbbz.reachout.provider`) serving `/last_contact`, `/stale_contacts` (supports `use_person_cadence=true` and optional `cadence_days` column when requested in `Columns`), and `/schema`. The default 17 columns and order are strictly preserved.
- `receiver/ReachOutReceiver.kt` — Opt-in token-authenticated `BroadcastReceiver` (`ACTION_QUERY` -> `ACTION_RESULT`) using `goAsync()` and an 8-second coroutine timeout.
- `ui/` — Single-activity Jetpack Compose Material 3 UI with 4 tabs: **Status**, **Lookup** (with friendly protocol labels including `Google Messages (RCS)` and `Google Messages (SMS)`), **People** (with `Cadence (days)` input, Beeper room picker, and Storage Access Framework Export/Import JSON), and **Settings**.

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

## Adapting `BeeperSchemaAdapter` if Beeper Changes Its Schema

1. Open **ReachOut -> Status** and tap **Run Schema Inspector** (then **Copy report**).
2. Compare the reported `Columns`, `Types`, `Message type counts`, and `isDeleted` values against the constants in `BeeperSchemaAdapter.companion`.
3. Update `CHATS_SAFE_PROJECTION`, `MESSAGES_SAFE_PROJECTION`, candidate lists, or `IGNORED_MESSAGE_TYPES` as needed. Never add `messagePreview`, `text_content`, `image_path`, `video_path`, or `reactions` to any projection or reader.

---

## Building and Testing

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`.

For Tasker 6.8.2-beta setup instructions, see [TASKER_SETUP.md](TASKER_SETUP.md).
