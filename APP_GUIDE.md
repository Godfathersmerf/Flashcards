# App design guide

Instructions for an AI agent that is building or updating one of the owner's Android apps. You don't need to know anything about the project it came from. "The owner" is the person whose project you are working in.

**Every app should do three things as standard:**

1. **Update itself** from its own GitHub release, with one tap.
2. **Have a home screen widget** that can do the app's main job without opening the app.
3. **Be shareable, if that makes sense for what it does.**

Two working apps in this public repository are the reference. Copy from them instead of starting from nothing:

| App | Where | Built with | Good example of |
|---|---|---|---|
| Kana Cards | [`app/`](https://github.com/Godfathersmerf/Flashcards/tree/main/app) | Kotlin, Glance widget | Learning app, sound, stats, spaced review |
| Baby Feeding | [`baby-feeding/`](https://github.com/Godfathersmerf/Flashcards/tree/main/baby-feeding) | One HTML file in Capacitor, plus Java | Two phones sharing one log, live timers on a widget, reminders |

**Contents:** [1. Where to start](#1-where-to-start) · [2. The checklist](#2-the-checklist) · [3. Design philosophy](#3-design-philosophy) · [4. Look and wording](#4-look-and-wording) · [5. Choosing how to build it](#5-choosing-how-to-build-it) · [6. Self-update](#6-self-update) · [7. Widget](#7-widget) · [8. Sharing](#8-sharing) · [9. Data](#9-data) · [10. Learning apps](#10-learning-apps) · [11. Building, testing, releasing](#11-building-testing-releasing) · [12. Publishing on Google Play](#12-publishing-on-google-play) · [13. What to report back](#13-what-to-report-back) · [14. Known traps](#14-known-traps)

---

## 1. Where to start

**First, work out what you have.**

| What your project has | What to do |
|---|---|
| An Android app that builds an APK | Go through the [checklist](#2-the-checklist), fix what fails, then [report](#13-what-to-report-back). |
| An app that is planned or half built | Build it to this guide. |
| A widget or page that runs inside the Claude app, not an APK | Self-update doesn't apply, because it is updated by republishing it. Follow sections 3 and 4, and report it as "not an APK". Don't turn it into an app unless the owner asks. |
| No app | Report that and stop. |

**Then, before you change an existing app:**

- Find out which build the owner has on their phone, and how it was signed. An update signed with a different key is refused, and uninstalling the app erases its data. Section 6 covers this.
- Keep the application id, the signing key and the saved data format, unless you have a tested way to move from the old one.
- Make the smallest change that meets the checklist. This guide is not a reason to restyle or rewrite an app that works.

Your own project's instructions, and what the owner tells you, win over this guide.

## 2. The checklist

An app meets the standard when every **must** is true. Check the code and the published release, not only the notes.

**Self-update (must)**
- [ ] The app compares its own build number with a `version.json` in its release: when opened, about once a day in the background, and from a "Check for updates" button.
- [ ] One tap downloads the new APK, checks its SHA-256 and passes it to Android to install.
- [ ] The screen shows the installed build number and a plain message when something fails.
- [ ] The phone can read `version.json`: without signing in, or with a read-only key the owner pasted into the app (the [private option](#keeping-the-repository-private)).
- [ ] The build number goes up on every build and matches the one in `version.json`.
- [ ] Every release is signed with the same private key, and that key is not in the repository.
- [ ] Only the main branch publishes where phones look.

**Widget (must, unless a widget makes no sense for the app)**
- [ ] The app's main job can be done from the widget.
- [ ] It fits several sizes, and the important part stays visible at the smallest.
- [ ] It works with no internet.
- [ ] It stays right when the app is closed, the phone restarts and midnight passes.

**Sharing (must be decided, and built if the answer is yes)**
- [ ] You have chosen a level from section 8 and can say why in one sentence.

**Data (must)**
- [ ] Everything is saved by itself on the phone. Updates keep it.
- [ ] The app works offline.
- [ ] The owner can export a copy, but never has to.

**Should**
- [ ] It has Undo, and a second tap before anything hard to reverse.
- [ ] It has a light and a dark look, touch targets of 48 dp, and plain wording.
- [ ] The rules (dates, totals, state changes) have tests that run in the build.

## 3. Design philosophy

These come from what the owner asked for, corrected and approved while the reference apps were built.

**Build it for one person's real use first.** These are personal tools. Make the version the owner will use this week, get it on their phone, and improve it from what they notice. Keep out features nobody asked for. Put good ideas in a short "next" list, most useful first, and build them when the owner says yes.

**Start from what exists.** Look for the owner's earlier app, widget, deck or notes on the subject before making a new one. Keep the look and the rules they already like.

**The widget is the app's front door.** The point of these apps is quick access. If something is done many times a day, it belongs on the widget. The owner expects the widget to have the same abilities as the app, so leave out only what a widget can't do, such as typing or long lists, and link straight to that screen.

**A glance answers the question.** The most important fact is the biggest thing on the screen: a countdown, the card, the last time something happened. Show both the clock time and how long ago: "Fed at 9:20 PM", then "3 oz · 1 h 5 min ago".

**One tap logs it. Correct it afterwards.** Record the action at once with the current time, then offer a way to adjust it. Never put a form in front of the common case.

**Suggest values, but allow any value.** Offer three likely choices, taken from what the person uses most, plus "Other" or an exact time. For example: "5 min ago", "15 min ago", "30 min ago", or set the time.

**Point to the next step.** Fill the button that makes sense now and outline the others. The filled one changes with the state.

**The app does the bookkeeping.** Nothing needs saving by hand. Export exists for looking at the data elsewhere and is labeled optional.

**Never lose history.** Keep a dated log of every raw event, so that new statistics can be worked out later. "Clear" hides entries from a list. It doesn't delete them or change the totals.

**Measure what helps.** Statistics should answer a question the owner has, such as "how well do I know this card?" Leave out values that would mislead, such as the time on a card that was left open. Keep the list on screen short and the full detail in the file.

**Work offline, and fail softly.** Download what the widget needs while the app is open. Have a fallback for anything that depends on a service, and show the last problem in the app so that the owner can send it to you.

**Be honest about testing.** If it ran only in tests or a simulator, say so. Ask the owner to try the one or two things most likely to fail on a real phone.

**Free and private by default.** No accounts, ads, tracking or paid services. If data must leave the phone, encrypt it first.

## 4. Look and wording

**Look**

- Flat color. No gradients, no shadows.
- One color family per app: a deep ground, a darker box on it, one light accent, soft text, and one warning color. Give each app its own family so that widgets are easy to tell apart.
- Rounded boxes (16 to 24 dp) and pill buttons. The main button is filled with the accent and the others are quieter.
- The system font. The main number is large and bold, with digits of equal width so that a timer doesn't jump.
- Use simple line icons with a text label. An icon alone is fine only when its meaning is obvious.
- Never use color as the only signal. "Expired" is a word and a color.
- Support dark mode by darkening the ground and box and keeping the accent.

Palettes already in use, as examples of the pattern:

| Role | Baby Feeding, light | Baby Feeding, dark | Kana Cards |
|---|---|---|---|
| Ground | `#0A6376` | `#083B45` | `#4C5A16` |
| Box | `#084D5C` | `#062E36` | `#3B4611` |
| Accent | `#A6EEF5` | `#A6EEF5` | `#E4F2A0` |
| Text on accent | `#083B45` | `#083B45` | `#2B340B` |
| Text | `#FFFFFF` | `#FFFFFF` | `#FFFFFF` |
| Soft text | `#C4DADE` | `#B5C4C7` | `#CBCFBB` |
| Track (empty bars) | `#347E8D` | `#325C65` | `#6A763E` |
| Warning | `#FFE08A` | `#FFE08A` | none |

**Wording**

- Name buttons for what they do: "Install build 12", "Got it", "Send invite".
- Say what happened and what to do next: "Allow Kana Cards to install updates, then come back and tap Install again."
- Write empty states as sentences: "Nothing logged in 7 days."
- Tell people their data is safe when they might wonder: "Your log stays."
- Use the phone's local time and a 12-hour clock with weekday names when it isn't today.

## 5. Choosing how to build it

| Choose | When |
|---|---|
| **Kotlin with a Glance widget** (like Kana Cards) | The widget is most of the app and the app screen is small. This is the simplest choice for a new app. |
| **One HTML file in Capacitor, plus native code** (like Baby Feeding) | The app has several screens or charts, already exists as a web page, or may need to run on an iPhone as a web app. |

A page inside Capacitor can't run while the app is closed. Its widget, reminders, background sync and updater must be native code with their own copy of the data, so the same rules end up written twice. Accept that only if you need the web page.

**A real app or a Claude widget?** Widgets that run inside the Claude app are faster to make, but they can't play sound, write a file or run in the background. Kana Cards became a real app for one reason: its widget had to speak.

**Basics that suit both**

- Minimum Android 8 (`minSdk 26`). Use a current `targetSdk`.
- Application id `com.<owner's short name>.<appname>`. It can never change once the app is installed, because Android would treat it as a different app.
- Keep content, such as cards or lists, in one JSON file with a `version` number.

## 6. Self-update

### How it works

1. A push to the main branch makes GitHub Actions build and sign the APK.
2. The build replaces the app's own GitHub release, which holds the APK and `version.json`:
   ```json
   {"code": 12, "apk": "MyApp.apk", "sha256": "64 lowercase hex characters"}
   ```
3. The app reads `version.json`. If `code` is higher than its own build number, it offers the update.
4. One tap downloads the APK, checks the SHA-256 and passes it to Android's `PackageInstaller`.
5. Android checks that the signing key matches, then replaces the app and keeps its data.

The background check only shows a notification. **Never install without a tap.** The first time, Android sends the owner to a settings screen to allow the app to install updates. Android may also ask for confirmation on each update.

The first version that has the updater must be installed by hand. Later ones come through the app.

### Where phones download from

The standard updater reads the release without signing in, so the release must be in a public repository. Check it rather than trusting notes: open the `version.json` link with no credentials.

| Your repository | What to do |
|---|---|
| Public | Use its own releases. First make sure no key, password or personal data is in it, **including its history**. |
| Private | Ask the owner to choose one: **(a)** keep it private and paste a read-only key into the app, described below; **(b)** make it public after that same check; **(c)** keep the code private and publish only the APK and `version.json` to a second, public repository, using a token that can write there, stored as an Actions secret. |

Never build a GitHub token into the app or commit one. Anyone with the APK can take it out.

#### Keeping the repository private

The owner makes a read-only GitHub key and pastes it into the app's Settings once. This suits an app only the owner uses. If other people install it, they would each need access to the repository, so choose (b) or (c) instead.

**The key.** Put a button in Settings that opens GitHub's form with most of it filled in:

`https://github.com/settings/personal-access-tokens/new?name=MyApp+updates&expires_in=366&contents=read`

- The link can't choose the repository. Tell the owner to pick **Only select repositories** and then this one, and to check that Contents is read-only and nothing else is added. The key can read that repository's code as well as its releases.
- `expires_in` is 1 to 366 days, or `none` ([GitHub's list](https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/managing-your-personal-access-tokens)). When the key expires, updates stop. On a 401, say "Your update key has expired. Make a new one in Settings." GitHub answers 404 when the key can't see the repository, so say that too.
- Keep the key in the app's private storage. Hide it once it is saved, offer a way to remove it, and leave it out of exports, logs and Android backup.

**The updater.** `Updater.java` needs changes, because the ordinary download links don't accept the key:

1. Get `https://api.github.com/repos/OWNER/REPO/releases/tags/TAG` with the header `Authorization: Bearer KEY`, and find `version.json` and the APK in `assets`.
2. Get each asset's `url` with that header and `Accept: application/octet-stream`. GitHub answers with the file or [a redirect](https://docs.github.com/en/rest/releases/assets). Follow the redirect yourself, without the key, so that it isn't sent to another server.
3. Keep the rest the same: the build number, the SHA-256, the signature and the tap to install.

With no key saved, show "Add an update key in Settings" and don't treat it as an error. Another of the owner's apps reports using this approach. It isn't in the reference code here, so test it with a missing, a wrong and an expired key.

### Code to copy

[`Updater.java`](https://github.com/Godfathersmerf/Flashcards/blob/main/app/src/main/java/com/matt/kanacards/Updater.java) ([raw file](https://raw.githubusercontent.com/Godfathersmerf/Flashcards/main/app/src/main/java/com/matt/kanacards/Updater.java)) is one self-contained file that both apps use, and it works in Kotlin projects as it is.

1. Copy it into your package and change the `package` line. If your code doesn't live in the app's namespace package, import your `R` class.
2. Add two strings. Use your repository and your release tag:
   ```xml
   <string name="update_feed" translatable="false">https://github.com/OWNER/REPO/releases/download/TAG/version.json</string>
   <string name="update_open" translatable="false">update</string>
   ```
3. Add to `AndroidManifest.xml`, outside `<application>`:
   ```xml
   <uses-permission android:name="android.permission.INTERNET" />
   <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
   <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />
   <uses-permission android:name="android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION" />
   <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
   <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
   ```
   and inside `<application>`:
   ```xml
   <receiver android:name=".Updater$Result" android:exported="false" />
   <service android:name=".Updater$Daily" android:exported="false" android:permission="android.permission.BIND_JOB_SERVICE" />
   ```
4. Check that its job number and notification number (both 3) aren't already used in your app.

### What the app screen does

| Moment | Call | Show |
|---|---|---|
| App starts | `Updater.watch(context)` | Nothing. It schedules the daily check. On Android 13 and newer, ask for notification permission. |
| App opens or comes back | `Updater.check(context)`, off the main thread | "Build 11 · up to date ✓", or "Build 12 is ready (you have 11)." |
| Tap "Install build 12" | `Updater.allowed(context)` | If false, open `Updater.allowScreen(context)` and say "Allow this app to install updates, then come back and tap Install again." |
| Then | `Updater.install(context, update)`, off the main thread | "Downloading build 12…" The app closes while it updates. |
| Android answers | `Updater.listener` | Show the message if it isn't empty. Clear the listener when the screen goes away. |
| Tap on the notification | The intent carries the extra `open` = `update` | Go to the updates section. |

Show the update on the main screen as well if the updates section is on another tab. Examples: [`MainActivity.kt`](https://github.com/Godfathersmerf/Flashcards/blob/main/app/src/main/java/com/matt/kanacards/MainActivity.kt) for Kotlin, and `BabyPlugin.java` with the "App updates" part of `www/index.html` for Capacitor.

### Signing

Android accepts an update only if it is signed with the key of the installed app. **The key is the one thing you can't replace if you lose it**, and anyone who has it can make a fake update that the phone trusts.

**New app: make a private key from the start.** Run this outside the repository, and don't print the result in a log or a chat:

```bash
APP=myapp                                  # lowercase, no spaces
umask 077; D=$(mktemp -d)
openssl rand -hex 24 > "$D/pass"
keytool -genkeypair -keystore "$D/key.p12" -storetype PKCS12 -alias "$APP" -keyalg RSA -keysize 4096 \
  -validity 36500 -dname "CN=$APP" -storepass:file "$D/pass"
python3 -I - "$D" "$APP" <<'PY'
import base64, json, sys
d, app = sys.argv[1:]
k = {app: base64.b64encode(open(d + "/key.p12", "rb").read()).decode(), "pass": open(d + "/pass").read().strip()}
open(d + "/signing-keys.txt", "w").write(base64.b64encode(json.dumps(k).encode()).decode())
PY
echo "$D/signing-keys.txt"
```

Give the owner `signing-keys.txt` privately, as a file. Tell them to keep a copy and to add it as a GitHub secret themselves, because agents usually can't create secrets. These steps work on a phone:

1. Open the file, press and hold, **Select all**, **Copy**. It is one very long line.
2. In a browser, not the GitHub app, open `https://github.com/OWNER/REPO/settings/secrets/actions/new`.
3. Name: `SIGNING_KEYS`. Secret: paste. Tap **Add secret**. GitHub never shows the value again, which is normal.

**Existing app: find out which key signed the build on the phone.**

| Situation | What to do |
|---|---|
| Private key, kept as a secret | Keep it. |
| Private key that you have, but not as a secret | Move that same key into the secret. Don't make a new one. |
| Key or its password was ever in a public repository | It is no longer private. Explain the risk to the owner and recommend replacing it. Rotation, below, keeps the installed app and its data. |
| Debug key made fresh by each build, or a lost key | No update can install over it. Export the data first, uninstall once, install a build with a lasting key, then restore the data. If the app has no export, tell the owner **before** they uninstall anything. |

**Rotation.** [`signing/sign.sh`](https://github.com/Godfathersmerf/Flashcards/blob/main/signing/sign.sh) signs with a new key and includes a statement by the old key that the new one replaces it. It needs Android 9 or newer on the phone. Once a phone has a build with the new key, it refuses builds without it, so every later release must go through the same step. Keep the old key file, because the handover still needs it. A new app doesn't need rotation.

### Build workflow

This builds, signs and publishes a new app. Save it as `.github/workflows/build.yml` and set the values under `env`. Leave the `signingConfig` out of your release build type, so that Gradle makes an unsigned APK for the signing step.

<!-- workflow:start -->
```yaml
name: Build APK

on:
  push:
    paths-ignore: ["**.md"]
  workflow_dispatch:

permissions:
  contents: write

concurrency:
  group: build-${{ github.ref }}

env:
  APP: myapp              # the name used when the key was made
  APK: MyApp.apk
  TITLE: My App
  TAG: latest             # the release phones read; each app in a repository needs its own
  BUILD_NUMBER: ${{ github.run_number }}

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "17"
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: "8.11.1"
      - name: Test and build
        run: gradle testReleaseUnitTest assembleRelease --no-daemon
      - name: Sign with the private key
        env:
          SIGNING_KEYS: ${{ secrets.SIGNING_KEYS }}
        run: |
          set -euo pipefail
          if [ -z "$SIGNING_KEYS" ]; then echo "::error::Add the SIGNING_KEYS secret under Settings, Secrets and variables, Actions"; exit 1; fi
          T=$(mktemp -d); trap 'rm -rf "$T"' EXIT; chmod 700 "$T"
          printf %s "$SIGNING_KEYS" | tr -d ' \r\n' | base64 -d > "$T/keys.json"
          python3 -I - "$T" "$APP" <<'PY'
          import base64, json, sys
          d, app = sys.argv[1:]
          k = json.load(open(d + "/keys.json"))
          open(d + "/key.p12", "wb").write(base64.b64decode(k[app]))
          open(d + "/pass", "w").write(k["pass"] + "\n")
          PY
          SIGNER=$(ls "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)
          "$SIGNER" sign --ks "$T/key.p12" --ks-key-alias "$APP" --ks-pass "file:$T/pass" \
            --out "$APK" app/build/outputs/apk/release/app-release-unsigned.apk
          "$SIGNER" verify --print-certs "$APK" | grep "SHA-256"
      # After signing, because signing changes the checksum. The code is read from the build itself.
      - name: Write version.json
        run: |
          CODE=$(python3 -c 'import json; print(json.load(open("app/build/outputs/apk/release/output-metadata.json"))["elements"][0]["versionCode"])')
          SHA=$(sha256sum "$APK" | cut -d' ' -f1)
          echo "{\"code\": $CODE, \"apk\": \"$APK\", \"sha256\": \"$SHA\"}" | tee version.json
      - uses: actions/upload-artifact@v4
        with:
          name: app
          path: |
            ${{ env.APK }}
            version.json
      # Only main publishes, so a test build on another branch never reaches a phone.
      - name: Publish
        if: github.ref == 'refs/heads/main'
        env:
          GH_TOKEN: ${{ github.token }}
        run: |
          gh release delete "$TAG" --yes --cleanup-tag || true
          gh release create "$TAG" "$APK" version.json --target "$GITHUB_SHA" --title "$TITLE (build $BUILD_NUMBER)" \
            --notes "Open this page on your phone and tap $APK to install or update."
```
<!-- workflow:end -->

In `app/build.gradle.kts`, take the build number from the workflow:

```kotlin
versionCode = (System.getenv("BUILD_NUMBER") ?: "1").toInt()
versionName = "1.0." + (System.getenv("BUILD_NUMBER") ?: "0")
```

- If the default branch isn't `main`, change the publish condition.
- If the installed app already has a higher build number than the workflow's run number, add a fixed amount in Gradle, such as `+ 100`. The run number starts again at 1 in a new repository or a new workflow file, so this matters after a move too.
- The key script and this workflow were tested together on Kana Cards on December 26, 2026, up to but not including the publish step, which is copied from the reference apps. The Gradle version must suit your Android Gradle plugin, and newer versions of the actions may be out.
- For Capacitor, start from [`baby-feeding.yml`](https://github.com/Godfathersmerf/Flashcards/blob/main/.github/workflows/baby-feeding.yml), which also runs `npm ci` and `npx cap sync android`.
- With two apps in one repository, give each its own workflow, `paths` filter, release tag and concurrency group. Mark all but one with `--latest=false`.

### Prove it works

1. Open the published `version.json` link without signing in. With the private option, fetch it the way the app does, using a read-only key.
2. Download the APK it names. Its SHA-256 must match.
3. Check in the build log that the certificate fingerprint is the same as in the last release.
4. Check that `code` is higher than the build on the phone.
5. Ask the owner to install that update from inside the app, and to tell you what it says if it gets stuck.

## 7. Widget

**What goes on it**

- The one fact that matters now, today's summary, and buttons for the actions used most.
- Undo, if the widget logs anything. Undoing something another person logged takes a second tap.
- A tap on the background opens the app. A tap on "Other" opens the exact field that is needed.

**Sizes**

- Make it resizable both ways, and design for the smallest size first.
- Decide what disappears as it shrinks: charts first, then secondary lines, never the main fact or the main buttons.
- When two things compete for the only space, show the one that matters now.
- Set a sensible default (`targetCellWidth` and `targetCellHeight`), a short description and a preview.

**Limits of Android widgets, and what to do about them**

| Limit | What to do |
|---|---|
| No typing | Offer three suggested values, and "Other" to open the app on that field. |
| `updatePeriodMillis` can't be under 30 minutes | Redraw after every tap and data change. Use `AlarmManager.setWindow` without waking the phone for bars, for midnight and for state changes. |
| You can't redraw every second | Use a `Chronometer` view. It counts up or down by itself. |
| Only some views are allowed | Draw charts into a bitmap. |
| A tap runs in the background, where internet may be blocked | Save the tap first. Download what the widget needs while the app is open, and send data with a job. |
| A receiver has about 10 seconds | Do long work in a job. |
| Two buttons can end up doing the same thing | Android ignores extras when it compares `PendingIntent`s. Give each its own action or request code. |

**Glance or RemoteViews?** Glance is shorter to write and suits buttons and text. Plain `RemoteViews` is the better choice when you need live timers. Examples: [`KanaWidget.kt`](https://github.com/Godfathersmerf/Flashcards/blob/main/app/src/main/java/com/matt/kanacards/KanaWidget.kt) and [`BabyWidget.java`](https://github.com/Godfathersmerf/Flashcards/blob/main/baby-feeding/android/app/src/main/java/com/matt/babyfeeding/BabyWidget.java).

**Other details**

- Rebuild alarms after a restart, an app update, and a time or time zone change.
- A temporary row, such as suggested values, closes by itself after about a minute.
- Put an "Add the widget to my home screen" button in the app (`requestPinAppWidget`).
- Sound can play from the widget of a real app. Keep the process alive until it ends, and save the clips in advance.

## 8. Sharing

There are two different questions. Don't mix them up.

**Can someone else install the app?** Yes, as soon as it has a public release. The owner sends the release page link, and that person gets updates the same way. Nothing personal may be built into the APK: no names, private data, keys or invites.

**Should people share the same data?** Choose the lowest level that does the job:

| Level | Use it when | Examples |
|---|---|---|
| **0. Separate** | The data is about one person. Each person has their own copy. | Flash cards, a personal habit log |
| **1. Send a copy** | People sometimes want to see the data. | Export through Android's share sheet |
| **2. One live log** | Two or more people act on the same facts and would get in each other's way without it. | A household log, a shared list, a family calendar |

If you're not sure, use level 0 with an export, and mention level 2 as an idea. Don't add an account system or a server to an app for one person.

### How to build level 2

The Baby Feeding app does this without a server to run, on the free plan of the owner's own Firebase Realtime Database.

- **The phone comes first.** Each phone has the full log and works offline. Sync only exchanges changes.
- **Entries don't change.** Each has a random id. An edit is an undo of the old entry plus a new one.
- **An undone entry stays as a marker**, and undo always wins. Otherwise a phone that was offline would bring it back.
- **Encrypt on the phone.** Use AES-GCM with a new 12-byte IV for each entry and the entry id as additional data. Make a random 32-byte secret, and derive both the encryption key and the room name from it with SHA-256 and different prefixes. The database then sees neither the content nor the secret.
- **Joining is one paste.** The invite contains the database address and the secret. Say clearly that anyone with the invite can read and add entries. One person can't be removed without starting again with a new secret.
- **Fetch by server time.** Remember the last server timestamp and ask again from 5 minutes before it, so nothing is missed.
- **Sync at the right times:** live while the app is open, right after a widget tap, and otherwise about every 15 minutes, which is the shortest Android allows for a regular job. Tell the owner about that delay.
- **Show who did what**, and ask twice before undoing someone else's entry.
- **Keep personal settings on each phone:** units, chart range, cleared lists.
- **Lock the database** so that a room can be read only by someone who knows its name, and nothing else can be written. See [`database.rules.json`](https://github.com/Godfathersmerf/Flashcards/blob/main/baby-feeding/database.rules.json).

Read [`SyncClient.java`](https://github.com/Godfathersmerf/Flashcards/blob/main/baby-feeding/android/app/src/main/java/com/matt/babyfeeding/SyncClient.java), `SyncJob.java` and `Db.java` beside it before you write your own.

The invite, the database address and the secret are private. Keep them out of code, commits, logs, notes and messages between projects.

**iPhone.** An iPhone can't install an APK. If someone who needs the shared data has one, build the screens as a web page and host it over HTTPS. It won't have the native widget, reminders or background sync. Ask which phones people have before you choose how to build it.

## 9. Data

- Save after every action, without a Save button. Small apps can use a JSON file in the app's private storage. Use SQLite when there are many entries or when both the app and background code write.
- Write from one place at a time, using a lock or a transaction. Widget taps and the app can overlap.
- **An update must never lose data.** Give the format a version, or let new fields have defaults. When a feature needs new data, work out a starting point from what is there. When Kana Cards added review dates, cards already answered correctly counted as learned.
- Log raw events with date and time. Work out totals from them.
- Use the phone's local calendar day. Split anything that crosses midnight between the two days.
- Export to a file the owner can open, such as CSV or JSON. If the data matters, offer a backup that can be restored, and make restoring the same file twice harmless.

## 10. Learning apps

The owner asked for these in any future flash card or study app.

**Teach before testing.** If the owner is memorizing answers without understanding them, add short notes for each section that explain why, not only what.

**Record for each card:** times right, times wrong, time on the card, slips (right before, then missed), and taps on the speaker.

**Time on a card shows how well it is known**, and should fall with mastery. Leave long times out of the average, so that a card left open at the end doesn't count. The cutoff is 10 seconds and must be easy to change. A slow answer still counts as right or wrong. Keep the last 10 times for each card.

**Show, in a short list:** a 7-day tracker, day streak, accuracy by deck, hardest cards, slipped cards, and the best time of day once there are enough answers.

**Keep a dated log of every answer** in a JSON file inside the app, with optional export.

**Review schedule:** a card you get right comes back after 1 day, then about 3, 8 and 20 days, each about 2.5 times longer, up to 180. A missed card comes back the same day and starts over. Introduce about 10 new cards a day for each deck, with a button for more.

**Sound:** the owner prefers Google Translate's voice, with the phone's own voice as the fallback. That link is unofficial and may stop working, so save the clips while the app is open and never depend on it alone.

Code: [`Stats.kt`](https://github.com/Godfathersmerf/Flashcards/blob/main/app/src/main/java/com/matt/kanacards/Stats.kt), [`Srs.kt`](https://github.com/Godfathersmerf/Flashcards/blob/main/app/src/main/java/com/matt/kanacards/Srs.kt), [`Speaker.kt`](https://github.com/Godfathersmerf/Flashcards/blob/main/app/src/main/java/com/matt/kanacards/Speaker.kt).

## 11. Building, testing, releasing

**Let GitHub Actions build it.** Many agent environments can't download the Android SDK. Write the code, push a branch, and read the build log. It is free for public repositories.

**Test what you can without a phone**

- Put rules in plain functions that take the current time as an argument, and test them: midnight, expiry, undo, empty data.
- Draw the widget in a Robolectric test at several sizes, and look at the pictures. See [`WidgetTest.java`](https://github.com/Godfathersmerf/Flashcards/blob/main/baby-feeding/android/app/src/test/java/com/matt/babyfeeding/WidgetTest.java).
- For sync, run two simulated phones against the Firebase emulator. Include one that was offline.
- Test an update that starts with data saved by the previous version.

**Merging to main ships to every phone that has the app.** Work on a branch. If the owner asked for the change in an app only they use, that covers releasing it. Ask first if other people use the app, if the release changes keys or saved data, or if you added something they didn't ask for.

**When you deliver, tell the owner:**

- The build number and what changed, in a few lines.
- How to get it: "open the app and tap Install", or the release link if this one must be installed by hand.
- That their data stays, or exactly what to do first if it might not.
- What hasn't been tried on a real phone.

If an update is refused, tell them **not to uninstall** until you know why, because uninstalling erases the data.

## 12. Publishing on Google Play

Don't prepare for this unless the owner asks. Personal use comes first.

If they do ask, keep the store version on its own branch, with its own application id, so it can't replace the personal app or its data. It must differ in these ways:

- **No self-updater.** [Google requires updates to go through Play](https://support.google.com/googleplay/android-developer/answer/12085295?hl=en). Remove the code and its permissions.
- **Sharing without setup.** Strangers won't create a database, so the owner has to run one, with a way to delete data, protection against junk, and a privacy policy.
- **Testing first.** A new personal account needs [at least 12 testers for 14 days in a row](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en).
- **Exact alarms.** `USE_EXACT_ALARM` is meant for clock and calendar apps. Others must ask the user.

**Installing outside Play is changing too.** Google's [developer verification](https://developer.android.com/developer-verification/guides?hl=en) started in four countries in September 2026 and is due to expand worldwide in 2027. After that, apps from unregistered developers need a free limited distribution account, which covers a small number of devices, or an extra "advanced flow" on the phone. Check the current rules before you promise anything about 2027.

## 13. What to report back

If you were asked to check or update an app against this guide, answer in this form, once for each app. Put the result first and leave out keys, invites and personal data.

```
App:              name, and what it does in one line
Status:           one of the four below
Build on release: number and date
Get it:           link to the release page
Update feed:      link to version.json, and how it is read: public / private with a pasted key / not readable
Signing:          private key in a secret / public key / debug key / unknown
Widget:           yes / no / doesn't suit this app, because ...
Sharing:          level 0, 1 or 2, because ...
Changed now:      what you changed, or "nothing"
Still missing:    what fails the checklist, and what you need from the owner
Tried on a phone: yes / no / unknown
```

| Status | Meaning | What the owner does |
|---|---|---|
| **Updates itself** | The updater is in a published build. Give the first build number that has it. | Opens the app and taps Install. |
| **Install once by hand** | The updater is in the newest build but not in the one before. | Installs this build from the link. Later ones come through the app. |
| **Not ready** | Something blocks it, such as a private repository with no update key, a missing secret or a lost key. | The one step you name. |
| **Not an APK** | It runs inside the Claude app or as a web page. | Nothing. |

Only write "Updates itself" after you have done steps 1 to 4 under [Prove it works](#prove-it-works). Code on a branch doesn't count.

## 14. Known traps

| What happens | Why | What to do |
|---|---|---|
| Android refuses the update | It was signed with a different key | Compare certificate fingerprints. Don't uninstall. |
| The app never finds an update | The build number isn't higher, the repository is private and the app has no working key, or the build is still on a branch | Compare `code` with the installed build, and read the feed the way the app does. |
| "GitHub answered 404" for a moment | The build is replacing the release | Try again after a minute. |
| "The download was damaged" | `version.json` was written before signing, or belongs to another build | Write it after signing. |
| Keys turn out to be public | The notes said the repository was private | Ask GitHub, not the notes. Deleting the file doesn't help, because it stays in the history. |
| The widget uses a fallback although the app works | Internet can be blocked for a widget tap | Save what it needs while the app is open. |
| A small number is missing in a Capacitor plugin | `PluginCall.getLong()` ignores small numbers | Read it with `getData().optLong()`. |
| The build fails with HTTP 429 | Maven Central limits downloads | Run it once more, and cache Gradle downloads on branches too. |
| An edit to a README ships a new build | The workflow runs on every push | Ignore `**.md`, as in the workflow above. |
| `git checkout app` fails with "could be both a local file and a tracking branch" | A folder and a branch have the same name | Use `git switch app`, which only looks at branches. |
| Two builds publish over each other | They ran at the same time | Use a concurrency group. |

## Keeping this guide useful

The reference code on `main` is newer than this text when they differ. If you find a mistake or a better way, tell the owner in your report so that it can be fixed here for every app. Keep private details out of this file: it is public.
