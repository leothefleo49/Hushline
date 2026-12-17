# Export Schema

Hushline logs every notification it sees and every decision it makes in a local SQLite database. The Export dialog (Log toolbar or Settings → Data & export) writes a user-selected time range and format. Nothing is uploaded by Hushline.

## Formats

| Format | Extension | MIME | Structure | Best for |
| --- | --- | --- | --- | --- |
| **JSON Lines** | `.jsonl` | `application/x-ndjson` | One event JSON object per line; no wrapper | Streaming ingestion, notebooks, log pipelines, `jq` |
| **JSON** | `.json` | `application/json` | Document with metadata + `events` array | Archiving, APIs, versioned snapshots |
| **CSV** | `.csv` | `text/csv` | Header + 57 columns, RFC-4180 escaping, UTF-8 | Excel/Numbers/Google Sheets, pandas, BI tools |

**Save file** uses Android's Storage Access Framework (`ACTION_CREATE_DOCUMENT`), so you can write to Downloads, a cloud drive, or any document provider. **Share** writes to app cache (`cache/exports/`) and opens the Android share sheet via FileProvider with a temporary read grant.

### JSON Lines example (single line, formatted here for readability)

```json
{
  "id": 4,
  "loggedAtMs": 1797384442643,
  "postedAtMs": 1797384442371,
  "loggedAtIso": "2026-12-16T01:27:22.643Z",
  "postedAtIso": "2026-12-16T01:27:22.371Z",
  "package": "com.leothefleo49.fixture.example",
  "app": "Example Bank",
  "notificationKey": "0|com.example.bank|604|tx|10211",
  "notificationId": 604,
  "tag": "tx",
  "title": "Example Bank",
  "text": "A $499.00 purchase was made at Best Buy. Was this you?",
  "bigText": "",
  "conversationTitle": "",
  "sender": "",
  "senders": [],
  "categoryDeclared": "service",
  "typeInferred": "TRANSACTION",
  "typeLabel": "Order / payment",
  "typeConfidence": 0.82,
  "isGroupChat": false,
  "isGroupSummary": false,
  "isOngoing": false,
  "isClearable": true,
  "channelId": "bank_high",
  "channelName": "Bank alerts",
  "channelImportance": 4,
  "alertRequested": true,
  "alertSound": true,
  "alertVibrate": true,
  "alertPopup": true,
  "alertFullscreen": false,
  "alertSummary": "sound + vibration + popup",
  "neuralUrgent": 0.58,
  "neuralImportant": 0.86,
  "neuralPromo": 0.0,
  "neuralHuman": 0.01,
  "neuralTransactional": 0.94,
  "engagementScore": 0.84,
  "decision": "REDACTED",
  "decisionLabel": "Redacted",
  "ruleId": 3,
  "ruleName": "Redact banking & security",
  "outcome": "CONFIRMED",
  "outcomeLabel": "Removal confirmed",
  "suppressionConfirmed": 1,
  "cancelLatencyMs": 33,
  "postLagMs": 261,
  "timingVerdict": "MUTED_IN_TIME",
  "timingLabel": "Interrupted in time",
  "snoozeUntilMs": null,
  "snoozeUntilIso": "",
  "batchId": "",
  "userAction": "NONE",
  "userActionLabel": "—",
  "removalReason": 10,
  "feedback": "NONE",
  "detail": "Content hidden",
  "restored": false
}
```

### JSON document wrapper

```json
{
  "schema": "hushline.notifications.v1",
  "app": "Hushline",
  "appVersion": "1.0.0",
  "exportedAtMs": 1797385000000,
  "exportedAtIso": "2026-12-16T01:36:40Z",
  "count": 18,
  "countsByDecision": { "ALLOWED": 6, "MUTED": 1, "COMPRESSED": 4, "...": 0 },
  "events": [ /* event objects, identical shape to JSONL */ ]
}
```

Events are written in chronological order (`logged_at ASC, id ASC`) for all formats. JSONL/CSV stream row-by-row; JSON streams the wrapper and each event.

### CSV columns (57)

