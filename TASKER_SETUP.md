# Tasker Setup Guide for Reach Out Bridge (`ReachOut`)

Reach Out Bridge (app drawer icon: **ReachOut**, package `com.pynbbz.reachout`) exposes a local, offline-only Android `ContentProvider` (`content://com.pynbbz.reachout.provider`) and an optional token-authenticated `BroadcastReceiver` for Tasker (`net.dinglisch.android.taskerm`).

Verified against **Tasker 6.8.2-beta**.

> **Note on Google Messages / RCS:** Standard Android SMS queries (`content://sms`) only see classic SMS messages. Google Messages RCS chats typically live inside Beeper Android (`gmessages-rcs` / `gmessages-sms`) rather than `content://sms`, so grant `com.beeper.android.permission.READ_PERMISSION` for full coverage.

---

## 1. Install and Smoke-Test via ADB

1. Build and install the debug APK:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
2. Open **ReachOut** from your app drawer, go to the **Status** tab, and grant:
   - **Beeper `READ_PERMISSION`**
   - **Call Log** (`READ_CALL_LOG`)
   - **Contacts** (`READ_CONTACTS`)
   - **SMS** (`READ_SMS`, optional)
3. Tap **Run Schema Inspector** to verify `content://com.beeper.api` resolves, inspect `/chats` timestamp order and protocols, and sample up to 10 one-to-one rooms across distinct protocols.
4. Smoke-test from your computer while **Allow ADB shell queries (UID 2000)** is enabled in Settings:
   ```bash
   # Inspect live Beeper schema via ReachOut
   adb shell content query --uri "content://com.pynbbz.reachout.provider/schema"

   # Lookup a friend by name
   adb shell content query --uri "content://com.pynbbz.reachout.provider/last_contact?query=Sam"

   # Lookup outgoing interactions with min call duration of 30s
   adb shell content query --uri "content://com.pynbbz.reachout.provider/last_contact?query=Sam&direction=out&min_call_duration_sec=30"

   # Check stale saved contacts using per-person cadenceDays (fallback 14d)
   adb shell content query --uri "content://com.pynbbz.reachout.provider/stale_contacts?older_than_days=14&direction=out&only_saved_people=true&use_person_cadence=true"
   ```
5. Once verified, you can optionally turn off **Allow ADB shell queries** in Settings so only `net.dinglisch.android.taskerm` (and any packages you add) can query the provider.

---

## 2. Tasker Primary Setup: `SQL Query` (`/last_contact`)

Use Tasker's built-in **Code -> SQL Query** action in **URI Formatted** mode.

### Option A: `Selection` + newline-separated `Selection Parameters` (Recommended)

In Tasker 6.8.2-beta, put **one parameter per line** in **Selection Parameters** (do not comma-separate them).

| Field | Value |
|---|---|
| **Mode** | `URI Formatted` |
| **URI** | `content://com.pynbbz.reachout.provider/last_contact` |
| **Columns** | *(leave blank for all 17 default columns, or list specific ones — add `cadence_days` explicitly if you want it)* |
| **Selection** | `query = ? AND direction = ?` |
| **Selection Parameters** | `%friend`<br>`%direction` *(newline-separated: `%friend` on line 1, `%direction` on line 2)* |
| **Order By** | *(leave blank)* |
| **Output Column Divider** | `\|\|\|` |
| **Variable Array** | `%reachout` |

### Option B: URI Query Alternative (with `Variable Convert -> URL Encode`)

If you prefer URI query parameters instead of `Selection`:

1. Add **Variables -> Variable Set**: `%friend_enc` = `%friend`.
2. Add **Variables -> Variable Convert**: Name `%friend_enc`, Function `URL Encode`.
3. In **Code -> SQL Query** (`URI Formatted`):
   - **URI:** `content://com.pynbbz.reachout.provider/last_contact?query=%friend_enc&direction=%direction`
   - **Selection:** *(leave blank)*
   - **Selection Parameters:** *(leave blank)*
   - **Order By:** *(leave blank)*
   - **Output Column Divider:** `\|\|\|`
   - **Variable Array:** `%reachout`

