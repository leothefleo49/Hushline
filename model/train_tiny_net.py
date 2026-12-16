#!/usr/bin/env python3
"""Train Hushline's tiny on-device notification model.

Architecture: 176 -> 24 (ReLU) -> 5 (sigmoid)
  * 160 hashed character-folded word buckets (FNV-1a, mirrored bit-for-bit in Kotlin)
  * 16 structured metadata signals
  * 5 heads: urgent, important, promo, human, transactional
Weights are quantized to symmetric int8 per layer (~2.8 KB), biases stay float32.

Run from the repository root:
    python model/train_tiny_net.py
Writes app/src/main/assets/tiny_net.json and model/metrics.json.
"""
from __future__ import annotations

import json
import math
import re
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent.parent
TEXT_BUCKETS = 160
N_FEATURES = 177
N_HIDDEN = 16
HEADS = ["urgent", "important", "promo", "human", "transactional"]
SEED = 4217

# ---------------------------------------------------------------------------
# Dataset: hand-curated, privacy-free examples spanning common notification types.
# Soft labels (0..1) let the model express nuance, e.g. an OTP is urgent but not
# a human conversation, and a delivered-package alert is important but not urgent.
# ---------------------------------------------------------------------------
DATA: list[tuple[str, str, str, int, list[float]]] = []


def add(title: str, text: str, cat: str = "", group: int = 0,
        urgent: float = 0, important: float = 0, promo: float = 0,
        human: float = 0, transactional: float = 0) -> None:
    DATA.append((title, text, cat, group, [urgent, important, promo, human, transactional]))


# --- Urgent direct messages -------------------------------------------------
for title, text in [
    ("Mom", "Can you call me right now? It's urgent."),
    ("Dad", "Please call me back as soon as you see this, it's an emergency."),
    ("Sarah", "Are you almost home? The front door is wide open."),
    ("Alex", "I need the files ASAP, the meeting starts in 10 minutes."),
    ("Boss", "Can you jump on a call right now? Production is down."),
    ("Jess", "Emergency — I'm stranded at the airport, can you pick me up?"),
    ("Landlord", "Water is leaking into the apartment below, please call immediately."),
    ("Dr. Patel", "Your appointment is in 30 minutes. Please confirm you can make it."),
    ("Leo", "Help! I locked myself out, are you nearby?"),
    ("Nina", "Please answer the phone, it's about Grandma."),
    ("Sam", "Change of plans — can you be here in 15 minutes?"),
    ("Priya", "URGENT: the client wants the revised deck before 2pm today."),
    ("Tom", "Call me now, I have the keys and I'm outside your building."),
    ("Maya", "The school just called, please pick up your phone right away."),
    ("Liam", "We have to leave now or we'll miss the train, where are you?"),
    ("Anna", "Are you okay? You haven't answered, please reply."),
    ("Building manager", "Fire alarm test is happening now, please evacuate if needed."),
    ("Unknown", "Missed call from +1 415 555 0138"),
    ("Unknown", "Incoming call from +44 7700 900123"),
    ("Dad", "Missed call · 2 calls"),
    ("Mom", "Need your help with something right now, call me."),
    ("Rachel", "The babysitter cancelled, can you come home immediately?"),
    ("Mark", "Server is on fire, need you on the incident call now."),
    ("Group", "Mike: @you can you jump on the incident bridge? Production is down."),
    ("Work chat", "Elena: @you we're locked out of the admin panel, can you help now?"),
    ("Family", "Mom: @Leo please call us, it's about Dad."),
    ("Study group", "Ava: @you did you take the exam keys? Exam starts in 20 minutes!"),
    ("Team", "Dan: @you the client is waiting on the final file, can you send it now?"),
    ("Hiking crew", "Ben: @you we lost the trail and it's getting dark, call us."),
    ("Neighbors", "Chris: @you can someone let the fire department in? Smoke in hallway."),
]:
    add(title, text, "message", 1 if ":" in text and "@" in text else 0,
        urgent=0.95 if "missed call" not in text.lower() else 0.85,
        important=0.95, human=0.85 if ":" not in text else 0.7)

# --- Ordinary direct messages ----------------------------------------------
for title, text in [
    ("Mom", "Good night, love you ❤️"),
    ("Mom", "Did you eat yet? There's leftovers in the fridge."),
    ("Dad", "Happy birthday! So proud of you."),
    ("Sarah", "Hey! How are you doing?"),
    ("Alex", "Sounds good, see you tomorrow at lunch."),
    ("Jess", "Haha that's hilarious 😂"),
    ("Leo", "Thanks so much for your help earlier!"),
    ("Nina", "Are we still on for coffee next week?"),
    ("Sam", "I'll be there around 7, save me a seat."),
    ("Priya", "Just sent you the photos from the trip."),
    ("Tom", "No worries, take your time."),
    ("Maya", "What are you watching tonight?"),
    ("Liam", "Great seeing you today, let's catch up soon."),
    ("Anna", "Can you send me the recipe when you get a chance?"),
    ("Rachel", "This song reminded me of you."),
    ("Oliver", "Did you finish that book I lent you?"),
    ("Chloe", "I'm running about ten minutes late, sorry!"),
    ("Ethan", "Good morning! Hope you have a great day."),
    ("Zoe", "Haha yes exactly!"),
    ("Noah", "Let me know if you need anything else."),
    ("Unknown", "Hey it's me, my phone died. What's up?"),
    ("Mum", "Do you want me to bring anything for dinner?"),
    ("Dan", "That movie was so good, we should watch the sequel."),
    ("Ava", "I left my umbrella at yours, can I grab it this weekend?"),
    ("Ben", "Thank you! You're the best."),
    ("Group", "Lily: I'll bring snacks for movie night."),
    ("Group", "Sam: Did anyone see the game last night?"),
    ("Group", "Elena: Haha okay who's bringing the card games?"),
    ("Family", "Dad: I'll fire up the grill around six."),
    ("Family", "Mom: Don't forget to send birthday wishes to Aunt Sue!"),
    ("Study group", "Ava: I think chapter 4 is the tricky one."),
    ("Hiking crew", "Ben: Weather looks perfect for Saturday!"),
    ("Neighbors", "Chris: Has anyone seen a brown dog wandering around Elm Street?"),
    ("Team", "Dan: Happy Friday everyone!"),
    ("Work chat", "Elena: Lunch order is here, come grab yours."),
]:
    add(title, text, "message", 1 if title in {"Group", "Family", "Study group", "Hiking crew", "Neighbors", "Team", "Work chat"} else 0,
        urgent=0.04, important=0.45 if ":" in text else 0.58, human=0.97)
for title, text in [
    ("Sam", "lol same"),
    ("Jess", "omw"),
    ("Maya", "yesss"),
    ("Tom", "ok"),
    ("Chloe", "??"),
    ("Ethan", "On my way!"),
]:
    add(title, text, "message", 0, urgent=0.06, important=0.5, human=0.95)

# --- Group chat chatter & mentions ------------------------------------------
for title, text, mention in [
    ("Hiking crew", "Ben: Is anyone bringing a tent?", False),
    ("Hiking crew", "Ben: @you are you coming on Saturday?", True),
    ("Family", "Aunt Sue: Who's picking up Grandma?", False),
    ("Family", "Uncle Joe: @you can you grab ice on the way?", True),
    ("Neighborhood", "Chris: The package thief struck again on Elm St.", False),
    ("Neighborhood", "Chris: @you did you see the delivery van outside?", True),
    ("Class of 2026", "Mia: Does anyone have notes from today's lecture?", False),
    ("Class of 2026", "Mia: @you can you share the study guide before the exam?", True),
    ("Team", "Dan: Standup moved to 10:30 tomorrow.", False),
    ("Team", "Dan: @you can you demo the new build at standup?", True),
    ("Gaming", "Kai: Anyone up for a match tonight?", False),
    ("Gaming", "Kai: @you we need one more player for ranked, join?", True),
    ("Book club", "Nora: Next month's pick is The Left Hand of Darkness.", False),
    ("Book club", "Nora: @you did you finish the last chapter?", True),
]:
    add(title, text, "message", 1, urgent=0.55 if mention else 0.1,
        important=0.8 if mention else 0.32, human=0.85)