```
id, loggedAtMs, postedAtMs, loggedAtIso, postedAtIso,
package, app, notificationKey, notificationId, tag,
title, text, bigText, conversationTitle, sender, senders,
categoryDeclared, typeInferred, typeLabel, typeConfidence, isGroupChat, isGroupSummary,
isOngoing, isClearable, channelId, channelName, channelImportance,
alertRequested, alertSound, alertVibrate, alertPopup, alertFullscreen,
neuralUrgent, neuralImportant, neuralPromo, neuralHuman, neuralTransactional,
engagementScore, decision, decisionLabel, ruleId, ruleName,
outcome, outcomeLabel, suppressionConfirmed, cancelLatencyMs, postLagMs,
timingVerdict, timingLabel, snoozeUntilMs, snoozeUntilIso, batchId,
userAction, removalReason, feedback, detail, restored
```

CSV omits `alertSummary` and `userActionLabel` (both are derived labels); every other JSON field is present with the same name. `senders` is a comma-joined string in CSV and an array in JSON.

## Field reference

### Identity & timing

| Field | Type | Notes |
| --- | --- | --- |
| `id` | integer | Local event id |
| `loggedAtMs` / `loggedAtIso` | integer / ISO-8601 UTC | When Hushline's callback started processing |
| `postedAtMs` / `postedAtIso` | integer / ISO-8601 UTC | `StatusBarNotification.postTime` (source post time) |
| `package` / `app` | string | Source package and resolved label |
| `notificationKey` / `notificationId` / `tag` | string / integer / string | Android notification identity |
| `title` / `text` / `bigText` | string | Display content; `text` includes up to 5 current MessagingStyle messages for bursts |
| `conversationTitle` / `sender` | string | Chat metadata when present |
| `senders` | array (JSON) / comma string (CSV) | Distinct message senders in the current stack |
| `categoryDeclared` | string | Android `Notification.category` (e.g. `msg`, `promo`, `event`) |
| `typeInferred` / `typeLabel` | enum / label | Hushline's inferred type (see below) |
| `typeConfidence` | float 0–1 | Classifier confidence |
| `isGroupChat` / `isGroupSummary` / `isOngoing` / `isClearable` | boolean | Group chat is distinct from a bundle summary; summaries are skipped from logging |

### Channel & source alert profile

| Field | Notes |
| --- | --- |
| `channelId`, `channelName`, `channelImportance` | Effective channel metadata from `Ranking.getChannel()` or listener channel lookup. Importance −1 means unknown |
| `alertRequested` | True if the channel/notification requests any alert effect |
| `alertSound`, `alertVibrate`, `alertPopup`, `alertFullscreen` | Requested effects (importance thresholds, channel sound/vibration, HIGH importance popup, fullscreen intent) |
| `alertSummary` | JSON only: `sound + vibration + popup`, `quiet`, etc. |

These are **what the source requested**, not proof that audio was physically emitted. Channel importance reflects user overrides when Android exposes an effective channel through the ranking map.

### Neural & personalization

| Field | Notes |
| --- | --- |
| `neuralUrgent`, `neuralImportant`, `neuralPromo`, `neuralHuman`, `neuralTransactional` | Final calibrated scores in 0–1 (TinyNet + metadata calibration) |
| `engagementScore` | PersonalRanker probability 0–1 at analysis time |

### Decision / outcome

| Field | Notes |
| --- | --- |
| `decision` | See Decision values below |
| `decisionLabel` | Human-readable label |
| `ruleId` / `ruleName` | Matched rule, or `null`/empty. Autopilot events use ruleName `Autopilot`, ruleId null. An urgent breakthrough records the rule that stepped aside |
| `outcome` | See Outcome values below |
| `outcomeLabel` | Human-readable label |
| `detail` | Rule explanation, breakthrough reason (including `VIP breakthrough · matched “…”`), pause note, autopilot details, failure notes, restoration/OTP notes, or the auto-reply text actually sent (`Quick reply sent via “Reply”: “…”`) |
| `batchId` | Digest batch ID (`dig-…`) for `COMPRESSED` events |
| `restored` | True if re-posted from the audit screen as a silent card |

