# Changelog

## Unreleased

### Added

- Google Maps turns on the bike's display. Android reads them from the Google Maps app. iPhone has its own navigation screen that uses Google's Navigation SDK and your own API key.
- 24 turn arrows, each checked on an Apache RTR 310. See [the arrow table](docs/cluster_arrow_mapping.md).
- Engine data and fault codes through an ELM327 adapter.
- Alerts by voice or sound, crash detection with a countdown, and an SOS screen.
- Customisable dashboard, last parked location, pre-ride check and first-run setup.
- Android: tyre pressure history, service log, warranty, mileage calculator, weather, call and SMS features, and a bike data log.
- Setup guides for Android, iPhone, the Google API key and ELM327 adapters.
- MIT licence.

### Changed

- iPhone app: needs iOS 17, because Google's Navigation SDK does. Your Apple team and bundle ID now go in `ios/Config/Local.xcconfig`, which Git ignores.
- Three tabs in both apps: Dashboard, Advanced and Settings.

### Fixed

- Navigation frames had no checksum, so the bike ignored them.
- Wrong arrows for left, U-turn, destination, roundabouts, exits and keep left or right.

### Removed

- Android screens that sent guessed commands to the bike: ride mode, helmet, trip summary and update screens.

## 0.1.0

- First Android APK: connection, live data, rider name, D-pad actions and Digi Docs.