# --- Emails -----------------------------------------------------------------
for title, text, urgent, imp, human in [
    ("Quick question about the proposal", "Hi, do you have five minutes tomorrow to review the budget section?", 0.08, 0.62, 0.85),
    ("Following up on yesterday's call", "Thanks for your time. I've attached the notes we discussed.", 0.06, 0.58, 0.85),
    ("Weekend plans", "Are you free for dinner on Saturday? Let me know what works.", 0.05, 0.55, 0.9),
    ("Contract ready for signature", "Please review and sign the attached agreement by Friday.", 0.25, 0.78, 0.6),
    ("Re: Invoice #2041", "Looks correct, go ahead and process the payment.", 0.15, 0.62, 0.8),
    ("Interview invitation", "We'd love to schedule a 30 minute call next week. What times work for you?", 0.2, 0.8, 0.7),
    ("Your weekly newsletter", "This week: 10 productivity tips, our favorite apps, and a note from the editor.", 0.02, 0.2, 0.0),
    ("Big Summer Sale starts now", "Up to 70% off thousands of items. Limited time only — shop now!", 0.02, 0.08, 0.0),
    ("Your order has shipped", "Package #A39281 is on its way. Estimated delivery Tuesday.", 0.08, 0.65, 0.0),
    ("Password reset requested", "We received a request to reset your password. If this wasn't you, secure your account now.", 0.75, 0.9, 0.0),
    ("Security alert: new sign-in", "A new sign-in to your account from an unrecognized device in Kyiv, Ukraine.", 0.82, 0.95, 0.0),
]:
    add(title, text, "email", 0, urgent=urgent, important=imp, promo=0.9 if "sale" in title.lower() else 0.0,
        human=human, transactional=0.0 if human > 0.5 else 0.85)

# --- OTP / verification codes -----------------------------------------------
for title, text in [
    ("Messages", "Your verification code is 482913. Do not share this code with anyone."),
    ("Hushline Bank", "482913 is your one-time passcode. It expires in 10 minutes."),
    ("Google", "G-739204 is your Google verification code."),
    ("WhatsApp", "Your code is 614-882. Enter it to verify your phone number."),
    ("Slack", "Your Slack confirmation code: 882041"),
    ("Microsoft", "Use security code 102938 to sign in to your account."),
    ("Instagram", "Your login code is 552901. Never share it."),
    ("Uber", "Your Uber code is 8842."),
    ("Binance", "Verification code: 739102. Withdrawal requested from a new device."),
    ("Apple", "Your Apple ID verification code is 610482. Don't share it."),
    ("PayPal", "Your security code is 884219. Don't share this code with anyone."),
    ("Discord", "Your verification code is 119304. It expires in 5 minutes."),
    ("Bank of America", "Your temporary PIN is 731905. Never share your PIN."),
    ("Delivery app", "Your delivery confirmation code is 4417. Give it to your driver."),
    ("Steam", "Steam Guard code: J4K9Q. Don't share it with anyone."),
]:
    add(title, text, "", 0, urgent=0.86, important=0.95, transactional=0.95)

# --- Calls / missed calls ---------------------------------------------------
for title, text in [
    ("Alex", "Missed call"),
    ("Mom", "Missed call from Mom"),
    ("Unknown", "Declined call"),
    ("Dr. Patel", "Missed call · Mobile"),
    ("Unknown", "Missed call from +1 202 555 0173"),
    ("Work", "2 missed calls"),
]:
    add(title, text, "missed_call", 0, urgent=0.7, important=0.8, human=0.2)

# --- Calendars, reminders, alarms ------------------------------------------
for title, text, cat, u, imp, tr in [
    ("Standup", "Starts in 10 minutes · 10:00 – 10:15", "event", 0.65, 0.85, 0.4),
    ("Dentist appointment", "Reminder: dentist appointment tomorrow at 9:00 AM", "reminder", 0.15, 0.8, 0.4),
    ("Pick up kids", "Reminder: pick up the kids from school at 3pm", "reminder", 0.7, 0.9, 0.3),
    ("Design review", "Design review starts in 5 minutes. Join the video call.", "event", 0.7, 0.88, 0.4),
    ("Launch deadline", "Deadline: submit the final report today at 5pm", "reminder", 0.6, 0.88, 0.3),
    ("Wake up", "Alarm · 7:00 AM", "alarm", 0.9, 0.95, 0.1),
    ("Timer", "Timer finished · 10 minutes", "alarm", 0.85, 0.85, 0.1),
    ("Don't forget", "Don't forget to take your medication at 8pm", "reminder", 0.45, 0.82, 0.2),
    ("Flight check-in", "Check in for your flight to Lisbon opens now", "event", 0.3, 0.72, 0.7),
    ("Meeting with Sarah", "Starts in 1 hour · Zoom", "event", 0.25, 0.7, 0.4),
]:
    add(title, text, cat, 0, urgent=u, important=imp, transactional=tr)

# --- Delivery / logistics ---------------------------------------------------
for title, text in [
    ("Amazon", "Your package was delivered. Tap to see where it was left."),
    ("UPS", "Your package is out for delivery and will arrive today between 2 and 4 PM."),
    ("FedEx", "Your shipment is now out for delivery."),
    ("DoorDash", "Your order is on the way! Track your driver live."),
    ("Uber Eats", "Your food is almost there — your courier is 3 stops away."),
    ("DHL", "Your parcel has arrived at the local sorting center."),
    ("USPS", "Your package could not be delivered. Please reschedule delivery."),
    ("Instacart", "Your shopper is heading to the store now."),
    ("Amazon", "Arriving today: your package is 8 stops away."),
    ("ASOS", "Good news — your order has been dispatched and is on its way."),
    ("Local courier", "Your delivery driver is nearby. Share your gate code to help them find you."),
    ("Flipkart", "Your order is arriving tomorrow. Get ready!"),
]:
    add(title, text, "status", 0, urgent=0.2 if "out for delivery" in text or "arriving today" in text or "nearby" in text else 0.05,
        important=0.68, transactional=0.95)

# --- Orders, banking, receipts, bookings -----------------------------------
for row in [
    ("Order confirmed", "Thanks for your order #4821. We'll email you when it ships.", 0.05, 0.62, 0.95),
    ("Receipt from Blue Bottle", "Your receipt for $6.45 at Blue Bottle Coffee.", 0.02, 0.35, 0.95),
    ("Chase", "A $23.99 purchase was made on your card ending 4821 at Netflix.", 0.15, 0.55, 0.95),
    ("Venmo", "Maya paid you $42.00 for dinner.", 0.08, 0.55, 0.9),
    ("Bank alert", "Your account balance is low: $18.42 remaining.", 0.45, 0.8, 0.95),
    ("Stripe", "Payout of $1,250.00 is on its way to your bank account.", 0.1, 0.55, 0.95),
    ("Booking.com", "Your reservation at Hotel Aurora is confirmed for June 12–15.", 0.05, 0.62, 0.95),
    ("United Airlines", "Your flight UA 842 to Chicago is delayed by 35 minutes.", 0.55, 0.85, 0.95),
    ("Airbnb", "Your stay with Maria starts tomorrow. Check-in is at 3 PM.", 0.2, 0.72, 0.9),
    ("Pharmacy", "Your prescription is ready for pickup at Walgreens.", 0.2, 0.75, 0.9),
    ("OpenTable", "Your table for 2 at Osteria is confirmed for Friday at 7:30 PM.", 0.05, 0.58, 0.95),
    ("Lyft", "Your ride receipt: $18.62 from Downtown to the Airport.", 0.02, 0.35, 0.95),
    ("Apple", "Your subscription to iCloud+ was renewed for $2.99.", 0.02, 0.35, 0.95),
    ("PayPal", "You sent $75.00 to Alex Rivera.", 0.05, 0.45, 0.95),
    ("Bank of America", "Direct deposit of $2,140.00 is now available in your checking account.", 0.05, 0.55, 0.95),
    ("Expedia", "Your flight to Denver is confirmed. Confirmation code: K7P2QX.", 0.1, 0.65, 0.95),
    ("Ticketmaster", "Your tickets for Saturday's concert are ready. Show them at the gate.", 0.1, 0.65, 0.9),
    ("Walmart", "Order #113-992 was delivered. Thanks for shopping with us.", 0.02, 0.5, 0.95),
    ("Capital One", "Did you make a $310.00 purchase at Best Buy? Reply YES or NO.", 0.7, 0.9, 0.9),
    ("Venmo", "Your request for $25.00 was paid by Sam.", 0.05, 0.45, 0.9),
]:
    add(row[0], row[1], "", 0, urgent=row[2], important=row[3], transactional=row[4])