#### Decision values

| Decision | Meaning |
| --- | --- |
| `ALLOWED` | No rule matched; delivered untouched |
| `BREAKTHROUGH` | A suppression rule matched but urgent breakthrough let it pass |
| `RESUMED` | A snoozed notification returned from Android (and no other rule took over) |
| `BLOCKED` | Block rule fired |
| `DISMISSED` | Dismiss rule fired |
| `MUTED` | Mute rule fired; silent copy posted |
| `REDACTED` | Redact rule fired; redacted silent copy posted |
| `SNOOZED` | Android `snoozeNotification` called |
| `COMPRESSED` | Held in a digest batch |
| `COOLDOWN_STARTED` | First notification in a cooldown window was allowed |
| `COOLDOWN_HELD` | Repeat inside a cooldown window was suppressed (mirror optional) |
| `ALERTED` | Custom alert posted (original remains) |
| `REMINDING` | Custom alert + repeating reminder started (original remains) |
| `OTP_EXTRACTED` | OTP rule matched; code card outcome recorded separately |
| `AUTOPILOT` | No rule matched; Autopilot held it silently based on low predicted engagement |
| `REPLIED` | Auto-reply rule matched; a quick reply was sent (or attempted) through the source notification's RemoteInput direct-reply action. Check `outcome` (`SENT` vs `FAILED`) |
| `LIVE_SUMMARY` | Live-summary rule matched; the item was added to one silent grouped card. `outcome=GROUPED` once removal is confirmed, or `GROUPED` immediately with `timingVerdict=NOT_APPLICABLE` when the rule keeps originals in the shade. Check `ruleId`/`ruleName` to see which live summary owns it; `detail` says `Moved into live summary group` or `Added to live summary; original left in shade` |
| `RESTORED` | Reserved constant (restoration is represented by `restored=true` on the original event) |

#### Outcome values

| Outcome | Meaning |
| --- | --- |
| `VISIBLE` | Delivered / alert posted / breakthrough delivered |
| `REQUESTED` | Cancel was issued, confirmation pending |
| `CONFIRMED` | Removal/snooze confirmed (for `COMPRESSED`, outcome stays `HELD` while held) |
| `FAILED` | Suppression could not be confirmed, or an alert/card could not be posted (e.g. notification permission missing) |
| `SCHEDULED` | Snooze requested, confirmation pending |
| `HELD` | Held in a pending digest |
| `RELEASED` | Digest containing this event was posted |
| `EXTRACTED` | OTP code card posted |
| `NO_CODE` | OTP rule matched but no code was found/extractable |
| `ACTIVE` | Repeating reminder active |
| `STOPPED` | Reminder stopped (dismiss/open/original removed) |
| `RESURFACED` | Older snoozed event returned; a new `RESUMED` event logs the return itself |
| `SENT` | Auto-reply was handed to the source app's RemoteInput PendingIntent successfully |
| `GROUPED` | Item is in a `LIVE_SUMMARY` group (`outcomeLabel` = "In live summary"); for move-originals rules, confirmation follows the normal removal check. Clearing a summary does not change the event's outcome |

### Confirmation & timing audit

| Field | Notes |
| --- | --- |
| `suppressionConfirmed` | `null` if no suppression; `1` confirmed; `0` failed |
| `cancelLatencyMs` | Time from callback start to issuing cancel/snooze (ms) |
| `postLagMs` | Callback start minus source `postTime` (clamped 0–60000 ms) |
| `timingVerdict` | See below |
| `timingLabel` | Human-readable label |
| `removalReason` | Raw Android `onNotificationRemoved` reason code (−1 if not removed yet); labels are mapped in the UI |
| `snoozeUntilMs` / `snoozeUntilIso` | Requested snooze end time (`null`/empty if none) |
| `userAction` / `userActionLabel` | `NONE`, `OPENED`, `DISMISSED`, `REMOVED` (derived labels) |
| `feedback` | `NONE`, `IMPORTANT`, `NOT_IMPORTANT` |
| `removedAt` | Stored in DB (not exported in v1 JSON/CSV) |

