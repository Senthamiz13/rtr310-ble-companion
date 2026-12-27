# Google API key for iPhone navigation

Only the iPhone app needs this. The Android app reads turns from the Google Maps app and needs no key.

You use your own Google Cloud project, so any charges go to you. Google asks for a billing account even if you stay within free use. Check [Google Maps Platform pricing](https://developers.google.com/maps/billing-and-pricing/pricing) first, and set a budget alert.

## 1. Create a project

1. Open the [Google Cloud console](https://console.cloud.google.com/) and create a project.
2. Link a billing account under **Billing**.

## 2. Turn on three APIs

Under **APIs & Services → Library**, find each one and choose **Enable**:

| API | Used for |
|---|---|
| Navigation SDK | Routes and turns |
| Maps SDK for iOS | The map |
| Places API (New) | Searching for a destination |

## 3. Create and restrict the key

1. Under **APIs & Services → Credentials** choose **Create credentials → API key**.
2. Open the key. Under **Application restrictions** choose **iOS apps** and add your bundle ID. It must match `PRODUCT_BUNDLE_IDENTIFIER` in `ios/Config/Local.xcconfig` exactly. RTR Link also shows it under the key box.
3. Under **API restrictions** choose **Restrict key** and tick the three APIs above.
4. Save. A change can take a few minutes to work.

## 4. Add it to the app

1. In RTR Link open **Navigate** and tap the gear.
2. Paste the key under **Google API key**.
3. Go back, accept Google's terms and allow location. Choose **Always** if you want turns to continue while the phone is locked.

The key is saved on the iPhone only. After changing it, close and reopen the app.

## 5. Check it

1. Connect the bike and turn on **Send turns to the bike**.
2. On the gear screen, test an arrow.
3. Search for a place and start a route. The line under the map should say **Bike accepted … turn updates**.

## Problems

| What you see | Usual cause |
|---|---|
| "This application has been blocked by the Google Navigation SDK" in Xcode's console | The key's bundle ID does not match, or the Navigation SDK is not enabled for the key |
| "error 0" when starting a route | Same as above, or no GPS position yet |
| The map is blank | Maps SDK for iOS is not enabled, or billing is not set up |
| Search finds nothing | Places API (New) is not enabled or not allowed for the key |
| "Close and reopen RTR Link to use the new key" | Google accepts one key each time the app opens |

## Keep the key private

- Don't put the key in source code, screenshots, screen recordings or issues.
- If it leaks, create a new key in **Credentials** and delete the old one.
