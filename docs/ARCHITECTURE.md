# Architecture

Hushline is deliberately small: native Android views, one bound `NotificationListenerService`, one single-thread IO executor, and SQLite. No web runtime, no DI framework. The only network code is a small `HttpURLConnection` GitHub release updater on its own thread.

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
        ├─ add to summary_items + rebuild live grouped card (LIVE_SUMMARY)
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

### Live summary groups

`ActionType.LIVE_SUMMARY` plans `PlannedAction.Summary(ruleId, ruleName, keepOriginals)`. Matching rules can use any conditions (types, importance, app, keywords, schedule, context) as filters. The listener cancels the original immediately only when `keepOriginals` is false (so the cancel-latency path and confirmation verdict behave like other suppression actions). After the event row is inserted on the IO thread, `LiveSummaryManager.add` inserts a row into `summary_items` and `MirrorPoster.postLiveSummary` posts/updates one silent ongoing notification per rule (ID `600000 + ruleId % 90000`, channel `hush_live_summary`, LOW). Its title shows the count, its summary line shows the type breakdown, and its BigText lists the newest 10 items with `HH:mm`, app, title, and preview. Formatting lives in the pure `LiveSummaryFormat` object so counts/order/truncation are unit-tested.

Tapping the card or **Open summary** sends `MainActivity` `EXTRA_OPEN_SUMMARY_RULE`, which selects the Log tab with a `summaryRuleId` filter; the banner shows active count, **Clear summary**, and **Exit summary view**. Clearing (`ACTION_SUMMARY_CLEAR` or in-app) marks `summary_items.active = 0` and cancels the card; event rows are never deleted. Active summaries are rebuilt on listener connect, boot, app resume, and after process death (`LiveSummaryManager.refreshAll`). Events currently active in a summary are protected from retention purges. If the summary notification itself cannot be posted, the event remains in the summary list and the log detail notes why. VIP breakthrough turns a move-originals summary into `BREAKTHROUGH`; a keep-originals overview is unaffected. Urgent breakthrough is honored only when originals are moved.

### Auto-update from GitHub

`UpdateManager` runs on a dedicated single-thread daemon executor (`hushline-update`) so network I/O never blocks the listener's `hushline-io` thread. `UpdateScheduler` registers a persisted `JobScheduler` job (ID `71001`, period 15 min, `NETWORK_TYPE_ANY`) when `Prefs.autoUpdateEnabled` is true; `HushApp.onCreate` and `BootReceiver` resync it and trigger a throttled (5 min) check on app open. `UpdateJobService` calls `UpdateManager.checkInBackground` and calls `jobFinished` on the main-thread callback.

Check flow:
1. `GET https://api.github.com/repos/leothefleo49/Hushline/releases/latest` with a User-Agent and `Accept: application/vnd.github+json` (1 MB cap, 15 s connect / 20 s read timeouts). `UpdateLogic.parseLatestRelease` rejects drafts/prereleases, non-HTTPS URLs, and releases without an `.apk` asset, preferring the asset named `Hushline.apk`.
2. If a verified APK for this exact tag is already downloaded (`Prefs.pendingUpdate*`), reuse it. Otherwise compare versions (semver tag by default) against `BuildConfig.VERSION_NAME`/`VERSION_CODE`; equal/older returns `UP_TO_DATE` and clears stale pending files.
3. Allow only `https://github.com/leothefleo49/Hushline/releases/...` as the initial URL. Downloads follow at most 6 HTTPS redirects only to GitHub-owned hosts (`github.com`, `*.githubusercontent.com`), stream to `files/updates/download-*.tmp` while computing SHA-256, and enforce a 40 MB cap.
4. Verify: GitHub asset `digest` (`sha256:...`) when present, APK parses via `PackageManager.getPackageArchiveInfo`, package name equals `com.leothefleo49.hushline`, `versionCode`/versionName is newer than installed, versionName matches the release tag, and the APK signing certificate SHA-256 equals the installed app's current signer (API 28+ `SigningInfo`, legacy `signatures` on API 26–27).
5. Rename to `files/updates/Hushline-<tag>.apk`, delete other update files, persist pending path/tag/version/versionCode, and post one silent `DEFAULT`-importance notification on `hush_updates` (ID `710001`). Tapping it opens `MainActivity` with `EXTRA_INSTALL_UPDATE`, which calls `UpdateManager.installDownloaded`: check `canRequestPackageInstalls()`, open the per-app *Install unknown apps* settings if needed, otherwise expose the file through `FileProvider` (`files-path updates/`) and launch `ACTION_VIEW` with `application/vnd.android.package-archive`. Android's package installer confirms and replaces the app in place (same package + signing key), preserving data.
6. On next process start, `reconcileAfterUpdate` clears pending state and the update notification once the installed version is at least the pending version. Pure parsing/version/digest/URL rules are covered by `UpdateLogic` unit tests.

