# Architecture

Hushline is deliberately small: native Android views, one bound `NotificationListenerService`, one single-thread IO executor, and SQLite. No web runtime, no DI framework, no network stack.

## High-level flow

```
StatusBarNotification
        │
        ▼
HushNotificationListener.onNotificationPosted (main thread)
  1. Parse snapshot (NotificationParser)            ~fast
  2. Resolve effective channel via RankingMap       ~fast
  3. NeuralEngine.analyze                           ~sub-ms after warmup
     - FeatureExtractor → TinyNet (int8 MLP)
     - Metadata calibration
     - Hybrid 23-type / group-chat classifier
     - Habit-aware PersonalRanker
  4. If Pause is active: allow untouched and skip rules/Autopilot (logs paused detail)
     Else RuleEngine.evaluate (volatile in-memory rules) + CooldownTracker
     - else Autopilot (opt-in)
     - VIP list can turn any suppression into Breakthrough
  5. Latency-critical binder call: cancelNotification / snoozeNotification
  6. Enqueue processPosted on single IO executor
        │
        ├─ insert LogEvent (SQLite) + capture event id
        ├─ post mirror / digest entry / OTP card / custom-sound alert / reminder
        ├─ send direct reply through source RemoteInput (AUTO_REPLY)
        ├─ update rule trigger counts, habit "shown"
        ├─ schedule confirmation check (+220 ms, retry once at +320 ms)
        └─ ChangeBus.notifyChanged()
```

Nothing touches SQLite before the cancel/snooze binder call. That matters because `onNotificationPosted` runs after the system's initial alert dispatch (see README: "Stock Android alerts before listeners are called").

### Why rules are in memory

`RuleStore` loads all rules from SQLite at process start into a `@Volatile List<Rule>`, ordered by `priority ASC, id ASC`. UI saves/deletes go through `RuleStore`, refresh the list, and fire `ChangeBus`. The listener reads the volatile list synchronously with zero DB latency. On listener reconnect, rules are refreshed again.

- **Priority reordering:** `RuleStore.move(ruleId, up)` swaps neighboring rules by renumbering all priorities 1..N; the Rules screen's ↑/↓ buttons call it. New rules get `max(priority)+1`. Schema version 2 added the `priority` column (migration sets existing priorities to `id`).
- **Rule import:** Settings uses Android's `OpenDocument` picker, reads rules JSON on the IO executor, parses with `EventExporter.parseRulesJson`, asks for confirmation using the themed Activity context, then `RuleStore.importRules` appends rules at the end with ids/trigger counts reset and enabled state preserved.
- **Global Pause:** `Prefs.pauseUntil` (epoch ms) is checked at the start of rule evaluation. While paused, explicit rules, cooldown tracking and Autopilot are skipped and the event logs a paused detail. `AlarmScheduler` shifts pending digest/reminder alarms to `pauseUntil + 1 s`; `DigestManager.flushDue` and `ReminderManager.fireDue` defer due items while paused. Resuming from Today flushes overdue items immediately.
- **VIP breakthrough:** `Prefs.vipEnabled` + comma-separated `vipTerms`. `VipGate.match(snapshot, terms)` checks title, sender, conversation title, senders, body and subtext case-insensitively. If matched while enabled, any `Suppress` plan (rules or Autopilot) becomes `BREAKTHROUGH` with a detail naming the matched term and the rule that stepped aside; Autopilot is skipped for VIP passes.

### Confirmation & removal correlation

- `onNotificationPosted` captures `postTime` and key for each event. After the IO insert, an `ActiveEvent(eventId, decision, postTime, expectedSuppression, retrySnoozeMs)` is stored in a map touched only on the IO thread.
- A delayed verification runs at +220 ms: it calls `getActiveNotifications()` on the IO thread and checks for the same key + same `postTime`. If still present and unconfirmed, it retries cancel/snooze once, then verifies again at +320 ms.
- `onNotificationRemoved` is queued to the same single-threaded IO executor, so it always observes the active event; post time matching prevents a newer update with the same key from being conflated with an older removal.
- Suppression confirmation sets `suppression_confirmed` (1/0), updates outcome (`CONFIRMED` / `FAILED`), and re-evaluates the timing verdict. Compressed items keep `HELD` when confirmed.
- Allowed/alerted items map removal reasons: `REASON_CLICK` → `OPENED`, `REASON_USER_STOPPED` → `DISMISSED`, other app/system removals → `REMOVED` with no habit signal. If an alert/mirror was already opened through Hushline, a later `OPENED` state is never downgraded.

