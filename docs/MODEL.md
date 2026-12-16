# Hushline Tiny Neural Network — Model Card

Hushline's "understanding" comes from three small on-device components plus rules:

1. **TinyNet** — a quantized multi-label MLP (`177 → 16 → 5`) for content signals.
2. **Metadata calibration + hybrid type/group classifier** — high-precision notifications metadata and heuristics around the network.
3. **PersonalRanker** — an online 10-feature logistic model that learns whether *you* engage with a notification (plus per-app/hour habit counters).

Everything runs locally. No model calls, datasets, or telemetry leave the device.

---

## 1. TinyNet

### Architecture

```
Input: 177 float features
  ├─ 0..159   hashed token + 5-char stem buckets (FNV-1a 32-bit, mod 160)
  └─ 160..176 17 structured metadata/density features
Hidden: 16 units, ReLU
Output: 5 units, sigmoid (independent binary heads)
  [urgent, important, promo, human, transactional]
```

| Metric | Value |
| --- | --- |
| Parameters | 2,933 (`177×16 + 16 + 16×5 + 5`) |
| Quantized weights | 2,912 int8 values, symmetric per-layer scale + float32 biases |
| Weight payload | 2,912 bytes |
| Asset (`tiny_net.json`) | 10,492 bytes |
| Hidden activation | ReLU |
| Output activation | Sigmoid |
| Loaded representation | Float32 arrays dequantized once at startup; inference allocates only one 16-float hidden buffer and one 5-float output buffer |

### Features

**Token features (0..159).** Text = title + body, lowercased (`Locale.ROOT`). Tokens are runs of Unicode letters/numbers. Each token adds 1.0 to its FNV-1a bucket; tokens of length ≥ 6 also add 0.5 to the bucket of their first 5 characters (a cheap stem signal for unseen inflections). Bucket counts are capped at 3.0 and scaled by 0.66. This is mirrored bit-for-bit in `FeatureExtractor.kt` and `model/train_tiny_net.py`.

**Structured features (160..176).**

| Index | Feature |
| --- | --- |
| 160 | Group chat (1/0) |
| 161 | Body starts with `Sender: text` pattern |
| 162 | OTP digits extracted with context |
| 163 | URL present |
| 164 | Money/currency pattern present |
| 165 | Exclamation marks count / 3 (capped) |
| 166 | Question mark present |
| 167 | ASCII uppercase ratio |
| 168 | Body length / 200 (capped) |
| 169 | Word count / 30 (capped) |
| 170 | Declared category is message/social/email |
| 171 | Declared category is `promo` only (recommendation categories are not counted as promos) |
| 172 | Declared category is event/reminder/alarm |
| 173 | Declared category is progress/status/service/system/navigation/transport/error |
| 174 | Call/missed-call wording or category |
| 175 | `@` mention present in body |
| 176 | Conversational cue density: count of common chat function words / 4 (capped) |

### Training data

- **487 unique examples** generated entirely inside `model/train_tiny_net.py`:
  - hand-written examples across urgent messages, casual chat, group chatter/mentions, promo/spam, OTP codes, missed calls, deliveries, orders/banking/travel, security alerts, calendar/reminders/alarms, news/social, health, system/media, and tricky/ambiguous cases;
  - deterministic synthetic variations (more names, phrasings, and vocabulary; no randomness, no external datasets, no user data).
- Soft labels in `[0, 1]` express nuance (e.g., an OTP is urgent/important/transactional but not human; delivery is important/transactional but not urgent).
- Examples describe notification title/text/category/group flag only; no personal data.

### Training procedure

- Loss: binary cross-entropy on five independent sigmoid heads.
- Optimizer: Adam (β1 0.9, β2 0.999, ε 1e-8), cosine-decayed learning rate from 0.02, 450 epochs, full-batch.
- L2: 1e-3. Hidden width 16 selected after comparing widths 12/16/24 and regularization strengths on held-out validation; wider models overfit more.
- Deterministic seed 4217.
- A validation model is trained on 82% of examples and evaluated on the untouched 18% (88 examples). The final model is then retrained on all 487 examples with the same recipe.
- Int8 quantization (symmetric per weight matrix) is applied for export.

### Held-out validation (validation-only model, quantized int8)

| Head | Accuracy | F1 | Positive examples |
| --- | --- | --- | --- |
| urgent | 0.908 | 0.778 | 20 |
| important | 0.793 | 0.816 | 54 |
| promo | 0.977 | 0.933 | 16 |
| human | 0.988 | 0.988 | 42 |
| transactional | 0.931 | 0.842 | 20 |
| exact 5-label subset | 0.667 | — | 88 total |