### Supported Parameters (`Selection` keys or URI query string)

- `query` — friend name or saved alias (required unless `phone` is supplied)
- `phone` — optional comma-separated phone numbers
- `direction` — `any` (default), `out`, or `in`
- `include_groups` — `false` (default) or `true`
- `include_calls` — `true` (default) or `false`
- `include_sms` — `true` (default) or `false`
- `connected_calls_only` — `true` (default from Settings) or `false`
- `include_missed` — `false` (default from Settings) or `true`
- `min_call_duration_sec` — integer seconds (default `0`, or default from Settings); when `> 0`, requires `duration >= min_call_duration_sec` for `call_log` rows
- `expand_contacts` — `true` (default from Settings) or `false`
- `no_cache` — `false` (default) or `true` (bypasses the 60-second `/chats` cache)

### Default Output Columns (exact 17 columns in order when **Columns** is blank)

1. `found` (`0` or `1`)
2. `contact_query`
3. `matched_title`
4. `source` (`beeper`, `call_log`, `sms`, or `none`)
5. `protocol` (e.g. `whatsapp`, `instagramgo`, `gmessages-rcs`, `gmessages-sms`, `call`, `sms`)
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

> **Optional extra column:** `cadence_days` (`0` if unset) is available whenever explicitly requested in **Columns** (for example: `contact_query,days_int,cadence_days,elapsed_human,protocol,found`). Leaving **Columns** blank always returns the original 17 columns unchanged.

---

## 3. Tasker `JavaScriptlet` to Parse Row & Format `breakdown_json`

Wrap the script inside an IIFE `(function () { ... })();` so local variables injected into the global scope by Tasker (such as `%friend`, `%found`, `%days_int`, `%protocol`) never collide with `const` or `let` declarations.

Assuming `%reachout1` holds the single row returned by **SQL Query** with **Output Column Divider** = `|||`:

```javascript
(function () {
    const channelLabels = {
        "gmessages-rcs": "Google Messages (RCS)",
        "gmessages-sms": "Google Messages (SMS)",
        "instagramgo": "Instagram",
        "whatsapp": "WhatsApp",
        "telegram": "Telegram",
        "signal": "Signal",
        "sms": "SMS",
        "call": "Phone Call",
        "call_log": "Phone Call"
    };

    function labelFor(proto, src) {
        const key = String(proto || src || "unknown").toLowerCase();
        return channelLabels[key] || key;
    }

    const rawRow = (typeof reachout !== "undefined" && reachout.length > 0) ? String(reachout[0]) : "";
    const parts = rawRow.split("|||");

    const rowFound = parts[0] === "1";
    const rowTitle = parts[2] || parts[1] || "";
    const rowSource = parts[3] || "none";
    const rowProtocol = parts[4] || "";
    const rowDirection = parts[5] || "unknown";
    const rowDays = parseInt(parts[9] || "0", 10);
    const rowElapsed = parts[10] || "";
    const rowError = parts[15] || "";
    const rawBreakdown = parts[16] || "[]";

    const lines = [];
    try {
        const items = JSON.parse(rawBreakdown);
        for (let i = 0; i < items.length; i++) {
            const it = items[i];
            const ch = labelFor(it.protocol, it.source);
            const dir = it.direction || "unknown";
            const extra = (it.duration_sec && it.duration_sec > 0) ? (" [" + it.duration_sec + "s]") : "";
            lines.push(ch + " (" + dir + "): " + it.elapsed_human + extra);
        }
    } catch (e) {
        lines.push("Parse error: " + e.message);
    }

    const summary = rowFound
        ? (rowTitle + ": " + rowElapsed + " via " + labelFor(rowProtocol, rowSource) + " (" + rowDirection + ")")
        : (rowError ? ("Error: " + rowError) : "No matching interaction found");

    setLocal("ro_found", rowFound ? "1" : "0");
    setLocal("ro_days_int", String(rowDays));
    setLocal("ro_summary", summary);
    setLocal("ro_breakdown_lines", lines.length > 0 ? lines.join("\n") : "No matching channels");
})();
```