### Snooze & resurfacing

`outstandingSnoozes: ConcurrentHashMap<key, untilMs>` is populated when snooze is requested and restored from `events` on listener connect (`getOutstandingSnoozes`). When the same key returns after `until - 10s`, the listener:

- removes it from the map,
- marks the old event as `RESURFACED` asynchronously,
- excludes `SNOOZE` rules for this post to avoid re-snooze loops,
- logs the returning notification as `RESUMED` unless another rule takes over.

### Digests ("Compress & batch")

- `DigestManager.enqueue` joins an open PENDING digest for the same rule if its release time is still in the future; otherwise it creates `digests` row with ID `dig-xxxxxxxxxx` and `release_at = RuleEngine.digestReleaseAt(rule, now)`.
- `RuleAction.minutes > 0` → `now + minutes`; `minutes == 0` with an enabled schedule → `TimeEvaluator.nextWindowEnd(...)`; otherwise `now + 60m`.
- Due digests release via an exact alarm when Alarms & reminders access is available, otherwise via `setAndAllowWhileIdle`, with flush-on-app-open and flush-on-listener-connect fallbacks. The single digest notification is posted in the `Digests` channel; successful posting marks the digest `RELEASED`, updates held events to `RELEASED`, and schedules the next alarm. If notifications are disabled, the digest remains PENDING and the alarm retries in 15 minutes.

### Reminders

`REMIND` posts a high-priority alert and inserts an active `reminders` row (`event_id`, `alert_id`, `interval_minutes`, `next_at`, `sound`, `rule_name`). `ReminderManager.fireDue` re-posts due alerts (cancelling + reposting so they alert again) and advances `next_at`. A reminder stops when:

- the user taps Open or Dismiss on the alert,
- the alert is swiped away (`deleteIntent`),
- the original notification is opened/swiped/removed (correlated by notification key),
- history is deleted.

### Mirrors & actions

`MirrorPoster` creates Hushline's channels once and posts:

| Channel | Importance | Behaviour |
| --- | --- | --- |
| `hush_mirror` | LOW | Silent copies: Mute, Redact, Autopilot, Cooldown mirrors, Restore |
| `hush_otp` | LOW | Silent tap-to-copy code cards |
| `hush_digest` | DEFAULT | One batched digest alert |
| `hush_alert_alarm` | HIGH | Custom alert/reminder with alarm sound + vibration |
| `hush_alert_chime` | HIGH | Custom alert/reminder with notification chime + vibration |
| `hush_alert_silent` | HIGH | Silent heads-up alert |
| `hush_alert_custom_<hash>` | HIGH | Created on demand for a rule's `custom:<uri>` sound; uses the ringtone picker URI with USAGE_ALARM and vibration |

All channels use `VISIBILITY_PRIVATE` on the lock screen. Original notification `PendingIntent`s are cached in-memory (`ContentIntentCache`, LRU 40); if unavailable (e.g. after process death), "Open" launches the source app's launcher intent or falls back to the Hushline audit detail screen. Action handling lives in `HushActionReceiver`, which uses `goAsync()` for DB/habit work. `CopyCodeActivity` is an invisible, non-exported activity launched by the code card to set the clipboard while Hushline has window focus.

### Auto-reply (RemoteInput)

`NotificationReply.findTarget(notification)` scans the source notification's actions for a free-form `RemoteInput` with a `resultKey` and action `PendingIntent`, preferring an action titled "Reply". The target is captured synchronously (no binder call) and, after the event is inserted, `NotificationReply.send` builds a result `Bundle`, calls `RemoteInput.addResultsToIntent`, and invokes the source `PendingIntent.send(context, 0, fillIn)`. Success logs `REPLIED/SENT`; a missing target or exception logs `REPLIED/FAILED` with the reason. No SMS permission or background Activity launch is involved, and the original notification is untouched. The test fixture includes a real mutable RemoteInput reply action and a `ReplyReceiver` that logs received replies for verification.

