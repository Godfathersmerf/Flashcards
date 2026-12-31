# Word-first learning: plan and trial

**Status:** built: a 語 Words tab with the 50 starter words, and a 文 Sentences tab that uses them in different forms. Kanji that unlock from words are still only planned.

## What's built, and how to undo it

- Each word shows its reading, meaning, a sentence, its main forms and its kanji. A small widget shows only what fits, the sentence first.
- Up to 5 new words a day. The other tabs keep their own limit of 10 and their review dates.
- **Sentences (文):** fills a gap with a verb form, an adjective form or a particle, up to 10 a day. It opens after 5 verbs have been studied in 語. What gets reviewed is a rule, such as "Past (む verbs)", so the verb or the sentence changes each time. Before a form's first card comes a short explanation. The speaker stays off until the answer shows. Android Auto leaves these cards out.
- The sentences, verb types and explanations are under `sentences` in `cards.json`; `Sentences.kt` makes the forms and the cards. A new verb needs one entry there and a card in Words. `skip` lists forms that would mean something else, such as 行っている ("has gone").
- **Quick undo:** open the app and tap **語 and 文 tabs: on** to hide them. Your word progress is kept if you turn it back on.
- **Full undo:** revert the merge on `main` and set `version` in `cards.json` to 6, so a downloaded copy of the word list can't come back. The next build removes the tab. Kana and kanji progress isn't affected, because each card is saved under its deck's name.
- Words must stay the last deck in `cards.json`, with Sentences added after it, because widgets remember decks by number.

Kana Cards teaches kanji and shows words as examples. This plan reverses that: learn a common word, then its kanji, then its forms, then grammar that uses it. It runs as an extra tab, so the kanji decks and their review dates aren't touched.

```
食べる  to eat                          word card
  ├─ 食                                 links to the kanji card
  ├─ 食べます 食べない 食べた 食べたい    form drills
  └─ レストラン＿食べる → で             grammar, mixed with レストラン＿行く → に
```

## Is it short-sighted?

It would be if it were mostly verbs. Verbs have the most forms, but a sentence also needs nouns, adjectives and linking words. The mix below is about one-third verbs.

| Risk | What this plan does about it |
|---|---|
| Too many verbs | Starter set of 15 verbs, 20 nouns, 8 adjectives, 7 others |
| Weaker at guessing new kanji words | Keep the kanji cards. Knowing 電 and 車 helps with 電車, 電話 and 自転車 |
| Knowing a word but not how to use it | Grammar cards, with a different sentence each time |
| Common words run out of value | After about 1,000 words, choose words from things you actually read and hear |
| Newspaper word lists skew formal | Order words by a spoken-language frequency list |
| Cards replace real practice | Same as now: they don't replace listening and speaking |

Going without kanji entirely would be the short-sighted version. Going without a kanji-*first* order is what this trial tests.

## How it fits the current code

**Works already**

- `Srs.kt` saves each card as `deck name|front`, so a word deck gets its own review dates.
- The answer side for kanji (`uses`, `parts`, `hint`) can show a word's forms and its kanji with no layout change.
- New cards come in deck order, so sorting the deck by frequency teaches the most common words first.
- Android Auto and the speaker work with word cards as they are.
- The kanji decks already hold 396 example words, 57 of them verbs. They can seed the word list.

**Needs work**

- New cards are limited *per deck*. One limit for the whole app would keep the total down.
- Nothing can lock a card until another is learned. `todaysQueue`, `newLeft` and the widget's "Done for today" text all need that check.
- A card has one fixed front. Form and grammar cards need to pick a different verb or sentence each time.
- Android Auto speaks a card *before* the answer, which would give grammar answers away. Leave those cards out of the player.
- Some everyday kanji have no card yet: 間 (時間), 好 (好き), 寝 (寝る), 働 (働く), 遊 (遊ぶ).

## Card designs

**1. Word.** This uses only fields the app already reads. The kana goes in `note` because the kanji-style answer doesn't show `reading`.

```json
{
  "front": "食べる",
  "reading": "たべる",
  "note": "たべる · taberu: to eat",
  "speak": "食べる",
  "uses": [
    {"r": "たべます", "when": "polite", "ex": "食べます", "gloss": "eat"},
    {"r": "たべない", "when": "negative", "ex": "食べない", "gloss": "don't eat"},
    {"r": "たべた", "when": "past", "ex": "食べた", "gloss": "ate"},
    {"r": "たべたい", "when": "want to", "ex": "食べたい", "gloss": "want to eat"}
  ],
  "parts": [{"c": "食", "n": "eat, food"}],
  "hint": "朝ご飯を食べる。 I eat breakfast."
}
```

**2. Forms.** Review the *rule*, not every verb. Five forms of 57 verbs would be 285 cards. By rule it is about 30:

| Form | Rules to learn | Example |
|---|---|---|
| Polite, negative, want to | ichidan, godan | 飲む → 飲みます, 飲まない, 飲みたい |
| Past, て-form | ichidan, plus 5 godan endings | 飲む → 飲んだ, 飲んで |
| All five | する and 来る, learned by heart | 来る → 来ます, 来ない, 来た |
| Past, て-form | 行く, an exception | 行く → 行った, 行って |

Each review picks a different verb you've already learned. ある also needs its own negative, ない.

**3. Grammar.** Review the *pattern*, with 3 to 5 sentences each, built only from learned words.

- レストラン＿食べる → で (where you do something)
- レストラン＿行く → に (where you're going)

Mix the pair so you have to choose. Skip any blank with two right answers.

**When each unlocks**

| Card | Appears when |
|---|---|
| Kanji | A word that uses it is learned |
| Forms | 5 verbs are learned |
| Grammar | Every word in its sentence is learned |

"Learned" means the card has reached the 8-day review, which takes three right answers in a row.

## Starter set: 50 words

Hand-picked, then checked against the `wordfreq` Japanese list: every one is in its 2,500 most common, counting 友だち under its kanji spelling, 友達.

- **Verbs (15):** する ある いる 食べる 飲む 行く 来る 見る 聞く 話す 読む 書く 買う 会う 帰る
- **Nouns (20):** 人 今日 明日 今 時間 水 本 家 学校 仕事 会社 電車 駅 店 友だち 朝 夜 名前 お金 車
- **Adjectives (8):** 大きい 小さい 新しい 高い 安い いい 多い 元気
- **Others (7):** これ それ ここ とても もう まだ でも

Every kanji here except 間 already has a card in the app.

## Build steps

1. **Word tab.** Done.
2. **Try it for a week.** Hide the tab if the cards feel wrong.
3. **Forms.** Done, in the 文 tab.
4. **Grammar.** Particles are done, in the 文 tab. More patterns and unlocking kanji from words are not.

## Is it more effective? A fair test

Percent right in the two tabs can't be compared, because the cards ask different things. Test both groups the same way instead.

1. Pick 60 common words you don't know, using kanji you haven't learned.
2. Split them at random: 30 **word-first**, 30 **kanji-first** (learn the kanji, and see the word only as an example).
3. Spend the same minutes on each for four weeks.
4. Then test all 60 in sentences you haven't seen: read it, say what it means, and use the word in a sentence of your own.
5. Test again two weeks later without reviewing.

With 30 words a side, a gap smaller than about 7 words could easily be chance. If it's that close, keep whichever one you actually opened more often.

| Result | What to do |
|---|---|
| Word-first wins | Build forms and grammar, and unlock kanji from words |
| Kanji-first wins | Undo the tab. Keep the example words |
| Too close to call | Use words for daily study and kanji cards for the ones you mix up |