#### Timing verdicts

| Verdict | Rule |
| --- | --- |
| `NOT_APPLICABLE` | Event was not suppressed |
| `QUIET_BY_SOURCE` | Source requested no alert (`alertRequested=false`) |
| `MUTED_IN_TIME` | Alert requested, suppression confirmed, `postLagMs + cancelLatencyMs ≤ 300 ms` |
| `AT_RISK` | Alert requested, suppression confirmed, total 300–900 ms |
| `LIKELY_LEAKED` | Alert requested, total > 900 ms |
| `NOT_CONFIRMED` | Removal could not be confirmed after one retry |

`MUTED_IN_TIME` means "interrupted in time" under Android's alert-before-listener architecture: the cancel was fast and confirmed, cutting off the alert and removing the popup, but Android may have started the initial sound/vibration moments before the listener was called. See the README's platform-limits section.

### Inferred types (`typeInferred`)

`MESSAGE`, `GROUP_CHAT`, `OTP`, `CALL`, `MISSED_CALL`, `EMAIL`, `CALENDAR`, `ALARM`, `REMINDER`, `PROMO`, `NEWS`, `SOCIAL`, `DELIVERY`, `TRANSACTION`, `SECURITY`, `TRAVEL`, `HEALTH`, `MEDIA`, `DOWNLOAD`, `NAVIGATION`, `SYSTEM`, `SENSITIVE`, `OTHER`

`SENSITIVE` means Android redacted the content ("Sensitive notification content hidden") for third-party listeners — usually OTP codes on Android 15+.

### Raw removal reason codes (not exported with labels; map in the app/README)

| Code | Android constant | UI label |
| --- | --- | --- |
| 1 | `REASON_CLICK` | opened by you (click) |
| 2 | `REASON_CANCEL` | cancelled by the app |
| 3 | `REASON_CANCEL_ALL` | cancelled by the app (cancel all) |
| 4 | `REASON_ERROR` | system error |
| 5 | `REASON_PACKAGE_CHANGED` | package changed |
| 6 | `REASON_USER_STOPPED` | dismissed by you |
| 7 | `REASON_PACKAGE_BANNED` | package banned |
| 8 | `REASON_APP_CANCEL` | cancelled by the app |
| 9 | `REASON_APP_CANCEL_ALL` | cancelled by the app (all) |
| 10 | `REASON_LISTENER_CANCEL` | cancelled by Hushline |
| 11 | `REASON_LISTENER_CANCEL_ALL` | cancelled by Hushline (all) |
| 12 | `REASON_GROUP_SUMMARY_CANCELED` | group summary cancelled |
| 13 | `REASON_GROUP_OPTIMIZATION` | group optimisation |
| 14 | `REASON_PACKAGE_SUSPENDED` | package suspended |
| 15 | `REASON_PROFILE_TURNED_OFF` | profile turned off |
| 16 | `REASON_UNAUTOBUNDLED` | un-autobundled |
| 17 | `REASON_CHANNEL_BANNED` | channel banned |
| 18 | `REASON_SNOOZED` | snoozed |
| 19 | `REASON_TIMEOUT` | timed out |
| 20 | `REASON_CHANNEL_REMOVED` | channel removed |
| 21 | `REASON_CLEAR_DATA` | app data cleared |
| 22 | `REASON_ASSISTANT_CANCEL` | assistant cancelled |
| 23 | `REASON_LOCKDOWN` | device lockdown |

---

## Rules backup

Settings → **Back up rules (JSON)** writes:

