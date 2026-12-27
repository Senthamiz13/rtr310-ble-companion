# Apache RTR 310 Companion App — Communication, Protocol & Data Design Document

> **Note.** This is an early design document from static analysis. Where it disagrees with [`bike_ble_protocol.md`](bike_ble_protocol.md) or [`cluster_arrow_mapping.md`](cluster_arrow_mapping.md), those are right. It describes the official app, not what RTR Link includes.

> **Source basis:** Static analysis of `TVS Connect.apk` (`versionName: 8.14.3`, `versionCode: 339`).  
> **Target vehicle:** TVS Apache RTR 310 (`VehicleCode.APACHE_U400`, `vehicleTypeId = "33"`), which uses the unified Apache protocol stack (`com.tvsm.unified.apache.*`, `com.tvs.bike.core.protocol.apache.*`, `com.tvs.ble.feature.*`).  
> **Scope:** Full Apache RTR 310 app feature set — including Live Dashboard & Widgets, Phone/Infotainment Sync, Vehicle Health & TPMS, Alerts & Safety, DigiDoc, Settings, **Navigation & Saved Places** (with provider-agnostic design for future Google Maps integration), **Voice Assist & Smart Talk**, and **Ride Logging, Analytics, Tours & Sharing**.
>
> **OTA note:** There is **no** BLE OTA firmware update flow for the Apache RTR 310 in the APK. Do **not** implement OTA flashing (`com.ext.otaupdate` is cloud consent/polling for U347UG, `com.tvsm.connect.ota.U445BOtaHelper` is calibration sync for U445B/N251/U532, and `com.aptener.bluconnect` is BluArmor helmet intercom DFU).

---

## 1. System Overview & Feature Scope

### 1.1 Included Features

| Domain | Included Capabilities |
| --- | --- |
| **BLE Link & Session** | Scan, pair/bond, connect, GATT service discovery, `ST` notify subscription, `SR` writes, MTU negotiation, keepalive/reconnect, XOR framing |
| **Live Ride Dashboard & Widgets** | Real-time telemetry (speed, RPM, gear, throttle, odo, trip, fuel, range, mileage, engine temp, battery voltage, lean angle, acceleration/deceleration, 0–60, 0–100), Track/SuperMoto lap timer, customisable Hero / Bottom (3-col) / Right card widgets, Pre-Ride card & coachmarks |
| **Phone, Notifications & Infotainment** | Incoming/missed call alerts, app notification forwarding, music playback metadata & cluster-to-phone media control (`0x5A 0x6B`), rider name sync, birthday wishes, mobile status & GPS location sync, Weather, AQI, News, Cricket & Football updates |
| **Vehicle Health, TPMS & Usage** | Fuel level (%), cruising range (km), odometer, service reminder, MIL/ABS/diagnostics indicators, front & rear TPMS (pressure in psi, temperature in °C, sensor battery in V/%, MAC ID, low-pressure alert, history), usage summary & Book a Service link |
| **Alerts & Safety** | `ArrivingDestination`, `EngineMIL`, `HighEngineTemperature`, `LowBattery`, `LowFuelLevel`, `TPMS`, Overspeed Alert (`80–160 km/h`), Emergency-SOS dialer shortcut |
| **Digital Locker (DigiDoc)** | Cluster firmware support validation (`0x5A 0x11`), document image resizing/rotation, multi-frame transfer & retransmission (`0x53` / `0x54` / `0x55` / `0x7D`) |
| **Settings & In-Ride Menu** | Vehicle Information, Personal Info / Birthday Wishes, Vehicle Display (Weather/News traffic screens), General, Overspeed Alert (`80–160 km/h`), In-ride Do Not Disturb (auto-disconnect calls), Customer Support dialer, User Manual, Riding Tips, Replay Coachmark |
| **Navigation & Saved Places** | Turn-by-turn BLE packets (`0x5A 0x4E`, `0x5A 0x49`, `0x5B 0x4C`), maneuver pictogram mapping (`GOOGLE_MAPS` / `HERE_MAPS` / `MAPPLS_MAPS`), rerouting/arrival/GPS/network alerts, saved addresses, future Google Maps adapter |
| **Voice Assist & Smart Talk** | Cluster trigger bitmask (`0x5A 0x10` byte `11` & `0x05`), voice feedback toggle, Smart Talk toggle, content feeds (News, Cricket, Football, Weather, AQI) |
| **Ride Logging, Analytics, Tours & Sharing** | Ride & tour recording/sync models, favourites, riding pattern analytics (mode/gear/speed/RPM distributions), lap analytics, multi-day tours (`End Day` / `End Tour`), shareable ride summary cards |

### 1.2 Architecture Note: Future Google Maps Support

The APK's `ApacheUtils.mapPictoIdForApache(mapProviderType, pictoId)` already defines branches for `"GOOGLE_MAPS"`, `"HERE_MAPS"`, and `"MAPPLS_MAPS"`. To support plugging in Google Maps later without touching BLE code, isolate routing behind a `NavigationProvider` interface that emits normalized `ClusterNavUpdate` events (see Section 10).

### 1.3 Cross-Platform Parity (Android & iOS)

Keep screen structure, labels, typography scale, spacing, colors, and component sizing consistent across Android and iOS. Core BLE framing, crypto, telemetry parsing, alerts, and local persistence should share the same spec and test vectors.

| Capability | Android API | iOS API / Platform Limitation |
| --- | --- | --- |
| BLE Central | `BluetoothLeScanner` / `BluetoothGatt` | `CoreBluetooth` (`CBCentralManager`, `CBPeripheral`) |
| App Notifications | `NotificationListenerService` | **Limitation:** iOS apps cannot read arbitrary system notifications; notifications to the cluster rely on system **ANCS** once bonded, or in-app notifications only |
| Incoming / Missed Calls | `TelephonyCallback` / `CallLog` (runtime permissions) | **Limitation:** `CXCallObserver` detects call state transitions (ringing/connected/ended) but does **not** expose caller name/number to third-party apps; caller ID relies on HFP/ANCS on the cluster side |
| Call Auto-Reject (DND) | `TelecomManager.endCall()` (`ANSWER_PHONE_CALLS`) | **Limitation:** Not permitted by iOS public APIs; show informational banner/toggle limitation |
| Music Metadata & Control | `MediaSessionManager` / `AudioManager` media keys | `MPMusicPlayerController` / system media APIs (limited to Apple Music / now-playing restrictions) |
| Location | `FusedLocationProviderClient` | `CoreLocation` (`CLLocationManager`) |
| Speech / Voice Feedback | `TextToSpeech` / `SpeechRecognizer` | `AVSpeechSynthesizer` / `SFSpeechRecognizer` |
| Map / TBT Navigation SDK | Google Maps / Navigation SDK, HERE, or Mappls | Same provider abstraction; background location entitlement required |
| Local DB | Room / SQLite | SwiftData / Core Data / SQLite |