for title, text in [
    ("Order update", "Your order #8821 has been packed and will ship tomorrow."),
    ("Payment received", "We received your payment of $54.20. Thank you!"),
    ("Appointment confirmed", "Your appointment with Dr. Nguyen is confirmed for Monday at 9:00 AM."),
    ("Bank alert", "A new payee was added to your account. If this wasn't you, call us immediately."),
    ("Uber", "Your ride is arriving now. Meet your driver at the north entrance."),
    ("Taxi", "Your driver is 2 minutes away."),
]:
    add(title, text, "", 0, urgent=0.65 if title in {"Uber", "Taxi"} or "immediately" in text else 0.1,
        important=0.9 if title in {"Uber", "Taxi"} or "immediately" in text else 0.65, transactional=0.95)
add("Bank alert", "A new payee was added to your account. If this wasn't you, call us immediately.",
    "", 0, urgent=0.62, important=0.9, transactional=0.95)

# --- Promotions, marketing, spam -------------------------------------------
for title, text in [
    ("MEGA SALE", "FLASH SALE: 50% off everything today only! Shop now before it's gone."),
    ("Your cart is waiting", "Free shipping ends at midnight — complete your order now!"),
    ("Exclusive offer", "Just for you: an extra 20% off your next purchase. Use code SAVE20."),
    ("Deal of the day", "Limited time offer! Save big on bestselling styles."),
    ("Don't miss out", "New arrivals just dropped. Be the first to shop the collection."),
    ("We miss you", "Here's 20% off to come back — valid for the next 24 hours."),
    ("Black Friday early access", "Doorbusters start now! Up to 80% off TVs, laptops and more."),
    ("Special invitation", "You've been selected for an exclusive rewards program. Claim your offer."),
    ("Streaming+", "Subscribe now and get 3 months free. Cancel anytime."),
    ("Clearance alert", "Last chance! Prices slashed up to 70% off. Don't wait!"),
    ("Congratulations!", "You've won a $500 Walmart gift card! Click here to claim your prize now."),
    ("Final notice", "Your extended warranty is about to expire. Call now to renew."),
    ("Hot deals", "Hot singles in your area want to meet tonight. Click here!"),
    ("Campaign update", "Donate $5 today to help us reach our goal before the deadline."),
    ("Travel deal", "Flights to Europe from $299! Book today, offer ends soon."),
    ("Food delivery", "Hungry? Get $10 off your next order. Order now with code YUM10."),
    ("Fashion drop", "The summer collection is here. Members get early access — shop the drop."),
    ("Fitness app", "Your 7-day free trial is waiting. Start your transformation today!"),
    ("Newsletter", "The 10 best deals we found this week — see them before they sell out."),
    ("Rewards", "You have 500 points waiting to be redeemed. Redeem now!"),
    ("Back in stock", "It's back! The item in your wishlist just restocked. Buy now before it sells out."),
    ("Weekend sale", "Extra 30% off sale styles this weekend only. Shop now."),
    ("Credit card offer", "You're pre-approved! Apply now and earn 60,000 bonus points."),
    ("App update", "New features are waiting for you! Open the app to check them out."),
    ("Survey", "Tell us what you think and get a $10 gift card. Take the survey now."),
]:
    add(title, text, "promo", 0, urgent=0.03, important=0.07, promo=0.97, human=0.02, transactional=0.03)

# --- News & social updates --------------------------------------------------
for title, text, imp, promo_h, human in [
    ("Breaking News", "Breaking: Ceasefire agreement reached after overnight talks.", 0.5, 0.0, 0.0),
    ("Daily Briefing", "5 things to know this morning: markets rally, storm warnings, and more.", 0.35, 0.2, 0.0),
    ("The Verge", "Apple announces its next-generation chips at the spring event.", 0.3, 0.0, 0.0),
    ("City Herald", "City council approves new bike lanes in a surprise vote.", 0.25, 0.0, 0.0),
    ("Tech Daily", "Hands-on: the most interesting gadgets of the year so far.", 0.22, 0.0, 0.0),
    ("Weather Service", "Flash flood warning in your area until 11:00 PM. Move to higher ground.", 0.95, 0.0, 0.0),
    ("Earthquake alerts", "Earthquake detected nearby. Drop, cover and hold on.", 0.98, 0.0, 0.0),
    ("Instagram", "alex_likes_cats liked your photo.", 0.18, 0.15, 0.25),
    ("Facebook", "Sarah commented on your post: 'Looks amazing!'", 0.4, 0.1, 0.45),
    ("Facebook", "Chloe mentioned you in a comment: 'We should invite them!'", 0.6, 0.1, 0.55),
    ("LinkedIn", "You appeared in 14 searches this week. See who's looking.", 0.22, 0.55, 0.05),
    ("X", "Maya followed you.", 0.15, 0.1, 0.25),
    ("Reddit", "r/Android: 10 new posts you might like.", 0.15, 0.3, 0.05),
    ("TikTok", "New video from @chefmarco: 5-minute pasta.", 0.15, 0.2, 0.05),
    ("YouTube", "MKBHD just uploaded: The Best Phone of the Year!", 0.25, 0.15, 0.05),
    ("Facebook", "You have 3 new friend suggestions.", 0.1, 0.45, 0.05),
    ("Pinterest", "Fresh ideas for your living room — just for you.", 0.08, 0.65, 0.0),
]:
    add(title, text, "social", 0, urgent=0.03, important=imp, promo=promo_h, human=human, transactional=0.0)

