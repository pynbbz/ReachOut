# Tasker Setup Guide for Reach Out Bridge

Reach Out Bridge exposes a local, offline-only Android `ContentProvider` (`content://com.pynbbz.reachout.provider`) and an optional token-authenticated `BroadcastReceiver` for Tasker (`net.dinglisch.android.taskerm`).

> **Note on Google Messages / RCS:** Standard Android SMS queries (`content://sms`) only see classic SMS messages. Google Messages RCS chats typically live inside Beeper Android (if bridged) rather than `content://sms`, so grant `com.beeper.android.permission.READ_PERMISSION` for full coverage.

---

## 1. Install and Smoke-Test via ADB

1. Build and install the debug APK:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
2. Open **Reach Out Bridge** on your phone, go to the **Status** tab, and grant:
   - **Beeper `READ_PERMISSION`**
   - **Call Log** (`READ_CALL_LOG`)
   - **Contacts** (`READ_CONTACTS`)
   - **SMS** (`READ_SMS`, optional)
3. Tap **Run Schema Inspector** to verify `content://com.beeper.api` resolves and inspect the live Beeper columns.
4. Smoke-test from your computer while **Allow ADB shell queries (UID 2000)** is enabled in Settings:
   ```bash
   # Inspect live Beeper schema via Reach Out Bridge
   adb shell content query --uri "content://com.pynbbz.reachout.provider/schema"

   # Lookup a friend by name
   adb shell content query --uri "content://com.pynbbz.reachout.provider/last_contact?query=Sam"

   # Lookup outgoing-only interactions with explicit phone fallback
   adb shell content query --uri "content://com.pynbbz.reachout.provider/last_contact?query=Sam&direction=out&phone=+14155550199"

   # Check stale saved contacts older than 14 days
   adb shell content query --uri "content://com.pynbbz.reachout.provider/stale_contacts?older_than_days=14&only_saved_people=true"
   ```
5. Once verified, you can optionally turn off **Allow ADB shell queries** in Settings so only `net.dinglisch.android.taskerm` (and any packages you add) can query the provider.

---

## 2. Tasker Primary Setup: `SQL Query` (`/last_contact`)

Use Tasker's built-in **SQL Query** action in **URI Formatted** mode. Passing `%par1` via `Selection Parameters` avoids all URL-encoding issues with spaces, accents, apostrophes, and punctuation.

### Action Configuration (`Code -> SQL Query`)

| Field | Value |
|---|---|
| **Mode** | `URI Formatted` |
| **URI** | `content://com.pynbbz.reachout.provider/last_contact` |
| **Columns** | *(leave blank for all 17 columns, or list specific ones, e.g. `found,elapsed_human,days_int,source,protocol,direction,matched_title,breakdown_json,error`)* |
| **Selection** | `query = ?` *(or `query = ? AND direction = ?`)* |
| **Selection Parameters** | `%par1` *(or `%par1` on line 1 and `out` on line 2 if filtering by direction)* |
| **Order By** | *(leave blank)* |
| **Output Column Divider** | `\|` *(pipe, or any delimiter unlikely to appear in names; avoid `,` if reading `breakdown_json`)* |
| **Variable Array** | `%reachout` |

### Supported Parameters (`Selection` keys or URI query string)

- `query` — friend name or saved alias (required unless `phone` is supplied)
- `phone` — optional comma-separated phone numbers
- `direction` — `any` (default), `out`, or `in`
- `include_groups` — `false` (default) or `true`
- `include_calls` — `true` (default) or `false`
- `include_sms` — `true` (default) or `false`
- `connected_calls_only` — `true` (default from Settings) or `false`
- `include_missed` — `false` (default from Settings) or `true`
- `expand_contacts` — `true` (default from Settings) or `false`
- `no_cache` — `false` (default) or `true` (bypasses 15s `/chats` cache)

### Output Columns (in order when **Columns** is blank)

1. `found` (`0` or `1`)
2. `contact_query`
3. `matched_title`
4. `source` (`beeper`, `call_log`, `sms`, or `none`)
5. `protocol` (e.g. `whatsapp`, `telegram`, `instagram`, `call`, `sms`)
6. `direction` (`in`, `out`, or `unknown`)
7. `last_ts_sec` (Unix seconds)
8. `last_ts_ms` (Unix milliseconds)
9. `elapsed_seconds`
10. `days_int`
11. `elapsed_human` (e.g. `3d 4h 12m ago`, `42m ago`, `just now`)
12. `room_id`
13. `phone_number`
14. `duration_sec`
15. `direction_search_exhausted` (`0` or `1`)
16. `error`
17. `breakdown_json`

