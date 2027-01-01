# Kana Cards

An Android app with a home screen widget for hiragana, katakana, N5 and N4 kanji, common words, and sentences that use them. Tap 🔊 on a card and the phone's own Japanese voice says it.

- **Install / update:** open the [latest release](../../releases/tag/latest) on your phone and tap `KanaCards.apk`.
- **Android Auto:** the app plays the cards like a music app (`PlayerService.kt`), with the card drawn as the cover picture (`CarArt.kt`). Next shows the answer, then means Got it. Back means missed. An app installed outside Google Play needs "Unknown sources" turned on in Android Auto's developer settings.
- **Cards:** all in `app/src/main/assets/cards.json`. Each card has `front`, `reading`, `note` and `speak` (what the voice says).
- **Missed cards:** a missed card goes up a level and needs 3 right answers in a row to pass. Another miss starts the count over. See `Srs.kt`.
- **Words and sentences:** the 語 and 文 tabs, which can be hidden in the app. See [the word-first plan](docs/word-first/README.md).
- **Autoplay:** kanji and word cards say their word by themselves when you tap Show. The Voice section of the app turns it off.
- **Build:** every push to `main` builds the APK with GitHub Actions and replaces the `latest` release.

---

This repository also holds **Baby Feeding**, a separate app: see [baby-feeding](baby-feeding/).