Float32 and int8 validation metrics matched at 3 decimals (quantization is nearly lossless at this size). Full metrics are in `model/metrics.json`.

Final-fit numbers on all 487 examples (training fit, **not** a generalization estimate): urgent F1 0.938 · important 0.924 · promo 0.987 · human 0.992 · transactional 0.991 · subset 0.865.

### Speed

- Warm JVM unit benchmark (`TinyNetTest`): **~15 µs** per prediction in the final local run (average over 2,000 calls after 200 warmups).
- Release-build Android 15 x86_64 emulator: **~0.5 ms** average full analysis time (feature extraction + network + calibration + classifier + ranker) over 17 real test notifications (`460.8 µs` displayed in Insights). Debug builds under JIT are slower during cold start; `Prefs.recordInference` ignores >5 ms outliers and keeps an exponential moving average so the displayed metric reflects warm steady state. Release builds are R8-optimized and shrunk to 1.7 MB.
- Model size, load time, and compute are intentionally tiny so the listener remains responsive on low-end phones.

### Calibration around TinyNet (in `NeuralEngine`)

The network is the prior; metadata is the hard evidence.

- **OTP present** → `urgent ≥ 0.86`, `important ≥ 0.92`, `transactional ≥ 0.88`, `promo ≤ 0.12`.
- **Call / missed call / CallStyle** → `urgent ≥ 0.88`, `important ≥ 0.90`, `promo ≤ 0.05`.
- **Alarm category** → `urgent ≥ 0.88`, `important ≥ 0.92`, `promo ≤ 0.05`.
- **Declared promo category** → `promo ≥ 0.82`.
- **MessagingStyle chat** → `human ≥ 0.80` when `promo < 0.55` (marketing that abuses MessagingStyle is not lifted).
- **`msg`/`email` categories** with some raw human signal and low promo/transactional scores → modest human boost (up to 0.85).

These calibrations are why the human head can stay modest on raw out-of-vocabulary phrasing without breaking chat-related rules: real chat notifications carry `MessagingStyle`/category metadata.

### Known limitations

- Small training set (487 examples) and 160 hashed text buckets mean unusual phrasing, sarcasm, mixed languages, or long marketing copy can receive miscalibrated scores.
- The raw **human** head is the weakest on very short out-of-vocabulary messages; the MessagingStyle calibration compensates for real chat notifications, but non-messaging-style informal texts may score lower.
- Training is English-centric. Unicode tokenization works, but semantics outside English rely more on metadata, declared categories, and personalization.
- Scores are probabilities of *pattern membership* from a synthetic training distribution, not calibrated real-world frequencies.
- The model is not a safety or emergency classifier; urgent breakthrough additionally uses explicit wording and critical type/score gates.

### Retraining

```bash
python model/train_tiny_net.py      # rewrites app/src/main/assets/tiny_net.json + model/metrics.json
python model/eval_examples.py       # prints quantized predictions on hand-written phrases
./gradlew :app:testDebugUnitTest    # includes model shape/quality tests
```

If you change the architecture (inputs/hidden), update the numeric expectations in `TinyNetTest`, UI copy, and README/docs. Keep `FeatureExtractor.kt` and `train_tiny_net.py` in lockstep: tokenization, FNV-1a hashing, bucket count, stems, and all structured features must match exactly.

---

## 2. Hybrid type & group-chat classifier

A rule-based layer over extracted metadata and network scores labels 23 types:

`MESSAGE, GROUP_CHAT, OTP, CALL, MISSED_CALL, EMAIL, CALENDAR, ALARM, REMINDER, PROMO, NEWS, SOCIAL, DELIVERY, TRANSACTION, SECURITY, TRAVEL, HEALTH, MEDIA, DOWNLOAD, NAVIGATION, SYSTEM, SENSITIVE, OTHER`

Precedence highlights:

1. `SENSITIVE` if body equals/contains Android's "Sensitive notification content hidden" redaction message.
2. Missed-call wording/category → `MISSED_CALL`; call category/CallStyle → `CALL`.
3. Extracted OTP → `OTP` (beats MessagingStyle; avoids miscalling OTP SMS a chat).
4. Alarm category/package/wording → `ALARM`.
5. Declared `promo` category or strong neural promo with low human/transactional → `PROMO`.
6. MessagingStyle → `GROUP_CHAT`/`MESSAGE` (spam with strong promo + low human can still classify as `PROMO`).
7. Social engagement, calendar/event, reminder, delivery, travel, security, health, transaction, news, promo phrases, navigation, media, download, email, `msg`, known chat packages, system, remote input, then neural fallback.

