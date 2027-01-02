# Delivery Buddy

An Android app for delivery drivers.

- Take a photo of a delivery screen. The app reads the addresses, phone numbers, names and times on the phone itself, and you check and edit the list.
- It picks a stop order that puts delivery times first and drive time second.
- It opens the whole route in Google Maps, split into parts when there are more than 10 stops, and offers the next part when you reach the end of one.
- A card with the customer's number and a Call button pops up over Maps, within a set distance of the stop or a set number of minutes before the delivery time, whichever comes first.
- It checks this repository's releases for a newer version and offers to install it.

## Download and install

You need an Android phone (Android 8 or newer) with Google Maps. There is no iPhone version.

1. On the phone, open the [latest release](https://github.com/Puppetpallmich/delivery-buddy/releases/latest).
2. Under **Assets**, tap the file ending in `.apk` to download it.
3. Open the downloaded file. The first time, Android asks you to allow installs from your browser or file manager. Turn that on, then go back.
4. Tap **Install**. Google Play Protect may stop to offer a scan, because the app isn't from the Play Store. You can let it scan, or look under **More details** for the option to install without scanning.

Only download the app from this page.

## First-time setup

The app opens on the **Set up** screen. Everything here can be changed later in **Settings** (the gear).

1. Type the store's address with the city and state, then tap **Save store address**.
2. Go down the **Permissions** list and turn on each one:
   - **Location:** choose **Precise** and **While using the app**.
   - **Notifications:** a backup in case a popup can't show.
   - **Phone:** optional. With it, **Call** dials right away. Without it, the dialer opens with the number filled in.
   - **Location for Google Maps:** open Google Maps once and allow location there. If you skip this, Maps can drop every stop after the first on your first run.
   - **Popup over Google Maps:** find Delivery Buddy in the list and turn it on. If it's grayed out, tap **Open App info**, then the three dots at the top, then **Allow restricted settings**, and try again.
   - **Keep running in the background:** on a Samsung, also go to **Settings > Battery > Background usage limits > Never sleeping apps** and add Delivery Buddy.
3. Tap **Show a test popup** to check that popups work, then tap **Done**.

## Doing a run

1. Tap **Take a picture of the delivery screen**. You can also use **Pick a photo** or **Type one in**. Get the whole table in the picture, hold the phone straight on, and move the mouse pointer off the table first. If the list goes on for more pages, take a picture of each one. Overlap is fine: an order that shows up twice is only added once.
2. Check every address, phone number and time against the screen. Photos can be misread, and one wrong digit means the wrong house. A red note marks a phone number the app couldn't read, or one it isn't sure belongs to that address. It also marks anything that was hard to read. If the screen says how many deliveries there are, the app tells you when some are missing. One run can take up to 40 stops.
3. To change when a delivery's call reminder goes off, tap the arrow on its card.
4. Tap **Looks right. Open Google Maps**. The app puts the stops in order and opens the route.
5. When a call card pops up over Maps, tap **Call** or **Dismiss**. If you leave it open, it closes when you mark the stop done or drive away from it.
6. Google Maps takes 10 stops at a time. On longer routes, a popup offers the next part when you reach the end of one. If Maps then asks "Exit navigation?", tap **Yes** right away. If you miss it, open the next part from the app.
7. The app marks a stop done when you get there. If the next one is on the same block or in the same building, it waits until it's sure, or you can tap **Mark done** in the app.
8. When you're finished, tap **End run** in the app. This deletes the customer info from the phone.

Set up the run and make changes while parked.

## Add your own drive-time key (optional)

The app works without a key and estimates drive times from distance. A free [openrouteservice](https://openrouteservice.org) key gives it real road times.

1. In **Settings**, under **Drive times**, tap **Get a free key**, or go to [account.heigit.org/signup](https://account.heigit.org/signup). Create an account.
2. On your [account page](https://account.heigit.org), tap the copy button next to the key. The version shown with stars won't work.
3. Paste it into **openrouteservice key (optional)** in the app's Settings. It saves by itself.

To stop using the key, clear that box. Keep your key private, and don't post it in this repository.

With a key, the map locations of your stops are sent to openrouteservice, but no names, phone numbers or written addresses. Its [terms](https://account.heigit.org/info/tos) limit sending personal data and set how much you can use it, so read them first.

## Updates

The app checks for a new version when it opens. Tap **Download update**, then **Install update**. The first time, Android asks you to allow installs from Delivery Buddy. Your settings are kept.

To check yourself, go to **Settings > App updates > Check for updates**. Updates wait until the current run is over.

## Privacy

Photos are read on the phone and never sent anywhere. Pictures taken in the app are deleted afterwards. The text reader, Google's ML Kit, sends Google technical data about how it runs (such as phone model, app version, speed and errors), but not the photos or their text. Delivery details are stored only on the phone and are deleted when the run ends, or after 12 hours without changes. Addresses are looked up with Android's built-in geocoder and passed to Google Maps. If you add an openrouteservice key, the map locations of the stops (no names or phone numbers) are sent to that service for real drive times.

## Building it yourself

You need JDK 17, Gradle 8.9 and the Android SDK (platform 35).

    gradle testDebugUnitTest assembleDebug

Release builds are signed when `../signing/keystore.properties` exists, with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Never commit it.

For an update, build with a higher `-PvCode` and `-PvName`, then publish a release tagged with that version (such as `v1.1`) with the APK attached. Every release must be signed with the same key. The repository the app checks is `updateRepo` in `gradle.properties`.

## Credits

- Stop order: `RouteOptimizer.kt` and its tests come from [route-planner](https://github.com/randomfox/route-planner) by randomfox, used under the [MIT License](LICENSE-route-planner.txt).
- Drive times, with an optional key: © [openrouteservice](https://openrouteservice.org) by [HeiGIT](https://heigit.org) | Data from [OpenStreetMap](https://www.openstreetmap.org/copyright)
- Reading photos: Google [ML Kit](https://developers.google.com/ml-kit/terms)
- Built with AndroidX, Jetpack Compose and Kotlin, under the Apache License 2.0

[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) has the details. The app shows the same credits and the full license texts under Settings, About and licenses.

Delivery Buddy is an independent project. It is not affiliated with or endorsed by any of these projects or companies.