### Data safety and snapshots

- **Additive-only migrations:** `onUpgrade` never drops or rewrites user tables; v2 adds `priority`, v3 adds `summary_items` via `CREATE TABLE IF NOT EXISTS` + `CREATE INDEX IF NOT EXISTS`.
- **Pre-migration snapshot:** `HushApp.onCreate` calls `DataSafety.backupBeforeMigrationIfNeeded(context, DB_VERSION)` *before* constructing/opening `HushDatabase`. It reads raw `PRAGMA user_version` through a temporary raw `SQLiteDatabase` and, when `0 < old < new`, copies `hushline.db` plus `-wal`, `-shm`, and `-journal` sidecars into `files/backups/pre-migration-v<old>-to-v<new>/` with `meta.txt` and a `COMPLETE` marker. Existing complete snapshots are not duplicated; interrupted copies are rebuilt.
- **Daily snapshot:** `DataSafety.autoBackupIfDue` runs on `HushApp.io` at app open, listener connect, and boot; once per local calendar day it writes `files/backups/daily-YYYY-MM-DD/` containing raw DB files and `hushline-prefs.xml` (VIP/pause/ranker prefs). `DataSafety.createSnapshot` makes timestamped snapshots for manual **Back up local data now**, `pre-clear`, `pre-retention`, and `pre-retention-choice`. Snapshots are never pruned by the app.
- **Retention default:** `Prefs.retentionDays` defaults to 0 (forever), and a one-time `data_policy_v12` flag resets the old v1.1 default (90) to 0. If the user later explicitly selects a limited window, `DataSafety.createSnapshot(..., "pre-retention-choice")` runs immediately and `runRetentionIfDue` checks `hasPurgeableOlderThan` before snapshotting and purging. Purges preserve pending digest items, active snoozes, active reminders, and active summary items.
- **Manual clear:** `Clear active log` calls `DataSafety.createSnapshot(app, "pre-clear")` before `deleteAllEvents`/habit clearing; events in a safety snapshot remain recoverable even after active-log clearing.
- **Limits:** internal `files/backups/` is removed by uninstall or Android *Clear storage*; off-device copies rely on the existing export/share flow.

### Mirrors & actions

`MirrorPoster` creates Hushline's channels once and posts:

| Channel | Importance | Behaviour |
| --- | --- | --- |
| `hush_mirror` | LOW | Silent copies: Mute, Redact, Autopilot, Cooldown mirrors, Restore |
| `hush_live_summary` | LOW | Silent, ongoing grouped summary card per live-summary rule (count + type breakdown + newest items) |
| `hush_updates` | DEFAULT (silent) | One notification when a verified Hushline update APK is downloaded and ready to install |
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

`HushDatabase` (SQLiteOpenHelper, version 3) owns six tables:

- **rules** — name, enabled, `conditions_json`, `action_json`, timestamps, trigger count, last triggered, and `priority` (added in v2; existing rules migrated to `priority = id`).
- **events** — 52 columns covering notification snapshot, alert profile, neural scores, decision/outcome, confirmation/timing, snooze, batch, removal, follow-up, feedback, detail, restored (the exports flatten these into 59 JSON fields / 57 CSV columns with derived labels). Indexed on `logged_at`, `pkg`, `notif_key`, `decision`, `batch_id`, `rule_id`.
- **summary_items** — event_id (PK), rule_id, rule_name, added_at, active, cleared_at; added in v3 (`CREATE TABLE IF NOT EXISTS`), indexed on `(rule_id, active)`. Clearing a summary flips `active` to 0; rows are kept.
- **digests** — id, rule, release time, status, released time.
- **reminders** — event, notification key, package, alert ID, title/text, interval, next time, active, sound, rule name.
- **app_stats** — `(pkg, hour)` primary key with `shown`, `engaged`, `ignored` counters; loaded into `HabitStore` at startup and persisted asynchronously on change.

