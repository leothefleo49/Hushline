#!/usr/bin/env python3
"""Quick sanity evaluation of the exported quantized model on hand-written phrases."""
import json
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "model"))
import train_tiny_net as T  # noqa: E402

m = json.loads((ROOT / "app/src/main/assets/tiny_net.json").read_text())
w1 = np.array(m["w1Q"]).reshape(m["inputs"], m["hidden"]) * m["w1Scale"]
w2 = np.array(m["w2Q"]).reshape(m["hidden"], len(m["outputs"])) * m["w2Scale"]
b1 = np.array(m["b1"])
b2 = np.array(m["b2"])


def pred(title, text, cat="", group=0):
    x = T.featurize(title, text, cat, group)
    h = np.maximum(x @ w1 + b1, 0)
    return np.round(T.sigmoid(h @ w2 + b2), 2).tolist()


CASES = [
    ("Alex", "Please call me back immediately, I'm stranded and need help.", "", 0),
    ("Sarah", "Hey! How are you doing? Want to grab coffee next week?", "", 0),
    ("Weekend offer", "Exclusive members-only deal: 40% off your entire order until Sunday. Claim your offer now.", "", 0),
    ("Mom", "Can you bring home milk?", "", 0),
    ("Boss", "Can you review this document when you have a moment?", "", 0),
    ("Tinder", "You have a new match! Say hi to Alex.", "social", 0),
    ("Airbnb", "Your stay with Maria starts tomorrow. Check-in is at 3 PM.", "", 0),
    ("Unknown", "Your parcel is 5 stops away", "status", 0),
    ("Mom", "Dinner is ready, come downstairs", "", 0),
    ("News", "Severe thunderstorm warning until 8pm", "", 0),
    ("Shop", "Big sale this weekend only, up to 50 percent off", "", 0),
    ("Friend", "Are you free for dinner on Friday?", "", 0),
    ("Family", "Mom: Can you call me right now? Emergency!", "msg", 1),
    ("Hiking crew", "Ben: Anyone bringing snacks for Saturday?", "msg", 1),
    ("Bank", "Your verification code is 482913. Do not share it.", "", 0),
    ("Shop", "Your order has been delivered.", "", 0),
    ("Unknown", "Missed call from Mom", "missed_call", 0),
    ("Doctor", "Reminder: dentist appointment tomorrow at 9:00 AM", "reminder", 0),
]

print("heads:", m["outputs"])
for c in CASES:
    p = pred(*c)
    print(f"{c[1][:55]:55} -> U {p[0]:.2f} I {p[1]:.2f} P {p[2]:.2f} H {p[3]:.2f} T {p[4]:.2f}")