---

## 2. BLE Communication Interface

### 2.1 GATT Identifiers

Extracted from `ApacheBLEConnectionConfig.smali` and `BluetoothConstants.smali`:

| Item | UUID | Notes |
| --- | --- | --- |
| **Custom Service (Primary)** | `5456534d-5647-5341-5342-454e544f5251` | ASCII: `TVSMVGSASBENTORQ` |
| **Alternate Service Constant** | `5456534d-5647-5555-5342-454e544f5251` | ASCII: `TVSMVGUS...` (present in `BluetoothConstants`; discover primary first, keep as fallback) |
| **Notify Characteristic (`ST`)** | `00005354-0000-1000-8000-00805f9b34fb` | ASCII `ST` (`0x53 0x54`) — **Bike → Phone** |
| **Write Characteristic (`SR`)** | `00005352-0000-1000-8000-00805f9b34fb` | ASCII `SR` (`0x53 0x52`) — **Phone → Bike** |

Standard services (`0x1800` Generic Access, `0x1801` Generic Attribute, `0x180A` Device Information) may be present; vehicle identity and software version are carried in custom telemetry (`0x5A 0x11`).

### 2.2 Frame Structure & Wire Encoding

Every protocol frame is **20 bytes** (default legacy BLE ATT payload; MTU negotiation via `requestMtu` is also performed by `BleEngine` for larger transfers):

```
Byte index:   0     1     2 .. 17          18         19
            +-----+-----+----------------+----------+-----+
            | SOF | ID  | Payload (16 B) | Checksum | EOF |
            +-----+-----+----------------+----------+-----+
```