Migration policy: `onUpgrade` is additive-only (`ADD COLUMN`, `CREATE TABLE IF NOT EXISTS`, `CREATE INDEX IF NOT EXISTS`, backfills) and never drops/deletes user data. DB v1→v2 added `priority = id`; v2→v3 created `summary_items`. `DataSafety` snapshots the raw DB + prefs before migration and daily (see "Data safety and snapshots"). Retention: default is 0 = forever (`data_policy_v12` resets the old default); `HushApp.runRetentionIfDue()` runs at most once per hour and, when a limited window is explicitly chosen, snapshots first and purges events older than the window while preserving pending digest items, active snoozes, active reminders, and active summary items. Manual **Clear active log** takes a `pre-clear` snapshot, then removes active events, summary_items, digests, reminders, habit stats, cooldown prefs, and Hushline notifications; rules, ranker weights, and safety snapshots remain.

## Threading model

- Main thread: listener callbacks' latency-critical prefix, UI, notification posting (from managers/receivers).
- `HushApp.io`: a single daemon thread (`hushline-io`) for all SQLite writes/reads, habit persistence, digest construction, reminders, mirror/live-summary posting after the cancel call, confirmation checks, exports, and `DataSafety` DB copies.
- `UpdateManager`'s `hushline-update` daemon executor is separate from `hushline-io`, so GitHub API calls and APK downloads (tens of seconds) never delay notification processing or DB work. `UpdateJobService` runs `onStartJob` on the main thread, dispatches the network work to that executor, and calls `jobFinished` from the main-thread result callback.
- HabitStore counters are synchronized in memory and persisted by posting to the IO executor; `NeuralEngine` reads a synchronized snapshot cheaply.
- `ChangeBus` posts invalidation events to the main looper; visible fragments reload on resume and on change.

## Classification pipeline

1. **Parser** extracts title, text, bigText, up to 5 recent MessagingStyle messages (joined for multi-message bursts), sender list, conversation title, explicit group flag, remote-input flag, flags, group summary, channel ID, template, and post time.
2. **Alert profile** uses the effective `NotificationChannel` from `RankingMap.Ranking.getChannel()` when available (falling back to `NotificationListenerService.getNotificationChannels`), then maps importance/sound/vibration to `sound`, `vibration`, `popup`, and `fullscreen`.
3. **Calibration** (NeuralEngine): OTP signals, call/alarm metadata, declared promo categories, Android-15 hidden content, and MessagingStyle human-signal floor with a promo gate.
4. **Type classifier** (NotificationClassifier): 23 types in deliberate precedence; `SENSITIVE` redaction first, then missed call/call/OTP/alarm, declared/neural promo, MessagingStyle → message/group, social engagement, calendar, reminder, delivery, travel, security, health, transaction, news, promo, navigation, media, download, email, `msg` category, known chat packages, system, remote input, neural fallback.
5. **Group-chat detection**: explicit `EXTRA_IS_GROUP_CONVERSATION`, multiple distinct senders, or `Sender:` prefix inside a chat context (MessagingStyle, chat package, or `msg` category). Bundle summaries (`FLAG_GROUP_SUMMARY`) are skipped before logging.
6. **OTP extraction**: numeric 4–8 digits (and `NNN-NNN`) with code/verification wording unless promo wording is present; alphanumeric codes only with strong verification wording, after stripping URLs/emails, and never from coupon/promo phrases. Codes are never stored in the log.
7. **Reply actions**: `NotificationReply` extracts free-form RemoteInput actions for the `AUTO_REPLY` action type, logging `SENT` or `FAILED` with a reason. Live summaries (`LIVE_SUMMARY`) use the already-classified event type and do not add parser logic.

## Rule engine