**Group chat detection** uses:
- explicit `EXTRA_IS_GROUP_CONVERSATION`,
- two or more distinct message senders in a MessagingStyle stack,
- a `Sender: message` body prefix when the notification is in a chat context (MessagingStyle, known chat package, or `msg` category).

Known chat packages (prefix-matched): WhatsApp, Telegram, Signal, Facebook Messenger/Orca, Discord, Slack, Microsoft Teams, Google Messages, Samsung Messages, AOSP MMS, Viber, LINE, KakaoTalk, WeChat, Google Chat/Dynamite, LinkedIn Messaging. Unknown chat apps still work through MessagingStyle metadata and the heuristics.

**OTP extraction false-positive guards** (tested):
- Numeric codes require code/verification wording and are rejected when promo signals (`save`, `% off`, `coupon`, `promo`, `deal`, `sale`, …) are present without strong verification words.
- Alphanumeric codes require strong verification wording (`verification`, `one-time`, `passcode`, `security code`, `Steam Guard`, etc.), URLs/emails are stripped first, and coupon wording can never trigger an OTP.
- `"Use code SAVE50"`, `"Use code 1234 to save 20% off"`, `"Enter promo code 5555"`, and verification-link URLs all return no code in tests.

---

## 3. HabitStore and PersonalRanker

### HabitStore

- Keyed by `(package, hour)` in memory, synchronized; persisted to `app_stats` asynchronously.
- `shown` increments only when a notification is visible (delivered or kept as a silent copy) — suppressed-hidden items do not punish the app's rate.
- `opened` increments when the original is clicked, when a Hushline mirror is tapped, or when an urgent alert is opened.
- `ignored` increments when the original is swiped/dismissed or a mirror is dismissed without opening.
- Bayesian-smoothed rates: `(engaged + 1) / (shown + 4)`, so one event cannot dominate.

### PersonalRanker

Ten features:

| # | Feature |
| --- | --- |
| 0 | Bias (1.0) |
| 1 | Neural urgent |
| 2 | Neural important |
| 3 | Neural promo |
| 4 | Neural human |
| 5 | Neural transactional |
| 6 | Screen on (1/0) |
| 7 | App engagement rate |
| 8 | App×hour engagement rate |
| 9 | Group chat (1/0) |

- **Prior weights:** bias −0.55, urgent +1.35, important +0.75, promo −1.25, human +0.45, transactional +0.25, screen-on +0.25, app rate +1.10, hour rate +0.65, group −0.10.
- **Updates:** online logistic SGD (`lr = 0.09`, tiny L2), weight clamp ±6, bias clamp [−3, 2.5]; increments `updates` and persists weights to private SharedPreferences.
- **Signals:** opens (positive), swipes/dismissals (negative), mirror taps (positive), mirror dismissals (negative), explicit Important/Not-important feedback.
- Can be frozen (`Learn from my habits` off) or reset to prior weights in Settings. Frozen mode still uses current weights for predictions.
- `output` is `sigmoid(score)` — shown as "Personal engagement prediction" in event detail and compared against Autopilot thresholds: Conservative 0.22, Balanced 0.34, Aggressive 0.48; the effective threshold is ×0.85 while the screen is on.

### Autopilot guardrails

Autopilot is **off by default** and only runs when no explicit rule matches. It never suppresses:

- ongoing notifications,
- CALL, MISSED_CALL, ALARM, OTP, SECURITY, HEALTH,
- notifications with urgency ≥ 0.55 or urgent-gate wording/types (calls, alarms, OTP, emergency/help/stranded/etc.),
- direct `@` mentions with urgency ≥ 0.30,
- strong human messages (`human ≥ 0.75` and `urgent ≥ 0.25`),
- resurfaced snoozed notifications.

Held items become silent Hushline copies (decision `AUTOPILOT`, mirror mode silent) so they remain available at a glance.

---

## 4. Privacy & model governance

- No user notification text is used to train or update TinyNet. TinyNet weights only change when a developer retrains and ships a new asset.
- Personalization is local: a 10-float logistic vector updated on-device from your interactions.
- Habit counters and ranker weights live in app-private storage; they are included in neither exports nor backups (exports contain raw events and scores; rules backup contains rules only).
- Feedback does not rewrite TinyNet; it updates the 10-float personal ranker.