# --- System, media, downloads, productivity, health -------------------------
for title, text, cat, u, imp, promo_h, tr in [
    ("Android System", "USB charging this device", "status", 0.0, 0.05, 0.0, 0.0),
    ("Android System", "Wi-Fi connected to Home", "status", 0.0, 0.03, 0.0, 0.0),
    ("Battery", "Battery is low: 15% remaining", "status", 0.4, 0.6, 0.0, 0.0),
    ("Storage", "Storage almost full. Tap to free up space.", "status", 0.25, 0.45, 0.0, 0.0),
    ("Google Play services", "Google Play services updated", "service", 0.0, 0.05, 0.0, 0.0),
    ("Screenshot", "Screenshot captured. Tap to share or edit.", "progress", 0.0, 0.1, 0.0, 0.0),
    ("Spotify", "Now playing: Midnight City — M83", "transport", 0.0, 0.05, 0.0, 0.0),
    ("Chrome", "Download complete: quarterly-report.pdf", "progress", 0.02, 0.3, 0.0, 0.0),
    ("Google Maps", "Turn right onto Market Street in 200 feet", "navigation", 0.6, 0.65, 0.0, 0.0),
    ("Google Maps", "Speed camera ahead in 500 meters", "navigation", 0.5, 0.55, 0.0, 0.0),
    ("Google", "Your Google Account was signed in on a new Windows device", "service", 0.75, 0.9, 0.0, 0.8),
    ("Find My Device", "Your phone was located near 5th and Main", "service", 0.5, 0.7, 0.0, 0.5),
    ("Google Fit", "Time to stand up and stretch!", "recommendation", 0.05, 0.25, 0.2, 0.0),
    ("Health", "Your lab results are now available to view.", "recommendation", 0.1, 0.72, 0.0, 0.6),
    ("Clock", "Alarm · 7:00 AM", "alarm", 0.9, 0.95, 0.0, 0.1),
    ("Calendar", "Team sync starts in 15 minutes", "event", 0.5, 0.82, 0.0, 0.4),
    ("Settings", "Do Not Disturb turned on", "system", 0.0, 0.05, 0.0, 0.0),
    ("Weather", "Rain expected in 20 minutes. Take an umbrella.", "recommendation", 0.25, 0.45, 0.0, 0.0),
    ("Play Store", "3 apps updated automatically", "status", 0.0, 0.02, 0.0, 0.0),
    ("Cloud backup", "Backup complete: 1,204 photos saved", "service", 0.0, 0.15, 0.0, 0.0),
    ("Delivery", "Your parcel is 5 stops away", "status", 0.3, 0.7, 0.0, 0.9),
    ("Security", "New login to your account from an unrecognized device", "service", 0.85, 0.95, 0.0, 0.85),
    ("Security", "Your password was changed successfully", "service", 0.6, 0.85, 0.0, 0.85),
    ("Bank", "Suspicious transaction of $780.00 detected. Tap to review.", "service", 0.85, 0.95, 0.0, 0.9),
]:
    add(title, text, cat, 0, urgent=u, important=imp, promo=promo_h, transactional=tr)

# --- A few deliberately tricky / ambiguous notifications --------------------
for title, text, cat, group, u, imp, promo_h, human, tr in [
    ("Messages", "Your code is 482913. Do not share it with anyone.", "message", 0, 0.9, 0.95, 0.0, 0.1, 0.95),
    ("Messages", "Your Amazon order has been delivered.", "message", 0, 0.1, 0.68, 0.0, 0.05, 0.95),
    ("Messages", "FLASH SALE! 50% off today only. Shop now!", "message", 0, 0.02, 0.08, 0.95, 0.02, 0.02),
    ("Messages", "Missed call from Mom", "missed_call", 0, 0.72, 0.82, 0.0, 0.25, 0.0),
    ("Messages", "Your Uber is arriving now", "message", 0, 0.7, 0.9, 0.0, 0.05, 0.95),
    ("Slack", "Maya: Can you review the PR before the release at 4?", "message", 0, 0.55, 0.8, 0.0, 0.85, 0.1),
    ("Slack", "Maya: Thanks, appreciate it!", "message", 0, 0.04, 0.5, 0.0, 0.9, 0.0),
    ("WhatsApp", "Family: Dad: @you call me when you can, nothing urgent.", "message", 1, 0.3, 0.65, 0.0, 0.9, 0.0),
    ("WhatsApp", "Family: Dad: @you call me right now, it's urgent!", "message", 1, 0.9, 0.95, 0.0, 0.85, 0.0),
    ("Gmail", "Your receipt from Target", "email", 0, 0.03, 0.42, 0.02, 0.1, 0.95),
    ("Gmail", "Last chance: 40% off everything", "email", 0, 0.02, 0.08, 0.95, 0.02, 0.02),
    ("Gmail", "Re: Dinner Saturday?", "email", 0, 0.06, 0.58, 0.0, 0.9, 0.0),
    ("Telegram", "Dev Group: Sara: @you the deploy failed, can you check?", "message", 1, 0.65, 0.85, 0.0, 0.85, 0.1),
    ("Telegram", "Dev Group: Sara: lol fair enough", "message", 1, 0.05, 0.35, 0.0, 0.85, 0.0),
    ("Deliveroo", "Your rider is 2 minutes away!", "status", 0, 0.35, 0.78, 0.0, 0.05, 0.95),
    ("Deliveroo", "Hungry? 30% off your next order. Order now!", "promo", 0, 0.02, 0.07, 0.97, 0.0, 0.03),
    ("Chase", "Alert: a $499.00 purchase was made at Best Buy. Was this you?", "service", 0, 0.72, 0.9, 0.0, 0.05, 0.92),
    ("Chase", "Your statement is ready to view.", "service", 0, 0.05, 0.42, 0.0, 0.02, 0.9),
    ("Tinder", "You have a new match! Say hi to Alex.", "social", 0, 0.1, 0.35, 0.35, 0.25, 0.0),
    ("News", "Breaking: major earthquake strikes off the coast", "news", 0, 0.9, 0.95, 0.0, 0.0, 0.0),
    ("News", "Evening roundup: 6 stories you may have missed", "news", 0, 0.05, 0.3, 0.15, 0.0, 0.0),
    ("DoorDash", "Your Dasher is waiting at the door with your order.", "status", 0, 0.5, 0.85, 0.0, 0.05, 0.95),
    ("DoorDash", "Get $0 delivery fees for the next 30 days!", "promo", 0, 0.02, 0.07, 0.97, 0.02, 0.03),
    ("Doctor", "Your appointment is tomorrow at 10am. Reply C to confirm.", "reminder", 0, 0.25, 0.78, 0.0, 0.1, 0.7),
]:
    add(title, text, cat, group, urgent=u, important=imp, promo=promo_h, human=human, transactional=tr)

# Remove accidental duplicates / cap at 3 buckets per token
_OTP_CONTEXT = re.compile(
    r"(?i)\b(code|otp|pin|passcode|verification|verify|one[- ]time|2fa|two[- ]factor|confirm(?:ation)? code)\b")
_OTP_DIGITS = re.compile(r"(?<!\d)(?:\d{3}-\d{3}|\d{4,8})(?!\d)")
_COLON_SENDER = re.compile(r"^[^:\n]{1,32}:\s+\S")
_URL = re.compile(r"(?i)https?://|www\.")
_MONEY = re.compile(r"(?i)[$€£¥₹]\s?\d|\b(?:usd|eur|gbp|inr|rs\.?)\s?\d")
_CALL_WORDS = re.compile(r"(?i)missed call|incoming call|declined call")
_COMM_CATS = {"message", "msg", "social", "email"}
_PROMO_CATS = {"promo"}
_EVENT_CATS = {"event", "reminder", "alarm"}
_SYSTEM_CATS = {"progress", "status", "service", "system", "navigation", "transport", "error"}
_CALL_CATS = {"call", "missed_call"}
_HUMAN_CUES = {
    "you", "your", "youre", "we", "us", "our", "hey", "hi", "hello", "thanks", "thank", "please",
    "can", "could", "would", "lets", "how", "what", "want", "free", "still", "tomorrow", "tonight",
    "later", "dinner", "lunch", "coffee", "weekend", "home", "love", "happy", "birthday", "congrats",
    "sorry", "see", "talk", "chat", "meet", "grab", "come", "bring", "doing",
}


def fnv1a(token: str) -> int:
    h = 2166136261
    for b in token.encode("utf-8"):
        h ^= b
        h = (h * 16777619) & 0xFFFFFFFF
    return h


def tokens(text: str) -> list[str]:
    return re.findall(r"[^\W_]+", text.lower(), flags=re.UNICODE)


_STRONG_OTP_CONTEXT = re.compile(
    r"(?i)\b(verification|verify|one[- ]time|otp|passcode|security code|login code|sign[- ]in code|"
    r"confirmation code|2fa|two[- ]factor|steam guard|guard code|authentication code|temporary pin)\b")
_PROMO_SIGNAL = re.compile(r"(?i)\b(save|discount|deal|deals|sale|coupon|promo|voucher|shop now|order now|% off)\b")