- Conditions are ANDed across groups; keywords within the include list are ANY or ALL per `keywordMode`; excludes are ORed.
- Time windows use local time; crossing-midnight windows attribute post-midnight minutes to the previous day for day-mask checks. `nextWindowEnd` scans up to 8 days to find a boundary whose preceding minute is inside an active window.
- Cooldowns are keyed by rule + package + conversation scope (group chat title, or messaging sender/title); marked synchronously before IO persistence; persisted in SharedPreferences.
- Rules are evaluated in stored priority order; the first enabled, matching rule wins. An `Allow` breakthrough or `COOLDOWN_STARTED` still increments the rule's trigger count.
- Autopilot runs only when no rule matched and resurfaced snoozes bypass it. Guardrails: skip ongoing, CALL, MISSED_CALL, ALARM, OTP, SECURITY, HEALTH; skip high urgency / urgent wording / direct `@` mentions; skip strong human messages; stricter while screen is on (threshold × 0.85). VIP passes skip Autopilot entirely.
- Extended device conditions (`wifiSsid`, `audioDeviceName`, location radius) are ANDed with the rest of the condition set and fail safely when a signal is unavailable.
- Custom alert sounds: `RuleAction.alertSound` is `"alarm"`, `"chime"`, `"silent"`, or `"custom:<uri>"`; `MirrorPoster.channelForSound` lazily creates/reuses a HIGH channel keyed by URI hash. `ReminderRecord` persists the full sound string so repeated reminders reuse the same custom channel.
- Action labels: `Decisions.REPLIED` / `Outcomes.SENT` are included in log chips and exports; `AUTO_REPLY` rules are not suppression actions and never affect cancel timing verdicts. `Decisions.LIVE_SUMMARY` / `Outcomes.GROUPED` are included in the `Summaries` chip and exports; `LIVE_SUMMARY` counts as suppression for urgent-breakthrough and timing only when `summaryKeepOriginals` is false. VIP breakthrough turns a move-originals summary into `BREAKTHROUGH`; keep-originals overviews are unaffected. When multiple rules could match, first-match ordering decides which one owns the notification (so put a live-summary rule above broader digest/block rules to collect a slice first).

## Extension points

- New action: add to `ActionType`, map in `RuleEngine.evaluate`, handle in `HushNotificationListener` and `RuleEditorActivity` UI.
- New condition: extend `ConditionSet` + JSON helpers, evaluate in `RuleEngine.matchesConditions`, add form controls, update `RuleDescriber`.
- New export format: add to `ExportFormat` and `EventExporter`, add to the export dialog radio group.
- Retrain/replace model: run `model/train_tiny_net.py`; XML layout text and tests that assert exact parameter/byte counts must be updated if architecture changes.

## Security notes

- No exported activities except the launcher `MainActivity`; `RuleEditorActivity`, `EventDetailActivity`, `CopyCodeActivity`, `HushActionReceiver`, `AlarmReceiver` are non-exported.
- The notification listener is protected by `BIND_NOTIFICATION_LISTENER_SERVICE`.
- `BootReceiver` is exported because system broadcasts require it; it only reschedules local alarms and flushes queues.
- FileProvider is non-exported and exposes only `cache/exports/` (temporary share URIs) and `files/updates/` (the verified update APK for Android's installer via a one-shot read grant).
- `UpdateJobService` is non-exported and protected by `android.permission.BIND_JOB_SERVICE`. The updater accepts only HTTPS GitHub URLs, caps downloads at 40 MB, verifies GitHub's SHA-256 digest, version, package name, and signing-certificate match before offering an APK, and never installs silently.
- The manifest now declares `INTERNET` (updater only), `REQUEST_INSTALL_PACKAGES` (installer handoff only), plus the optional location/Wi-Fi permissions; it declares no SMS, contacts, storage, camera, microphone, or accessibility permissions.
- `CopyCodeActivity` receives the code via an explicit intent to a non-exported activity; the code is not logged, not stored in the DB, and not backed up.
- `allowBackup=false` plus full data-extraction exclusions keep logs, rules, local snapshots, and model weights off cloud backups. Auto-update checks send no app/notification data; local safety snapshots stay in `files/backups/`.
