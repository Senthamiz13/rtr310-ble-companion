# RTR Link iOS app

Native SwiftUI/Core Bluetooth app for the Apache RTR 310 BLE protocol.

## Current scope

- Finds and reconnects to the bike, also in the background, and shows live data on a dashboard you can customise.
- Sends the rider name, welcome text and phone status to the bike.
- Navigation with Google's Navigation SDK. Turn arrows, distance and arrival time go to the bike's display.
- Alerts by voice or sound, crash detection with a countdown, SOS, last parked and pre-ride check.
- Engine data and fault codes over a Bluetooth LE ELM327.
- Digi Docs: crop, save and send documents to the bike.
- Music actions on the bike's D-pad.

Not on iPhone yet: service history, warranty, mileage calculator, tyre history and weather. iOS does not give apps the caller's name, SMS or other apps' notifications. The iPhone can share its own notifications with a paired device through the bike's entry in Bluetooth settings (**Share System Notifications**), but whether the bike shows them has not been confirmed.

### Background behavior on iPhone

Launch the app once and allow Bluetooth access. After that, the app can reconnect when the bike advertises its TVS service, including while the app is in the background or when iOS relaunches it for a Core Bluetooth event. iOS controls background scan timing and wakeups, so this is not an instant-launch guarantee. Swiping the app away (force-quit) disables automatic background relaunch until the app is opened again. iOS also does not bring the app’s screen to the foreground just because the bike is nearby.

## Open and run

Follow [the iPhone guide](../docs/install_ios.md). Navigation also needs [a Google API key](../docs/google_api_key.md), and engine data needs [a Bluetooth LE ELM327](../docs/elm327.md).

BLE hardware behavior cannot be tested in the iOS simulator; use a physical iPhone to verify pairing, background reconnection, and telemetry.

RTR Link is a fan-made, open-source project for Apache RTR owners. It is an independent companion and does not replace the official TVS app. It is not affiliated with, endorsed by, or supported by TVS Motor Company. The software is experimental, provided as-is, and used at the rider's own risk. Compatibility and behavior may vary by bike and firmware. Follow the official owner's manual and do not interact with the app while riding. Product names and trademarks belong to their respective owners.

The dashboard header uses a TVS Apache RTR 310 product image sourced from the [official product page](https://www.tvsmotor.com/tvs-apache/apache-rtr-310). TVS Motor Company retains all rights; this project does not have an image reuse license or endorsement from TVS.

### Digi Docs transfer

Choose a photo, crop and position it, save it, connect to the bike, choose a slot, then tap **Send to bike**. The app fits the crop inside an 800 × 480 canvas, converts it to RGB565, reverses the vertical row order, and sends complete row-major scanlines without a horizontal mirror. It sends the captured `0x53` start frame and 128-byte `0x55` chunks, checks `0x54` progress acknowledgements every 20 chunks, and sends the completion frame. This produces 768,000 bytes (6,000 chunks), matching the supplied HCI capture. Validate with a non-sensitive test image and keep the phone connected until the bike confirms completion.

## Known service layout

| Role | UUID |
|---|---|
| TVS custom service | `5456534d-5647-5341-5342-454e544f5251` |
| Bike notifications | `00005354-0000-1000-8000-00805f9b34fb` |
| Phone writes | `00005352-0000-1000-8000-00805f9b34fb` |

Frames are 20 bytes. For Apache telemetry, bytes 2–18 are XORed with `0xEA`; header, frame ID, and `0xFF` trailer are left unchanged. The bike's `0x6B` music-command notification is an observed exception and is treated as raw.

See [`../docs/bike_ble_protocol.md`](../docs/bike_ble_protocol.md) for the full reverse-engineered protocol and confidence notes.