def parse_otp_digits(title: str, text: str) -> str | None:
    combined = f"{title}\n{text}"
    if not _OTP_CONTEXT.search(combined):
        return None
    if _PROMO_SIGNAL.search(combined) and not _STRONG_OTP_CONTEXT.search(combined):
        return None
    m = _OTP_DIGITS.search(combined)
    return m.group(0) if m else None


def featurize(title: str, text: str, category: str = "", group: int = 0) -> np.ndarray:
    feat = np.zeros(N_FEATURES, dtype=np.float64)
    toks = tokens(f"{title} {text}")
    counts = np.zeros(TEXT_BUCKETS, dtype=np.float64)
    for t in toks:
        counts[fnv1a(t) % TEXT_BUCKETS] += 1.0
        # A 5-character stem feature helps unseen inflections (immediately/immediate) generalize.
        if len(t) >= 6:
            counts[fnv1a(t[:5]) % TEXT_BUCKETS] += 0.5
    feat[:TEXT_BUCKETS] = np.minimum(counts, 3.0) * 0.66
    cat = (category or "").lower()
    body = text or ""
    title_plus = f"{title} {body}"
    ascii_upper = sum(1 for c in title_plus if "A" <= c <= "Z")
    ascii_letters = sum(1 for c in title_plus if ("A" <= c <= "Z") or ("a" <= c <= "z"))
    n_letters = sum(1 for c in title_plus if c.isalpha())
    words = len([w for w in re.split(r"\s+", title_plus.strip()) if w])
    s = feat
    s[160] = 1.0 if group else 0.0
    s[161] = 1.0 if _COLON_SENDER.search(body) else 0.0
    s[162] = 1.0 if parse_otp_digits(title, body) else 0.0
    s[163] = 1.0 if _URL.search(title_plus) else 0.0
    s[164] = 1.0 if _MONEY.search(title_plus) else 0.0
    s[165] = min(body.count("!"), 3) / 3.0
    s[166] = 1.0 if "?" in body else 0.0
    s[167] = (ascii_upper / ascii_letters) if ascii_letters >= 3 else 0.0
    s[168] = min(len(body) / 200.0, 1.0)
    s[169] = min(words / 30.0, 1.0)
    s[170] = 1.0 if cat in _COMM_CATS else 0.0
    s[171] = 1.0 if cat in _PROMO_CATS else 0.0
    s[172] = 1.0 if cat in _EVENT_CATS else 0.0
    s[173] = 1.0 if cat in _SYSTEM_CATS else 0.0
    s[174] = 1.0 if (cat in _CALL_CATS or _CALL_WORDS.search(title_plus)) else 0.0
    s[175] = 1.0 if "@" in body else 0.0
    # 176: density of conversational function words, so short unseen chat lines still read as human.
    human_cues = sum(1 for t in toks if t in _HUMAN_CUES)
    s[176] = min(1.0, human_cues / 4.0)
    return feat