> **Tip:** To avoid splitting `breakdown_json` accidentally, either request specific columns in two queries or use a rare **Output Column Divider** such as `§§§` and split `%reachout1` in Tasker with `Variable Split`.

---

## 3. Tasker Periodic Check: `SQL Query` (`/stale_contacts`)

Create a Time-triggered Profile (e.g., every Sunday at 10:00 AM) that calls `/stale_contacts` to list saved friends you haven't reached out to in at least `N` days.

### Action Configuration (`Code -> SQL Query`)

| Field | Value |
|---|---|
| **Mode** | `URI Formatted` |
| **URI** | `content://com.pynbbz.reachout.provider/stale_contacts` |
| **Columns** | `contact_query,days_int,elapsed_human,protocol,found` |
| **Selection** | `older_than_days = ? AND only_saved_people = ? AND direction = ?` |
| **Selection Parameters** | `14`<br>`true`<br>`out` |
| **Output Column Divider** | `\|` |
| **Variable Array** | `%stale` |

Each element of `%stale()` is one stale contact sorted oldest-first (never-found contacts appear first). Loop over `%stale()` with a Tasker `For` action (`%row` in `%stale()`) to build a reminder notification.

---

## 4. Optional Tasker `JavaScriptlet` to Format `breakdown_json`

Assuming you stored column 17 (`breakdown_json`) in a Tasker local variable `%breakdown_json`, add **Code -> JavaScriptlet** with the following code:

```javascript
// Input: %breakdown_json (JSON array from Reach Out Bridge)
// Output: %breakdown_lines (newline-separated human-readable summary)
var lines = [];
try {
    var items = JSON.parse(breakdown_json || "[]");
    for (var i = 0; i < items.length; i++) {
        var it = items[i];
        var label = (it.protocol || it.source || "unknown");
        var dir = it.direction || "unknown";
        var extra = (it.duration_sec && it.duration_sec > 0) ? (" [" + it.duration_sec + "s]") : "";
        lines.push(label + " (" + dir + "): " + it.elapsed_human + extra);
    }
} catch (e) {
    lines.push("Parse error: " + e.message);
}
var breakdown_lines = lines.length > 0 ? lines.join("\n") : "No matching channels";
```

After the JavaScriptlet runs, `%breakdown_lines` contains lines such as:

```text
whatsapp (out): 2h 15m ago
call (in): 3d 1h 4m ago [185s]
sms (out): 11d 6h 20m ago
```

---

## 5. Optional Secondary Mode: `BroadcastReceiver` (`Send Intent` + `Intent Received`)

Broadcast mode is **disabled by default** in Reach Out Bridge. To enable it:

1. Open **Reach Out Bridge -> Settings**.
2. Turn on **Enable ReachOutReceiver**.
3. Tap **Copy token** and store it in a Tasker global variable (e.g. `%ReachOutToken`).

### Step A: Send Query (`System -> Send Intent`)

| Field | Value |
|---|---|
| **Action** | `com.pynbbz.reachout.ACTION_QUERY` |
| **Cat** | `None` |
| **Package** | `com.pynbbz.reachout` |
| **Class** | `com.pynbbz.reachout.receiver.ReachOutReceiver` |
| **Target** | `Broadcast Receiver` |
| **Extra (1)** | `token:%ReachOutToken` |
| **Extra (2)** | `query:%par1` |
| **Extra (3)** | `direction:any` |
| **Extra (4)** | `request_id:req_%TIMES` |

You may pass any `/last_contact` parameter as `Extra` pairs (e.g. `include_calls:true`, `include_sms:true`, `connected_calls_only:true`, `phone:+14155550199`).

### Step B: Receive Result (`Profile -> Event -> System -> Intent Received`)

| Field | Value |
|---|---|
| **Action** | `com.pynbbz.reachout.ACTION_RESULT` |

Inside the linked Entry Task, Tasker automatically exposes every extra as a local variable matching the `/last_contact` column names plus `%request_id`:

- `%found`, `%contact_query`, `%matched_title`, `%source`, `%protocol`, `%direction`
- `%last_ts_sec`, `%last_ts_ms`, `%elapsed_seconds`, `%days_int`, `%elapsed_human`
- `%room_id`, `%phone_number`, `%duration_sec`, `%direction_search_exhausted`, `%error`, `%breakdown_json`
- `%request_id`
