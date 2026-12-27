# App Updater

One Android app that lists the owner's homemade apps, shows which build is installed and which is newest, and installs or updates each one with a tap. "Update all" does every update that is ready.

- **Install:** open the [app-updater release](https://github.com/Godfathersmerf/Flashcards/releases/tag/app-updater) on the phone and tap `AppUpdater.apk`. After that it updates itself, from its own list.
- **It installs only on a tap,** unless the owner turns on "Update apps by themselves". Once a day it looks for updates and shows one notification.
- **No widget:** there is nothing to do with it many times a day, and the notification covers the rest.

## Putting an app on the list

**From a public release:** add it to [`apps.json`](app/src/main/assets/apps.json) on main and raise `version`. Phones read that file from GitHub, so they show the app the next time they check, without a new build of App Updater. `feed` is the app's `version.json`, described in the app design guide:

```json
{"package": "com.matt.myapp", "name": "My App", "about": "What it does", "feed": "https://github.com/OWNER/REPO/releases/download/TAG/version.json"}
```

`package` must be the application id of the APK, or the install is refused. This file is public, so leave private apps out of it.

**From a private repository:** nothing to list. In the app, the owner taps "Set up private apps" once and pastes a read-only key that covers those repositories. App Updater looks through them for APKs and adds what it finds, also later ones. To add a repository, edit the key on GitHub.

- It needs a signed APK, in a release or as a file at the top of a branch. No `version.json`: the app reads the name and version from the APK. Raise the version code with every build.
- It takes the newest release that isn't marked as a test, then other releases, then branches. Unsigned APKs are passed over.
- One app per repository.
- The key stays in the app's own storage, is sent only to `api.github.com`, and isn't backed up. The app says when it ends.

**One app by name:** "Add an app from GitHub" takes `owner/name` and, if needed, a release tag or a branch.

## Updating without taps

"Update apps by themselves" is off until the owner turns it on. It needs Android 12, and runs once a day while the phone isn't in use. Android allows this only for apps that App Updater installed or updated before, so it asks once for each app. An app that updates itself in between is asked for again.

## How it stays safe

- The APK must match the checksum GitHub or `version.json` gives, and must be the app and build it claims to be.
- Android refuses an update that is signed with a different key than the installed app.

## Building

`.github/workflows/updater.yml` runs the tests, signs the APK with Kana Cards' private key from `SIGNING_KEYS`, and then uses the app on an Android emulator: it updates an older Kana Cards, checks that its data is still there, installs Baby Feeding, updates without a tap, and finds a private app with a key ([`test/try_it.py`](test/try_it.py)). The last part asks a pretend GitHub ([`test/pretend_github.py`](test/pretend_github.py)). Main publishes to the release `app-updater`. Other branches publish to `app-updater-preview`, with screenshots, and no phone looks there.
