# TVS Connect vs RTR Link: feature comparison for the Apache RTR 310

| | |
|---|---|
| Official app | TVS Connect 8.14.3 (versionCode 339), decompiled |
| RTR Link | The **Android** app. See the main [README](../README.md) for the iPhone app |
| Bike | Apache RTR 310 = TVS project code **U400**, vehicle type id **33** |

> **Built does not mean tested on a bike.** Features marked "follows the APK" have not been confirmed on a real bike.

| Mark | Meaning |
|---|---|
| ✅ Built | In the code from end to end |
| 🟡 Partial | Works, with a stated gap |
| 🕒 Later | Planned: ride recording, voice assist, in-app maps and tours |
| ⛔ Left out | Cannot be done without TVS or a private SDK |

## 1. Summary

Of **77 official features**: **50 built**, **5 partial**, **19 for later**, **3 left out**.

| Area | Features | ✅ | 🟡 | 🕒 | ⛔ |
|---|---|---|---|---|---|
| Connection and phone status | 7 | 7 | 0 | 0 | 0 |
| Live dashboard | 14 | 14 | 0 | 0 | 0 |
| Tyre pressure (TPMS) | 3 | 3 | 0 | 0 | 0 |
| Calls, messages and music | 8 | 8 | 0 | 0 | 0 |
| Navigation | 6 | 2 | 0 | 4 | 0 |
| Voice assist | 7 | 0 | 1 | 6 | 0 |
| Rides, tours and sharing | 9 | 0 | 0 | 9 | 0 |
| Vehicle health and service | 8 | 4 | 4 | 0 | 0 |
| Alerts and safety | 6 | 6 | 0 | 0 | 0 |
| Digi Docs | 6 | 6 | 0 | 0 | 0 |
| Accessories, account and store | 3 | 0 | 0 | 0 | 3 |
| **Total** | **77** | **50** | **5** | **19** | **3** |

## 2. Feature by feature

### 2.1 Connection and phone status

| Official feature | RTR Link | Notes |
|---|---|---|
| Scan, pair and connect over BLE | ✅ Built |  |
| Auto-connect to the saved bike | ✅ Built | Can be switched off for manual connect. Optional start after a phone restart |
| Rider name on cluster (`5B 52`) | ✅ Built |  |
| Welcome / custom text on cluster (`5B 4C`) | ✅ Built |  |
| Clock and phone battery on cluster (`5B 4A`) | ✅ Built |  |
| Phone signal and network type on cluster | ✅ Built | Signal needs Android 9 or later |
| Current place name on cluster (`5B 5C`) | ✅ Built | Gives way to the road name during a route |

### 2.2 Live dashboard

| Official feature | RTR Link | Notes |
|---|---|---|
| Speed, RPM, gear, throttle | ✅ Built |  |
| Odometer, fuel %, top speed, average speed, best 0–60 | ✅ Built |  |
| Indicators and side stand state | ✅ Built |  |
| Current ride mode | ✅ Built | Names now match TVS: Urban, Rain, Sport, Track, SuperMoto |
| Engine temperature | ✅ Built | Raw − 25 |
| Battery voltage | ✅ Built | Whole volts, as in TVS |
| Mileage (km/l) | ✅ Built | Now, average and trip |
| Range, lean angle, torque | ✅ Built |  |
| Trip distance, time, mileage, fuel | ✅ Built | Trip fuel is worked out from distance and mileage |
| Lap timer (last, fastest, lap number) | ✅ Built | No lap frame was captured, so this follows the APK only |
| Max acceleration / deceleration, 0–100, reset | ✅ Built | Worked out on the phone from speed |
| Customisable dashboard widgets | ✅ Built | Five readings, with reset |
| Altitude and weather on the dashboard | ✅ Built | Weather is off by default and uses Open-Meteo |
| Pre-ride screen and guided tutorial | ✅ Built | Pre-ride on connect is off by default |

### 2.3 Tyre pressure (TPMS)

| Official feature | RTR Link | Notes |
|---|---|---|
| Front/rear pressure, temperature, sensor battery | ✅ Built | The test bike sent only empty tyre frames, so this follows the APK only |
| Low / high pressure alert | ✅ Built | 18 and 40 psi, adjustable |
| Pressure history chart (5–30 days) | ✅ Built |  |

### 2.4 Calls, messages and music