### Extended device context

`DeviceContextProvider.read` builds the fast context (screen, charging, audio output types/names, network type) on each notification. Connected audio product names come from `AudioManager.getDevices(GET_DEVICES_OUTPUTS)` for headset/Bluetooth/USB outputs. Wi-Fi SSID and last known location require location permission (plus `NEARBY_WIFI_DEVICES` on Android 13+); they are refreshed through `readExtendedNow` and cached for 20 s (`extendedCache`) so the latency-critical listener does not pay for a location/Wi-Fi lookup on every post. SSID lookup tries `NetworkCapabilities.transportInfo` (API 29+) and falls back to `WifiManager.connectionInfo`. Location reads the newest last-known fix across enabled providers. Rules compare SSID case-insensitively, audio device by case-insensitive substring, and location by Haversine distance ≤ radius. The rule editor's *Use current* buttons call `readExtendedNow` directly and request runtime location/nearby-Wi-Fi permissions only when needed.

### Exact vs inexact timing

`AlarmScheduler` uses `setExactAndAllowWhileIdle` when `AlarmManager.canScheduleExactAlarms()` (API 31+) or pre-31, falling back to `setAndAllowWhileIdle` when permission is not granted. PendingIntent request codes are fixed per alarm type, so scheduling the earliest due item replaces prior alarms. `BootReceiver` reschedules all alarms and flushes due digests after boot or app update. `MainActivity.onResume` and `onListenerConnected` also flush due digests/reminders.

## Data storage

`HushDatabase` (SQLiteOpenHelper, version 2) owns five tables:

- **rules** — name, enabled, `conditions_json`, `action_json`, timestamps, trigger count, last triggered, and `priority` (added in v2; existing rules migrated to `priority = id`).
- **events** — 52 columns covering notification snapshot, alert profile, neural scores, decision/outcome, confirmation/timing, snooze, batch, removal, follow-up, feedback, detail, restored (the exports flatten these into 59 JSON fields / 57 CSV columns with derived labels). Indexed on `logged_at`, `pkg`, `notif_key`, `decision`, `batch_id`, `rule_id`.
- **digests** — id, rule, release time, status, released time.
- **reminders** — event, notification key, package, alert ID, title/text, interval, next time, active, sound, rule name.
- **app_stats** — `(pkg, hour)` primary key with `shown`, `engaged`, `ignored` counters; loaded into `HabitStore` at startup and persisted asynchronously on change.

Retention: `HushApp.runRetentionIfDue()` runs at most once per hour and purges events older than the configured retention while preserving pending digest items, active snoozes, and active reminders. History deletion removes events, digests, reminders, habit stats, cooldown prefs, and Hushline notifications; rules and learned ranker weights remain.

## Threading model

- Main thread: listener callbacks' latency-critical prefix, UI, notification posting (from managers/receivers).
- `HushApp.io`: a single daemon thread (`hushline-io`) for all SQLite writes/reads, habit persistence, digest construction, reminders, mirror posting after the cancel call, confirmation checks, and exports.
- HabitStore counters are synchronized in memory and persisted by posting to the IO executor; `NeuralEngine` reads a synchronized snapshot cheaply.
- `ChangeBus` posts invalidation events to the main looper; visible fragments reload on resume and on change.

## Classification pipeline

