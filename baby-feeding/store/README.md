# Publishing Baby Feeding

The store version works in tests, but sharing is off until it has a database. Nothing here is live.

## 1. Switch on sharing (free, needs a Google account)

1. Create a project at [console.firebase.google.com](https://console.firebase.google.com). Its name shows in every invite link (`https://NAME.web.app`), so choose one that suits the app.
2. Add a Realtime Database in locked mode.
3. Put the database address and `https://NAME.web.app` in `settings.json`, both without a slash at the end.
4. Fill in the date and contact address in `site/privacy.html`.
5. In this folder: `npx firebase-tools deploy --project NAME`. This sends the database rules and the two web pages (invite and privacy).

The [free plan](https://firebase.google.com/pricing) covers 100 phones with the app open at the same moment, 1 GB stored and 10 GB downloaded a month. Without a payment card on the project it can't charge anything; past a limit, sharing stops until there is room again or the project is moved to the paid plan.

## 2. Settle before strangers use it

- **Junk data.** Families can't read each other's logs, but nothing stops someone from filling the database with junk, which would use up the free plan. Firebase App Check is the usual answer. It isn't built.
- **App id.** `com.matt.babyfeeding.store` in `android/app/build.gradle` and `site/join.html` can never change after the first upload.
- **Removing one person.** An invite can't be taken back from one person. The family has to delete the shared log and start again with a new invite.
- **iPhone.** There is no iPhone app. The page would carry over, but the widget, reminder and background sync are Android code.
- **A real phone.** The invite link, reminder and widget have only run in tests.

## 3. Google Play

1. Open a developer account. A new personal account needs [12 testers for 14 days in a row](https://support.google.com/googleplay/android-developer/answer/14151465) before it can publish.
2. Make an upload key and keep it out of this repository, which is public. The `.aab` from the "Build Baby Feeding for the store" workflow is unsigned; sign it with that key.
3. After the first upload, copy the app signing key's SHA-256 fingerprint from Play Console into `site/.well-known/assetlinks.json` and deploy again. Until then an invite opens the web page first, with a button to the app:

   ```json
   [{ "relation": ["delegate_permission/common.handle_all_urls"],
      "target": { "namespace": "android_app", "package_name": "com.matt.babyfeeding.store", "sha256_cert_fingerprints": ["AA:BB:…"] } }]
   ```
4. Fill in the privacy policy address (`https://NAME.web.app/privacy`), the Data safety form and the [Health apps declaration](https://support.google.com/googleplay/android-developer/answer/14738291), which every published app needs.

The store version already leaves out what Google Play refuses: installing its own updates, and the [exact alarm permission meant for clocks and calendars](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms).