```json
{
  "schema": "hushline.rules.v1",
  "app": "Hushline",
  "exportedAtMs": 1797385000000,
  "exportedAtIso": "2026-12-16T01:36:40Z",
  "count": 7,
  "rules": [
    {
      "id": 2,
      "name": "Silence group chatter, keep urgency",
      "enabled": true,
      "conditions": {
        "packages": ["com.whatsapp"], "excludePackages": [],
        "includeKeywords": [], "keywordMode": "ANY", "excludeKeywords": [],
        "senderText": "", "regex": "", "types": [], "groupChat": "YES",
        "ongoing": "SKIP", "minUrgency": null, "minImportance": null,
        "minPromo": null, "maxPromo": null, "minHuman": null, "minTransactional": null,
        "time": null,
        "device": {
          "screenOn": "ANY", "charging": "ANY", "headphones": "ANY", "network": "ANY",
          "wifiSsid": "", "audioDeviceName": "", "latitude": null, "longitude": null, "radiusMeters": 200
        }
      },
      "action": {
        "type": "MUTE", "minutes": 60, "mirror": false,
        "redactTitle": false, "urgentBreakthrough": true, "alertSound": "alarm",
        "replyText": ""
      },
      "createdAt": 1797384430000, "updatedAt": 1797384430000,
      "triggerCount": 0, "lastTriggeredAt": 0,
      "priority": 2
    }
  ]
}
```

`EventExporter.parseRulesJson(text)` parses this schema and resets ids/trigger counters. Since 1.1.0, **Settings → Restore rules from backup (JSON)** lets you pick a backup file with Android's file picker; after confirmation the rules are appended in backup order, enabled states are preserved, and IDs/trigger counts are reset. Rule fields since 1.0.0 are backward-compatible: older backups without `priority`, `replyText`, or the extended `device` fields load with safe defaults (`priority` assigned on import, empty reply text, inactive extra conditions).

Alert sounds in rules: `"alarm"`, `"chime"`, `"silent"`, or `"custom:<content-uri>"` (the URI returned by Android's system sound picker; a HIGH alert channel is created per URI hash on first use). Auto-reply rules use `"type":"AUTO_REPLY"` with `"replyText":"…"`.

---

## Working with exports

### Python / pandas

```python
import pandas as pd

df = pd.read_json("hushline-notifications-20261215-1835.jsonl", lines=True)
print(df["decision"].value_counts())
quiet = df[df["suppressionConfirmed"] == 1]
print(quiet[["app", "title", "decision", "timingVerdict", "cancelLatencyMs", "postLagMs"]])
```

### SQLite

```sql
CREATE TABLE events(id INTEGER PRIMARY KEY, payload TEXT);
-- after loading each JSONL line into payload, or load the JSON events array:
CREATE TABLE ev AS SELECT
  json_extract(value, '$.id') AS id,
  json_extract(value, '$.app') AS app,
  json_extract(value, '$.decision') AS decision,
  json_extract(value, '$.timingVerdict') AS verdict,
  json_extract(value, '$.cancelLatencyMs') AS cancel_ms,
  json_extract(value, '$.alertRequested') AS alert_requested
FROM json_each(readfile('hushline-notifications.json'), '$.events');

SELECT decision, COUNT(*) FROM ev GROUP BY decision;
SELECT app,
       COUNT(*) AS total,
       SUM(decision IN ('BLOCKED','DISMISSED','MUTED','REDACTED','SNOOZED','COMPRESSED','COOLDOWN_HELD','AUTOPILOT')) AS quieted
FROM ev GROUP BY app ORDER BY total DESC;
```

(`json_each(..., '$.events')` requires SQLite's JSON1 extension; most desktop builds include it.)

### `jq`

```bash
# Quieted events for one app with timing data
jq -c 'select(.package=="com.whatsapp" and .suppressionConfirmed==1)
       | {title, decision, timingVerdict, cancelLatencyMs, postLagMs}' hushline-notifications.jsonl
```

## Privacy notes

- `detail` may contain a digest batch explanation or rule text; verification codes are **not** written to the log or exports.
- `title`, `text`, and sender fields contain notification content as delivered to Hushline's listener (Android 15+ redacts sensitive content before delivery).
- Exports are generated locally and written only where you choose; the export code never uses the network. Hushline's only network use is the opt-out GitHub auto-updater (release metadata + verified APK download); no export data, logs, rules, or notification content is ever uploaded.
- History retention (7/30/90/365 days or forever) auto-purges old events while preserving active digests, snoozes, and reminders. Manual history deletion removes everything immediately.
