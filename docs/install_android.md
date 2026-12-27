# Install on Android

You need an Android phone with Android 8.0 or later, and a computer with [Android Studio](https://developer.android.com/studio). No API key is needed.

## 1. Get the code

```sh
git clone https://github.com/unbolted-in/rtr310-ble-companion.git
```

## 2. Prepare the phone

1. Open **Settings → About phone** and tap **Build number** seven times.
2. Go back, open **Developer options** and turn on **USB debugging**.
3. Connect the phone by USB and accept the prompt on the phone.

The menu names vary a little between phone makers.

## 3. Build and install

1. In Android Studio choose **Open** and select the `android` folder, not the whole repository.
2. Wait for the first sync. Android Studio downloads what it needs. The project uses Android SDK 36, Java 17, Gradle 9.3.1 and Android Gradle Plugin 9.1.0.
3. Pick your phone at the top and press **Run**.

Or from a terminal, with the Android SDK installed:

```sh
cd android
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The Bluetooth features do not work in an emulator.

## 4. Connect the bike

1. Close TVS Connect and turn the ignition on.
2. Open RTR Link, enter your rider name and allow **Nearby devices**. On older Android versions, allow Location too.
3. The app connects to the bike by itself. If it does not, open **Settings → Scan for bikes** and choose yours.
4. Accept the pairing request if the bike shows one.

On first start the app asks for all its permissions together. Refuse any you do not want: only the features that need them stop working. You can turn features on and off in **Settings**.

## 5. Google Maps turns on the bike

RTR Link reads the notification that the Google Maps app shows while it navigates.

1. In RTR Link open **Settings → Turn-by-turn navigation** and turn on **Send Google Maps turns to the bike**.
2. Tap **Open notification access** and allow RTR Link.
3. If Android says the setting is restricted, open the phone's app settings for RTR Link, tap the three dots and choose **Allow restricted settings**. Then try again.
4. Set Google Maps to English.
5. Connect the bike and start a route in Google Maps.

To check the display without a route, tap **Test an arrow on the bike**.

| Problem | Try |
|---|---|
| No arrow at all | Open **Navigation diagnostics**. It says what is missing |
| An arrow is blank | The app did not recognise Google's picture. Tap **Copy** in Navigation diagnostics and open an issue with the text. Remove road names first |
| It stopped after an update | Turn notification access off and on |

### Test a route without riding

Use a mock location app that can drive along a route, not one that only fakes a single point. Choose it under **Developer options → Select mock location app**. Turn off crash detection in RTR Link first, because the whole phone will believe the fake speed. Set the mock location app back to none when you finish.

## 6. Make an APK to share

In Android Studio choose **Build → Generate Signed App Bundle or APK** and create your own signing key. Keep the key and its passwords out of the repository: `.gitignore` already skips `*.jks` and `*.keystore`. Keep a backup of the key, because updates must be signed with the same one.

## 7. Engine data and fault codes

See the [ELM327 guide](elm327.md).
