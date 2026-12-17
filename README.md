# Hushline

**Quiet the noise. Keep what matters.**

Hushline is a local-first Android notification manager with a rule engine, an ultra-light on-device neural network, a habit-aware personal ranker, a full decision audit log, and first-class data export (JSON Lines, JSON, CSV).

It is an independent open-source project, **not affiliated with or endorsed by BuzzKill**.

[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?logo=android&logoColor=white)](#device-support)
[![No Internet Permission](https://img.shields.io/badge/permission-INTERNET%20not%20requested-0F766E)](#privacy-by-construction)
[![Tests](https://img.shields.io/badge/unit%20tests-96%20passing-15803D)](#testing)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

## Download for your phone

[![Download Hushline.apk](https://img.shields.io/badge/⬇_Download-Hushline.apk-0F766E?style=for-the-badge&logo=android&logoColor=white)](https://github.com/leothefleo49/Hushline/releases/latest/download/Hushline.apk)

**Permanent download link:** https://github.com/leothefleo49/Hushline/releases/latest/download/Hushline.apk

**One-tap landing page:** https://leothefleo49.github.io/Hushline/ — open it on your phone for a big Download button, QR code, screenshots, and install steps.

Scan the QR code with your phone camera to open the APK download directly:

<img src="docs/download-qr.png" width="190" alt="QR code for the latest Hushline APK" />

<sub>Current version: **v1.1.0** · Android 8.0+ · signed release APK · no `INTERNET` permission</sub>

---

## Screenshots

| Today | Notification log | Audit detail |
| --- | --- | --- |
| ![Today](docs/screenshots/today.png) | ![Log](docs/screenshots/log.png) | ![Audit detail](docs/screenshots/audit.png) |

| Rules | Insights | Settings |
| --- | --- | --- |
| ![Rules](docs/screenshots/rules.png) | ![Insights](docs/screenshots/insights.png) | ![Settings](docs/screenshots/settings.png) |

---

## Why Hushline?

Most notification managers stop at "app + keyword → dismiss". Hushline combines deterministic rules with actual on-device understanding, then proves what happened to every notification.

| Capability | What you get in Hushline |
| --- | --- |
| **11 rule actions** | Block, Dismiss, Mute (silent copy stays in shade), Redact, Snooze via Android, Compress & batch into one digest, Cooldown, Custom alert (built-in or custom sound), Remind me repeatedly, Auto-reply via the notification's own direct reply, Extract verification code |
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
| **Private by construction** | **No `INTERNET` permission at all.** No ads, trackers, accounts, cloud calls, or backup extraction. Data lives in app-private SQLite until you export or delete it |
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

Requires Android 8.0 (API 26) or newer. Targets Android 15 (API 35).

---

## Quick start

### Start from a template

Open **Rules → Templates** and pick one, then review and save. Twelve templates ship with Hushline:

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
- **Quiet on work Wi-Fi** — quiet social/news/promos on a named Wi-Fi network

Templates are never active until you save them. All rules are checked top-to-bottom; the first match wins. Use the **↑ / ↓** buttons on each rule card to change evaluation order at any time. The order is stored in the database (`priority`) and included in rule backups.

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

**Log** lists every notification Hushline has seen, newest first, with search + chips (Allowed, Blocked, Dismissed, Muted, Redacted, Snoozed, Compressed, Alerts, Replied, Cooldown, Leaks / failed). Tap an event for the full audit:

- **Source alert profile** — what the app's channel requested: sound, vibration, popup, fullscreen, channel name and importance.
- **Timing audit** — callback lag after post, time to issue the action after the callback, confirmation state, removal reason, and a verdict: *Quiet from source*, *Interrupted in time*, *Leak risk*, *Alert likely leaked*, or *Block failed*.
- **Neural analysis** — five scores, personal engagement prediction, inferred type + confidence, rule that decided.
- **Follow-up** — whether you opened or swiped it, restoration state, snooze window, digest batch.
- **Feedback** — mark *Important* or *Not important* to update your on-device personal ranker.
- **Restore as silent card** — suppressed events can be re-posted as silent cards.
- **Make a rule from this** — opens a pre-filled rule tailored to the event type.

**Export** is available from the Log toolbar and Settings. Choose JSON Lines (`.jsonl`), JSON (`.json`), or CSV (`.csv`), choose 24h / 7 days / 30 days / everything, then **Save file** (Android's file picker — e.g. Downloads or cloud drive) or **Share** (send to email, Drive, chat, etc.). JSON/JSONL include 59 fields per event and CSV has 57 columns; see [docs/EXPORT_SCHEMA.md](docs/EXPORT_SCHEMA.md).

Continually logged fields include removal confirmation, timing verdict, alert profile, rule, type, group-chat flag, neural scores, engagement score, batch ID, snooze time, follow-up action, feedback, and detail. Logs persist in SQLite and are auto-purged according to your retention choice (default 90 days; can be set to 7/30/90/365 days or forever).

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

Auto-reply is new in 1.1.0; like any notification automation it depends on each messaging app's direct-reply implementation. If a particular app rejects background RemoteInput replies, Hushline reports `Reply failed` rather than claiming success.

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

Hushline's manifest does **not** request `android.permission.INTERNET` (or any network access permission other than the normal `ACCESS_NETWORK_STATE` used to evaluate the "network type" rule condition). There is no analytics SDK, no crash reporter, no ad library, no account, and no backend.

| Permission | Why Hushline needs it |
| --- | --- |
| Notification listener access (special access) | Read, classify, log, cancel, and snooze notifications |
| `POST_NOTIFICATIONS` | Show silent copies, digests, code cards, and urgent alerts/reminders |
| `QUERY_ALL_PACKAGES` | Resolve app labels/icons for arbitrary notification producers and the app picker |
| `RECEIVE_BOOT_COMPLETED` | Reschedule digests/reminders after reboot |
| `VIBRATE`, `WAKE_LOCK` | Alert/reminder channels and alarm delivery |
| `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` | Evaluate network type and (optionally) read the current Wi-Fi SSID locally |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `NEARBY_WIFI_DEVICES` | Optional, requested only when you add a Wi-Fi name or location condition or tap *Use current* in the rule editor. Used to read the current SSID and latest location fix locally; never exported |
| `BLUETOOTH_CONNECT` | Guarded headset/Bluetooth context detection; the audio-device-name condition uses `AudioManager` output product names first |
| `SCHEDULE_EXACT_ALARM` | Optional precise digest/reminder timing; user-grantable "Alarms & reminders" access |
| `RECEIVE_SENSITIVE_NOTIFICATIONS` | Optional privileged app-op for Android 15+ OTP text; never granted at install |

Backups and device-transfer extraction are disabled (`allowBackup=false`, extraction rules exclude all domains). Exports happen only when you choose a destination via Android's file picker or share sheet.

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
# Unit tests (96 tests)
./gradlew :app:testDebugUnitTest

# Debug APK
./gradlew :app:assembleDebug

# Release APK (minified/shrunk; signed if signing env vars are set, otherwise unsigned)
./gradlew :app:assembleRelease
```

Release signing uses environment variables `HUSH_SIGNING_STORE`, `HUSH_SIGNING_STORE_PASSWORD`, `HUSH_SIGNING_KEY_ALIAS`, `HUSH_SIGNING_KEY_PASSWORD` (never commit a keystore). The included GitHub Actions workflow builds tests + debug artifacts on pushes and publishes a signed release APK on version tags using repository secrets.

> **CI status note:** GitHub Actions runs for this repository were blocked at publish time by a GitHub account billing lock ("job was not started because your account is locked due to a billing issue"). The v1.0.0 and v1.1.0 APKs on the Releases page were therefore built and signed locally from the same commits and signing key. The workflow file is ready and will run once Actions billing/availability is restored.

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

- **96 JVM unit tests** cover the feature extractor, quantized network behavior, type/group-chat classifier, OTP extraction false-positive guards, rule engine (time windows, day masks, all 11 actions including Auto-reply, cooldowns, urgent breakthrough, Autopilot guardrails, VIP matching, Wi-Fi/audio/location conditions, Haversine distance), timing policy, personal ranker, habit store, rule JSON round-trips (priority, custom alert sounds, reply text, extended device conditions, legacy defaults), CSV/JSON/JSONL exports, and rule backups. Run `./gradlew :app:testDebugUnitTest`.
- **Signed release APK v1.1.0 verified on an Android 15 x86_64 emulator** (1.73 MB, R8 minified/shrunk, `apksigner` v2/v3 verified). In-place update from v1.0.0 migrated SQLite schema v1 → v2 (`priority = id`) while preserving all existing rules and events.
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
    RuleTemplates.kt         Twelve starter rules
    NotificationParser.kt    StatusBarNotification → compact snapshot + alert profile
    NotificationReply.kt     RemoteInput direct-reply target extraction + send
    Exporter.kt              JSONL / JSON / CSV / rules backup formatting
  data/HushDatabase.kt       SQLite schema + queries
  service/
    HushNotificationListener.kt  Latency-critical listener pipeline
    MirrorPoster.kt          Channels + silent copies, digests, OTP cards, alerts
    Managers.kt              Exact/inexact alarms, digest manager, reminders, device context
    Receivers.kt             Mirror/alert actions, alarm receiver, boot receiver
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

---

## License

MIT © 2026 Hushline contributors. See [LICENSE](LICENSE).

BuzzKill is a separate product by Sam Ruston; all product names and trademarks belong to their respective owners. Comparisons here are based on publicly documented capabilities and are not an endorsement or claim of affiliation.