---

## 4. Pattern A: `For` Loop Across a List of Friends

Because ReachOut caches the `/chats` snapshot in memory for **60 seconds**, looping over 10–30 friends inside a Tasker `For` loop only reads Beeper's `/chats` once.

1. **Variables -> Variable Set**: `%friends` = `Sam,Alex,Jordan` (or newline-separated)
2. **Variables -> Variable Split**: Name `%friends`, Splitter `,`
3. **Variables -> Variable Set**: `%direction` = `out`
4. **Task -> For**: Variable `%friend`, Items `%friends()`
   1. **Code -> SQL Query** (`URI Formatted`):
      - **URI:** `content://com.pynbbz.reachout.provider/last_contact`
      - **Selection:** `query = ? AND direction = ?`
      - **Selection Parameters:**
        ```text
        %friend
        %direction
        ```
      - **Order By:** *(blank)*
      - **Output Column Divider:** `|||`
      - **Variable Array:** `%reachout`
   2. **Code -> JavaScriptlet**: run the IIFE snippet from Section 3 (or split `%reachout1` by `|||`).
   3. **Task -> If** `%ro_found` eq `0` OR `%ro_days_int` >= `14`:
      - Append `%friend (%ro_summary)` to `%reminder_lines`.
5. **Task -> End For**
6. **Alert -> Notify**: show `%reminder_lines` if set.

---

## 5. Pattern B: Single-Query `/stale_contacts` with Per-Person Cadence

If you manage your friends list in ReachOut's **People** tab (with optional **Cadence (days)** per person, plus Export/Import JSON backup), you can replace the entire `For` loop with a single **SQL Query** call:

### Action Configuration (`Code -> SQL Query`)

| Field | Value |
|---|---|
| **Mode** | `URI Formatted` |
| **URI** | `content://com.pynbbz.reachout.provider/stale_contacts?older_than_days=14&direction=out&only_saved_people=true&use_person_cadence=true` |
| **Columns** | `contact_query,days_int,cadence_days,elapsed_human,protocol,found` *(or leave blank for the standard 17 columns)* |
| **Selection** | *(leave blank)* |
| **Selection Parameters** | *(leave blank)* |
| **Order By** | *(leave blank)* |
| **Output Column Divider** | `\|\|\|` |
| **Variable Array** | `%stale` |

- When `use_person_cadence=true`, each saved person is compared against their own `cadenceDays` (falling back to `older_than_days` when `cadenceDays` is unset).
- Returned rows are sorted **oldest-first** (never-found contacts appear first).
- Loop `%row` over `%stale()` and split each row on `|||` to build your reminder notification.

---

## 6. Optional Secondary Mode: `BroadcastReceiver` (`Send Intent` + `Intent Received`)

Broadcast mode is **disabled by default** in ReachOut. To enable it:

1. Open **ReachOut -> Settings**.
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
| **Extra (2)** | `query:%friend` |
| **Extra (3)** | `direction:any` |
| **Extra (4)** | `request_id:req_%TIMES` |

You may pass any `/last_contact` parameter as `Extra` pairs (e.g. `include_calls:true`, `include_sms:true`, `connected_calls_only:true`, `min_call_duration_sec:30`, `phone:+14155550199`).

### Step B: Receive Result (`Profile -> Event -> System -> Intent Received`)

| Field | Value |
|---|---|
| **Action** | `com.pynbbz.reachout.ACTION_RESULT` |

Inside the linked Entry Task, Tasker exposes every extra as a local variable matching the 17 `/last_contact` column names plus `%request_id`:

- `%found`, `%contact_query`, `%matched_title`, `%source`, `%protocol`, `%direction`
- `%last_ts_sec`, `%last_ts_ms`, `%elapsed_seconds`, `%days_int`, `%elapsed_human`
- `%room_id`, `%phone_number`, `%duration_sec`, `%direction_search_exhausted`, `%error`, `%breakdown_json`
- `%request_id`