- **Incoming (Bike → Phone):** `SOF = 0x5A`
- **Outgoing (Phone → Bike):** `SOF = 0x5B`
- **EOF (End Byte):** `0xFF` (`-1` signed byte)
- **Checksum:** Byte `18` (`ApacheDataParser.getChecksum()`) for telemetry frames. *(Exact checksum polynomial/scope should be verified on a live bike capture; confirm whether `SUM(bytes[0..17]) & 0xFF` or two's complement.)*

### 2.3 Apache XOR Transform (`encryptDataApache` / `decryptDataForApache`)

From `com.tvs.bluetooth.core.utils.BluetoothUtil.smali`:
- **Key byte:** `0xEA` (`-0x16` signed byte) repeated across the payload length (`getKeyByteArrayApache` / `getKeyByteArrayForApache`).
- **Bytes kept plaintext:** index `0` (`SOF`), index `1` (`ID`), and index `len - 1` (`0xFF` `EOF`).
- **Bytes XORed with `0xEA`:** indices `2 .. len - 2` (inclusive of byte `18`).
- Frames shorter than `3` bytes return `null` on encrypt.

```kotlin
fun transformApache(frame: ByteArray): ByteArray {
    require(frame.size >= 3)
    val out = frame.copyOf()
    for (i in 2 until frame.size - 1) {
        out[i] = (frame[i].toInt() xor 0xEA).toByte()
    }
    return out
}
```

### 2.4 Connection Lifecycle & State Machine

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Scanning : User starts scan / auto-reconnect
    Scanning --> Connecting : Match TVSMVGSASBENTORQ service
    Connecting --> Bonding : Link requires pairing
    Bonding --> Discovering : Bonded
    Connecting --> Discovering : Already bonded
    Discovering --> Subscribing : Found ST (0x5354) & SR (0x5352)
    Subscribing --> Handshaking : CCCD notify enabled (+ MTU requested)
    Handshaking --> Connected : Initial rider-name / mobile-status write sent
    Connected --> Reconnecting : Unexpected disconnect
    Reconnecting --> Connecting : Backoff retry
    Connected --> Disconnecting : User disconnects
    Disconnecting --> Idle
```

**Recommended BLE Engine rules:**
1. Serialize all GATT writes through a single command queue (wait for `onCharacteristicWrite` callback before sending the next frame; apply a per-write timeout of 2–3 s).
2. On `Subscribing → Handshaking`, send the initial Rider Name packet (`0x5B 0x52`) and Mobile Data packet (`BlePacketsProvider.sendApacheMobileData`), mirroring `ApacheMobileToCluster`.
3. Track **link health** with a stale-telemetry watchdog (e.g., warn user if no `0x5A` notification arrives for 5 s while connected).
4. Keep **BLE I/O** completely decoupled from UI screens via reactive state streams (`StateFlow` on Android, `@Published` / `AsyncStream` on iOS).

---

## 3. Incoming Protocol Specification (Bike → Phone)

All frames start with `0x5A`, byte `1` is the frame ID, bytes `2..18` are decrypted via `XOR 0xEA`, and byte `19` is `0xFF`.

Frame registry comes from `ApacheIncomingFrameIdentifier.smali` and `ApacheDataParser.smali` (`setSpeedometerDataByte*`).

### 3.1 Frame Summary

| Frame ID | Parser Method / Model | Purpose |
| --- | --- | --- |
| `0x10` | `setSpeedometerDataByte10` / `ApacheSpeedOMeter1` | Speed, odometer, fuel, mileage, average/top speed, throttle, 0–60, RPM, call/alert button events |
| `0x11` | `setSpeedometerDataByte11` / `ApacheSpeedOMeter2` | Gear, ride mode, vehicle state, side stand, switches, engine temp, intake temp, battery voltage, service reminder, SW version, diagnostics, turn signals, backlight |
| `0x12` | `setSpeedometerDataByte12` / `ApacheSpeedOMeter3` | Lean angle, cruising range, wheelie offset, torque, trip distance/time/mileage/fuel, overspeed threshold & setting |
| `0x16` | `setSpeedometerDataByte16` / `ApacheSpeedOMeter4` | Lap timer: current lap number/time, best lap number/time, lap trigger |
| `0x18` | `setSpeedometerDataByte18` / `ApacheSpeedOMeter5` | Extended engine telemetry (`ApacheSpeedOMeter5` model fields) |
| `0x29` | `ApacheBasicData` | Basic / Wi-Fi password frame (`WIFI_PASSWORD_5A_29_FRAME`) |
| `0x5F` | `setSpeedometerDataByte5F` | TPMS frame (front/rear tyre pressure, temperature, battery voltage, sensor MAC ID) |
| `0x6B` | `setSpeedometerDataByte6B` | Cluster → Phone music/track control command (`trackCommandId`) |
| `0x54` | `ApacheDigiDocUtils` | DigiDoc ACK / retransmission / completion / memory-full response |
| `0x7D` | `ApacheDigiDocUtils` | DigiDoc VIN validation ACK |

### 3.2 Frame `0x5A 0x10` — Primary Speedometer Telemetry

| Byte(s) | Field | Decoding / Formula (from `ApacheDataParser.smali`) | Unit |
| --- | --- | --- | --- |
| `2` | `speed` | `u8(b[2])` | km/h |
| `3..5` | `odometer` | `((u8(b[3])<<16) \| (u8(b[4])<<8) \| u8(b[5])) / 10.0` | km |
| `6` | `fuelLevelPercentage` | `u8(b[6])` | % |
| `7` | `averageSpeed` | `u8(b[7])` | km/h |
| `8` | `mileage` | `u8(b[8])` | km/l |
| `9` | `topSpeed` | `u8(b[9])` | km/h |
| `10` | `throttlePercentage` | `u8(b[10])` | % |
| `11` | Event flags | Bit-packed flags read by `isLocationTagActive`, `setCallAcceptRejectStatus`, `isAlertButtonClickEvent`, `isVoiceAssistInvoke` | bitmask |
| `12` | `zeroTo60Time` | `u8(b[12]) / 10.0` | s |
| `16..17` | `engineRPM` | `(u8(b[16]) << 8) \| u8(b[17])` | RPM |
| `18` | `checksum` | `u8(b[18])` | — |

Derived metrics computed client-side inside `ApacheDataParser`:
- `acceleration` / `maxAcceleration` / `maxDeceleration` (derived from speed deltas over timestamp)
- `currentZeroTo60Time` / `currentZeroTo100Time` / best values
- `currentRideTopSpeed` / `currentRideAverageSpeed`

### 3.3 Frame `0x5A 0x11` — Vehicle State, Mode, Diagnostics & Firmware Check

| Byte(s) | Field | Decoding / Notes |
| --- | --- | --- |
| `2` | `fuelSensorFailure` | Raw status from `getFuelSensorFailure()` |
| `3` | `vehicleState1` / `sideStandStatus` | Side stand status & vehicle state flags |
| `4` | `serviceReminder` | Service due indicator |
| `5` | `gearPosition` | Gear index (N, 1..6) |
| `6` | `batteryVoltage` | `u8(b[6])` *(verify scaling divisor on live capture — commonly ÷10 for 12.x V)* |
| `7` | `speedoSwVersion` | Cluster software version (also gates DigiDoc via `validateFirmwareSupportForDigiDoc`) |
| `10` | `vehicleDiagnostics` | Diagnostics / MIL / ABS status bitfield |
| `12` | `turnSignalLampStatus` | Turn signal lamp indicator |
| `13` | `engineTemperature` | Engine coolant temperature (°C) |
| `14` | `intakeAirTemperature` | Intake air temperature (°C) |
| `17` | `rideMode` / `backlightIllumination` | Ride mode (Urban / Sport / SuperMoto / Track) & backlight bits |

Switch status helpers also decoded in this frame: `clutchSwitchStatus`, `breakSwitchStatus`, `electricStartSwitchStatus`, `killSwitchStatus`, `sideStandSensorStatus`.

### 3.4 Frame `0x5A 0x12` — Lean, Range, Trip & Overspeed

| Byte(s) | Field | Decoding / Formula | Unit |
| --- | --- | --- | --- |
| `2` | `leanAngleDegree` | `u8(b[2])` *(verify signed/offset encoding on live capture)* | ° |
| `3..4` | `cruisingRange` | `(u8(b[3]) << 8) \| u8(b[4])` | km |
| `5` | `wheelieAngleOffset` | `u8(b[5])` | ° |
| `7` | `torque` | `u8(b[7])` | Nm |
| `8..9` | `tripDistance` | `((u8(b[8]) << 8) \| u8(b[9])) / 10.0` | km |
| `10..11` | `tripTime` | `hour = u8(b[10])`, `min = u8(b[11])` | hh:mm |
| `12` | `tripMileage` | `u8(b[12])` | km/l |
| `13..14` | `tripFuel` | `((u8(b[13]) << 8) \| u8(b[14])) / 10.0` | L |
| `15` | `highSpeedThreshold` | `u8(b[15])` | km/h |
| `16` | `overSpeedSetting` | Boolean enable flag | bool |

### 3.5 Frame `0x5A 0x16` — Track / Lap Timer

| Byte(s) | Field | Decoding |
| --- | --- | --- |
| `2..4` | `lapTime` | `min = u8(b[2])`, `sec = u8(b[3])`, `msec = u8(b[4])` |
| `5` | `lapNumber` | Current lap number |
| `6..8` | `bestLapTime` | `min = u8(b[6])`, `sec = u8(b[7])`, `msec = u8(b[8])` |
| `9` | `bestLapNumber` | Best lap number |
| `10` | `lapTrigger` | Triggers lap rollover processing |

### 3.6 Frame `0x5A 0x18` — Extended Engine Telemetry (`ApacheSpeedOMeter5`)

Model fields declared in `ApacheSpeedOMeter5.smali` (note `setSpeedometerDataByte18` is an empty stub in this APK version; parse defensively):
`engineLoad`, `engineTemperature`, `intakeAirTemperature`, `barometricPressure`, `manifoldAirPressure`, `batteryVoltage`, `fuelInjectionTime`, `accumulatedFuelInjectionTime`, `fuelInjectionVolume`, `distanceTraveled`, `runTimeSinceEngineStart`.

### 3.7 Frame `0x5A 0x5F` — TPMS Sensor Data

Verified directly from `ApacheDataParser.smali`:

| Byte(s) | Field | Decoding / Formula | Unit |
| --- | --- | --- | --- |
| `4..9` | `tpmsFrameMacId` | 6-byte sensor MAC address (hex) | MAC |
| `10` | `tyreBatteryLevel` | `u8(b[10]) * 0.1` | V |
| `11` | `tyreTemperature` | `u8(b[11]) - 40` | °C |
| `12` | `tyrePosition` | Position selector (front vs rear) | enum |
| `12..13` | `tyrePressure` | `(((u8(b[12]) & 0x0F) << 8) \| u8(b[13])) * 0.1` | psi |

Store each TPMS reading keyed by `(tyrePosition, timestamp)` to power **Tyre Pressure History**.

### 3.8 Frame `0x5A 0x6B` — Cluster Music Control

| Byte | Field | Purpose |
| --- | --- | --- |
| `2` | `trackCommandId` | Play / Pause / Next / Previous / Volume command from handlebar switchgear to phone (`ApacheDataParser.controlMediaPlayer`) |

### 3.9 Frame `0x5A 0x29` — Basic / Wi-Fi Data

Declared as `WIFI_PASSWORD_5A_29_FRAME` (`ApacheBasicData`, generic `byte1..byte16`). Keep raw bytes logged and decryptable via `decryptPassword([B)` if needed in future.

---

## 4. Outgoing Protocol Specification (Phone → Bike)

All standard outgoing frames start with `0x5B`, end with `0xFF`, and are transformed by `encryptDataApache()` before writing to `SR` (`00005352-...`).

### 4.1 Outgoing Command Catalog

From `ApacheMobileToCluster.smali` and `BlePacketsProvider.smali`:

| Function | Frame Header | Builder / Source | Notes |
| --- | --- | --- | --- |
| **Rider Name** | `0x5B 0x52` | `ApacheMobileToCluster.sendRiderName` | Up to 17 ASCII bytes, zero-padded to 20 bytes total, `0xFF` end |
| **Mobile Status (Battery, Signal, Call, Missed Call, Settings)** | `0x5B ...` | `BlePacketsProvider.sendApacheMobileData` | Sent periodically & on state change; carries `callState`, `missedCall`, phone battery, signal, and `IceSettingsModel` flags |
| **Vehicle Control / Settings** | `0x5B ...` | `BlePacketsProvider.sendApacheVehicleControl` | Applies settings updates from app to cluster |
| **Birthday Wishes / Date** | `0x5B ...` | `ApacheMobileToCluster.sendBirthDate(y, m, d, ...)` | Enabled by "Birthday Wishes on" setting |
| **Custom Text Line 1 / Line 2** | `0x5B 0x4C` | `sendCustomTextLineOne` / `sendCustomTextLineTwo` | Used for general alert/info text lines (weather/news/sports snippets) |
| **Music Metadata & State** | `0x5B ...` | `BlePacketsProvider.returnMusicPacket` / `returnPlayPauseStateApache` | Song title/artist + playback state + volume |
| **Incoming Call / Missed Call** | `0x5B ...` | `BleEngine.processingApacheIncomingCallDataToCluster` / `updateApacheMissedCall` | Caller display & call state; triggers cluster UI |
| **Calibration Write Request** | `0x5B 0x73` | `ApacheMobileToCluster.calibrationWriteRequest` | 20-byte frame with byte `2 = 0x08` |
| **Location Sync** | `0x5B 0x7E` | `ApacheMobileToCluster.sendLocation` | Sends GPS state/coords (bytes `8..19` payload) |
| **DigiDoc Image Transfer** | `0x5A 0x53` / `0x5A 0x55` | `ApacheDigiDocUtils` | See Section 5 below |

> **Verification item:** Exact per-bit assignments inside `sendApacheMobileData`, `sendApacheVehicleControl`, `returnMusicPacket`, and `sendBirthDate` should be confirmed against a real Android `btsnoop_hci.log` capture from the RTR 310 cluster before shipping production writes.

---

## 5. Digital Locker (DigiDoc) Transfer Protocol

Extracted directly from `ApacheDigiDocUtils.smali`.

### 5.1 Frame Constants

| Constant | Value | Direction | Meaning |
| --- | --- | --- | --- |
| `START_BYTE_IMG_TRANSFER` | `0x5A` | Both | DigiDoc frame prefix |
| `DATA_ID_INIT_IMG_TRANSFER` | `0x53` | Phone → Bike | Start transfer session |
| `DATA_ID_ACK_IMG_TRANSFER` | `0x54` | Bike → Phone | ACK / status / retransmit / complete / memory-full |
| `DATA_ID_IMG_TRANSFER` | `0x55` | Phone → Bike | Image payload chunk |
| `DATA_ID_ACK_VIN` | `0x7D` | Bike → Phone | VIN validation ACK |
| `PIC_NUMBER_BYTE` | index `2` | Both | Document slot index |
| `TRANSMISSION_STATUS_BYTE` | index `7` | Bike → Phone | Transfer status code |
| `RETRANSMIT_REQUEST_BYTE` | index `8` | Bike → Phone | Requested frame number to retransmit |
| `POSTFIX` | `0xFF` | Both | End byte |

### 5.2 Transfer Sequence

```mermaid
sequenceDiagram
    participant App as Mobile App
    participant Bike as RTR 310 Cluster
    Bike-->>App: 0x5A 0x11 (SW version / feature check)
    Note over App: validateFirmwareSupportForDigiDoc()
    Bike-->>App: 0x5A 0x7D (VIN validation)
    Note over App: Resize & prepare bitmap → split into chunks
    App->>Bike: 0x5A 0x53 (Init transfer, pic slot)
    Bike-->>App: 0x5A 0x54 (ACK ready)
    loop For each image chunk
        App->>Bike: 0x5A 0x55 (Frame N payload)
    end
    alt Missing frame(s)
        Bike-->>App: 0x5A 0x54 (status = retransmit, byte[8] = frameNo)
        App->>Bike: 0x5A 0x55 (Retransmit frameNo)
    else Memory full
        Bike-->>App: 0x5A 0x54 (status = memory full)
    else Complete
        Bike-->>App: 0x5A 0x54 (status = complete)
    end
```

Key implementation notes:
- Always gate transfer on `ignition ON` (`checkIgnitionONOFF`) and valid cluster SW version (`0x5A 0x11`).
- Use a countdown/retry timer (`cTimer`) to handle BLE stalls, timeouts, and retransmission requests without leaving the cluster stuck in transfer mode.
- Persist sync status per document slot locally (`not_synced`, `syncing`, `synced`, `failed`).

---

## 6. Infotainment & Cloud Data Contracts (Non-BLE)

The app fetches external content over HTTPS and relays compact text updates to the cluster:

| Feed | Repo / Model in APK | Cached Fields | Refresh Trigger |
| --- | --- | --- | --- |
| **Weather** | `ApacheWeatherApiResponse` / `WeatherData` | Temperature, condition, city, icon code | Periodic timer while connected + Vehicle Display enabled |
| **Air Quality (AQI)** | `ApacheWeatherAQIApiResponse` / `ApacheWeatherAQIData` | AQI value, category | Periodic timer while connected |
| **News** | `ApacheWeatherSportsImpl.getNewsData` | Headline text (truncated to cluster line width) | Periodic timer + News Report enabled |
| **Cricket / Football** | `getCricketData` / `getFootballData` | Match status & scoreline | Periodic timer (only if enabled in settings) |

---

## 7. Application Architecture & Data Models

### 7.1 Recommended Layered Architecture

```mermaid
flowchart TB
    UI["Presentation Layer<br/>(Live Dashboard, Widgets, Health/TPMS, DigiDoc, Settings)"]
    VM["State / ViewModels<br/>(Telemetry, Alerts, Widgets, Settings, DigiDoc)"]
    DOM["Domain Layer<br/>(TelemetryDecoder, AlertEngine, OverspeedMonitor, DigiDocTransferSM)"]
    BLE["BLE Transport Layer<br/>(Scanner, ConnectionManager, WriteQueue, ApacheXorCodec)"]
    DATA["Data Layer<br/>(SQLite/Room/SwiftData, Preferences, Document Store, Weather/News API)"]

    UI <--> VM
    VM <--> DOM
    DOM <--> BLE
    DOM <--> DATA
```

### 7.2 Core Data Models

```kotlin
data class VehicleTelemetry(
    val timestampMs: Long,
    val speedKmh: Int = 0,
    val rpm: Int = 0,
    val gear: Int = 0,               // 0 = N, 1..6
    val rideMode: RideMode = RideMode.URBAN,
    val odometerKm: Double = 0.0,
    val tripDistanceKm: Double = 0.0,
    val tripTimeMinutes: Int = 0,
    val tripMileageKmL: Int = 0,
    val tripFuelL: Double = 0.0,
    val fuelPercent: Int = 0,
    val cruisingRangeKm: Int = 0,
    val mileageKmL: Int = 0,
    val averageSpeedKmh: Int = 0,
    val topSpeedKmh: Int = 0,
    val throttlePercent: Int = 0,
    val leanAngleDeg: Int = 0,
    val torqueNm: Int = 0,
    val engineTempC: Int = 0,
    val intakeAirTempC: Int = 0,
    val batteryVoltageV: Float = 0f,
    val zeroTo60Sec: Double = 0.0,
    val zeroTo100Sec: Double = 0.0,
    val maxAccelG: Double = 0.0,
    val maxDecelG: Double = 0.0,
    val sideStandDown: Boolean = false,
    val serviceReminderDue: Boolean = false,
    val diagnosticsCode: Int = 0,
    val speedoSwVersion: Int = 0,
    val overSpeedEnabled: Boolean = false,
    val overSpeedThresholdKmh: Int = 100,
    val lap: LapData = LapData()
)

enum class RideMode { URBAN, SPORT, SUPERMOTO, TRACK, RAIN }

data class LapData(
    val lapNumber: Int = 0,
    val lapTimeMs: Long = 0L,
    val bestLapNumber: Int = 0,
    val bestLapTimeMs: Long = 0L,
    val lapTrigger: Int = 0
)

data class TpmsReading(
    val position: TyrePosition,      // FRONT, REAR
    val macId: String,
    val pressurePsi: Double,         // ((b[12] & 0x0F) << 8 | b[13]) * 0.1
    val temperatureC: Int,           // b[11] - 40
    val batteryVolts: Double,        // b[10] * 0.1
    val timestampMs: Long
)

enum class TyrePosition { FRONT, REAR }

enum class AlertType {
    ENGINE_MIL,
    HIGH_ENGINE_TEMP,
    LOW_BATTERY,
    LOW_FUEL,
    TPMS_LOW,
    OVERSPEED,
    ARRIVING_DESTINATION
}

data class VehicleSettings(
    val riderName: String,
    val birthDateIso: String?,
    val birthdayWishesEnabled: Boolean = false,
    val dndEnabled: Boolean = false,
    val overspeedAlertEnabled: Boolean = false,
    val overspeedLimitKmh: Int = 120,     // range 80..160
    val trafficWeatherEnabled: Boolean = false,
    val trafficNewsEnabled: Boolean = false
)

data class WidgetLayoutConfig(
    val heroPrimaryMetric: MetricKey,
    val heroSecondaryMetric: MetricKey,
    val bottomColumns: List<MetricKey>,   // exactly 3 items
    val enabledRightWidgets: Set<MetricKey>
)

data class DigiDocItem(
    val id: String,
    val slotIndex: Int,                   // byte[2]
    val title: String,
    val localImagePath: String,
    val syncStatus: SyncStatus,           // NOT_SYNCED, SYNCING, SYNCED, FAILED
    val lastSyncedAtMs: Long?
)
```

### 7.3 Local Persistence Schema (SQLite)

| Table | Key Columns | Purpose |
| --- | --- | --- |
| `vehicle_profile` | `vin`, `vehicle_type_id` (`"33"`), `nickname`, `ble_mac`, `sw_version` | Bonded bike identity |
| `vehicle_settings` | `key`, `value` | DND, overspeed `80–160`, traffic screens, birthday wishes |
| `widget_config` | `slot`, `metric_key`, `enabled` | Hero, 3-col bottom bar, right widget toggles |
| `tpms_history` | `id`, `position`, `mac_id`, `pressure_psi`, `temp_c`, `battery_v`, `ts_ms` | Tyre pressure history screen |
| `alert_events` | `id`, `alert_type`, `severity`, `message`, `ts_ms`, `acknowledged` | Active & recent health/safety alerts |
| `digi_docs` | `id`, `slot_index`, `title`, `image_path`, `sync_status`, `synced_at_ms` | Digital locker documents & cluster sync state |

---

## 8. Feature-to-Protocol Mapping & UI Screens

| Screen | Primary Data Sources | Key Actions / Interactions |
| --- | --- | --- |
| **Connection & Pairing** | BLE scanner, `ST`/`SR` GATT, `0x5A 0x11` | Scan, pair/bond, auto-reconnect, live link indicator |
| **Live Ride Dashboard** | `0x5A 0x10`, `0x11`, `0x12`, `0x16` | Hero card, 3-col bottom bar, swipeable right widgets, Track/SuperMoto lap view, max accel/decel reset |
| **Widget Customiser** | `widget_config` table | Pick Hero Primary/Secondary, pick Bottom Col 1/2/3, toggle Right cards, Reset to Default |
| **Vehicle Health** | `0x5A 0x10` (fuel), `0x11` (MIL/service/voltage/temp), `0x12` (range) | Fuel %, range km, fault status banner |
| **TPMS Health & History** | `0x5A 0x5F` + `tpms_history` | Front/Rear psi, low warning, battery health, recommended values sheet, pressure history chart |
| **Vehicle Usage** | `0x5A 0x10` (odo, top/avg speed, 0–60), health summary | Lifetime stats, Book a Service link |
| **Alerts & Safety** | `AlertEngine` over `0x10`/`0x11`/`0x12`/`0x5F` | Engine MIL, High Temp, Low Battery, Low Fuel, TPMS, Overspeed, Emergency-SOS dialer |
| **Digital Locker (DigiDoc)** | `0x5A 0x11`, `0x5A 0x7D`, `0x5A 0x53/54/55` | Upload image, crop/preview, sync to cluster with progress/retry |
| **Settings & In-Ride Menu** | `vehicle_settings`, `0x5B` outbound | Vehicle Info, Birthday Wishes, Vehicle Display (Weather/News), Overspeed (`80–160`), DND, Support dialer, User Manual, Riding Tips, Replay Coachmark |

---

## 9. Verification & Implementation Risks

1. **Unverified outbound bit layouts:** `sendApacheMobileData`, `sendApacheVehicleControl`, `returnMusicPacket`, and `sendBirthDate` construct packed bytes inside `BlePacketsProvider.smali`. Capture a `btsnoop_hci.log` (Android) from the real RTR 310 to verify exact byte/bit positions before enabling production writes.
2. **Checksum & scaling verification:** Confirm checksum formula on byte `18`, battery voltage scaling (`0x5A 0x11` byte `6`), and signedness/offset of `leanAngleDegree` (`0x5A 0x12` byte `2`) against live telemetry.
3. **`0x5A 0x18` stub:** `setSpeedometerDataByte18` is unimplemented in v8.14.3; treat `0x18` as optional/best-effort.
4. **iOS OS constraints:** Document ANCS/CallKit limitations clearly in onboarding/settings UI so users understand why caller ID and arbitrary app notifications differ from Android.
5. **Testing strategy:** Build a mock BLE replay harness (replaying captured `0x5A` 20-byte frames) to test the parser, XOR codec, `AlertEngine`, TPMS history, DigiDoc retry state machine, and Navigation `0x5A 0x4E` / `0x5A 0x49` packet encoder on both Android and iOS before road testing.

---

## 10. Navigation & Saved Places Protocol (Turn-by-Turn)

Extracted directly from `ApacheClusterNavigationData.smali`, `BleNavigationSendData$Companion.smali`, `ApacheMobileToCluster.smali`, and `com.tvs.ble.feature.utils.ApacheUtils.smali`.

### 10.1 Primary Turn-by-Turn Frame (`0x5A 0x4E` — 20 Bytes)

Serialized by `ApacheClusterNavigationData.toByteArray()` and sent via `ApacheMobileToCluster.sendNavigationInstructions()` (`addChecksumWriteEncryptedData`):

| Byte(s) | Field | Encoding / Default | Notes |
| --- | --- | --- | --- |
| `0` | `startByte` | `0x5A` | Frame prefix |
| `1` | `dataID` | `0x4E` (`'N'`) | Navigation data ID |
| `2..3` | `distanceToManeuver` | uint16 BE (`0..0xFFFF`) | Distance to next maneuver (m); `<= 0` → `0x0000` |
| `4..5` | `remainingTime` | uint16 BE (`seconds / 60`) | **Minutes** remaining, clamped `0..0xFFFF` |
| `6..8` | `remainingDistance` | uint24 BE (`intTo3Bytes`) | Total remaining distance (m) |
| `9` | `pictogramCode` | uint8 | Cluster turn arrow ID (mapped via `mapPictoIdForApache`) |
| `10` | `noOfString` | uint8 (default `1`) | `1` if text length `<= 17`, `2` if `> 17` |
| `11` | `navStatus` | int8 | `0` = arrived (`remainingDistance <= 20 m`), `-1` (`0xFF`) = rerouting |
| `12` | `unit` | uint8 | Distance unit flag |
| `13` | `navAlert` | uint8 | `1` = alert active (no mobile data / GPS disabled) |
| `14` | `prefixByte` | uint8 | `0` = default / rerouting / no data, `1` = default, `3` = left, `4` = right, `5` = straight, `6` = GPS disabled |
| `15..18` | `reservedByte` | 4 bytes (`0x00`) | Reserved (checksum added by write pipeline) |
| `19` | `lastByte` | `0xFF` (`-1` signed) | End byte |

**Arrival & condition rules** (from `sendApacheNavigationDataToCluster`):
- **Approaching / arrived:** When `remainingDistance <= 75 m` (`0x4B`) or distance-to-maneuver threshold `<= 70 m` (`0x46`), sets `pictogramCode = 0x22`. When `remainingDistance <= 20 m` (`0x14`), sets `navStatus = 0` and `pictogramCode = 0x22` with `"You arrived"` text.
- **Rerouting:** Sets `navStatus = -1` (`0xFF`), `prefixByte = 0`, `pictogramCode = 0x22`, and `"Rerouting"` text.
- **No mobile data:** Sets `prefixByte = 0`, `navAlert = 1`.
- **GPS disabled:** Sets `prefixByte = 6`, `navAlert = 1`.

### 10.2 Road Name / Maneuver Text Frame (`0x5A 0x49`)

Serialized by `BleNavigationSendData$Companion.sendNavigationControl2(roadName, flag)` and sent via `ApacheMobileToCluster.sendManuverString()`:

```
[ 0x5A, 0x49 ] + UTF8(subStringRoadName(roadName)) + [ flagByte, 0x00, 0x00, 0x00, 0xFF ]
```

- `0x5A 0x49` (`'I'`) identifies the maneuver/road text frame.
- `flagByte` is `1` / `0` boolean indicator.
- Truncate road names cleanly to match cluster line constraints before UTF-8 encoding.

### 10.3 Destination Reached / Custom Text Frame (`0x5B 0x4C`)

- `sendDestReachedCustomText(text)`: uses `BluetoothUtil.apacheCustomTextLineOneArray(text, 0x40, 0x4C)`.
- `sendCustomTextLineTwo(text)`: uses `BluetoothUtil.createMobileToClusterArray(text, 0x4C)` (20-byte ASCII frame, padded to length, ending in `0xFF`).

### 10.4 Provider-Agnostic Design for Future Google Maps Integration

In the APK, `ApacheUtils.mapPictoIdForApache(mapProviderType, pictoId)` already handles three provider strings:
- `"GOOGLE_MAPS"`
- `"HERE_MAPS"`
- `"MAPPLS_MAPS"`

To keep the BLE protocol layer decoupled from any specific map SDK:

```kotlin
interface NavigationProvider {
    val providerId: String // "GOOGLE_MAPS", "HERE_MAPS", "MAPPLS_MAPS"
    fun observeUpdates(): Flow<ClusterNavUpdate>
    fun startRoute(destination: SavedPlace)
    fun stopRoute()
}

data class ClusterNavUpdate(
    val distanceToManeuverM: Int,
    val remainingDistanceM: Int,
    val remainingTimeSec: Int,
    val rawManeuverId: Int,
    val roadName: String,
    val directionHint: DirectionHint, // LEFT, RIGHT, STRAIGHT, NONE
    val isRerouting: Boolean,
    val isArrived: Boolean,
    val hasNetwork: Boolean,
    val isGpsEnabled: Boolean
)
```

When integrating **Google Maps Navigation SDK** later, only a `GoogleMapsNavigationAdapter` implementing `NavigationProvider` and a pictogram lookup table mapping Google's `Maneuver` constants to the cluster's `pictogramCode` bytes (`0x00..0x67`, verified in `mapPictoIdForApache`) need to be added.

> **Note:** In the APK, `res/drawable/ic_picto_<HEX>_<name>.xml` names match the **hex** value of the cluster `pictogramCode` byte (for example, `ic_picto_22_destination.xml` = `0x22`, `ic_picto_57_straight.xml` = `0x57`). `HERE_MAPS` passes `pictoId` through unchanged, and `MAPPLS_MAPS` maps via `ApacheUtils.getIceClusterPictogramId(pictoId)`.

### 10.5 Cluster Pictogram Byte Table (from `res/drawable/ic_picto_*`)

| Hex | Dec | Glyph Name (`ic_picto_*`) |
| --- | --- | --- |
| `0x00` | 0 | `left` |
| `0x01` | 1 | `sharp_left` |
| `0x02` | 2 | `slight_left` |
| `0x04` | 4 | `hw_left` |
| `0x07` | 7 | `fork_left` |
| `0x08` | 8 | `merge_left` |
| `0x09` | 9 | `left_uturn` |
| `0x10` | 16 | `right` |
| `0x11` | 17 | `sharp_right` |
| `0x12` | 18 | `slight_right` |
| `0x14` | 20 | `hw_right` |
| `0x17` | 23 | `fork_right` |
| `0x18` | 24 | `right_ramp` |
| `0x19` | 25 | `right_uturn` |
| `0x20` | 32 | `change_lane` |
| `0x21` | 33 | `start` |
| `0x22` | 34 | `destination` |
| `0x23` | 35 | `ferry` |
| `0x24` | 36 | `head_to` |
| `0x25` | 37 | `keep_middle` |
| `0x26` | 38 | `pass_station` |
| `0x27` | 39 | `roundabout_1` |
| `0x28` | 40 | `roundabout_2` |
| `0x29` | 41 | `roundabout_3` |
| `0x31` | 49 | `roundabout_5` |
| `0x32` | 50 | `roundabout_6` |
| `0x33` | 51 | `roundabout_7` |
| `0x34` | 52 | `right_roundabout_1` |
| `0x35` | 53 | `right_roundabout_2` |
| `0x36` | 54 | `right_roundabout_3` |
| `0x38` | 56 | `right_roundabout_5` |
| `0x39` | 57 | `right_roundabout_6` |
| `0x40` | 64 | `right_roundabout_7` |
| `0x42` | 66 | `roundabout_8` |
| `0x43` | 67 | `roundabout_9` |
| `0x44` | 68 | `roundabout_10` |
| `0x45` | 69 | `roundabout_11` |
| `0x46` | 70 | `roundabout_12` |
| `0x47` | 71 | `roundabout_enter_left` |
| `0x48` | 72 | `left_roundabout_pass` |
| `0x50` | 80 | `right_roundabout_8` |
| `0x51` | 81 | `right_roundabout_9` |
| `0x52` | 82 | `right_roundabout_10` |
| `0x53` | 83 | `right_roundabout_11` |
| `0x55` | 85 | `right_roundabout_enter` |
| `0x56` | 86 | `right_roundabout_pass` |
| `0x57` | 87 | `straight` |
| `0x59` | 89 | `ferry_train` |
| `0x60` | 96 | `roundabout_uturn` |
| `0x61` | 97 | `right_roundabout_uturn` |
| `0x62` | 98 | `roundabout_exit_clockwise` |
| `0x63` | 99 | `right_roundabout_exit` |
| `0x64` | 100 | `unknown` |
| `0x65` | 101 | `dest_left` |
| `0x66` | 102 | `dest_right` |
| `0x67` | 103 | `merge` |
| `0x68` | 104 | `straight` (alternate) |

### 10.6 `GOOGLE_MAPS` Input ID → Cluster `pictogramCode` Mapping

Extracted verbatim from `ApacheUtils.mapPictoIdForApache("GOOGLE_MAPS", pictoId)` (packed switch `0..65`):

| Google Input ID | Output Hex | Glyph | Google Input ID | Output Hex | Glyph |
| --- | --- | --- | --- | --- | --- |
| `0` | `0x64` | `unknown` | `33` | `0x08` | `merge_left` |
| `1` | `0x21` | `start` | `34` | `0x18` | `right_ramp` |
| `2..5` | `0x57` | `straight` | `35` | `0x07` | `fork_left` |
| `6` | `0x00` | `left` | `36` | `0x17` | `fork_right` |
| `7` | `0x10` | `right` | `37` | `0x02` | `slight_left` |
| `8` | `0x07` | `fork_left` | `38` | `0x12` | `slight_right` |
| `9` | `0x17` | `fork_right` | `39` | `0x01` | `sharp_left` |
| `10` | `0x02` | `slight_left` | `40` | `0x11` | `sharp_right` |
| `11` | `0x12` | `slight_right` | `41` | `0x19` | `right_uturn` |
| `12` | `0x01` | `sharp_left` | `42` | `0x09` | `left_uturn` |
| `13` | `0x11` | `sharp_right` | `43` | `0x47` | `roundabout_enter_left` |
| `14` | `0x19` | `right_uturn` | `44` | `0x55` | `right_roundabout_enter` |
| `15` | `0x09` | `left_uturn` | `45` | `0x48` | `left_roundabout_pass` |
| `16` | `0x67` | `merge` | `46` | `0x56` | `right_roundabout_pass` |
| `17` | `0x08` | `merge_left` | `47` | `0x28` | `roundabout_2` |
| `18` | `0x18` | `right_ramp` | `48` | `0x39` | `right_roundabout_6` |
| `19` | `0x07` | `fork_left` | `49` | `0x32` | `roundabout_6` |
| `20` | `0x17` | `fork_right` | `50` | `0x35` | `right_roundabout_2` |
| `21` | `0x57` | `straight` | `51` | `0x29` | `roundabout_3` |
| `22` | `0x00` | `left` | `52` | `0x38` | `right_roundabout_5` |
| `23` | `0x10` | `right` | `53` | `0x31` | `roundabout_5` |
| `24` | `0x07` | `fork_left` | `54` | `0x36` | `right_roundabout_3` |
| `25` | `0x17` | `fork_right` | `55` | `0x27` | `roundabout_1` |
| `26` | `0x02` | `slight_left` | `56` | `0x40` | `right_roundabout_7` |
| `27` | `0x12` | `slight_right` | `57` | `0x33` | `roundabout_7` |
| `28` | `0x01` | `sharp_left` | `58` | `0x34` | `right_roundabout_1` |
| `29` | `0x11` | `sharp_right` | `59` | `0x60` | `roundabout_uturn` |
| `30` | `0x19` | `right_uturn` | `60` | `0x61` | `right_roundabout_uturn` |
| `31` | `0x09` | `left_uturn` | `61` | `0x62` | `roundabout_exit_clockwise` |
| `32` | `0x57` | `straight` | `62` | `0x63` | `right_roundabout_exit` |
| | | | `63` | `0x23` | `ferry` |
| | | | `64` | `0x59` | `ferry_train` |
| | | | `65` | `0x57` | `straight` |

### 10.7 Saved Places Schema (SQLite)

| Table | Columns | Purpose |
| --- | --- | --- |
| `saved_places` | `id`, `label` (`Home`/`Work`/custom), `address`, `latitude`, `longitude`, `place_id`, `created_at_ms` | Manage saved addresses (`ApacheManageAddressFragment`) & quick-launch routing |

---

## 11. Voice Assist & Smart Talk

Extracted from `ApacheDataParser.smali` (`isVoiceAssistInvoke`), `ApacheVoiceAssistSettingFragment.smali`, and `com.tvsm.unified.apache.voiceassist.*`.

### 11.1 Cluster → Phone Trigger

In incoming frame **`0x5A 0x10`**, byte **`11`** is tested with bitmask **`0x05`** (`receivedData[11] & 0x05`) by `ApacheDataParser.isVoiceAssistInvoke()` to detect when the rider invokes Voice Assist from the handlebar switchgear.

### 11.2 Settings & State Model

```kotlin
data class VoiceAssistSettings(
    val voiceFeedbackEnabled: Boolean = false,
    val smartTalkEnabled: Boolean = false,
    val newsUpdatesEnabled: Boolean = false,
    val cricketScoreEnabled: Boolean = false,
    val footballScoreEnabled: Boolean = false,
    val weatherReportEnabled: Boolean = false,
    val aqiReportEnabled: Boolean = false
)
```

### 11.3 Content & Platform Notes

- When `isVoiceAssistInvoke()` triggers, the app routes the prompt/response over audio (TTS) using cached Weather/AQI/News/Cricket/Football feeds and current navigation/alert state.
- **Android:** Uses `TextToSpeech` / `SpeechRecognizer` and Bluetooth audio focus.
- **iOS:** Uses `AVSpeechSynthesizer` / `SFSpeechRecognizer` with `AVAudioSession` configured for Bluetooth HFP/A2DP.

---

## 12. Ride Logging, Analytics, Tours & Sharing

Extracted directly from `ApacheFavouriteRideDataModel.smali`, `ApacheRideModesDataModel.smali`, `ApacheRideListResponse.smali`, `ApacheTourOverviewItemModel.smali`, and `ModeEnum.smali`.

### 12.1 Core Data Models

```kotlin
data class RideRecord(
    val travelId: String,
    val tourId: String?,
    val travelName: String,
    val dayLabel: String?,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val totalTimeMs: Long,
    val rideTimeMs: Long,
    val pauseTimeMs: Long,
    val trafficTimeMs: Long,
    val distanceKm: Double,
    val odometerReading: Long,
    val averageSpeedKmh: Double,
    val topSpeedKmh: Int,
    val mileageKmL: Double,
    val literPer100Km: Double,
    val cruisingRangeKm: Double,
    val batteryVoltageV: Double,
    val lastFuelStatus: Int,
    val best0To60Sec: Int,
    val best0To100Sec: Int,
    val altitudeM: Double,
    val highestAltitudeM: Double,
    val lowestAltitudeM: Double,
    val isTour: Boolean,
    val isCompleted: Boolean,
    val isPaused: Boolean,
    val isFavourite: Boolean,
    val isSynced: Boolean,
    val modes: List<RideModeSegment>,
    val gears: List<GearUsageBucket>
)

data class RideModeSegment(
    val modeId: String,
    val modeTypeId: Int,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val totalDurationMs: Long,
    val totalDistanceKm: Double,
    val mileageKmL: Double,
    val literPer100Km: Double,
    val cruisingRangeKm: Double,
    val numberOfLaps: Int,
    val lapTotalTimeMs: Long,
    val bestLapNumber: Int,
    val bestLapTimeMs: Long,
    val lastLapTimeMs: Long
)

data class GearUsageBucket(
    val gear: Int,               // 0 = N, 1..6
    val durationMs: Long,
    val distanceKm: Double,
    val avgSpeedKmh: Double,
    val avgRpm: Double,
    val avgUpshiftSpeedKmh: Double,
    val avgDownshiftSpeedKmh: Double
)
```

### 12.2 Riding Pattern Analytics (`ModeEnum`)

All charts derive locally from recorded `RideRecord` / `0x5A 0x10..0x16` telemetry samples:
- `DURATION` & `DISTANCE` totals
- `RIDE_MODE` distribution (by duration and distance)
- `GEAR_USAGE` distribution
- `GEAR_DISTRIBUTION` (`SPEED` and `RPM` per gear, plus Avg. Upshift, Avg. Speed, Avg. Downshift)

### 12.3 Multi-Day Tours Lifecycle

- A **Tour** groups one or more day-level `RideRecord` entries under a shared `tourId` (`isTour = true`).
- **End Day** finalizes the current day's ride segment while keeping the tour active.
- **End Tour** closes the tour (`isCompleted = true`) and triggers optional cloud sync.
- BLE disconnect handling in `ApacheLiveDashboardMenuFragment` automatically guards against accidental end-of-tour when total distance is `< 100 m`.

### 12.4 Share Summary Card Contract

`ApacheShareSummaryFragment` / `ApacheShareImageEditFragment` render a shareable image card using:
- Ride/Tour title, route map thumbnail (if GPS track enabled)
- **Duration** (`hr / min / sec`)
- **Distance** (`km`)
- **Top Speed** (`km/h`)
- Optional overlay edit before sharing via OS share sheet (`Intent.ACTION_SEND` on Android, `UIActivityViewController` on iOS).

### 12.5 Additional SQLite Tables

| Table | Key Columns | Purpose |
| --- | --- | --- |
| `rides` | `travel_id`, `tour_id`, `name`, `start_ms`, `end_ms`, `distance_km`, `top_speed`, `avg_speed`, `mileage`, `best_0_60`, `best_0_100`, `max_alt`, `min_alt`, `is_favourite`, `is_completed`, `is_synced` | My Rides & Favourites |
| `ride_mode_segments` | `id`, `travel_id`, `mode_type_id`, `start_ms`, `end_ms`, `duration_ms`, `distance_km`, `laps`, `best_lap_ms` | Mode & Track lap analytics |
| `ride_gear_buckets` | `id`, `travel_id`, `gear`, `duration_ms`, `distance_km`, `avg_speed`, `avg_rpm`, `avg_upshift`, `avg_downshift` | Riding Pattern charts |
| `tours` | `tour_id`, `title`, `start_ms`, `end_ms`, `is_completed`, `is_synced` | Multi-day tour grouping |
