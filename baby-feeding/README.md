# Baby Feeding

An Android app that tracks when baby food was made (good for 1 hour), feeds and sleep, and keeps one shared log across the family's phones.

- **Install / update:** open the [baby-feeding release](../../../releases/tag/baby-feeding) and tap `BabyFeeding.apk`. Updates install over the old app and keep the log. After that the app looks for a newer build itself (when opened and once a day) and installs it with a tap.
- **The app** is one file, `www/index.html`. It also runs as an installable web page if `www/` is served over HTTPS.
- **Build:** each push to `main` that touches `baby-feeding/` builds the APK with GitHub Actions and replaces the `baby-feeding` release, which is where phones look for updates. **Merging to main ships to the phones.** Other branches publish to `baby-feeding-preview`. To build on a PC with Node 24, JDK 21 and the Android SDK: `npm ci && npx cap sync android && cd android && ./gradlew assembleRelease`.

## The widget and the background

The page can't run while the app is closed, so the widget, the reminder and background sync are native Java in `android/app/src/main/java`. They keep their own copy of the log (`Db`). The page hands over its changes and fetches theirs through `BabyPlugin`. `Rules` and `SyncClient` repeat the rules and the sync format of `index.html`, so change both together.

From 370dp high the widget uses `baby_widget_big.xml`: the last feed and sleep as big timers, past feeds or the whole log (two weeks at most), and the last 7 days as charts. The list scrolls from Android 12.

Any log entry can be edited, removed or added later. Entries never change once logged: an edit is the old one undone plus a new one, so phones with an older version stay in step.

Solid food is a feed with details in `f` (name, barcode, serving, nutrients), so older versions still show it as a feed. The barcode scanner and label reader are Google Play services running on the phone, so the app has no camera permission. A barcode is looked up in [Open Food Facts](https://world.openfoodfacts.org) (open data, ODbL) and then in [USDA FoodData Central](https://fdc.nal.usda.gov); only the barcode number is sent. Milk is counted with typical values per 100 ml or the numbers on its own label. The kind of milk and the birth date are per phone.

**Voice:** "Hey Google, open Baby Feeding" or the Speak button starts the phone's speech service. Gemini can open an app by name but runs commands inside it only for Google Play apps in its preview program (AppFunctions), so the app starts listening when it sees that Gemini or the Assistant opened it (`Voice.askedFor`). `Commands` turns the words into log entries and `Voice` shows them, says them back and offers Undo. No microphone permission is needed.

Background sync runs right after a widget tap and otherwise about every 15 minutes, which is the shortest Android allows for a regular job. It can take longer while the phone sleeps.

## How sharing works

Every phone keeps the full log and works offline. With sharing on, entries are encrypted on the phone (AES-GCM) and stored in the family's own Firebase Realtime Database (free plan) through its web API. The invite holds the database address and the family secret, so anyone who has it can read and add entries. An undone entry is kept as a marker so that a phone that was offline can't bring it back.

The database rules are in `database.rules.json`; the app copies the same text in the last step of Family, Start a shared log. Another phone joins by scanning the code under Family, Add a phone, or by pasting the invite message.

"Clear" in the log, the default unit and the chart span are per phone.