| Official feature | RTR Link | Notes |
|---|---|---|
| Incoming caller name on cluster (`5B 43`) | ✅ Built |  |
| Missed call count on cluster | ✅ Built |  |
| Accept / reject call from the handlebar | ✅ Built | Reject needs Android 9 or later |
| Do Not Disturb (auto-reject while riding) | ✅ Built | Off by default. Android 9 or later |
| Auto-reply to calls by SMS | ✅ Built | Off by default |
| SMS sender on cluster (`5B 53`) | ✅ Built | Off by default. Sender only, never the text |
| Music control from the handlebar | ✅ Built | Buttons can be remapped |
| Song title, artist, album, play state on cluster (`5B 62/63/61/60`) | ✅ Built | Needs notification access |

### 2.5 Navigation

| Official feature | RTR Link | Notes |
|---|---|---|
| Turn-by-turn on the cluster (`5A 4E`) | ✅ Built | Arrows checked on the bike. See [the arrow table](cluster_arrow_mapping.md) |
| Rerouting, arrival, no-GPS and no-network states | ✅ Built | Read from Google Maps in English |
| In-app map, search and route | 🕒 Later |  |
| Multi-stop routes | 🕒 Later |  |
| Saved addresses, favourites, recents | 🕒 Later | Part of in-app maps |
| Nearby petrol pumps, restaurants, service stations | 🕒 Later | Part of in-app maps |

### 2.6 Voice assist

| Official feature | RTR Link | Notes |
|---|---|---|
| Start voice assist from the handlebar | 🕒 Later |  |
| Voice commands (calls, music, navigation, ride info) | 🕒 Later |  |
| Switch cluster readout: ODO / Trip A / Trip B / range, and reset trips | 🕒 Later | TVS offers this only by voice (`5A F1`) |
| Cluster brightness | 🕒 Later | TVS offers this only by voice (`5A F1`) |
| Spoken feedback while riding | 🕒 Later |  |
| Smart Talk suggestions, including "take a break" | 🟡 Partial | The 90-minute / 100 km break reminder is built. The spoken part comes with voice assist |
| News, cricket, football, weather and AQI updates | 🕒 Later |  |

### 2.7 Rides, tours and sharing

| Official feature | RTR Link | Notes |
|---|---|---|
| Record rides automatically | 🕒 Later |  |
| Ride summary | 🕒 Later |  |
| Ride list with filters and favourites | 🕒 Later |  |
| Route map with speed, RPM and altitude analysis | 🕒 Later |  |
| Riding pattern (mode, gear and shift charts) | 🕒 Later |  |
| Lap history and analysis | 🕒 Later |  |
| Multi-day tours (End Day / End Tour) | 🕒 Later |  |
| Share card with photo | 🕒 Later |  |
| Lifetime usage (total rides, total ride time) | 🕒 Later |  |

### 2.8 Vehicle health and service

| Official feature | RTR Link | Notes |
|---|---|---|
| Fuel level | ✅ Built |  |
| Fault / diagnostics status | 🟡 Partial | The engine warning is shown. The ABS and engine blink codes are read but not explained |
| Service due indicator | ✅ Built |  |
| Book a service, service history, locate a centre | 🟡 Partial | Own service log, map search and phone call. Online booking needs a TVS account |
| Warranty status, mileage calculator | 🟡 Partial | You enter the warranty date. TVS reads it from its server |
| Chassis and engine number | 🟡 Partial | Chassis number comes from the bike. You enter the engine number |
| Last parked location | ✅ Built | Saved at ignition off or disconnect |
| User manual, riding tips, Know Your Bike | ✅ Built | You choose the manual PDF once. The tips are RTR Link's own |

### 2.9 Alerts and safety

| Official feature | RTR Link | Notes |
|---|---|---|
| Overspeed alert with adjustable limit (80–160 km/h) | ✅ Built | Off by default. Follows the limit and switch set on the bike, or a phone limit. Captures show the phone cannot change the bike's limit |
| Low fuel, high engine temperature, low battery, engine fault alerts | ✅ Built |  |
| Side stand and indicator sounds | ✅ Built |  |
| Emergency SOS | ✅ Built | 112, 108 and your contacts, through the dialler |
| Crash detection with emergency contacts | ✅ Built | Off by default. Phone sensors, 30-second countdown, then SMS. **Not a certified safety system** |
| Roadside assistance and customer support | ✅ Built | Numbers from TVS Connect 8.14.3 |

### 2.10 Digi Docs

| Official feature | RTR Link | Notes |
|---|---|---|
| Add from gallery, crop, name, save on phone | ✅ Built |  |
| Take a photo with the camera | ✅ Built |  |
| Send document to the cluster | ✅ Built | Slots 1–3 |
| Resend missing frames when the bike asks | ✅ Built | Follows the APK |
| Delete a document from the bike | ✅ Built | Follows the APK. Check the slot on the display afterwards |
| Firmware, ignition and VIN checks before sending | ✅ Built | Also needs the bike to be standing still |