1. **Parser** extracts title, text, bigText, up to 5 recent MessagingStyle messages (joined for multi-message bursts), sender list, conversation title, explicit group flag, remote-input flag, flags, group summary, channel ID, template, and post time.
2. **Alert profile** uses the effective `NotificationChannel` from `RankingMap.Ranking.getChannel()` when available (falling back to `NotificationListenerService.getNotificationChannels`), then maps importance/sound/vibration to `sound`, `vibration`, `popup`, and `fullscreen`.
3. **Calibration** (NeuralEngine): OTP signals, call/alarm metadata, declared promo categories, Android-15 hidden content, and MessagingStyle human-signal floor with a promo gate.
4. **Type classifier** (NotificationClassifier): 23 types in deliberate precedence; `SENSITIVE` redaction first, then missed call/call/OTP/alarm, declared/neural promo, MessagingStyle → message/group, social engagement, calendar, reminder, delivery, travel, security, health, transaction, news, promo, navigation, media, download, email, `msg` category, known chat packages, system, remote input, neural fallback.
5. **Group-chat detection**: explicit `EXTRA_IS_GROUP_CONVERSATION`, multiple distinct senders, or `Sender:` prefix inside a chat context (MessagingStyle, chat package, or `msg` category). Bundle summaries (`FLAG_GROUP_SUMMARY`) are skipped before logging.
6. **OTP extraction**: numeric 4–8 digits (and `NNN-NNN`) with code/verification wording unless promo wording is present; alphanumeric codes only with strong verification wording, after stripping URLs/emails, and never from coupon/promo phrases. Codes are never stored in the log.
7. **Reply actions**: `NotificationReply` extracts free-form RemoteInput actions for the 11th action type (`AUTO_REPLY`), logging `SENT` or `FAILED` with a reason.

## Rule engine

- Conditions are ANDed across groups; keywords within the include list are ANY or ALL per `keywordMode`; excludes are ORed.
- Time windows use local time; crossing-midnight windows attribute post-midnight minutes to the previous day for day-mask checks. `nextWindowEnd` scans up to 8 days to find a boundary whose preceding minute is inside an active window.
- Cooldowns are keyed by rule + package + conversation scope (group chat title, or messaging sender/title); marked synchronously before IO persistence; persisted in SharedPreferences.
- Rules are evaluated in stored priority order; the first enabled, matching rule wins. An `Allow` breakthrough or `COOLDOWN_STARTED` still increments the rule's trigger count.
- Autopilot runs only when no rule matched and resurfaced snoozes bypass it. Guardrails: skip ongoing, CALL, MISSED_CALL, ALARM, OTP, SECURITY, HEALTH; skip high urgency / urgent wording / direct `@` mentions; skip strong human messages; stricter while screen is on (threshold × 0.85). VIP passes skip Autopilot entirely.
- Extended device conditions (`wifiSsid`, `audioDeviceName`, location radius) are ANDed with the rest of the condition set and fail safely when a signal is unavailable.
- Custom alert sounds: `RuleAction.alertSound` is `"alarm"`, `"chime"`, `"silent"`, or `"custom:<uri>"`; `MirrorPoster.channelForSound` lazily creates/reuses a HIGH channel keyed by URI hash. `ReminderRecord` persists the full sound string so repeated reminders reuse the same custom channel.
- Action labels: `Decisions.REPLIED` / `Outcomes.SENT` are included in log chips and exports; `AUTO_REPLY` rules are not suppression actions and never affect cancel timing verdicts.

## Extension points

- New action: add to `ActionType`, map in `RuleEngine.evaluate`, handle in `HushNotificationListener` and `RuleEditorActivity` UI.
- New condition: extend `ConditionSet` + JSON helpers, evaluate in `RuleEngine.matchesConditions`, add form controls, update `RuleDescriber`.
- New export format: add to `ExportFormat` and `EventExporter`, add to the export dialog radio group.
- Retrain/replace model: run `model/train_tiny_net.py`; XML layout text and tests that assert exact parameter/byte counts must be updated if architecture changes.

## Security notes

- No exported activities except the launcher `MainActivity`; `RuleEditorActivity`, `EventDetailActivity`, `CopyCodeActivity`, `HushActionReceiver`, `AlarmReceiver` are non-exported.
- The notification listener is protected by `BIND_NOTIFICATION_LISTENER_SERVICE`.
- `BootReceiver` is exported because system broadcasts require it; it only reschedules local alarms and flushes queues.
- FileProvider is non-exported and exposes only `cache/exports/`; share URIs grant temporary read permission.
- `CopyCodeActivity` receives the code via an explicit intent to a non-exported activity; the code is not logged, not stored in the DB, and not backed up.
- `allowBackup=false` plus full data-extraction exclusions keep logs, rules, and model weights off cloud backups.
