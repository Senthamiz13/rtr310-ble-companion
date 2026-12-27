# RTR Link for Android

Native Android companion app for Apache RTR riders. This is an independent fan project and is not affiliated with or supported by TVS Motor Company.

The current BLE implementation is based on the Apache RTR 310. We welcome requests for other TVS models and other motorcycle brands through the [bike support request form](https://github.com/unbolted-in/rtr310-ble-companion/issues/new?template=bike_support_request.yml). Requests help us prioritize research but do not imply compatibility or a delivery date.

**Install:** follow [the Android guide](../docs/install_android.md). For an ELM327 adapter, follow [the ELM327 guide](../docs/elm327.md).

## Current implementation

- Connection: BLE scan, connect and notifications for the TVS custom service, automatic or manual connect, optional start after a phone restart, foreground service.
- Live data: speed, RPM, gear, mode, fuel, range, trip A, mileage, lean, torque, engine temperature, battery, lap timer, tyre pressure and a customisable dashboard.
- Bike display: rider name, welcome text, clock, phone battery and signal, caller name, missed calls, SMS sender, song details, place name and Google Maps turns.
- Handlebar: accept or reject calls, and remappable music buttons.
- Alerts: overspeed, fuel, battery, engine, tyre pressure, side stand (a looping seatbelt-style alarm when the kill switch is in run and the stand is down), a looping car blinker sound while the indicator is on, and a configurable break reminder. Other alerts can be spoken aloud (text-to-speech over a Bluetooth helmet or the phone), beeped, or both, with per-alert and global on/off. The blinker and stand sounds are bundled files in res/raw and can be swapped for your own. An editable welcome voice (with {greeting}/{name}/{bike} tokens) greets the rider when the bike connects.
- Safety: SOS dialler and optional phone-based crash detection. This is a helper, not a certified safety system.
- Vehicle: service log, warranty date, mileage calculator, last parked location, pre-ride check and owner's manual shortcut.
- Digi Docs: camera or gallery, crop, slots 1–3, 800 × 480 RGB565 transfer with resend, and delete from the bike.
- BLE event log, and a bike data log that records every bike frame with markers and a Share button. The chassis number and GPS position are never recorded.

- Engine OBD (ELM327): connects to a standard ELM327 adapter on the bike's diagnostic connector and reads the engine ECU over OBD-II — all supported live values (RPM, speed, coolant, intake-air temp, throttle, load, manifold pressure, timing, fuel trims, O2/lambda, fuel rate, voltages and more, decoded or shown raw), engine-light and readiness status, battery voltage, stored/pending/permanent fault codes with plain-English descriptions, freeze frame, and VIN/calibration ID/CVN/ECU name. It can clear fault codes after you confirm. Read-only diagnostics; it does not reprogram the ECU, write the odometer, pair TPMS sensors, or touch ABS, the cluster or keyless, which need the dealer's proprietary tool.

Ride recording, voice assist, in-app maps and tours are planned. See [the feature comparison](../docs/feature_comparison.md).

## Open in Android Studio

Open this `android/` directory as a project. Android Studio will download the Gradle Android plugin and SDK components if they are not already installed. Use a physical Android phone; BLE is not available in the emulator.

Set the app's signing configuration in Android Studio to produce a distributable APK or App Bundle. Do not commit signing keys, private bike captures, the proprietary TVS Connect APK, or rider-specific logs.

## BLE permissions and first connection

Allow **Nearby devices** when prompted (and Location on older Android versions). Keep the bike nearby with ignition on. The app scans for the known TVS custom service and will connect to the previously selected device, or the first matching bike if none has been selected. Configure the preferred bike and rider name in Settings.

On first start the app asks for its phone, contacts, SMS and location permissions together. Each is used only by the features that need it, and can be refused. Song details and navigation need notification access. Weather is off by default; when on, it sends a position rounded to about 1 km to open-meteo.com.

The foreground notification is required by Android to keep the BLE connection alive while the app is backgrounded. Android controls background execution and scan behavior, so reconnect is not guaranteed to be instantaneous. Stop the connection from the app before riding if you do not want it active.

## Protocol and limitations

The app uses the frame layout documented in [`../docs/bike_ble_protocol.md`](../docs/bike_ble_protocol.md). `0x12` contains one ride-statistics set, so Trip B, Trip C and Day Trip are not available. Lap timer (`0x16`), tyre pressure (`0x5F`), document resend and document delete follow the analysed app and have not been confirmed on a bike. The arrow numbers were checked on the bike and are listed in [`cluster_arrow_mapping.md`](../docs/cluster_arrow_mapping.md).

Document transfer is based on the captured Apache protocol. Test only while the motorcycle is stationary and keep the app connected until it reports completion. The bike can reject or time out on unsupported image content or transfer state.

## Build environment

- Android Studio with Android SDK Platform 36
- Java 17
- Android Gradle Plugin 9.1.0 and Gradle 9.3.1 (downloaded by Android Studio)

See the repository root README for project safety notes and protocol confidence levels.
