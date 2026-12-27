# Install on iPhone

There is no App Store version. You build the app on a Mac and install it on your own iPhone.

You need:

- A Mac with Xcode 26 or later
- An iPhone with iOS 17 or later, and its cable
- An Apple Account. A free one works, but the app stops opening after 7 days until you install it again from Xcode

## 1. Get the code

```sh
git clone https://github.com/unbolted-in/rtr310-ble-companion.git
cd rtr310-ble-companion
cp ios/Config/Local.xcconfig.example ios/Config/Local.xcconfig
open ios/TVSBike.xcodeproj
```

Xcode then downloads Google's navigation packages. The first download is large and can take several minutes.

## 2. Set your team and bundle ID

1. In Xcode open **Settings → Accounts** and add your Apple Account.
2. Open `ios/Config/Local.xcconfig` in a text editor and fill in both lines:

   ```text
   DEVELOPMENT_TEAM = ABCDE12345
   PRODUCT_BUNDLE_IDENTIFIER = com.yourname.rtrlink
   ```

   - The team ID is 10 characters. With a paid account it is on your Apple Developer membership page. With a free account, choose your **Personal Team** once in Xcode under **TVSBike target → Signing & Capabilities**, then copy the ID from the target's **Build Settings → Development Team**.
   - The bundle ID must be your own. Nobody else can be using it.

Git ignores `Local.xcconfig`, so your details stay on your Mac. If you choose a team in Xcode's Signing screen, Xcode also writes it into the project file. Undo that change before you commit.

## 3. Run it

1. Connect and unlock the iPhone, and trust the Mac if asked.
2. On the iPhone turn on **Settings → Privacy & Security → Developer Mode** and restart. The option appears after the phone has been connected to Xcode.
3. Choose your iPhone at the top of Xcode and press **Run**.
4. If the phone says the developer is not trusted, open **Settings → General → VPN & Device Management** and trust your account.

The Bluetooth features do not work in the simulator.

## 4. Connect the bike

1. Close TVS Connect and turn the ignition on.
2. Open RTR Link, enter your rider name and allow Bluetooth.
3. The app connects by itself. If it does not, choose the bike in **Settings**.
4. Accept the pairing request if one appears.

Don't swipe the app away. iOS then stops it from reconnecting in the background until you open it again.

## 5. Google Maps navigation

iOS does not let an app read Google Maps' notifications, so RTR Link has its own navigation screen that uses Google's kit. It needs your own [Google API key](google_api_key.md).

## 6. Engine data and fault codes

iPhones work only with Bluetooth LE adapters. See the [ELM327 guide](elm327.md).

## Problems

| Message or symptom | Try |
|---|---|
| "No profiles for … were found" or bundle ID not available | Use a different bundle ID in `Local.xcconfig` |
| "Missing package product GoogleNavigation" | **File → Packages → Reset Package Caches**, then build again |
| "requires minimum platform version 17.0" | Set the target's minimum deployment to iOS 17.0 |
| The app no longer opens after a week | A free account's signing expired. Run it from Xcode again |
| The bike is not found | Close TVS Connect on every phone nearby, then turn the ignition off and on |
