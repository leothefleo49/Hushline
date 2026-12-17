# Hushline

**Quiet the noise. Keep what matters.**

Hushline is a local-first Android notification manager with a rule engine, an ultra-light on-device neural network, a habit-aware personal ranker, a full decision audit log, and first-class data export (JSON Lines, JSON, CSV).

It is an independent open-source project, **not affiliated with or endorsed by BuzzKill**.

[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?logo=android&logoColor=white)](#device-support)
[![Local-first](https://img.shields.io/badge/network-only%20GitHub%20update%20checks-0F766E)](#privacy-by-construction)
[![Tests](https://img.shields.io/badge/unit%20tests-107%20passing-15803D)](#testing)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

## Download for your phone

[![Download Hushline.apk](https://img.shields.io/badge/⬇_Download-Hushline.apk-0F766E?style=for-the-badge&logo=android&logoColor=white)](https://github.com/leothefleo49/Hushline/releases/latest/download/Hushline.apk)

**Permanent download link:** https://github.com/leothefleo49/Hushline/releases/latest/download/Hushline.apk

**One-tap landing page:** https://leothefleo49.github.io/Hushline/ — open it on your phone for a big Download button, QR code, screenshots, and install steps.

Scan the QR code with your phone camera to open the APK download directly:

<img src="docs/download-qr.png" width="190" alt="QR code for the latest Hushline APK" />

<sub>Current version: **v1.2.0** · Android 8.0+ · signed release APK · ~1.75 MB · auto-updates from GitHub (opt-out)</sub>

---

## Screenshots

| Today | Live summary in-app | Audit detail |
| --- | --- | --- |
| ![Today](docs/screenshots/today.png) | ![Live summary](docs/screenshots/summary.png) | ![Audit detail](docs/screenshots/audit.png) |

| Rules | Notification log | Insights | Settings |
| --- | --- | --- | --- |
| ![Rules](docs/screenshots/rules.png) | ![Log](docs/screenshots/log.png) | ![Insights](docs/screenshots/insights.png) | ![Settings](docs/screenshots/settings.png) |

---

## Why Hushline?

Most notification managers stop at "app + keyword → dismiss". Hushline combines deterministic rules with actual on-device understanding, then proves what happened to every notification.

| Capability | What you get in Hushline |
| --- | --- |
| **12 rule actions** | Block, Dismiss, Mute (silent copy stays in shade), Redact, Snooze via Android, Compress & batch into one digest, Cooldown, Custom alert (built-in or custom sound), Remind me repeatedly, Auto-reply via the notification's own direct reply, **Live summary group**, Extract verification code |
| **Live summary groups** | Collect any filtered slice of notifications (by type, importance, app, keywords, schedule, or any other rule condition) into **one silent, live card** showing **how many** arrived, **which types**, and **when** — tap it to open the filtered list inside Hushline. Optionally leave the originals in the shade and keep just an overview card |
| **Auto-updater** | Opt-out background checks of GitHub Releases every ~15 minutes (JobScheduler) plus on app open. A newer `Hushline.apk` is downloaded on a dedicated thread, verified against GitHub's SHA-256 digest **and** Hushline's signing key, then offered with a one-tap install notification. Your data is preserved |
| **Never-lose-logs data safety** | Logs are **kept forever by default** (one-time migration resets the old 90-day default); schema upgrades are **additive-only**; a raw SQLite + prefs snapshot is written **before every migration** and **automatically once a day**, plus before any manual clear or optional retention purge. Snapshots are never auto-deleted |
| **Deep conditions** | Apps & exclusions, keywords (any/all), exclude words, sender/chat matching, regex, 23 notification types, group-chat filters, ongoing safety modes, 5 neural score filters, schedules (incl. overnight windows + day masks), screen/power/headphones/network context, **exact Wi-Fi name**, **connected audio-device name**, **location within a radius** |
| **VIP breakthrough** | A personal VIP list (names, chats, numbers, phrases) that always bypasses rules and Autopilot while enabled |
| **Global Pause** | Pause all rules and Autopilot for 15m / 1h / 4h / until tomorrow 8:00; notifications pass through untouched, and due digests/reminders wait until resume |
| **Rule ordering & restore** | Move rules up/down to change first-match priority in one tap; back up rules to JSON and restore them from a backup file |
| **Understands the type** | 23 types including Message, Group chat, OTP, Call, Missed call, Delivery, Transaction, Security, Travel, Calendar, Reminder, Alarm, Promo, News, Social, Health, Media, Download, Navigation, System, and Android-hidden sensitive notifications |
| **Detects group chats** | MessagingStyle group flag, multiple distinct senders, and conservative `"Sender: message"` heuristics — works across WhatsApp, Telegram, Signal, Slack, Discord, Teams, Google Messages, Samsung Messages, and others |
| **Tiny neural network** | Quantized 177 → 16 → 5 MLP, **2,933 parameters**, **2,912 bytes** of int8 weights (10.5 KB JSON asset). Scores urgency, importance, promo, human, and transactional signals |
| **Learns your habits** | Per-app and per-hour engagement statistics + a 10-feature online personal ranker trained by opens, swipes, mirror taps, and explicit feedback |
| **Autopilot (optional)** | Silences only low-engagement, non-urgent notifications when no rule matches. Calls, alarms, OTPs, security, health, ongoing items, direct mentions, and urgent language always pass |
| **Urgent breakthrough** | Any suppression rule can let high-urgency items pass automatically |
| **Auditable outcomes** | Records what the source requested (sound / vibration / popup / fullscreen), cancel latency, callback lag, whether removal was confirmed, and a timing verdict with honest platform caveats |
| **Real exports** | JSON Lines, JSON, and CSV containing every logged event and outcome. Save via Android's file picker or share directly to another app. Back up rules as JSON |
| **Local-first** | No ads, trackers, accounts, telemetry, or cloud sync. The **only** network use is the updater's request to `api.github.com` and the download of a verified release APK from this repository; notification content, logs, rules, and settings are never sent. `allowBackup=false` keeps cloud backup extraction off |
| **Respectful UI** | Native views, Material 3 day/night theme, edge-to-edge layouts, compact APK, no web view, no Compose runtime overhead |

### What makes the "understanding" different?

1. **Metadata first.** Channel, category, `MessagingStyle` messages, group flags, sender names, and declared categories are parsed before any guessing.
2. **Neural scores next.** A tiny hashed-feature MLP scores each notification on five independent heads. It sees all current MessagingStyle messages in a burst (up to 5), not just the last one.
3. **Hybrid type + group-chat classifier.** 23 types, with precision heuristics layered on top of the network's fallback scores.
4. **Habit-aware personal ranker.** Predicts the probability you'll engage using the five neural scores, screen state, app engagement rate, app×hour engagement rate, and group-chat context. Starts with sensible priors and adapts online.
5. **Your rules always win.** Autopilot only runs when no explicit rule matches.

---

## Install

1. On your phone, tap the **Download** button above (or scan the QR code) — it always points to the latest APK: `https://github.com/leothefleo49/Hushline/releases/latest/download/Hushline.apk`. Older builds remain on the [Releases](https://github.com/leothefleo49/Hushline/releases) page.
2. Sideload it on your Android phone (allow "Install unknown apps" for your browser/file manager when prompted). The APK is signed; updates keep your data because the signing key is consistent.
3. Open Hushline → **Enable notification access** → find **Hushline** in the list and allow it.
4. Allow **Hushline notifications** (Android 13+ asks at runtime, or via the banner). Silent copies, digests, OTP cards, and alerts are Hushline's own notifications.
5. Optional but recommended:
   - **Alarms & reminders** access (Settings → Access): makes digest releases and repeated reminders fire precisely. Without it Android batches alarms and may delay them by up to about a minute; overdue items flush when Hushline opens.
   - **Battery optimization settings**: exclude Hushline on aggressive OEM builds (Xiaomi/HyperOS, Huawei/EMUI, Samsung, OnePlus/Oppo/Vivo) so the system keeps the listener bound.
   - **Autopilot**: off by default; turn on from Today or Settings if you want habit-based quieting when no rule matches.
   - **VIP list / location/Wi-Fi**: entirely optional. Location permission is requested only when you tap *Use current Wi-Fi* or *Use current* location in the rule editor.
   - **Auto-updates**: on by default. Hushline checks GitHub Releases in the background and notifies you when a newer, verified build is ready. When you tap **Install update**, Android shows its own confirmation screen (and asks you to allow "Install unknown apps" for Hushline the first time) because a sideloaded app cannot silently replace itself. Updating in place preserves rules, logs, backups, and settings. You can toggle automatic checks off in Settings → App updates or use **Check GitHub for updates** manually.

Requires Android 8.0 (API 26) or newer. Targets Android 15 (API 35).

---

## Quick start

### Start from a template

Open **Rules → Templates** and pick one, then review and save. Fourteen templates ship with Hushline:

- Dismiss promos & marketing
- Group chat cooldown
- Silence group chatter, keep urgency
- Overnight digest for social & news
- Work-hours digest
- OTP quick cards
- Remind me for urgent words
- Snooze emails for an hour
- Overnight digest while charging
- Redact banking & security text
- **Driving auto-reply** — quick-replies to 1:1 messages when headphones/car audio are connected
- **Live summary group for promos, news & social** — one silent, live grouped card with counts, type breakdown, arrival times, and newest items; tap it to open the filtered list in Hushline
- **Important-only live overview** — leaves originals in your shade and keeps one live summary card for important notifications (neural importance ≥ 65%)
- **Quiet on work Wi-Fi** — quiet social/news/promos on a named Wi-Fi network

Templates are never active until you save them. All rules are checked top-to-bottom; the first match wins. Use the **↑ / ↓** buttons on each rule card to change evaluation order at any time. The order is stored in the database (`priority`) and included in rule backups.

### Live summary groups (new in 1.2.0)

Choose **Live summary group (counts & types)** as the action of any rule. The rule's normal conditions are the filters — for example:
- only **types** Social, News, and Promo;
- only **importance ≥ 65%** or promo score filters;
- only specific **apps**, **keywords**, **senders**, or **group chats**;
- only during an **overnight schedule** or on **work Wi-Fi**.

While the rule matches, Hushline moves those notifications into one silent, ongoing notification in the **Live summaries** channel (LOW importance, no sound, no vibration, no badge). Its title shows the total count, its summary line shows the type breakdown (e.g. `3× Promo / marketing · 1× News`), and its expanded body lists the newest items with arrival time, app, title, and preview. **Tap the card** (or **Open summary**) to open Hushline's Log filtered to exactly the active items for that rule. From there you can inspect any item or tap **Clear summary** to empty the group; **Clear** is also on the notification. The original events stay in your permanent log.

Tick **Leave the original notifications in the shade** to keep originals visible and use the card only as a live overview (nothing is suppressed). Otherwise originals are removed as they enter the group and the event logs `Live summary` / `In live summary` with removal confirmation and timing verdict like other suppression actions. Urgent breakthrough can be enabled on the rule; VIP matching still applies. If a live summary rule moves originals, VIP matches break through instead of being grouped.

### Updating automatically from GitHub (new in 1.2.0)

- **Background checks:** a persisted `JobScheduler` job runs about every 15 minutes (Android's minimum periodic interval) when a network is available; opening the app also triggers a throttled check. Toggle **Automatic updates from GitHub** in Settings → App updates.
- **What it downloads:** only the `Hushline.apk` asset (or first `.apk` asset) from `https://github.com/leothefleo49/Hushline/releases/latest`. Only HTTPS URLs on GitHub-owned hosts are accepted, including redirects.
- **Verification before install:** the download must match the SHA-256 digest GitHub publishes for the asset (when present), parse as a valid APK with package `com.leothefleo49.hushline`, have a higher `versionCode`/version name than the installed app, and be signed by the **same signing certificate** as the installed Hushline. Anything else is deleted and reported as an update error.
- **Install step:** once verified, Hushline posts an **App updates** notification (silent) and shows **Install update** in Settings. Tapping it opens Android's package installer. First-time use asks you to allow *Install unknown apps* for Hushline; Android always asks you to confirm the update. A normal sideloaded app cannot bypass this system confirmation.
- **Data stays:** installation is a same-package, same-key, in-place upgrade, so Android keeps app data. Database migrations are additive and the app snapshots the old DB before upgrading.
- **When there is nothing new:** Settings reports `Up to date` with the last check time. Errors (offline, GitHub rate limit, bad digest/signature) leave any already-downloaded verified update in place and are shown in Settings.

### Data safety: logs are kept forever by default (new in 1.2.0)

Hushline takes "never lose data or logs" seriously:
- **Retention default is Forever.** v1.1.0 defaulted to 90-day auto-purge; v1.2.0 performs a one-time policy migration that sets retention to Forever unless you later explicitly pick a window. Limited-window choices still save a raw safety snapshot before any purge and ask for confirmation.
- **Additive-only schema migrations.** v1.2.0 adds only `CREATE TABLE IF NOT EXISTS summary_items` + index for schema v3; it never drops/rewrites existing tables or rows. Schema v1 → v2 → v3 upgrades preserve rules, priorities, logs, digests, reminders, and habit rows.
- **Pre-migration snapshot.** Before SQLiteOpenHelper is allowed to run a migration, Hushline copies the raw `hushline.db` (plus `-wal`/`-shm`/`-journal` sidecars if present) into `files/backups/pre-migration-v<old>-to-v<new>/`.
- **Automatic daily snapshot.** Once per calendar day on app open / listener connect / boot, Hushline writes a raw DB snapshot plus `hushline-prefs.xml` (VIP list, pause, ranker weights, etc.) to `files/backups/daily-YYYY-MM-DD/`.
- **Snapshots are never auto-deleted.** Manual snapshots can be made with **Back up local data now**; **Clear active log** first saves a `pre-clear` snapshot. Safety snapshots live in app-private storage and survive app updates; **exporting to a file** (Settings → Export notification data) is still recommended for an off-device archive (an uninstall or Android "Clear storage" removes app-private data and backups).
- **Upgrade path verified:** the v1.2.0 signed APK was installed over v1.1.0 on an Android 15 emulator with 12 rules / 30 events. After upgrade: schema 3, 12 rules, 30 events, all priorities intact, `pre-migration-v2-to-v3` snapshot (schema 2, 12 rules, 30 events), and a daily schema-3 snapshot were present; only `summary_items` was added.

### VIP list, Pause, and rule backups

- **VIP breakthrough** (Settings → Intelligence): add names, chats, numbers, or phrases (one per line). While enabled, matching notifications always pass through rules and Autopilot, and the log records `VIP breakthrough · matched “…”`.
- **Pause Hushline** (Today): pause for 15 minutes, 1 hour, 4 hours, or until tomorrow 8:00 AM. While paused, rules and Autopilot are skipped, scheduled digests and due reminders wait, and everything passes through untouched. Tap **Resume** to flush overdue items immediately.
- **Restore rules** (Settings → Data & export): choose a rules JSON backup; imported rules are appended after your current rules with IDs/trigger counts reset and each rule's saved enabled state preserved.

### Actions

| Action | Behaviour |
| --- | --- |
| **Block** | Cancels the notification immediately. Nothing is displayed. Restorable from the log. |
| **Dismiss** | Same mechanics as Block, tracked as an auto-dismissal rather than a block. Restorable. |
| **Mute** | Cancels the alerting original and posts a silent Hushline copy in the shade. Opening the copy launches the source app and teaches the personal model. |
| **Redact** | Like Mute, but the copy's content is hidden (optionally the title too). |
| **Snooze** | Uses Android's native `snoozeNotification`; the system brings the original notification back later. |
| **Compress & batch** | Holds matching notifications and releases **one digest** after N minutes — or when the rule's schedule window ends when N = 0. |
| **Cooldown** | Allows the first notification per app/chat, suppresses repeats for the window. Repeats can be dismissed or kept as silent copies. Urgent items can break through. |
| **Custom alert** | Posts a high-priority Hushline alert with an alarm tone, chime, silent popup, or **custom sound** picked through Android's system sound picker. |
| **Remind me** | Posts a high-priority alert and repeats it every N minutes until you open or dismiss the alert, or the original notification is opened/swiped. |
| **Auto-reply** | Sends your reply text through the source notification's own direct-reply action (`RemoteInput`) — no SMS permission. If the notification has no direct-reply action, nothing is sent and the log records `Reply failed` with a reason. Works with messaging apps that expose standard direct reply (e.g. WhatsApp, Signal, Telegram, Google Messages). |
| **Live summary** | Collects matching notifications into one silent, live grouped card with counts, type breakdown, arrival times, and newest items. Tap it to open the filtered list inside Hushline and optionally clear the group. Original events remain in the permanent log. Options: move originals into the summary (default) or keep them in the shade and just add them to an overview card. |
| **Extract code** | Extracts a verification code into a silent tap-to-copy Hushline card. The code is never stored in the log. |

### Conditions at a glance

- **Apps / excluded apps** — pick from installed apps; system apps included.
- **Words & phrases** — all/any keyword matching, exclusions, sender/chat names, optional regex.
- **Types** — any subset of 23 inferred types.
- **Group chats** — any / group chats only / not group chats.
- **Ongoing safety** — skip ongoing notifications by default; can require or include them explicitly.
- **Smart filters** — urgency ≥, importance ≥, promo ≥ / ≤, human ≥, transactional ≥.
- **Schedules** — start/end time in local time (cross-midnight supported), day-of-week mask, optional all-day windows.
- **Device context** — screen on/off, charging/battery, headphones/Bluetooth audio, network (Wi-Fi / cellular / offline / other).
- **Wi-Fi network name** — match the exact SSID (case-insensitive). *Use current Wi-Fi* fills it with the connected network; requires location permission while Hushline is active (Android requirement for reading SSIDs) and location services on.
- **Audio device name** — match part of a connected headphone, headset, or Bluetooth audio output's product name (e.g. `WH-1000XM5`). *Use current audio* fills it from active audio outputs (no Bluetooth permission needed).
- **Location radius** — match within N meters of a latitude/longitude. *Use current* captures the latest system location fix; requires location permission. Coordinates are stored only in the rule and never exported.
- **Urgent breakthrough** — per-rule bypass for calls, alarms, OTPs, urgent wording, and high neural urgency.
- **VIP breakthrough, Pause, schedule windows, and ongoing safety** add list-wide or global controls on top of per-rule conditions.

### Audit log & export

**Log** lists every notification Hushline has seen, newest first, with search + chips (Allowed, Blocked, Dismissed, Muted, Redacted, Snoozed, Compressed, Alerts, Replied, Summaries, Cooldown, Leaks / failed). Tap an event for the full audit:

- **Source alert profile** — what the app's channel requested: sound, vibration, popup, fullscreen, channel name and importance.
- **Timing audit** — callback lag after post, time to issue the action after the callback, confirmation state, removal reason, and a verdict: *Quiet from source*, *Interrupted in time*, *Leak risk*, *Alert likely leaked*, or *Block failed*.
- **Neural analysis** — five scores, personal engagement prediction, inferred type + confidence, rule that decided.
- **Follow-up** — whether you opened or swiped it, restoration state, snooze window, digest batch.
- **Feedback** — mark *Important* or *Not important* to update your on-device personal ranker.
- **Restore as silent card** — suppressed events can be re-posted as silent cards.
- **Make a rule from this** — opens a pre-filled rule tailored to the event type.

**Export** is available from the Log toolbar and Settings. Choose JSON Lines (`.jsonl`), JSON (`.json`), or CSV (`.csv`), choose 24h / 7 days / 30 days / everything, then **Save file** (Android's file picker — e.g. Downloads or cloud drive) or **Share** (send to email, Drive, chat, etc.). JSON/JSONL include 59 fields per event and CSV has 57 columns; see [docs/EXPORT_SCHEMA.md](docs/EXPORT_SCHEMA.md).

Continually logged fields include removal confirmation, timing verdict, alert profile, rule, type, group-chat flag, neural scores, engagement score, batch ID, snooze time, follow-up action, feedback, and detail. Logs persist in SQLite and are **kept forever by default**. You can optionally pick 7/30/90/365 days in Settings → Data & export; any such purge first writes a raw safety snapshot. Pending digests, active snoozes, active reminders, and active live-summary items are never purged.

---

## Accuracy, timing, and Android's real limits

Hushline tries hard to be **accurate about what it can and cannot know**.

### Stock Android alerts before listeners are called

In AOSP's `NotificationManagerService`, a posted notification is processed by `buzzBeepBlinkLocked(...)` **before** `notifyListenersPostedAndLogLocked(...)` delivers `onNotificationPosted` to third-party listeners. When Hushline cancels a notification quickly, Android's cancel path clears the sound/vibration and removes the shade/heads-up entry — but the alert may already have begun.

No ordinary third-party Android app can pre-empt that first moment of sound/vibration. Hushline's approach:

1. Parse, classify, and evaluate rules synchronously inside `onNotificationPosted`.
2. Issue `cancelNotification` / `snoozeNotification` **before any disk I/O** — typically 4–20 ms after the callback in emulator testing, with occasional callbacks up to ~60 ms under load.
3. Verify cancellation by checking active notifications and retrying once if needed.
4. Log the raw timings and assign an honest verdict:
   - **Quiet from source** — the app's channel was already silent; nothing could alert.
   - **Interrupted in time** — cancel issued quickly (callback lag + action latency ≤ 300 ms in our test runs) and confirmed. The alert is cut off and the popup removed; a brief initial sound/vibration still may escape.
   - **Leak risk** — total latency 300–900 ms. Sound/vibration/popup likely played at least partly.
   - **Alert likely leaked** — total > 900 ms or not confirmed in time.
   - **Block failed** — Android still reported the notification active after a retry.

These verdicts are estimates from timing; Android provides no API for a third-party app to observe whether the speaker actually emitted audio. The **Interrupted in time** budget was 300 ms and the risk budget 900 ms over `callback lag + action latency`. OEM notification pipelines may differ.

### Mirrors, digest, alerts, and code cards are Hushline notifications

Hushline cannot edit another app's live notification in place. Mute/Redact/restore work by cancelling the original and posting a silent Hushline copy in the `Silent copies` channel (importance LOW, no sound/vibration). The copy has **Open** and **Dismiss** actions; its content intent opens the source app when available. Digests, custom alerts, reminders, and OTP cards are also Hushline notifications with separate channels visible in Android's notification settings. If Hushline's notification permission is denied, suppression still works but those copies/digests/alerts cannot be posted — the log says so.

### Android 15+ hides OTP notifications from third-party listeners

Starting with Android 15, Android System Intelligence marks notifications containing one-time codes as sensitive and replaces their content with *"Sensitive notification content hidden"* for untrusted listeners. Hushline labels those events **"Hidden by Android (sensitive)"** instead of guessing. Hushline still sees the notification's existence, channel, and timing, so blocking/muting/suppressing them still works; code extraction cannot see the code.

Power users can optionally grant Hushline the privileged app-op via ADB:

```bash
adb shell cmd appops set --user 0 com.leothefleo49.hushline RECEIVE_SENSITIVE_NOTIFICATIONS allow
```

Hushline declares the optional `RECEIVE_SENSITIVE_NOTIFICATIONS` permission (never granted at install) and was verified on Android 15 with this opt-in: the OTP code card appeared and the code was copied by tapping the card. On Android 8–14 this restriction does not exist. This app-op is optional and not required for any other feature.

### Auto-reply details and safety

Auto-reply is deliberately implemented **without** SMS permissions or background activity launches: Hushline sends your text through the source notification's own `RemoteInput` direct-reply action. That means:

- It only works when the source app exposes a free-form direct-reply action and honours replies sent through its notification `PendingIntent` (WhatsApp, Signal, Telegram, Google Messages and most modern messaging apps do; apps with locked-down or missing reply actions will produce `Reply failed` in the log, and nothing is sent).
- It cannot verify the recipient beyond the notification's own conversation binding — the source app routes the reply. Test it on a trusted conversation first before using it broadly (e.g. while driving).
- Group chats are excluded in the "Driving auto-reply" template by default (`Not group chats`), and the template only runs while headphones/car audio are connected.
- The original notification is left in the shade. The reply text is recorded in the event's `detail` field and exports.

Auto-reply was added in 1.1.0; like any notification automation it depends on each messaging app's direct-reply implementation. If a particular app rejects background RemoteInput replies, Hushline reports `Reply failed` rather than claiming success.

### Live summary, auto-update, and data-safety details

- **Live summaries are Hushline's own notifications** in the `Live summaries` channel (LOW importance, silent, ongoing). Originals are either cancelled into the group or left in the shade when *Leave the original notifications in the shade* is checked. The summary card and its filtered in-app view show only items currently active in that rule's summary; **Clear** marks those items inactive and cancels the card without deleting logged events. A group summary notification is not counted as a separate source notification; individual child notifications are what get grouped.
- **Auto-update needs network only for GitHub.** The app declares `INTERNET` and `REQUEST_INSTALL_PACKAGES`. Checks use the public GitHub REST API (`/repos/leothefleo49/Hushline/releases/latest`) with a User-Agent and no account data; APK downloads are restricted to trusted GitHub HTTPS hosts. Nothing about your notifications, rules, or device is transmitted. You can turn automatic checks off; manual checks still work.
- **Android still confirms the install.** Hushline downloads and verifies automatically, but a sideloaded app cannot silently install an APK. First-time installs require enabling *Install unknown apps* for Hushline; Android then shows the package installer confirmation. If Hushline was installed/managed via ADB (e.g. `adb install -r Hushline.apk` on a Tailscale-connected phone), that route updates without any prompt and also keeps app data.
- **Rate limits:** unauthenticated GitHub API requests are limited to 60/hour per IP; Hushline checks at most every 15 minutes (plus throttled app-open checks), well under the limit.
- **Data safety scope:** snapshots and retention protection cover every in-place app update and schema migration. Uninstalling the app, tapping Android's *Clear storage*, or losing the device removes app-private files; export to a file (or `adb backup` where supported) for an off-device copy. The local snapshots are raw SQLite/prefs copies kept in `files/backups/` and are never pruned by Hushline.

### What is still deliberately not included

To keep Hushline focused, local-only, and safe:

- Phone-call rejection/answering (requires the Telecom default-dialer role or privileged call-screening APIs; calls are never auto-dismissed or auto-rejected by Hushline rules unless you explicitly target their notifications).
- Tasker intents, accessibility-service auto-taps, flashlight/speech actions, and a Wear OS companion app.
- Per-contact rules from the system contacts database (sender/chat text matching works without contacts permission).
- A map picker UI for locations (you can use *Use current location* or enter latitude/longitude and a radius).
- Per-rule custom vibration patterns (custom sounds are supported via Android's system sound picker; vibration uses the alert channel's pattern).

If you need these, they are good candidates for future releases; see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for extension points.

---

## Privacy by construction

Hushline is local-first. Starting in v1.2.0 its manifest requests `android.permission.INTERNET` **solely** for the GitHub auto-updater: fetching the public latest-release JSON from `api.github.com/repos/leothefleo49/Hushline/releases/latest` and downloading a verified `Hushline.apk` from this repository's GitHub Releases. No notification text, logs, rules, device identifiers, or usage data are sent anywhere. There is no analytics SDK, no crash reporter, no ad library, no account, and no backend. Automatic update checks can be disabled in Settings; only manual checks then use the network.

| Permission | Why Hushline needs it |
| --- | --- |
| Notification listener access (special access) | Read, classify, log, cancel, and snooze notifications |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Fetch the public latest GitHub release and download a verified update APK; evaluate the "network type" rule condition. No user/notification data is uploaded |
| `REQUEST_INSTALL_PACKAGES` | Hand a downloaded, hash- and signature-verified update APK to Android's package installer. The user still confirms each install in the system dialog |
| `POST_NOTIFICATIONS` | Show silent copies, digests, code cards, live summaries, update-ready notice, and urgent alerts/reminders |
| `QUERY_ALL_PACKAGES` | Resolve app labels/icons for arbitrary notification producers and the app picker |
| `RECEIVE_BOOT_COMPLETED` | Reschedule digests/reminders after reboot |
| `VIBRATE`, `WAKE_LOCK` | Alert/reminder channels and alarm delivery |
| `ACCESS_WIFI_STATE` | Optionally read the current Wi-Fi SSID locally for a Wi-Fi rule condition |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `NEARBY_WIFI_DEVICES` | Optional, requested only when you add a Wi-Fi name or location condition or tap *Use current* in the rule editor. Used to read the current SSID and latest location fix locally; never exported |
| `BLUETOOTH_CONNECT` | Guarded headset/Bluetooth context detection; the audio-device-name condition uses `AudioManager` output product names first |
| `SCHEDULE_EXACT_ALARM` | Optional precise digest/reminder timing; user-grantable "Alarms & reminders" access |
| `RECEIVE_SENSITIVE_NOTIFICATIONS` | Optional privileged app-op for Android 15+ OTP text; never granted at install |

Android cloud backup and device-transfer extraction are disabled (`allowBackup=false`, extraction rules exclude all domains). Exports happen only when you choose a destination via Android's file picker or share sheet. The auto-updater's only outbound traffic is HTTPS GET requests to `api.github.com` and GitHub release asset hosts; it never uploads app data. Local safety snapshots live in app-private storage and are never pruned by Hushline.

Note: `QUERY_ALL_PACKAGES` is a sensitive permission for Google Play distribution; Hushline is currently distributed as a sideloaded open-source APK, where this is appropriate for an app picker that lists notification-producing apps.

---

## The tiny neural network

| Property | Value |
| --- | --- |
| Architecture | 177 inputs → 16 hidden (ReLU) → 5 outputs (sigmoid) |
| Outputs | `urgent`, `important`, `promo`, `human`, `transactional` |
| Parameters | **2,933** |
| Weights | **2,912 bytes**, symmetric int8 per layer + float32 biases |
| Asset size | 10,492 bytes (`app/src/main/assets/tiny_net.json`) |
| Inputs | 160 hashed token/stem buckets (FNV-1a 32-bit, UTF-8) + 17 structured features |
| Structured features | group chat, `Sender:` pattern, OTP digits, URL, money, exclamation density, question mark, caps ratio, text length, word density, 5 category groups, call/missed-call wording, `@` mention, conversational cue density |
| Training | 487 examples: hand-curated + deterministic synthetic variety (no external data) |
| Held-out validation (18%, never trained on) | Urgent F1 0.778 · Important 0.816 · Promo 0.933 · Human 0.988 · Transactional 0.842 · exact multi-label subset 0.667 |
| Warm JVM inference | ~15 µs per prediction (unit benchmark; see `TinyNetTest`) · full on-device analysis averaged **~0.5 ms** over 17 events in a release-build Android 15 emulator run |

The model is intentionally tiny so it stays far below the noise floor of older phones. The full model card, feature list, training procedure, metrics, calibration rules, and limitations are in [docs/MODEL.md](docs/MODEL.md). The training script is checked in at [`model/train_tiny_net.py`](model/train_tiny_net.py).

**Calibration around the model:** OTP patterns, call/alarm metadata, declared promo categories, and Android redaction are applied as high-precision calibrations in `NeuralEngine`. MessagingStyle conversations receive a human-signal floor (≥ 80%) unless the promo gate fires, keeping the human score useful for rules and Autopilot on short unusual phrasing.

**Personal ranker:** Ten features — bias, five neural scores, screen-on, app engagement rate, app×hour engagement rate, group chat. It starts with calm priors and updates by online logistic SGD when you open, swipe, tap a silent copy, or give feedback. Weights are persisted locally and can be reset or frozen in Settings.

---

## Device support

- **Min SDK 26 (Android 8.0)**, target/compile SDK 35 (Android 15).
- Notification channels, `snoozeNotification`, `MessagingStyle.Message`, `getNotificationChannels`, and ranking channels are used with API guards where needed.
- Layouts are responsive `match_parent`/weights-based with edge-to-edge insets and day/night resources; no hard-coded device resolutions.
- No native ABI dependencies; pure Kotlin/JVM code plus Android framework/AndroidX views — works on ARMv7, ARM64, x86, x86_64.
- OEM tips: exclude Hushline from battery optimization, keep "Auto-start"/background permission on MIUI/ColorOS/OriginOS where applicable, and grant Alarms & reminders access for exact digest/reminder timing. The notification listener reconnects on boot and on `requestRebind()`. Locked/offline processes lose in-memory caches only; rules, cooldowns, snoozes, digests, reminders, habits, and logs persist.
- `onNotificationRemoved` reasons differ slightly by OEM; Hushline records the raw reason code for every event rather than hiding it.

---

## Build from source

Requirements: JDK 17, Android SDK Platform 35 and Build-Tools 35.0.0. Gradle wrapper is included (Gradle 8.13, AGP 8.13.0, Kotlin 2.2.20).

```bash
# Unit tests (107 tests)
./gradlew :app:testDebugUnitTest

# Debug APK
./gradlew :app:assembleDebug

# Release APK (minified/shrunk; signed if signing env vars are set, otherwise unsigned)
./gradlew :app:assembleRelease
```

Release signing uses environment variables `HUSH_SIGNING_STORE`, `HUSH_SIGNING_STORE_PASSWORD`, `HUSH_SIGNING_KEY_ALIAS`, `HUSH_SIGNING_KEY_PASSWORD` (never commit a keystore). The included GitHub Actions workflow builds tests + debug artifacts on pushes and publishes a signed release APK on version tags using repository secrets.

> **CI status note:** GitHub Actions runs for this repository were blocked at publish time by a GitHub account billing lock ("job was not started because your account is locked due to a billing issue"). The v1.0.0, v1.1.0, and v1.2.0 APKs on the Releases page were therefore built and signed locally from the same commits and signing key using the same environment variables. The workflow file is ready and will run once Actions billing/availability is restored.

### Trying it on an emulator with the test fixture

`testfixture/` is a tiny notification generator used only for manual device tests. It is opt-in via a Gradle property and is not part of the app:

```bash
./gradlew -PwithFixture=true :testfixture:assembleDebug
adb install -r testfixture/build/outputs/apk/debug/testfixture-debug.apk
adb shell pm grant com.leothefleo49.hushline.fixture android.permission.POST_NOTIFICATIONS

# Post a realistic group-chat burst with a real HIGH importance channel
adb shell am broadcast -a com.leothefleo49.hushline.fixture.POST \
  -n com.leothefleo49.hushline.fixture/.PostReceiver --es preset urgent_chat --ei id 101
```

Presets: `urgent_chat`, `group_chatter`, `direct_chat`, `silent_chat`, `work_mention`, `promo_high`, `promo_default`, `otp`, `delivery`, `news`, `calendar`, `bank`, `system`, and `custom` (with `--es title`, `--es text`, `--es channel high|default|low`).

---

## Testing

- **107 JVM unit tests** cover the feature extractor, quantized network behavior, type/group-chat classifier, OTP extraction false-positive guards, rule engine (time windows, day masks, all 12 actions including Auto-reply and Live summary, cooldowns, urgent breakthrough, Autopilot guardrails, VIP matching, Wi-Fi/audio/location conditions, Haversine distance), timing policy, personal ranker, habit store, rule JSON round-trips (priority, custom alert sounds, reply text, summary keep-originals flag, extended device conditions, legacy defaults), Live summary formatting (counts, type ordering, timestamps, truncation), updater logic (GitHub release parsing, asset selection, SHA-256/version/tag validation, trusted-URL allowlist, semver comparison), CSV/JSON/JSONL exports, and rule backups. Run `./gradlew :app:testDebugUnitTest`.
- **Signed release APK v1.2.0 verified on an Android 15 x86_64 emulator** (~1.75 MB, R8 minified/shrunk, `apksigner` v2/v3 verified, versionCode 3). In-place update from v1.1.0 (12 rules, 30 events, schema 2) migrated to schema 3 while preserving all 12 rules (including priorities) and 30 events; before migration it wrote `files/backups/pre-migration-v2-to-v3/` (raw schema-2 DB, 12 rules, 30 events) and then a `daily-2026-12-16` schema-3 snapshot. Only `summary_items` was added.
- **v1.2.0 end-to-end checks** (signed release APK):
  - **Live summary:** created the "Live summary group for promos, news & social" rule from the Templates dialog via UI; four fixture notifications (3 Promo, 1 News) produced one silent ongoing notification `id=600013` on channel `hush_live_summary` with title `Hushline summary · 4 notifications`, summary `3× Promo / marketing · 1× News`, and expanded bullets with arrival times (`22:32`), app, title, and preview. Events logged `LIVE_SUMMARY / GROUPED`; tapping the notification opened Hushline's Log filtered to the 4 active summary items; **Clear summary** marked items inactive, removed the card, and left all 41 logged events intact.
  - **Rule editor:** the Live summary action shows its explanation, "Leave the original notifications in the shade" checkbox, and urgent-breakthrough checkbox; the 14-template dialog lists both new live-summary templates.
  - **Data safety UI:** Settings shows `Forever (recommended — never auto-delete)`, `kept forever`, and `Safety backups: … 1 pre-update snapshot`; a manual **Back up local data now** snapshot was tested.
  - **Updater:** live GitHub check + verified download + Android installer flow against the published v1.2.0 release — see [Auto-update verification](#auto-update-verification) below.
- **v1.1.0 end-to-end checks** (release build + fixture with a real mutable RemoteInput reply action):
  - **Auto-reply:** fixture logged `REPLY_RECEIVED id=801 text=I'm driving right now — I'll get back to you soon.` and the event was `REPLIED / SENT`; while Pause was active the same notification was `ALLOWED` with a paused detail; after Resume a second auto-reply was sent and logged `SENT`.
  - **VIP breakthrough:** with VIP `Hiking crew`, a non-urgent group-chatter notification that would normally be muted was `BREAKTHROUGH` with detail naming the VIP and rule; the original stayed active.
  - **Custom alert sound:** a rule using `custom:content://settings/system/alarm_alert` posted a HIGH alert and created channel `hush_alert_custom_cf9ab659` with that sound URI and USAGE_ALARM.
  - **Wi-Fi condition:** a system notification matching rule `wifiSsid = AndroidWifi` was `DISMISSED / CONFIRMED` (fallback from transport info to `WifiManager.connectionInfo` was added after testing).
  - **Location condition:** a notification matching a 500 m radius around the device's reported fix was `DISMISSED / CONFIRMED`.
  - **Rule ordering:** UI ↑/↓ swapped two rules and persisted new priorities to SQLite.
  - **Pause/Resume:** Today dialog paused for 1 hour, showed `PAUSED until …` in the hero and resume button, skipped rules, then Resume cleared the pause and resumed processing.
  - **VIP UI + rule backup/restore:** VIP dialog pre-filled `Hiking crew`; Back up rules saved an 11-rule JSON via SAF containing priorities, custom sound URI, and reply text; Restore rules imported a 1-rule JSON via OpenDocument after confirmation, appending it disabled at the next priority. Testing caught and fixed an `applicationContext` dialog-theme crash in the restore confirmation.
  - **Rule editor UI:** new Wi-Fi/audio/location card rendered; *Use current audio* reported no connected headset; *Use current location* filled `39.237255, -123.150032`; Auto-reply and Custom alert field toggles worked; the system alert-sound picker launched without crashing.
- **v1.0.0 baseline also verified** in the same emulator: template creation via UI, Mute, Redact, Snooze → return/resurface, Compress & batch → digest release via exact alarm, Custom alert, Remind me (repeat + dismiss), Extract OTP (with ADB sensitive app-op), Autopilot suppression, urgent breakthrough, cooldown, mirror restore/open, feedback → ranker weight updates, reminder dismissal, and JSONL/CSV/JSON exports through the file picker (17 events, 59 JSON fields, 57 CSV columns).
- The fixture was also used to verify that channel metadata resolved through `Ranking.getChannel()` correctly classified HIGH channels as requesting sound + vibration + popup and LOW channels as quiet.

### Auto-update verification

The in-app updater was exercised end-to-end against the live GitHub repository and published v1.2.0 release:
- Unit tests cover release JSON parsing, APK asset selection, draft/prerelease/http rejection, semver ordering, trusted-URL allowlist, and SHA-256/version/tag validation.
- **Live check + error handling:** a staging build signed with the same key (`versionCode 2`, `versionName 1.1.0`, all v1.2 code) first reported a transient emulator DNS failure honestly in Settings (`Update check failed: Unable to resolve host "api.github.com"…`). A manual **Check GitHub for updates** then succeeded.
- **Download + verification:** the staging build fetched `api.github.com/.../releases/latest`, selected `Hushline.apk`, downloaded 1,749,579 bytes to `files/updates/Hushline-v1.2.0.apk`, and accepted it only after GitHub's SHA-256 (`76abf1bc…4c84`), package name, `versionCode 3 > 2`, versionName `1.2.0`, and signing-certificate match all passed. The downloaded file's SHA-256 matched the release asset exactly. Settings showed `Update 1.2.0 is downloaded and verified — tap Install update`; notification `710001` on `hush_updates` said `Hushline 1.2.0 ready to install`.
- **Installer flow:** tapping **Install update** first opened Android's **Install unknown apps** screen for Hushline; after enabling *Allow from this source*, tapping again launched `PackageInstallerActivity` (`Do you want to update this app?`). Confirming **Update** installed v1.2.0 (versionCode 3). Opening Hushline cleared pending path/version/tag, deleted the downloaded APK, set status to `Up to date · Hushline 1.2.0 is installed`, and kept all 13 rules and 5 safety snapshots intact.
- **Phone update:** on the connected Samsung SM-F766U (Android 17), `adb install -r Hushline.apk` over wireless ADB updated Hushline **1.1.0 (versionCode 2) → 1.2.0 (versionCode 3)** in place. `firstInstallTime` stayed `2026-12-16 19:39:17`, the signing certificate matched the installed v1.1.0 build (`b6f80437…b11b`), notification-listener access remained enabled, and the new version launched without crashes — so app data was preserved by Android's in-place update.

---

## Project structure

```
app/src/main/java/com/leothefleo49/hushline/
  HushApp.kt                 Application, prefs, rule store, change bus
  core/
    Models.kt                Data model, enums, JSON serialization, timing policy
    FeatureExtractor.kt      Hashed token/stem + structured features
    TinyNet.kt               Quantized MLP loader + inference
    Habits.kt                HabitStore, PersonalRanker, NeuralEngine, UrgentGate
    NotificationClassifier.kt  23-type + group-chat + OTP heuristics
    RuleEngine.kt            Schedule evaluator, cooldown tracker, rule evaluation, Autopilot, VIP gate
    RuleTemplates.kt         Fourteen starter rules
    LiveSummary.kt           Pure live-summary count/type/time formatting
    UpdateLogic.kt           Pure updater rules (release parsing, semver, digest/URL checks)
    NotificationParser.kt    StatusBarNotification → compact snapshot + alert profile
    NotificationReply.kt     RemoteInput direct-reply target extraction + send
    Exporter.kt              JSONL / JSON / CSV / rules backup formatting
  data/HushDatabase.kt       SQLite schema + additive migrations + queries
  data/DataSafety.kt         Pre-migration, daily, and manual raw DB + prefs snapshots
  service/
    HushNotificationListener.kt  Latency-critical listener pipeline
    MirrorPoster.kt          Channels + silent copies, digests, OTP cards, alerts, live summaries
    Managers.kt              Exact/inexact alarms, digest manager, reminders, live summary manager, device context
    UpdateManager.kt         GitHub release check, verified download, installer handoff, 15-min JobScheduler
    Receivers.kt             Mirror/alert actions, live-summary clear, alarm receiver, boot receiver
  ui/                        MainActivity + 5 fragments, rule editor, event audit,
                             app picker, export dialog, custom hour chart
model/                       Training script, metrics, example evaluator
testfixture/                 Opt-in test notification generator
docs/                        Architecture, model card, export schema, screenshots
```

More detail: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) · [docs/MODEL.md](docs/MODEL.md) · [docs/EXPORT_SCHEMA.md](docs/EXPORT_SCHEMA.md)

---

## Limitations & honest notes

- **Alert onset cannot be fully prevented by a third-party listener.** See "Stock Android alerts before listeners are called". Hushline minimizes latency and reports what happened; first milliseconds of sound are outside any third-party app's control on stock Android.
- **OTP reading is OS-restricted on Android 15+.** Hushline detects and labels hidden content; optional ADB app-op is documented above.
- **A tiny model trained on 487 examples is not a general-purpose LLM.** It recognizes patterns around urgency, marketing, human conversation, and transactions well in its domain, but unusual phrasing can still fool any head. Calibration heuristics, explicit rules, urgent breakthrough, and on-device personalization exist to compensate. Treat it as a fast prior, not an oracle.
- **Auto-reply depends on each app's direct-reply support.** Hushline only sends through the source notification's own RemoteInput action; apps without a free-form reply action log `Reply failed` and nothing is sent. Test on a trusted contact before broad use. Phone-call rejection, Tasker, accessibility taps, and Wear OS integration are still not included.
- **Wi-Fi name and location conditions need location permission** (an Android requirement for reading SSIDs) and location services. Last-known location depends on a recent system fix; reading SSIDs on Android 13+ also uses the Nearby Wi-Fi permission. Audio-device names come from active audio outputs and may be generic for some headsets.
- **Pause defers scheduled digests/reminders** until resume (explicit "Release now" still works). Active rules resume automatically at the pause end; tap Resume earlier to flush overdue items immediately.
- **Language:** The model and heuristics are English-centric; tokenization handles Unicode, and metadata-driven classification (MessagingStyle, calls, channels, declared promo, group flags) works in any language, but keyword/neural cues are trained on English examples.
- **Inexact timing without Alarms & reminders access:** digest and reminder alarms may be batched/delayed by the OS. Hushline flushes overdue items when it opens or the listener reconnects.
- **Silent copies replace originals.** They open the source app (or Hushline's audit view if the source has no launch intent) and cannot reproduce the source app's custom actions, inline reply, or live progress.
- **OEM behavior varies.** Swipe/removal reason codes, background restrictions, and notification cooldowns differ; Hushline records raw reason codes to keep audits transparent.
- **Live summaries are Hushline notifications.** Android does not let a third-party app turn another app's notifications into a system notification group in place; Hushline cancels grouped originals (unless you leave originals in the shade) and posts one silent ongoing card in the `Live summaries` channel. Original events stay in your permanent log even after **Clear summary**. Each rule gets its own live card (ID derived from the rule ID).
- **Auto-update installs need a system confirmation.** Background checking/downloading/verification is automatic, but Android requires the user to confirm installation of an update (and allow *Install unknown apps* for Hushline the first time). Fully unattended installs are only possible through an external ADB/device-management tool (e.g. `adb install -r` over Tailscale/Wi-Fi ADB), not from an ordinary sideloaded app.
- **Updater depends on GitHub.** Checks require network access to `api.github.com` and release asset hosts; unauthenticated API calls are rate-limited (60/hour/IP; Hushline checks about every 15 minutes), and if GitHub is unreachable the app keeps working with the current build. Auto-checks are opt-out in Settings.
- **Local snapshots survive updates, not uninstall.** Raw safety backups live in app-private storage and are never auto-deleted, but uninstalling Hushline or using Android's *Clear storage* removes them. Export notification data to a file for an off-device archive. Old backups are not restored automatically; they are raw SQLite/prefs copies retained for manual recovery.

---

## License

MIT © 2026 Hushline contributors. See [LICENSE](LICENSE).

BuzzKill is a separate product by Sam Ruston; all product names and trademarks belong to their respective owners. Comparisons here are based on publicly documented capabilities and are not an endorsement or claim of affiliation.
