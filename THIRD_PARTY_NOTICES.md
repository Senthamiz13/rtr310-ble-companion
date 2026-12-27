# Third-party notices

The [MIT licence](LICENSE) covers the code and documents written for RTR Link. It does not cover the items below.

## TVS product images

These files are TVS Motor Company's product image of the Apache RTR 310, or are based on it. TVS keeps all rights. RTR Link has no licence or endorsement from TVS. Replace them before you publish your own build.

- `android/app/src/main/res/drawable-nodpi/apache_rtr_310.png`
- `ios/TVSBikeApp/Assets.xcassets/ApacheRTR310.imageset/apache-rtr-310.png`
- Images in `social media/` that show the motorcycle

TVS, Apache and RTR are trademarks of their owners. They are used here only to say which motorcycle the app works with.

## arahin

`android/app/src/main/java/com/rtrlink/android/ManeuverIcon.java` uses the method and the captured icon data from [arahin](https://github.com/rikurunico/arahin), copyright (c) 2026 Wazir Qorni Abud, under the MIT licence. The full licence text is in that file and must stay there.

## Alarm sounds

The indicator and side stand sounds are shortened from two recordings by freesound_community, named "car blinker" (99033) and "car seatbelt alarm" (86950). The file names match Pixabay's format, so the [Pixabay Content License](https://pixabay.com/service/license-summary/) should apply. It does not allow the sounds to be sold or shared on their own.

- `android/app/src/main/res/raw/blinker.ogg` and `stand_alarm.ogg`
- `ios/TVSBikeApp/blinker.caf` and `stand_alarm.caf`

## Google Navigation SDK and Maps SDK for iOS

Xcode downloads these when you build the iOS app. They are not in this repository and are covered by Google's own terms. You need your own API key.

## AndroidX

Gradle downloads the AndroidX libraries when you build the Android app. They are under the Apache License 2.0.
