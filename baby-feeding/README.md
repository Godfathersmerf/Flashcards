# Baby Feeding

An Android app that tracks when baby food was made (good for 1 hour), feeds and sleep, and keeps one shared log across the family's phones.

- **Install / update:** open the [baby-feeding release](../../../releases/tag/baby-feeding) and tap `BabyFeeding.apk`. Updates install over the old app and keep the log.
- **The app** is one file, `www/index.html`. It also runs as an installable web page if `www/` is served over HTTPS.
- **Build:** each push that touches `baby-feeding/` builds the APK with GitHub Actions and replaces the `baby-feeding` release. To build on a PC with Node 24, JDK 21 and the Android SDK: `npm ci && npx cap sync android && cd android && ./gradlew assembleRelease`.

## How sharing works

Every phone keeps the full log and works offline. With sharing on, entries are encrypted on the phone (AES-GCM) and stored in the family's own Firebase Realtime Database (free plan) through its web API. The invite holds the database address and the family secret, so anyone who has it can read and add entries. An undone entry is kept as a marker so that a phone that was offline can't bring it back.

The database rules are in `database.rules.json`; the app shows the same text under Family, Set up sharing.

"Clear" in the log, the default unit and the chart span are per phone.
