# Baby Feeding

An Android app that tracks when baby food was made (good for 1 hour), feeds and sleep, and keeps one shared log across the family's phones.

- **Install / update:** open the [baby-feeding release](../../../releases/tag/baby-feeding) and tap `BabyFeeding.apk`. Updates install over the old app and keep the log. After that the app looks for a newer build itself (when opened and once a day) and installs it with a tap.
- **The app** is one file, `www/index.html`. It also runs as an installable web page if `www/` is served over HTTPS.
- **Build:** each push to `main` that touches `baby-feeding/` builds the APK with GitHub Actions and replaces the `baby-feeding` release, which is where phones look for updates. **Merging to main ships to the phones.** Other branches publish to `baby-feeding-preview`. To build on a PC with Node 24, JDK 21 and the Android SDK: `npm ci && npx cap sync android && cd android && ./gradlew assembleFamilyRelease`.

## Two versions

The same code builds two apps. They can sit side by side on one phone.

| | family | store |
|---|---|---|
| For | our own phones | Google Play, not published yet |
| Sharing | the family makes its own Firebase database | one database for everyone, invites are links |
| Updates | itself, from GitHub | Google Play |
| Expiry reminder | always on the minute | on the minute once the user allows it in Android's settings |

What differs is in `android/app/src/family`, `android/app/src/store` and the flavors in `android/app/build.gradle`. The page asks the Android side which version it is in. See [store/README.md](store/README.md) for publishing.

## The widget and the background

The page can't run while the app is closed, so the widget, the reminder and background sync are native Java in `android/app/src/main/java`. They keep their own copy of the log (`Db`). The page hands over its changes and fetches theirs through `BabyPlugin`. `Rules` and `SyncClient` repeat the rules and the sync format of `index.html`, so change both together.

Background sync runs right after a widget tap and otherwise about every 15 minutes, which is the shortest Android allows for a regular job. It can take longer while the phone sleeps.

## How sharing works

Every phone keeps the full log and works offline. With sharing on, entries are encrypted on the phone (AES-GCM) and stored in the family's own Firebase Realtime Database (free plan) through its web API. The invite holds the database address and the family secret, so anyone who has it can read and add entries. An undone entry is kept as a marker so that a phone that was offline can't bring it back.

The database rules are in `database.rules.json`; the app shows the same text under Family, Set up sharing.

"Clear" in the log, the default unit and the chart span are per phone.
