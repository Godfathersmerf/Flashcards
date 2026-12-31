package com.matt.kanacards

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontStyle
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import java.time.format.TextStyle as DayStyle
import java.util.Locale

// The same olive and lime look as the Claude Kana widget.
private val Ground = ColorProvider(Color(0xFF4C5A16))
private val BoxFill = ColorProvider(Color(0xFF3B4611))
private val Ink = ColorProvider(Color(0xFFFFFFFF))
private val Soft = ColorProvider(Color(0xFFCBCFBB))
private val Accent = ColorProvider(Color(0xFFE4F2A0))
private val OnAccent = ColorProvider(Color(0xFF2B340B))

private val DeckKey = intPreferencesKey("deck")
private val ShownKey = booleanPreferencesKey("shown")
// When the card now on the widget first appeared, for the time-on-card record.
private val CardSinceKey = longPreferencesKey("cardSince")
private val StatsRevKey = intPreferencesKey("statsRev")
private val Track = ColorProvider(Color(0xFF6A763E))
private fun queueKey(d: Int) = stringPreferencesKey("queue$d")

private val DeckParam = ActionParameters.Key<Int>("deck")
private val SpeakParam = ActionParameters.Key<String>("speak")
private val SpeakDeckParam = ActionParameters.Key<String>("speakDeck")
private val SpeakFrontParam = ActionParameters.Key<String>("speakFront")

private val DifficultParam = ActionParameters.Key<Boolean>("difficult")

private fun dayKey(d: Int) = stringPreferencesKey("day$d")

private fun parseQueue(saved: String, size: Int) =
    if (saved.isEmpty()) mutableListOf() else saved.split(",").mapNotNull { it.toIntOrNull() }.filter { it in 0 until size }.toMutableList()

/**
 * Today's cards still to go in a deck, front of the line first: the reviews due today and up to 10 new
 * cards (see Srs). A queue saved earlier today is kept, so Again keeps its place.
 */
private fun queueOf(context: Context, p: Preferences, d: Int, deck: Deck): MutableList<Int> {
    val saved = p[queueKey(d)]
    if (saved != null && p[dayKey(d)] == Stats.today().toString()) return parseQueue(saved, deck.cards.size)
    // A widget from before reviews existed: the cards it had already taken out count as learned.
    if (saved != null && p[dayKey(d)] == null) {
        val left = parseQueue(saved, deck.cards.size).toSet()
        Srs.seedLearned(context, deck, deck.cards.indices.filter { it !in left })
    }
    return Srs.todaysQueue(context, deck, d)
}

private fun MutablePreferences.setQueue(d: Int, q: List<Int>) {
    this[queueKey(d)] = q.joinToString(","); this[dayKey(d)] = Stats.today().toString()
}

class KanaWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { Content() }
    }

    @Composable
    private fun Content() {
        val p = currentState<Preferences>()
        val context = LocalContext.current
        val decks = CardStore.decks(context)
        val size = LocalSize.current
        val d = (p[DeckKey] ?: 0).coerceIn(0, decks.size - 1)
        val deck = decks[d]
        val q = queueOf(context, p, d, deck)
        val card = q.firstOrNull()?.let { deck.cards[it] }
        val shown = (p[ShownKey] ?: false) && card != null
        val sentence = if (card != null && deck.bank != null) Sentences.now(context, deck, card) else null
        val intro = if (card != null && deck.bank != null) Sentences.intro(context, deck, card) else null
        val learned = Srs.learned(context, deck)
        val small = size.width < 200.dp || size.height < 200.dp
        val fontScale = context.resources.configuration.fontScale
        // The deck buttons shrink to fit. If that leaves no room for the count beside them, it goes under them.
        val rowW = size.width.value - (if (small) 20 else 28)
        val gap = if (rowW < 230) 4 else 6
        val tab = minOf(if (small) 34f else 40f, rowW / decks.size - gap)
        val oneTab = tab < 30
        val countText = (if (q.isNotEmpty() && !small) "${q.size} left · " else "") + "$learned/${deck.cards.size}"
        val countBeside = rowW - (if (oneTab) 64f else decks.size * (tab + gap)) >= countText.length * 7.5f * fontScale
        val countUnder = !countBeside && !small

        Column(
            GlanceModifier.fillMaxSize().background(Ground).cornerRadius(24.dp).padding(if (small) 10.dp else 14.dp),
        ) {
            // Deck buttons and the count of known cards.
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (oneTab) {
                    // Too narrow for a button per deck: one button that steps through them.
                    Box(
                        GlanceModifier.width(64.dp).height(34.dp).cornerRadius(12.dp).background(Accent)
                            .clickable(actionRunCallback<DeckAction>(actionParametersOf(DeckParam to (d + 1) % decks.size))),
                        contentAlignment = Alignment.Center,
                    ) { Text("${deck.key} ›", maxLines = 1, style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OnAccent)) }
                } else decks.forEachIndexed { i, dk ->
                    val on = i == d
                    // One child per deck: Glance drops everything after a row's tenth child.
                    Box(GlanceModifier.width((tab + gap).dp)) {
                        Box(
                            GlanceModifier.width(tab.dp).height(if (small) 34.dp else 40.dp).cornerRadius(12.dp)
                                .background(if (on) Accent else BoxFill)
                                .clickable(actionRunCallback<DeckAction>(actionParametersOf(DeckParam to i))),
                            contentAlignment = Alignment.Center,
                        ) { Text(dk.key, maxLines = 1, style = TextStyle(fontSize = (if (tab < 32) 13 else 16).sp, fontWeight = FontWeight.Bold, color = if (on) OnAccent else Ink)) }
                    }
                }
                Spacer(GlanceModifier.defaultWeight())
                if (countBeside) Text(countText, style = TextStyle(fontSize = 14.sp, color = Soft), maxLines = 1)
            }
            if (countUnder) Text(countText, style = TextStyle(fontSize = 13.sp, color = Soft), maxLines = 1)
            Spacer(GlanceModifier.height(8.dp))

            // The card.
            Box(
                GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(16.dp).background(BoxFill).padding(8.dp)
                    .clickable(if (card == null) actionRunCallback<RestartAction>() else if (intro != null) actionRunCallback<IntroAction>() else actionRunCallback<FlipAction>()),
                contentAlignment = Alignment.Center,
            ) {
                if (card == null && deck.bank != null) {
                    SentencesDone(deck, deck.bank, size.height.value - 140 - (if (countUnder) 18 else 0) - (if (showWeek(size.height.value, false)) 72 else 0), size.width.value - 50)
                } else if (card == null) {
                    val more = learned < deck.cards.size
                    val next = Srs.nextDue(context, deck)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (more) "Done for today ✓" else "All learned ✓", style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Accent))
                        if (more) Text("Tap to learn ${deck.newPerDay} more", style = TextStyle(fontSize = 14.sp, color = Soft))
                        if (next != null) Text(
                            "Next review " + if (next == Stats.today().plusDays(1)) "tomorrow" else next.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")),
                            style = TextStyle(fontSize = 14.sp, color = Soft),
                        )
                    }
                } else {
                    val rich = shown && (card.rich || sentence != null)
                    val cardH = size.height.value - 140 - (if (countUnder) 18 else 0) - (if (showWeek(size.height.value, rich)) 72 else 0)
                    if (intro != null) { IntroCard(intro, cardH, size.width.value - 50, fontScale); return@Box }
                    if (sentence != null) { SentenceCard(sentence, shown, cardH, size.width.value - 50, fontScale); return@Box }
                    // Too low for the card and its answer together: the answer takes the card's place.
                    if (shown && cardH < 60 && card.note.isNotEmpty()) {
                        Text(card.note, style = TextStyle(fontSize = 14.sp, color = Ink, textAlign = TextAlign.Center), maxLines = 2)
                        return@Box
                    }
                    if (rich) {
                        KanjiAnswer(card, cardH, size.width.value - 50, fontScale, isWord = deck.name == CardStore.WORDS)
                        return@Box
                    }
                    // On a tall widget the reading and the note grow too.
                    val k = if (small) 1f else when { cardH > 340 -> 1.6f; cardH > 240 -> 1.3f; else -> 1f }
                    val big = fit(card.front, when {
                        cardH > 340 -> 120
                        cardH > 220 -> 84
                        cardH > 150 -> 64
                        cardH > 100 -> 48
                        cardH > 60 -> 36
                        else -> 24
                    }, size.width.value - 50, fontScale)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(card.front, style = TextStyle(fontSize = big.sp, color = Ink, textAlign = TextAlign.Center), maxLines = 1)
                        Text(
                            if (shown) card.reading else "?",
                            style = TextStyle(fontSize = (20 * k).sp, fontWeight = FontWeight.Bold, color = if (shown) Ink else Soft, textAlign = TextAlign.Center),
                            maxLines = 2,
                        )
                        if (shown && !small && card.note.isNotEmpty()) {
                            Text(card.note, style = TextStyle(fontSize = (14 * k).sp, color = Soft, textAlign = TextAlign.Center), maxLines = 3)
                        }
                    }
                }
            }
            Spacer(GlanceModifier.height(8.dp))

            // The week: answers per day for the last 7 days, today lit. Only on a tall widget.
            if (showWeek(size.height.value, shown && card != null && (card.rich || sentence != null))) {
                WeekTracker(p[StatsRevKey] ?: 0)
                Spacer(GlanceModifier.height(8.dp))
            }

            // Buttons: speak, then Show or Again / Got it.
            if (card != null && intro != null) {
                pill("Start", true, GlanceModifier.fillMaxWidth().height(if (small) 38.dp else 44.dp), actionRunCallback<IntroAction>())
            } else if (card != null) {
                val h = if (small) 38.dp else 44.dp
                // A sentence is quiet until it's shown, because hearing it gives the answer away.
                val quiet = sentence != null && !shown
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        GlanceModifier.size(h).cornerRadius(22.dp).background(BoxFill)
                            .clickable(if (quiet) actionRunCallback<QuietAction>() else actionRunCallback<SpeakAction>(
                                actionParametersOf(SpeakParam to (sentence?.text ?: card.speak), SpeakDeckParam to deck.name, SpeakFrontParam to card.front),
                            )),
                        contentAlignment = Alignment.Center,
                    ) { Text(if (quiet) "🔇" else "🔊", style = TextStyle(fontSize = 18.sp)) }
                    Spacer(GlanceModifier.width(8.dp))
                    // The difficult mark. A narrow answer side has no room for it; tapping the card goes back to it.
                    val mark = Srs.difficult(context, deck, card)
                    val wideMark = rowW >= 330 * fontScale
                    if (!shown || rowW >= 220 * fontScale) {
                        val count = mark?.let { "${it.right}/${it.need}" }
                        val level = Srs.level(context, deck, card)
                        val label = if (count != null && level > 0) "Level $level · $count" else listOfNotNull("Difficult", count).joinToString(" ")
                        Box(
                            GlanceModifier.width(if (wideMark) (122 * fontScale).dp else h).height(h).cornerRadius(22.dp).background(if (mark != null) Accent else BoxFill)
                                .clickable(actionRunCallback<DifficultAction>(
                                    actionParametersOf(SpeakDeckParam to deck.name, SpeakFrontParam to card.front, DifficultParam to (mark == null)),
                                )),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (wideMark) label else count ?: "🚩", maxLines = 1,
                                style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (mark != null) OnAccent else Ink),
                            )
                        }
                        Spacer(GlanceModifier.width(8.dp))
                    }
                    if (!shown) {
                        pill("Show", true, GlanceModifier.defaultWeight().height(h), actionRunCallback<FlipAction>())
                    } else {
                        pill("Again", false, GlanceModifier.defaultWeight().height(h), actionRunCallback<AgainAction>())
                        Spacer(GlanceModifier.width(8.dp))
                        pill("Got it", true, GlanceModifier.defaultWeight().height(h), actionRunCallback<GotAction>())
                    }
                }
            }
        }
    }

    /** The week tracker only on a tall widget, and not while a kanji's full answer needs the room. */
    private fun showWeek(height: Float, richAnswer: Boolean) = height >= 330 && !richAnswer

    /** The biggest size, up to [max], at which [text] fits on one line. A kanji always gets [max]. */
    private fun fit(text: String, max: Int, width: Float, fontScale: Float) =
        if (text.length < 2) max else minOf(max, (width * 0.95f / text.length / fontScale).toInt())

    /** How wide [text] is next to one Japanese letter. English letters are about half as wide. */
    private fun wide(text: String, fontScale: Float) = text.sumOf { if (it > '\u2E80') 1.0 else 0.56 }.toFloat().coerceAtLeast(0.5f) * fontScale

    /** [base] grown by [k], but no wider than the card and never under [base]. */
    private fun line(text: String, base: Float, k: Float, width: Float, fontScale: Float) =
        minOf(base * k, width * 0.96f / wide(text, fontScale)).coerceAtLeast(base)

    /** Lines that [text] takes at [size]. Words don't fill a line to its end, so it counts on a little less width. */
    private fun lines(text: String, size: Float, width: Float, fontScale: Float) =
        wide(text, fontScale).let { if (it * size <= width * 0.96f) 1 else kotlin.math.ceil(it * size / (width * 0.88f)).toInt().coerceAtLeast(2) }

    /** The biggest factor, from 1 to 2, at which [heightAt] still fits in [room]. */
    private fun grow(room: Float, heightAt: (Float) -> Float): Float {
        var k = 2f
        while (k > 1f && heightAt(k) > room) k -= 0.05f
        return maxOf(1f, k)
    }

    /**
     * The answer side of a kanji or a word: the kanji, romaji and meaning, a line per reading saying when it's used,
     * the parts it's built from, and a memory hint. On a small widget the hint goes first, then the
     * reading lines, then the parts. A word keeps its sentence longest, then its forms, then its kanji.
     */
    @Composable
    private fun KanjiAnswer(card: Card, height: Float, width: Float, fontScale: Float, isWord: Boolean) {
        var room = height - 16 - 22 // padding and the romaji line
        val big = fit(card.front, if (isWord) when { room > 200 -> 40; room > 120 -> 32; else -> 24 } else when { room > 260 -> 64; room > 200 -> 52; room > 150 -> 44; else -> 34 }, width, fontScale)
        room -= big * 1.3f
        val partsH = if (card.parts.isEmpty()) 0f else 40f
        val usesH = if (card.uses.isEmpty()) 0f else card.uses.size * 22f + 6
        // Japanese letters are about twice as wide as English ones; a long hint takes two lines.
        val hintW = card.hint.sumOf { if (it > '\u2E80') 12.0 else 5.7 } * fontScale
        val hintH = if (card.hint.isEmpty()) 0f else if (hintW > width) 38f else 22f
        fun take(h: Float) = (h > 0 && room >= h).also { if (it) room -= h }
        val withParts: Boolean; val withUses: Boolean; val withHint: Boolean
        if (isWord) { withHint = take(hintH); withUses = take(usesH); withParts = take(partsH) }
        else { withParts = take(partsH); withUses = take(usesH); withHint = take(hintH) }
        val narrow = width < 260

        // Whatever is shown grows to fill the card, up to twice the size, each line no wider than the card.
        val usesText = card.uses.map { u -> (if (narrow) "" else u.whenUsed + ": ") + listOf(u.example, u.gloss).filter { it.isNotEmpty() }.joinToString(" ") }
        val usesWide = card.uses.indices.maxOfOrNull { wide(card.uses[it].reading, fontScale) * 15 + wide(usesText[it], fontScale) * 12 + 6 } ?: 1f
        // On a tall card a form can take two lines: the form and when it's used, then the example and its meaning.
        val usesExample = card.uses.map { u -> listOf(u.example, u.gloss).filter { it.isNotEmpty() }.joinToString(" ") }
        val stackedWide = card.uses.indices.maxOfOrNull { maxOf(wide(card.uses[it].reading, fontScale) * 15 + wide(card.uses[it].whenUsed, fontScale) * 12 + 6, wide(usesExample[it], fontScale) * 12) } ?: 1f
        val showNames = !narrow || card.parts.size <= 2
        val partsWide = card.parts.sumOf { (wide(it.char, fontScale) * 17 + (if (showNames) wide(it.name, fontScale) * 12 + 3 else 0f) + 24).toDouble() }.toFloat().coerceAtLeast(1f)
        // A word's sentence and its English get a line each once there's room.
        val cut = card.hint.indices.firstOrNull { it > 0 && card.hint[it] == ' ' && card.hint[it - 1] > '\u2E80' }
        fun hints(k: Float) = if (isWord && cut != null && k >= 1.2f) listOf(card.hint.take(cut), card.hint.drop(cut + 1)) else listOf(card.hint)
        fun bigAt(k: Float) = fit(card.front, (big * k).toInt(), width, fontScale)
        fun noteAt(k: Float) = line(card.note, 13f, k, width, fontScale)
        fun usesAt(k: Float, stacked: Boolean) = minOf(k, width * 0.96f / (if (stacked) stackedWide else usesWide)).coerceAtLeast(1f)
        fun partsAt(k: Float) = minOf(k, width * 0.96f / partsWide).coerceAtLeast(1f)
        fun hintAt(k: Float) = 12f * k
        fun hintLines(s: String, k: Float) = lines(s, hintAt(k), width, fontScale)
        fun factor(stacked: Boolean) = grow(height - 16) { k ->
            fontScale * (bigAt(k) * 1.35f + noteAt(k) * 1.45f +
                (if (withUses) card.uses.size * (if (stacked) 27 else 15) * usesAt(k, stacked) * 1.45f else 0f) +
                (if (withParts) 17 * partsAt(k) * 1.45f else 0f) +
                (if (withHint) hints(k).sumOf { (hintLines(it, k) * hintAt(k) * 1.45f).toDouble() }.toFloat() else 0f)) + 22 * k + (if (stacked) card.uses.size * 6 else 0)
        }
        val stacked = withUses && usesAt(factor(true), true) > usesAt(factor(false), false) * 1.15f
        val k = factor(stacked)
        val ku = usesAt(k, stacked); val kp = partsAt(k)

        // Lists sit in columns of their own: Glance drops everything after a column's tenth child.
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(card.front, style = TextStyle(fontSize = bigAt(k).sp, color = Ink, textAlign = TextAlign.Center), maxLines = 1)
            Text(card.note, style = TextStyle(fontSize = noteAt(k).sp, color = Soft, textAlign = TextAlign.Center), maxLines = 1)
            if (withUses) Column(GlanceModifier.padding(top = (6 * k).dp), horizontalAlignment = Alignment.CenterHorizontally) {
                card.uses.forEachIndexed { i, u -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(u.reading, style = TextStyle(fontSize = (15 * ku).sp, fontWeight = FontWeight.Bold, color = Ink), maxLines = 1)
                        Spacer(GlanceModifier.width(6.dp))
                        Text(if (stacked) u.whenUsed else usesText[i], style = TextStyle(fontSize = (12 * ku).sp, color = Soft), maxLines = 1)
                    }
                    if (stacked) Text(usesExample[i], style = TextStyle(fontSize = (12 * ku).sp, color = Ink), maxLines = 1, modifier = GlanceModifier.padding(bottom = 6.dp))
                } }
            }
            if (withParts) {
                Spacer(GlanceModifier.height((6 * k).dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    card.parts.forEachIndexed { i, part ->
                        if (i > 0) Text(" + ", style = TextStyle(fontSize = (12 * kp).sp, color = Soft))
                        Row(
                            GlanceModifier.background(Ground).cornerRadius(10.dp).padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(part.char, style = TextStyle(fontSize = (17 * kp).sp, color = Ink))
                            if (showNames) {
                                Spacer(GlanceModifier.width(3.dp))
                                Text(part.name, style = TextStyle(fontSize = (12 * kp).sp, color = Ink), maxLines = 1)
                            }
                        }
                    }
                }
            }
            if (withHint) Column(GlanceModifier.padding(top = (4 * k).dp), horizontalAlignment = Alignment.CenterHorizontally) {
                hints(k).forEach {
                    Text(it, style = TextStyle(fontSize = hintAt(k).sp, fontStyle = if (isWord) FontStyle.Normal else FontStyle.Italic, color = if (isWord) Ink else Soft, textAlign = TextAlign.Center), maxLines = maxOf(2, hintLines(it, k)))
                }
            }
        }
    }

    /** A sentence with a gap, the verb and the meaning to say. The answer side fills the gap. */
    @Composable
    private fun SentenceCard(s: Sentence, shown: Boolean, height: Float, width: Float, fontScale: Float) {
        var room = height - 8
        val low = height < 60
        val middle = if (shown) s.answer else "＿＿＿"
        // The smallest widget has no room for all of "eat breakfast, and then…"; the sentence itself says the rest.
        val main = if (shown) s.english else if (low && s.cue.endsWith("and then…")) s.cue.substringBefore("→") + "→ and then…" else s.cue
        val most = when { room > 150 -> 32; room > 100 -> 26; room > 60 -> 20; else -> 14 }
        val whole = fit(s.pre + middle + s.post, most, width, fontScale)
        // A long ending ("、会社に行く。") goes on a second line when one line would be small. The comma stays on the first.
        val split = s.post.length > 4 && (whole < 20 || height > 200) && !low
        val first = if (split) s.post.take(1) else s.post
        val big = if (split) fit(s.pre + middle + first, if (room < 130) minOf(most, 17) else most, width, fontScale) else whole
        room -= big * 1.4f * fontScale * (if (split) 2 else 1)
        // English letters are about half as wide as Japanese ones.
        val mainWide = main.sumOf { if (it > '\u2E80') 1.0 else 0.56 }.toFloat() * fontScale
        val mainMost = if (low) 12 else if (shown) 15 else 18
        val mainSize = (width / mainWide).toInt().coerceIn(if (low) 9 else 13, mainMost)
        val mainLines = if (!low && mainWide * mainSize > width) 2 else 1
        fun take(sp: Int, lines: Int = 1) = (room >= sp * 1.5f * fontScale * lines).also { if (it) room -= sp * 1.5f * fontScale * lines }
        take(mainSize, mainLines)
        val withKana = !low && take(13)
        val withWhy = !low && shown && take(13)
        // On a taller card everything grows to fill it, as on the word cards.
        val longest = s.pre + middle + first
        fun bigAt(k: Float) = maxOf(big, fit(if (split && s.post.length > longest.length) s.post else longest, (big * k).toInt(), width, fontScale))
        val oneLine = width * 0.96f / mainWide
        fun mainTwo(k: Float) = mainLines == 2 || (k > 1f && oneLine < mainSize * k * 0.75f)
        fun mainAt(k: Float) = if (mainTwo(k)) mainSize * k else minOf(mainSize * k, oneLine).coerceAtLeast(mainSize.toFloat())
        fun small(text: String, k: Float) = line(text, 13f, k, width, fontScale)
        val second = if (shown) s.kana else s.help
        val k = if (low) 1f else grow(height - 16) { k ->
            fontScale * (bigAt(k) * 1.4f * (if (split) 2 else 1) + mainAt(k) * 1.45f * (if (mainTwo(k)) lines(main, mainAt(k), width, fontScale) else 1) +
                (if (withKana) small(second, k) * 1.45f else 0f) + (if (withWhy) small(s.why, k) * 1.45f else 0f)) + 24 * (k - 1)
        }
        val gap = (8 * (k - 1)).dp
        val bold = TextStyle(fontSize = bigAt(k).sp, fontWeight = FontWeight.Bold, color = Ink)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row {
                Text(s.pre, style = bold, maxLines = 1)
                Text(middle, style = TextStyle(fontSize = bigAt(k).sp, fontWeight = FontWeight.Bold, color = Accent), maxLines = 1)
                Text(first, style = bold, maxLines = 1)
            }
            if (split) Text(s.post.drop(1), style = bold, maxLines = 1)
            if (shown && withKana) Text(s.kana, style = TextStyle(fontSize = small(s.kana, k).sp, color = Soft, textAlign = TextAlign.Center), maxLines = 1)
            Spacer(GlanceModifier.height(gap))
            Text(main, style = TextStyle(fontSize = mainAt(k).sp, fontWeight = FontWeight.Bold, color = Ink, textAlign = TextAlign.Center), maxLines = if (mainTwo(k)) 3 else 1)
            Spacer(GlanceModifier.height(gap))
            if (!shown && withKana) Text(s.help, style = TextStyle(fontSize = small(s.help, k).sp, color = Soft, textAlign = TextAlign.Center), maxLines = 1)
            if (withWhy) Text(s.why, style = TextStyle(fontSize = small(s.why, k).sp, color = Soft, textAlign = TextAlign.Center), maxLines = 1)
        }
    }

    /** What a form is and how it's made, before its first card. */
    @Composable
    private fun IntroCard(intro: Intro, height: Float, width: Float, fontScale: Float) {
        val title = if (height < 60) 12f else 16f
        val example = if (height < 60) 14 else if (height < 110) 20 else 26
        val withLines = height >= 100 * fontScale
        fun exampleAt(k: Float) = fit(intro.example, (example * k).toInt(), width, fontScale)
        val k = if (!withLines) 1f else grow(height - 16) { k ->
            fontScale * (line(intro.title, title, k, width, fontScale) * 1.45f + exampleAt(k) * 1.4f + intro.lines.sumOf { (lines(it, 13 * k, width, fontScale) * 13 * k * 1.45f).toDouble() }.toFloat()) + 12 * k
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(intro.title, style = TextStyle(fontSize = line(intro.title, title, k, width, fontScale).sp, fontWeight = FontWeight.Bold, color = Accent, textAlign = TextAlign.Center), maxLines = 1)
            Text(intro.example, style = TextStyle(fontSize = exampleAt(k).sp, fontWeight = FontWeight.Bold, color = Ink), maxLines = 1)
            if (withLines) intro.lines.forEach {
                Spacer(GlanceModifier.height((4 * k).dp))
                Text(it, style = TextStyle(fontSize = (13 * k).sp, color = Soft, textAlign = TextAlign.Center), maxLines = 3)
            }
        }
    }

    /** No sentences now: how to open the tab, or the day's end with this week's results by form. */
    @Composable
    private fun SentencesDone(deck: Deck, bank: Bank, height: Float, width: Float) {
        val context = LocalContext.current
        val k = if (height > 250 && width > 280) 1.35f else 1f
        val title = TextStyle(fontSize = (if (height < 60 || width < 160) 15f else 20 * k).sp, fontWeight = FontWeight.Bold, color = Accent, textAlign = TextAlign.Center)
        val soft = TextStyle(fontSize = (13 * k).sp, color = Soft, textAlign = TextAlign.Center)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (Sentences.locked(context, bank)) {
                Text("Study ${Sentences.VERBS_NEEDED} verbs in 語 first", style = title, maxLines = 2)
                Text("${Sentences.verbsMet(context, bank)} of ${Sentences.VERBS_NEEDED} so far. Tap to open 語", style = soft, maxLines = 2)
                return@Column
            }
            Text("Done for today ✓", style = title, maxLines = 1)
            if (Srs.moreSentences(context, deck)) Text("Tap for ${deck.newPerDay} more", style = soft, maxLines = 1)
            val results = Stats.formResults(context, deck)
            val rows = ((height - 90 * k) / (20 * k)).toInt().coerceIn(0, 5)
            if (rows < 2 || width < 200) return@Column
            Spacer(GlanceModifier.height(6.dp))
            // The weakest forms are the ones worth seeing, so they stay when there isn't room for all.
            Column { results.forms.takeLast(rows).forEach { (form, percent) -> FormBar(form, percent, width, k) } }
            results.weakest?.let { Text("Work on: $it", style = TextStyle(fontSize = (13 * k).sp, color = Ink), maxLines = 1) }
        }
    }

    @Composable
    private fun FormBar(form: String, percent: Int, width: Float, k: Float) {
        val color = if (percent < 70) Accent else Soft
        val full = width - 190 * k
        Row(GlanceModifier.height((20 * k).dp), verticalAlignment = Alignment.CenterVertically) {
            Text(form, style = TextStyle(fontSize = (12 * k).sp, color = color), maxLines = 1, modifier = GlanceModifier.width((140 * k).dp))
            if (full > 20) Box(GlanceModifier.width(full.dp)) {
                Box(GlanceModifier.width(maxOf(4f, full * percent / 100).dp).height((10 * k).dp).cornerRadius(5.dp).background(color)) {}
            }
            Text(" $percent%", style = TextStyle(fontSize = (12 * k).sp, color = color), maxLines = 1)
        }
    }

    @Composable
    private fun WeekTracker(@Suppress("UNUSED_PARAMETER") statsRev: Int) {
        val days = Stats.lastDays(LocalContext.current, 7)
        val most = maxOf(1, days.maxOf { it.second })
        val today = days.last().second
        Column(GlanceModifier.fillMaxWidth()) {
            Row(GlanceModifier.fillMaxWidth()) {
                Text("This week", style = TextStyle(fontSize = 13.sp, color = Soft), modifier = GlanceModifier.defaultWeight())
                Text("$today today · ${days.sumOf { it.second }} in 7 days", style = TextStyle(fontSize = 13.sp, color = Ink))
            }
            Spacer(GlanceModifier.height(4.dp))
            Row(GlanceModifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.Bottom) {
                days.forEachIndexed { i, (day, n) ->
                    Column(GlanceModifier.defaultWeight().fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.Bottom) {
                        val h = if (n == 0) 3 else maxOf(4, n * 24 / most)
                        Box(
                            GlanceModifier.width(14.dp).height(h.dp).cornerRadius(4.dp)
                                .background(if (i == days.size - 1) Accent else if (n > 0) Soft else Track),
                        ) {}
                        Text(day.dayOfWeek.getDisplayName(DayStyle.NARROW, Locale.getDefault()), style = TextStyle(fontSize = 11.sp, color = Soft))
                    }
                }
            }
        }
    }

    @Composable
    private fun pill(text: String, main: Boolean, m: GlanceModifier, action: androidx.glance.action.Action) {
        Box(
            m.cornerRadius(22.dp).background(if (main) Accent else BoxFill).clickable(action),
            contentAlignment = Alignment.Center,
        ) { Text(text, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (main) OnAccent else Ink)) }
    }
}

class KanaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = KanaWidget()
}

/** Redraws every widget after the decks changed. Changing its state is what makes a widget that is still running redraw. */
suspend fun redrawAll(context: Context) {
    for (id in GlanceAppWidgetManager(context).getGlanceIds(KanaWidget::class.java)) change(context, id) { p, decks ->
        if ((p[DeckKey] ?: 0) >= decks.size) p[DeckKey] = 0
        p[ShownKey] = false; p[StatsRevKey] = (p[StatsRevKey] ?: 0) + 1
    }
}

/** Changes this widget's saved state, then redraws it. */
private suspend fun change(context: Context, id: GlanceId, block: (MutablePreferences, List<Deck>) -> Unit) {
    val decks = CardStore.decks(context)
    updateAppWidgetState(context, id) { p -> block(p, decks) }
    KanaWidget().update(context, id)
}

private fun MutablePreferences.deckIndex(decks: List<Deck>) = (this[DeckKey] ?: 0).coerceIn(0, decks.size - 1)

/** What to say by itself now: the word on a kanji or word card whose answer is showing, or null. */
internal fun autoplayText(context: Context, p: Preferences, decks: List<Deck>): String? {
    if (p[ShownKey] != true || !Speaker.autoplays(context)) return null
    val d = (p[DeckKey] ?: 0).coerceIn(0, decks.size - 1)
    val deck = decks[d]
    if (!deck.name.startsWith("Kanji") && deck.name != CardStore.WORDS) return null
    return queueOf(context, p, d, deck).firstOrNull()?.let { deck.cards[it].speak }
}

class FlipAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        var say: String? = null
        change(context, glanceId) { p, decks -> p[ShownKey] = !(p[ShownKey] ?: false); say = autoplayText(context, p, decks) }
        say?.let { Speaker.autoplay(context, it) } ?: Speaker.stopAutoplay()
    }
}

/** Got it (right) or Again (wrong): moves the deck on and writes the answer to stats.json. */
private suspend fun answer(context: Context, id: GlanceId, right: Boolean) {
    Speaker.stopAutoplay() // The last word shouldn't sound like the next card's answer.
    var answered: Triple<Deck, Card, Long?>? = null
    change(context, id) { p, decks ->
        val d = p.deckIndex(decks)
        val deck = decks[d]
        val q = queueOf(context, p, d, deck)
        if (q.isEmpty()) return@change
        val now = System.currentTimeMillis()
        val since = p[CardSinceKey]
        answered = Triple(deck, deck.cards[q[0]], since?.let { now - it })
        val c = q.removeAt(0)
        if (!right) q.add(minOf(3, q.size), c)
        // A difficult card comes round again today until it has been right often enough.
        else if (!Srs.passesNext(context, deck, deck.cards[c])) q.add(minOf(5, q.size), c)
        p.setQueue(d, q); p[ShownKey] = false; p[CardSinceKey] = now
    }
    val done = answered ?: return
    Srs.answer(context, done.first, done.second, right)
    Stats.record(context, done.first, done.second, right, done.third, Srs.learned(context, done.first))
    // Redraw once more so the week tracker shows this answer too.
    change(context, id) { p, _ -> p[StatsRevKey] = (p[StatsRevKey] ?: 0) + 1 }
}

class GotAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        answer(context, glanceId, right = true)
}

class AgainAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        answer(context, glanceId, right = false)
}

/** Marks the card difficult, or takes the mark off. The card stays where it is. */
class DifficultAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val deck = CardStore.decks(context).firstOrNull { it.name == parameters[SpeakDeckParam] } ?: return
        val card = deck.cards.firstOrNull { it.front == parameters[SpeakFrontParam] } ?: return
        Srs.setDifficult(context, deck, card, parameters[DifficultParam] ?: return)
        // Changing the state is what makes the widget redraw.
        change(context, glanceId) { p, _ -> p[StatsRevKey] = (p[StatsRevKey] ?: 0) + 1 }
    }
}

class DeckAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        Speaker.stopAutoplay()
        change(context, glanceId) { p, decks ->
            p[DeckKey] = (parameters[DeckParam] ?: 0).coerceIn(0, decks.size - 1); p[ShownKey] = false
            p[CardSinceKey] = System.currentTimeMillis()
        }
    }
}

class RestartAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        change(context, glanceId) { p, decks ->
            // "Learn more": another batch of new cards today.
            val d = p.deckIndex(decks)
            val bank = decks[d].bank
            if (bank != null && Sentences.locked(context, bank)) {
                p[DeckKey] = decks.indexOfFirst { it.name == CardStore.WORDS }; p[ShownKey] = false
                p[CardSinceKey] = System.currentTimeMillis()
                return@change
            }
            if (bank != null && !Srs.moreSentences(context, decks[d])) return@change
            Srs.learnMore(context, decks[d])
            p.setQueue(d, Srs.todaysQueue(context, decks[d], d)); p[ShownKey] = false
            p[CardSinceKey] = System.currentTimeMillis()
        }
}

/** The explanation of a new form has been read: on to its first card. */
class IntroAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        change(context, glanceId) { p, decks ->
            val d = p.deckIndex(decks)
            if (decks[d].bank != null) queueOf(context, p, d, decks[d]).firstOrNull()?.let { Sentences.introRead(context, decks[d], decks[d].cards[it]) }
            p[ShownKey] = false; p[CardSinceKey] = System.currentTimeMillis()
        }
}

class QuietAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(context, "Tap Show first, then you can hear it", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

class SpeakAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val text = parameters[SpeakParam] ?: return
        Speaker.stopAutoplay()
        Speaker.say(context, text)
        val deck = parameters[SpeakDeckParam]
        val front = parameters[SpeakFrontParam]
        if (deck != null && front != null) Stats.heard(context, deck, front)
    }
}