def augment() -> None:
    """Deterministic synthetic variety: more phrasings, names, and vocabulary without external data."""
    names = ["Maya", "Liam", "Noah", "Emma", "Oliver", "Ava", "Ethan", "Sophia", "Lucas", "Mia",
             "Leo", "Zoe", "Sam", "Priya", "Dan", "Elena", "Ben", "Chloe", "Nina", "Tom",
             "Jess", "Alex", "Sarah", "Rachel", "Mark"]
    casual = [
        "Hey! How's your day going?", "What are you up to this weekend?", "Just wanted to say hi.",
        "Thanks so much, I really appreciate it!", "Sounds good, see you then.", "Haha that's so funny!",
        "Are we still meeting for lunch tomorrow?", "Let me know when you're free to chat.",
        "I just got home, talk later!", "Happy birthday! Hope you have an amazing day.",
        "Did you watch the game last night?", "Can you send me that recipe when you get a chance?",
        "I'm running a few minutes late, sorry!", "No worries at all, take your time.",
        "Great news — I got the job!", "We should catch up soon, it's been ages.",
        "What do you want for dinner tonight?", "I left my keys at your place, can I swing by?",
        "That book you recommended was incredible.", "Do you want to grab coffee sometime next week?",
        "Good morning! Hope today treats you well.", "Thanks for the ride earlier, you're a lifesaver.",
        "The weather is gorgeous today.", "I'll call you after work.", "Sounds like a plan!",
        "Let's do something fun this weekend.", "Did you get my last message?", "Miss you! Let's talk soon.",
        "I'm so proud of you.", "Haha yes, exactly!", "lol same", "omw", "See you at 7!",
        "ok sounds good", "Thanks!", "You're the best.", "Love you, good night!",
        "What's the wifi password again?", "I'm watching a movie, talk later.",
        "I found the perfect gift for Mom.", "Can I borrow your charger tomorrow?",
        "Guess who I ran into today?", "Let's grab dinner on Friday.", "Just landed, I'll text when I'm out.",
        "Do you have time for a quick call?", "Would you like to come over for dinner?", "Yes! I'd love that.",
        "I'm thinking of buying a new bike, thoughts?", "That sounds wonderful, count me in!",
        "Can you pick up some milk on your way home?", "Did you remember to water the plants?",
        "I'll be home a little after eight.", "The plumber is coming at ten tomorrow.",
        "Let's plan a trip for the summer!", "Happy anniversary! Love you lots.", "Congrats on the new place!",
        "I can't believe how good that show was.", "Do you want to go for a walk later?",
        "I'm reading the book you lent me.", "Coffee tomorrow morning?", "What time does the movie start?",
    ]
    for i, msg in enumerate(casual):
        add(names[i % len(names)], msg, "message", 0, urgent=0.04, important=0.55, human=0.97)
    for i, msg in enumerate(["ok", "yes", "no worries", "sure!", "on my way", "see you soon", "thanks!", "haha",
                             "sounds good", "perfect", "got it", "will do"]):
        add(names[(i * 3) % len(names)], msg, "message", 0, urgent=0.07, important=0.5, human=0.95)

    urgent_templates = [
        "Please call me back immediately, it's an emergency.",
        "I need help right now, can you come quickly?",
        "Are you okay? Please answer as soon as possible.",
        "Emergency — I'm stranded and need a ride, please come now.",
        "Call me right away, it's really important.",
        "Help! The babysitter cancelled and I have to leave now.",
        "There's been an accident, please call me immediately.",
        "We're locked out of the house, can you come home now?",
        "Please pick up the phone, it's urgent.",
        "I need you here as soon as possible, it's an emergency.",
        "Call me now — the hospital just phoned.",
        "Hurry, we have to leave right this minute!",
        "The alarm is going off and I can't turn it off, call me now!",
        "URGENT: need the final files in the next ten minutes.",
        "Can you get here right away? It's an emergency.",
    ]
    for i, msg in enumerate(urgent_templates):
        add(names[i % len(names)], msg, "message", 0, urgent=0.96, important=0.96, human=0.86)

    groups = ["Hiking crew", "Book club", "Neighbors", "Gaming night", "Family", "Study group",
              "Work chat", "Class of 2026", "Soccer team", "Cooking club"]
    chatter = [
        "Anyone bringing snacks for Saturday?", "I'll bring chips and salsa.", "Did everyone see the game last night?",
        "Count me in!", "Sorry, I can't make it this week.", "What time are we meeting?", "Let's meet at the usual place.",
        "Haha that was hilarious.", "I posted the photos in the group.", "Who's driving on Friday?",
        "The weather looks perfect for a hike!", "Can we move it to 7 instead?", "I'll be a few minutes late.",
        "Thanks for organizing everything!", "This place looks amazing, great pick.", "Happy Friday everyone!",
        "Lunch is here, come grab yours.", "Don't forget to bring your ID.", "I'll bring the board games.",
        "Whose turn is it to host next time?", "Just uploaded the slides from today.", "That sounds like a plan.",
        "I'm so excited for the trip!", "Does anyone have a tent I can borrow?", "Let's grab dinner after the movie.",
        "Nice work, team!", "I'll take care of the reservations.", "Can someone send me the address?",
        "I'll be there around six.", "See you all tomorrow!", "Great game, everyone!",
    ]
    for gi, g in enumerate(groups):
        for k in range(4):
            msg = chatter[(gi * 4 + k) % len(chatter)]
            sender = names[(gi * 5 + k * 3) % len(names)]
            add(g, f"{sender}: {msg}", "message", 1, urgent=0.08, important=0.3, human=0.85)
    mention_casual = ["@you are you coming on Saturday?", "@you can you bring the extra chairs?",
                      "@you did you see the photos?", "@you what do you think about the plan?",
                      "@you are you free for dinner next week?"]
    for i, msg in enumerate(mention_casual):
        g = groups[i % len(groups)]
        sender = names[(i * 7 + 2) % len(names)]
        add(g, f"{sender}: {msg}", "message", 1, urgent=0.32, important=0.75, human=0.88)
    mention_urgent = [
        "@you can you jump on the incident bridge right now? Production is down.",
        "@you we're locked out, can you help immediately?",
        "@you please call us right now, it's an emergency.",
        "@you the client is waiting, can you send the final file now?",
        "@you we need help ASAP, the server is on fire.",
        "@you can you come home right now? It's urgent.",
    ]
    for i, msg in enumerate(mention_urgent):
        g = groups[(i + 3) % len(groups)]
        sender = names[(i * 5 + 1) % len(names)]
        add(g, f"{sender}: {msg}", "message", 1, urgent=0.93, important=0.94, human=0.82)

    brands = ["StyleHub", "GadgetGo", "FreshCart", "Nomad", "Luxe", "PixelShop", "UrbanFit", "TrailCo", "BookNook", "BrewBox"]
    promos = [
        "Members-only deal: 40% off your entire order until Sunday. Claim your offer now!",
        "Exclusive offer just for you — save 25% at checkout with code VIP25.",
        "Flash sale ends tonight! Up to 70% off everything in store. Shop now.",
        "Your cart is waiting! Complete your order now and get free shipping.",
        "Don't miss out on our biggest sale of the season. Limited time only.",
        "New arrivals just dropped — be the first to shop the collection.",
        "Last chance clearance: extra 30% off already reduced styles.",
        "You've been selected for a special discount. Redeem your reward today!",
        "Subscribe now and get 3 months free. Cancel anytime.",
        "Weekend only: buy one get one free on all bestsellers.",
        "We miss you! Here's 20% off your next purchase — valid for 24 hours.",
        "Black Friday early access starts now. Doorbusters up to 80% off!",
        "Hot deal: free gift with every order over $50. Order now!",
        "Your exclusive reward points are waiting. Redeem now before they expire.",
        "Pre-approved credit card offer — apply now and earn bonus points.",
        "Back in stock! The bestselling item on your wishlist is available again.",
        "Summer clearance event: prices slashed up to 60% off. Don't wait!",
        "Unlock free shipping on your first order. Sign up today!",
        "Daily deal: save big on top brands — today only.",
        "Get 50% off your second item. Limited offer, shop the sale now.",
        "Congratulations! You've won a $500 gift card. Click here to claim your prize.",
        "Final notice: your extended warranty is about to expire. Call now to renew.",
        "Special invitation: join our rewards program and get $10 off instantly.",
        "Deal of the day: 30% off top picks, in stores and online.",
        "The wait is over — our new collection is here. Shop the drop now.",
        "Hungry? Get $10 off your next delivery order with code YUM10.",
        "Travel alert: flights to Europe from $299. Book today before seats sell out!",
        "Treat yourself: extra 20% off sale styles this weekend only.",
        "Your 7-day free trial is ready. Start your journey today!",
        "Limited-time bundle: save 35% when you buy two or more.",
        "VIP access: shop the secret sale before everyone else.",
        "Download our app and get 15% off your first purchase.",
    ]
    for i, msg in enumerate(promos):
        add(brands[i % len(brands)], msg, "promo", 0, urgent=0.02, important=0.06, promo=0.97, human=0.02, transactional=0.03)
        if i % 2 == 0:
            add(brands[(i + 3) % len(brands)], msg, "", 0, urgent=0.02, important=0.06, promo=0.97, human=0.02, transactional=0.03)

    for title, msg in [
        ("Verify", "Your verification code is 102938. It expires in 10 minutes."),
        ("Hushline Bank", "Use code 552901 to verify your login. Never share this code."),
        ("Acme", "One-time passcode: 739102. Do not share it with anyone."),
        ("SecureID", "Your security code is 884219. Enter it to continue."),
        ("CloudID", "G-482913 is your verification code."),
        ("Steam", "Steam Guard code: K7P2QX. Never share it with anyone."),
        ("WhatsApp", "Your code is 614-882. Enter it to verify your phone number."),
        ("Login", "Your sign-in code is 391204. Expires in 5 minutes."),
        ("PayFast", "Your temporary PIN is 731905. Do not share your PIN."),
        ("Uber", "Your Uber code is 8842."),
    ]:
        add(title, msg, "", 0, urgent=0.86, important=0.95, transactional=0.95)

    delivery_titles = ["Amazon", "UPS", "DHL", "FedEx", "Post", "DoorDash", "Deliveroo", "Instacart"]
    delivery_msgs = [
        "Your package is out for delivery and will arrive today.",
        "Your parcel has been delivered. Tap to see where it was left.",
        "Your order is on its way! Track your driver live.",
        "Your rider is 3 stops away and arriving soon.",
        "Your delivery is arriving today between 2 and 4 PM.",
        "Your shipment has been dispatched and is on its way.",
        "Your driver is nearby — share your gate code to help them find you.",
        "Your package could not be delivered. Please reschedule delivery.",
    ]
    for i, msg in enumerate(delivery_msgs):
        add(delivery_titles[i % len(delivery_titles)], msg, "status", 0,
            urgent=0.15 if ("today" in msg or "soon" in msg or "nearby" in msg) else 0.05,
            important=0.68, transactional=0.95)

    tx_titles = ["Chase", "Bank alert", "Venmo", "Stripe", "PayPal", "Capital One", "Citi"]
    tx_msgs = [
        "A $64.20 purchase was made on your card ending 4821 at Whole Foods.",
        "A new payee was added to your account. If this wasn't you, call us immediately.",
        "Payment of $85.00 to Alex Rivera was successful.",
        "Direct deposit of $2,140.00 is now available in your checking account.",
        "Your account balance is low: $18.42 remaining.",
        "Did you make a $310.00 purchase at Best Buy? Reply YES or NO.",
        "Your statement is ready to view online.",
        "A refund of $29.99 was credited to your card.",
        "Your payout of $1,250.00 is on its way to your bank account.",
        "Suspicious transaction of $780.00 detected. Tap to review.",
    ]
    for i, msg in enumerate(tx_msgs):
        urgent = 0.8 if ("Suspicious" in msg or "Did you make" in msg or "If this wasn't you" in msg) else 0.1
        add(tx_titles[i % len(tx_titles)], msg, "", 0, urgent=urgent, important=0.9 if urgent > 0.5 else 0.55, transactional=0.95)

    for title, msg in [
        ("United Airlines", "Your flight UA 842 to Chicago is delayed by 35 minutes."),
        ("Expedia", "Your flight to Denver is confirmed for Friday at 6:40 PM."),
        ("Booking.com", "Your reservation at Hotel Aurora is confirmed for June 12–15."),
        ("Airbnb", "Your stay with Maria starts tomorrow. Check-in is at 3 PM."),
        ("RailCo", "Your train to Boston departs from platform 4 in 20 minutes."),
        ("Airport", "Gate change for flight AA 219: new gate C12. Boarding starts soon."),
    ]:
        add(title, msg, "event", 0, urgent=0.5 if ("delayed" in msg or "Gate" in msg or "20 minutes" in msg) else 0.15,
            important=0.8, transactional=0.9)

    for title, msg in [
        ("Security", "New sign-in to your account from an unrecognized device in Berlin."),
        ("Security", "Your password was changed successfully. If this wasn't you, secure your account immediately."),
        ("Bank", "We blocked a suspicious login attempt. Was this you?"),
        ("Acme", "Your recovery email was updated. Contact support if you didn't do this."),
    ]:
        add(title, msg, "service", 0, urgent=0.82, important=0.94, transactional=0.85)

    for title, msg, cat, u, imp, tr in [
        ("Standup", "Starts in 10 minutes · 10:00 – 10:15", "event", 0.65, 0.85, 0.4),
        ("Dentist appointment", "Reminder: dentist appointment tomorrow at 9:00 AM", "reminder", 0.15, 0.8, 0.4),
        ("Pick up kids", "Reminder: pick up the kids from school at 3pm", "reminder", 0.7, 0.9, 0.3),
        ("Design review", "Design review starts in 5 minutes. Join the video call.", "event", 0.7, 0.88, 0.4),
        ("Deadline", "Deadline: submit the final report today at 5pm", "reminder", 0.6, 0.88, 0.3),
        ("Alarm", "Alarm · 7:00 AM", "alarm", 0.9, 0.95, 0.1),
        ("Timer", "Timer finished · 10 minutes", "alarm", 0.85, 0.85, 0.1),
        ("Don't forget", "Don't forget to take your medication at 8pm", "reminder", 0.45, 0.82, 0.2),
        ("Meeting with Sarah", "Starts in 1 hour · Zoom", "event", 0.25, 0.7, 0.4),
    ]:
        add(title, msg, cat, 0, urgent=u, important=imp, transactional=tr)

    for title, msg, imp, ph, hu in [
        ("Breaking News", "Breaking: ceasefire agreement reached after overnight talks.", 0.5, 0.0, 0.0),
        ("Daily Briefing", "5 things to know this morning: markets rally, storm warnings, and more.", 0.35, 0.2, 0.0),
        ("The Verge", "Apple announces its next-generation chips at the spring event.", 0.3, 0.0, 0.0),
        ("City Herald", "City council approves new bike lanes in a surprise vote.", 0.25, 0.0, 0.0),
        ("Weather Service", "Flash flood warning in your area until 11:00 PM. Move to higher ground.", 0.95, 0.0, 0.0),
        ("Tech Daily", "Hands-on: the most interesting gadgets of the year so far.", 0.22, 0.0, 0.0),
        ("Evening Roundup", "6 stories you may have missed today, from politics to culture.", 0.28, 0.1, 0.0),
        ("Local News", "Road closures this weekend: what drivers need to know.", 0.22, 0.1, 0.0),
    ]:
        add(title, msg, "recommendation" if "Daily" in title else "social", 0, urgent=0.03, important=imp, promo=ph, human=hu)

    for title, msg in [
        ("Instagram", "alex_likes_cats liked your photo."),
        ("Facebook", "Sarah commented on your post: 'Looks amazing!'"),
        ("Facebook", "Chloe mentioned you in a comment: 'We should invite them!'"),
        ("LinkedIn", "You appeared in 14 searches this week. See who's looking."),
        ("X", "Maya followed you."),
        ("Reddit", "r/Android: 10 new posts you might like."),
        ("TikTok", "New video from @chefmarco: 5-minute pasta."),
        ("YouTube", "MKBHD just uploaded: The Best Phone of the Year!"),
        ("Facebook", "You have 3 new friend suggestions."),
        ("Pinterest", "Fresh ideas for your living room — just for you."),
        ("Nextdoor", "New posts near you: lost cat, weekend market, road work."),
    ]:
        add(title, msg, "social", 0, urgent=0.03, important=0.25, promo=0.35 if title == "LinkedIn" else 0.15, human=0.35)

    for title, msg, cat, u, imp in [
        ("Android System", "USB charging this device", "status", 0.0, 0.05),
        ("Android System", "Wi-Fi connected to Home", "status", 0.0, 0.03),
        ("Battery", "Battery is low: 15% remaining", "status", 0.4, 0.6),
        ("Storage", "Storage almost full. Tap to free up space.", "status", 0.25, 0.45),
        ("Google Play services", "Google Play services updated", "service", 0.0, 0.05),
        ("Screenshot", "Screenshot captured. Tap to share or edit.", "progress", 0.0, 0.1),
        ("Spotify", "Now playing: Midnight City — M83", "transport", 0.0, 0.05),
        ("Chrome", "Download complete: quarterly-report.pdf", "progress", 0.02, 0.3),
        ("Google Maps", "Turn right onto Market Street in 200 feet", "navigation", 0.6, 0.65),
        ("Google Fit", "Time to stand up and stretch!", "recommendation", 0.05, 0.25),
        ("Clinic", "Your lab results are now available to view.", "recommendation", 0.1, 0.72),
        ("Clock", "Alarm · 7:00 AM", "alarm", 0.9, 0.95),
        ("Weather", "Rain expected in 20 minutes. Take an umbrella.", "recommendation", 0.25, 0.45),
        ("Cloud backup", "Backup complete: 1,204 photos saved", "service", 0.0, 0.15),
        ("Play Store", "3 apps updated automatically", "status", 0.0, 0.02),
    ]:
        add(title, msg, cat, 0, urgent=u, important=imp)

    for title, msg in [
        ("Quick question about the proposal", "Hi, do you have five minutes tomorrow to review the budget section?"),
        ("Following up on yesterday's call", "Thanks for your time. I've attached the notes we discussed."),
        ("Weekend plans", "Are you free for dinner on Saturday? Let me know what works."),
        ("Re: Invoice #2041", "Looks correct, go ahead and process the payment."),
        ("Interview invitation", "We'd love to schedule a 30 minute call next week. What times work for you?"),
        ("Contract ready for signature", "Please review and sign the attached agreement by Friday."),
    ]:
        add(title, msg, "email", 0, urgent=0.15, important=0.68, human=0.82)
    add("Design team", "Maya: I've updated the mockups, let me know what you think.", "email", 1, urgent=0.08, important=0.5, human=0.85)
    add("Planning committee", "Liam: The venue is booked for Saturday. Thanks everyone!", "email", 1, urgent=0.08, important=0.5, human=0.85)