### 2.11 Accessories, account and store

| Official feature | RTR Link | Notes |
|---|---|---|
| Bluetooth helmet intercom (S10X / S20X) | ⛔ Left out | Needs the private BluArmor SDK |
| Login, profile, multiple vehicles (garage) | ⛔ Left out | Needs TVS servers |
| Community, shop, insurance, notifications inbox | ⛔ Left out | Needs TVS servers |

## 3. Bike to phone: every known value

Sources: the receiver TVS Connect names for the RTR 310 (`com.tvs.ble…ApacheClusterDataReceiver`, bike type `APACHE_U400`), the older `U400DataParser`, and 19,547 captured bike frames. Index 0 is `5A`, after the XOR `0xEA` step. In `0x10`, `0x11`, `0x12`, `0x16`, `0x18` and `0x5F`, bytes 0 to 18 must add up to `0xFF` (low byte).

| Frame | Bytes | Seen from the test bike |
|---|---|---|
| `0x10` | 2 speed · 3–5 odometer ÷ 10 · 6 fuel % · 7 average speed · 8 km/l now (165 = none) · 9 top speed · 10 throttle · 11 handlebar · 12 best 0–60 ÷ 10 when still, stopwatch from rest when moving · 13 average km/l · 14–15 reserve trip · 16–17 RPM | Yes. Reserve trip is always 0, so it is not shown |
| `0x11` | 2 fuel sensor and side stand sensor · 3 switches · 4 service · 5 gear (8 = neutral, 7 = ignore) · 6 volts · 7 display software · 8 engine blink code · 9 model · 10 engine warning · 12 indicators · 13 coolant − 25 · 14 warm-up code, scale unknown · 16 ABS blink code · 17 brightness and ride mode | Yes |
| `0x11` byte 3 | `0x01` clutch · `0x02` brake · `0x40` side stand down · `0x80` engine stop switch | Brake is the same bit for front and rear. The clutch bit did not change when the clutch was pulled. `0x80` is worked out from the captures; TVS does not use it |
| `0x12` | 2 lean · 3–4 range · 5 wheelie angle · 6 12 steady, 11 slowing down · 7 torque · 8–9 trip ÷ 10 · 10 hours · 11 minutes · 12 trip km/l · 13–14 trip fuel counter · 15 overspeed limit · 16 overspeed on | Yes |
| `0x16` | 2–4 lap time · 5 lap number · 6–8 best lap · 9 best lap number · 10 lap trigger | **No** |
| `0x18` | 2 engine load · 3–4 total injection time · 5 manifold pressure · 6 air pressure · 7 intake air · 8 coolant − 25 · 9–10 injection time · 11 volts ÷ 10 · 12–13 engine run time · 14–15 distance · 16–17 injection volume | **No.** Shown only if a bike sends it. Units other than volts are not confirmed |
| `0x5F` | 4–9 sensor id · 10 battery ÷ 10 · 11 °C + 40 · 12 `0x20` = rear · 12 low nibble + 13 psi ÷ 10 | Only empty frames |
| `0x54` | 2 slot · 5–6 frame · 7 status · 8 resend request | Yes |
| `0x6B` | 2 music button (not masked) | Yes |
| `0x71`, `0x72` | Start-up steps 1 to 5, then ready (not masked) | Yes. TVS Connect does not read them |
| `0x7D` | 17-character chassis number | Yes. Hidden in logs |
| `5B 42` | Fixed value sent after the chassis number, probably a Bluetooth address | Yes. TVS Connect does not read it. Hidden in logs |
| `0x29` | Wi-Fi password, for other TVS bikes | **No** |

Still unknown: the meaning of the engine and ABS blink codes, and the scale of `0x11` byte 14. TVS code calls that byte "screen matrix" or intake air temperature. In the captures it rises while the engine runs and falls after it stops.

Trip fuel: bytes 13–14 rise by about 1 for each 0.1 litre, but from an unknown start value. RTR Link works out "Trip fuel used" from trip distance ÷ trip km/l instead.

**Findings from a short ride log** (250 s, up to 35 km/h, gears 1 to 3):

- Confirmed: gear, speed, throttle, trip, range, brake, engine stop switch, engine warning, display brightness (it follows a light sensor, 20 to 100%).
- Not sent: clutch, quick shifter, traction control, lights and high beam. No byte changed when they were switched.
- Torque was 0 at 43% throttle, so the bike does not send it. Lean and wheelie angle were also 0, but the ride was too short and slow to be sure. RTR Link leaves them blank until a real reading arrives.
- No tyre pressure sensors: all 29 tyre frames were empty.
