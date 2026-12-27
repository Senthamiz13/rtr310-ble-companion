# RTR Link

A free, open-source phone app for the TVS Apache RTR 310. It connects to the bike over Bluetooth, shows live data on your phone, and puts calls, music and Google Maps turns on the bike's display. It also reads engine data and fault codes through an ELM327 adapter.

> **Unofficial.** RTR Link is not made, endorsed or supported by TVS Motor Company. It adds to the official app and does not replace it.
>
> **Safety.** This is experimental software. Set everything up while parked, and don't use the phone while riding. Always trust the bike's own warnings. Alerts, crash detection and SOS are helpers and can fail.

## Install

| You have | Follow |
|---|---|
| An Android phone | [Android guide](docs/install_android.md) |
| An iPhone and a Mac | [iPhone guide](docs/install_ios.md) |

Then, if you want them:

| Feature | Follow |
|---|---|
| Google Maps turns on the bike, Android | [Android guide, step 5](docs/install_android.md#5-google-maps-turns-on-the-bike). No API key needed |
| Google Maps navigation, iPhone | [Google API key guide](docs/google_api_key.md) |
| Engine data and fault codes | [ELM327 guide](docs/elm327.md) |

**The bike talks to one app at a time.** Close TVS Connect, and RTR Link on any other phone, before you connect.

## What it does

| Feature | Android | iPhone |
|---|---|---|
| Live dashboard: speed, RPM, gear, mode, fuel, range, trip, mileage | ✅ | ✅ |
| Alerts by voice or sound: overspeed, fuel, battery, engine, side stand, indicator, breaks | ✅ | ✅ |
| Rider name and welcome text on the bike | ✅ | ✅ |
| Turn arrows on the bike | ✅ From the Google Maps app | ✅ From navigation inside RTR Link |
| Caller name, missed calls and SMS sender on the bike | ✅ | ❌ iOS does not give apps this |
| Song title on the bike | ✅ | Limited by iOS |
| Digi Docs: send documents to the bike's display | ✅ | ✅ |
| Crash detection and SOS | ✅ Can send an SMS by itself | ✅ You confirm the message |
| Engine data and fault codes with an ELM327 | ✅ Classic Bluetooth adapters | ✅ Bluetooth LE adapters only |
| Last parked, pre-ride check | ✅ | ✅ |
| Service history, warranty, mileage calculator, tyre history, weather | ✅ | Not yet |

Tested on one Apache RTR 310. Other model years and firmware may behave differently. Lap timer and tyre pressure follow the analysed app and have not been confirmed on a bike. See the [full comparison with TVS Connect](docs/feature_comparison.md).

## What is in this repository

```text
android/   Android app (Java)
ios/       iPhone app (SwiftUI)
docs/      Setup guides and protocol notes
scripts/   Python Bluetooth tools for macOS
tests/     Offline checks for the Python tools
```

- [Bike Bluetooth protocol](docs/bike_ble_protocol.md)
- [Arrow numbers on the bike's display](docs/cluster_arrow_mapping.md)
- [Python tools](docs/web_app.md)
- [Roadmap](docs/roadmap.md) and [changelog](CHANGELOG.md)

## Your data

- RTR Link has no account and no server of its own, and it has no analytics.
- Your Google API key, emergency contacts, documents and logs stay on your phone.
- Google handles the map, search and route when you use navigation on iPhone.
- The Android weather line is off by default. When it is on, it sends your position, rounded to about 1 km, to open-meteo.com.
- The bike's chassis number is hidden in logs you share from the app. Check a log yourself before you post it anyway.

## Help and contributing

[Report a bug](https://github.com/unbolted-in/rtr310-ble-companion/issues/new?template=bug_report.yml), [request a feature](https://github.com/unbolted-in/rtr310-ble-companion/issues/new?template=feature_request.yml) or [ask for another bike](https://github.com/unbolted-in/rtr310-ble-companion/issues/new?template=bike_support_request.yml). Read [CONTRIBUTING.md](CONTRIBUTING.md) before you open a pull request, and [SECURITY.md](SECURITY.md) to report a security problem privately.

Never post API keys, chassis numbers, phone numbers, locations or document images.

## Licence

[MIT](LICENSE). Product images, trademarks and third-party code are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and are not all covered by it.