def build_xy() -> tuple[np.ndarray, np.ndarray]:
    X = np.stack([featurize(t, b, c, g) for (t, b, c, g, _) in DATA])
    Y = np.array([y for (*_, y) in DATA], dtype=np.float64)
    return X, Y


# --------------------------- Tiny MLP --------------------------------------
def sigmoid(z: np.ndarray) -> np.ndarray:
    return 1.0 / (1.0 + np.exp(-np.clip(z, -30, 30)))


def init_params(rng: np.random.Generator) -> dict[str, np.ndarray]:
    return {
        "W1": rng.normal(0, math.sqrt(2.0 / N_FEATURES), (N_FEATURES, N_HIDDEN)),
        "b1": np.zeros(N_HIDDEN),
        "W2": rng.normal(0, math.sqrt(1.0 / N_HIDDEN), (N_HIDDEN, len(HEADS))),
        "b2": np.zeros(len(HEADS)),
    }


def forward(params: dict[str, np.ndarray], X: np.ndarray):
    z1 = X @ params["W1"] + params["b1"]
    h1 = np.maximum(z1, 0.0)
    logits = h1 @ params["W2"] + params["b2"]
    return h1, sigmoid(logits), logits


def bce(y: np.ndarray, p: np.ndarray) -> float:
    p = np.clip(p, 1e-9, 1 - 1e-9)
    return float(-np.mean(y * np.log(p) + (1 - y) * np.log(1 - p)))


