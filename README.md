# Delivery Buddy

An Android app for delivery drivers.

- Take a photo of a delivery screen. The app reads the addresses, phone numbers, names and times on the phone itself, and you check and edit the list.
- It picks a stop order that puts delivery times first and drive time second.
- It opens the whole route in Google Maps, split into parts when there are more than 10 stops.
- A card with the customer's number and a Call button pops up over Maps, either within a set distance of the stop or a set number of minutes before the delivery time.
- It checks this repository's releases for a newer version and offers to install it.

## Privacy

Photos are read on the phone. Pictures taken in the app are deleted afterwards. Delivery details are stored only on the phone and are deleted when the run ends, or after 12 hours without changes. Addresses are looked up with Android's built-in geocoder and passed to Google Maps. If you add an openrouteservice key, the map locations of the stops (no names or phone numbers) are sent to that service for real drive times.

## Building

You need JDK 17, Gradle 8.9 and the Android SDK (platform 35).

    gradle testDebugUnitTest assembleDebug

Release builds are signed when `../signing/keystore.properties` exists, with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Never commit it.

For an update, build with a higher `-PvCode` and `-PvName`, then publish a release tagged with that version (such as `v1.1`) with the APK attached. Every release must be signed with the same key. The repository the app checks is `updateRepo` in `gradle.properties`.

## Credits

The route optimizer (`RouteOptimizer.kt`) and its tests come from route-planner by randomfox, used under the MIT License. See [LICENSE-route-planner.txt](LICENSE-route-planner.txt).