def train(X: np.ndarray, Y: np.ndarray, epochs: int = 450, lr: float = 0.02, l2: float = 1e-3,
          seed: int = SEED, verbose: bool = False) -> dict[str, np.ndarray]:
    rng = np.random.default_rng(seed)
    p = init_params(rng)
    m = {k: np.zeros_like(v) for k, v in p.items()}
    v = {k: np.zeros_like(v) for k, v in p.items()}
    beta1, beta2, eps = 0.9, 0.999, 1e-8
    n = len(X)
    for step in range(1, epochs + 1):
        h1, out, logits = forward(p, X)
        # BCE gradient wrt logits, averaged over examples and heads
        dz2 = (out - Y) / (n * len(HEADS))
        gW2 = h1.T @ dz2 + l2 * p["W2"]
        gb2 = dz2.sum(axis=0)
        dh1 = dz2 @ p["W2"].T
        dz1 = dh1 * ((X @ p["W1"] + p["b1"]) > 0)
        gW1 = X.T @ dz1 + l2 * p["W1"]
        gb1 = dz1.sum(axis=0)
        grads = {"W1": gW1, "b1": gb1, "W2": gW2, "b2": gb2}
        # cosine-ish decay in the second half
        cur_lr = lr * (0.5 * (1 + math.cos(math.pi * step / epochs))) * 0.9 + lr * 0.1
        for k in p:
            m[k] = beta1 * m[k] + (1 - beta1) * grads[k]
            v[k] = beta2 * v[k] + (1 - beta2) * (grads[k] ** 2)
            mhat = m[k] / (1 - beta1 ** step)
            vhat = v[k] / (1 - beta2 ** step)
            p[k] -= cur_lr * mhat / (np.sqrt(vhat) + eps)
        if verbose and (step % 300 == 0 or step == 1):
            _, out, _ = forward(p, X)
            print(f"  step {step:4d}  loss {bce(Y, out):.4f}")
    return p


def quantize(W: np.ndarray) -> tuple[list[int], float]:
    scale = float(np.max(np.abs(W)) / 127.0)
    if scale == 0:
        return [0] * W.size, 0.0
    q = np.clip(np.rint(W / scale), -127, 127).astype(int)
    return q.flatten().tolist(), scale


def evaluate(params: dict[str, np.ndarray], X: np.ndarray, Y: np.ndarray, threshold: float = 0.5) -> dict:
    _, P, _ = forward(params, X)
    res = {}
    for j, name in enumerate(HEADS):
        pred = P[:, j] >= threshold
        truth = Y[:, j] >= 0.5
        tp = int(np.sum(pred & truth))
        fp = int(np.sum(pred & ~truth))
        fn = int(np.sum(~pred & truth))
        tn = int(np.sum(~pred & ~truth))
        precision = tp / (tp + fp) if (tp + fp) else 0.0
        recall = tp / (tp + fn) if (tp + fn) else 0.0
        f1 = 2 * precision * recall / (precision + recall) if (precision + recall) else 0.0
        acc = (tp + tn) / max(1, tp + fp + fn + tn)
        res[name] = {"accuracy": round(acc, 4), "precision": round(precision, 4),
                     "recall": round(recall, 4), "f1": round(f1, 4),
                     "positives": int(np.sum(truth))}
    res["mean_bce"] = round(bce(Y, P), 4)
    # exact-match on rounded labels
    res["subset_accuracy"] = round(float(np.mean(np.all((P >= 0.5) == (Y >= 0.5), axis=1))), 4)
    return res


def main() -> None:
    global DATA
    augment()
    # De-duplicate identical examples
    seen = set()
    unique = []
    for row in DATA:
        key = (row[0], row[1], row[2], row[3])
        if key not in seen:
            seen.add(key)
            unique.append(row)
    DATA = unique
    print(f"Dataset: {len(DATA)} examples")

    X, Y = build_xy()
    rng = np.random.default_rng(SEED)
    idx = rng.permutation(len(X))
    n_val = max(1, int(0.18 * len(X)))
    val_idx, train_idx = idx[:n_val], idx[n_val:]

    print("Training held-out validation model (never sees validation split)...")
    p_val = train(X[train_idx], Y[train_idx], epochs=450, lr=0.02, l2=1e-3, seed=SEED, verbose=False)
    metrics_val = evaluate(p_val, X[val_idx], Y[val_idx])
    print("Held-out validation (float32):", json.dumps(metrics_val, indent=2))

    print("Training final model on all examples...")
    params = train(X, Y, epochs=450, lr=0.02, l2=1e-3, seed=SEED, verbose=True)
    metrics_all = evaluate(params, X, Y)
    print("Final fit:", json.dumps(metrics_all, indent=2))

    q1, s1 = quantize(params["W1"])
    q2, s2 = quantize(params["W2"])

    # Honest int8 check: quantize the validation-only model (not the final all-data model) and
    # evaluate it on the same unseen 18% split.
    q1_val, s1_val = quantize(p_val["W1"])
    q2_val, s2_val = quantize(p_val["W2"])
    def fwd_quant_val(Xq):
        w1 = np.array(q1_val).reshape(N_FEATURES, N_HIDDEN) * s1_val
        w2 = np.array(q2_val).reshape(N_HIDDEN, len(HEADS)) * s2_val
        h = np.maximum(Xq @ w1 + p_val["b1"], 0)
        return sigmoid(h @ w2 + p_val["b2"])
    Pq = fwd_quant_val(X[val_idx])
    Yv = Y[val_idx]
    metrics_quant_val = {}
    for j, name in enumerate(HEADS):
        pred = Pq[:, j] >= 0.5
        truth = Yv[:, j] >= 0.5
        tp = int(np.sum(pred & truth)); fp = int(np.sum(pred & ~truth))
        fn = int(np.sum(~pred & truth)); tn = int(np.sum(~pred & ~truth))
        pr = tp / (tp + fp) if (tp + fp) else 0.0
        rc = tp / (tp + fn) if (tp + fn) else 0.0
        metrics_quant_val[name] = {
            "accuracy": round((tp + tn) / max(1, tp + fp + fn + tn), 4),
            "f1": round(2 * pr * rc / (pr + rc), 4) if pr + rc else 0.0,
        }
    metrics_quant_val["subset_accuracy"] = round(float(np.mean(np.all((Pq >= 0.5) == (Yv >= 0.5), axis=1))), 4)
    print("Quantized validation:", json.dumps(metrics_quant_val, indent=2))

    model = {
        "version": 1,
        "name": "hushline-tinynet",
        "inputs": N_FEATURES,
        "textBuckets": TEXT_BUCKETS,
        "hidden": N_HIDDEN,
        "outputs": HEADS,
        "w1Scale": s1,
        "w1Q": q1,
        "b1": [round(float(x), 6) for x in params["b1"]],
        "w2Scale": s2,
        "w2Q": q2,
        "b2": [round(float(x), 6) for x in params["b2"]],
        "metrics": {
            "datasetSize": len(DATA),
            "validationSplitSize": n_val,
            "quantizedValidation": metrics_quant_val,
            "validation": metrics_val,
            "finalFit": metrics_all,
        },
    }
    out = ROOT / "app" / "src" / "main" / "assets" / "tiny_net.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(model, separators=(",", ":")), encoding="utf-8")
    metrics = {
        "datasetSize": len(DATA),
        "parameters": N_FEATURES * N_HIDDEN + N_HIDDEN + N_HIDDEN * len(HEADS) + len(HEADS),
        "quantizedWeightBytes": len(q1) + len(q2),
        "validation": metrics_val,
        "quantizedValidation": metrics_quant_val,
        "finalFit": metrics_all,
    }
    (ROOT / "model" / "metrics.json").write_text(json.dumps(metrics, indent=2), encoding="utf-8")
    print(f"Wrote {out} ({out.stat().st_size} bytes); quantized weights = {len(q1)+len(q2)} bytes")


if __name__ == "__main__":
    main()
