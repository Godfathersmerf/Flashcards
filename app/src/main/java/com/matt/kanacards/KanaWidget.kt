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
        val learned = Srs.learned(context, deck)
        val small = size.width < 200.dp || size.height < 200.dp
        val fontScale = context.resources.configuration.fontScale
        // The deck buttons shrink to fit. If that leaves no room for the count beside them, it goes under them.
        val rowW = size.width.value - (if (small) 20 else 28)
        val gap = if (rowW < 230) 4 else 6
        val tab = minOf(if (small) 34f else 40f, rowW / decks.size - gap)
        val countText = (if (q.isNotEmpty() && !small) "${q.size} left · " else "") + "$learned/${deck.cards.size}"
        val countBeside = rowW - decks.size * (tab + gap) >= countText.length * 7.5f * fontScale
        val countUnder = !countBeside && !small

        Column(
            GlanceModifier.fillMaxSize().background(Ground).cornerRadius(24.dp).padding(if (small) 10.dp else 14.dp),
        ) {
            // Deck buttons and the count of known cards.
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                decks.forEachIndexed { i, dk ->
                    val on = i == d
                    Box(
                        GlanceModifier.width(tab.dp).height(if (small) 34.dp else 40.dp).cornerRadius(12.dp)
                            .background(if (on) Accent else BoxFill)
                            .clickable(actionRunCallback<DeckAction>(actionParametersOf(DeckParam to i))),
                        contentAlignment = Alignment.Center,
                    ) { Text(dk.key, maxLines = 1, style = TextStyle(fontSize = (if (tab < 32) 13 else 16).sp, fontWeight = FontWeight.Bold, color = if (on) OnAccent else Ink)) }
                    Spacer(GlanceModifier.width(gap.dp))
                }
                Spacer(GlanceModifier.defaultWeight())
                if (countBeside) Text(countText, style = TextStyle(fontSize = 14.sp, color = Soft), maxLines = 1)
            }
            if (countUnder) Text(countText, style = TextStyle(fontSize = 13.sp, color = Soft), maxLines = 1)
            Spacer(GlanceModifier.height(8.dp))

            // The card.
            Box(
                GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(16.dp).background(BoxFill).padding(8.dp)
                    .clickable(if (card == null) actionRunCallback<RestartAction>() else actionRunCallback<FlipAction>()),
                contentAlignment = Alignment.Center,
            ) {
                if (card == null) {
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
                    val rich = shown && card.rich
                    val cardH = size.height.value - 140 - (if (countUnder) 18 else 0) - (if (showWeek(size.height.value, rich)) 72 else 0)
                    // Too low for the card and its answer together: the answer takes the card's place.
                    if (shown && cardH < 60 && card.note.isNotEmpty()) {
                        Text(card.note, style = TextStyle(fontSize = 14.sp, color = Ink, textAlign = TextAlign.Center), maxLines = 2)
                        return@Box
                    }
                    if (rich) {
                        KanjiAnswer(card, cardH, size.width.value - 50, fontScale, isWord = deck.name == CardStore.WORDS)
                        return@Box
                    }
                    val big = fit(card.front, when {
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
                            style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (shown) Ink else Soft, textAlign = TextAlign.Center),
                            maxLines = 2,
                        )
                        if (shown && !small && card.note.isNotEmpty()) {
                            Text(card.note, style = TextStyle(fontSize = 14.sp, color = Soft, textAlign = TextAlign.Center), maxLines = 2)
                        }
                    }
                }
            }
            Spacer(GlanceModifier.height(8.dp))

            // The week: answers per day for the last 7 days, today lit. Only on a tall widget.
            if (showWeek(size.height.value, shown && card != null && card.rich)) {
                WeekTracker(p[StatsRevKey] ?: 0)
                Spacer(GlanceModifier.height(8.dp))
            }

            // Buttons: speak, then Show or Again / Got it.
            if (card != null) {
                val h = if (small) 38.dp else 44.dp
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        GlanceModifier.size(h).cornerRadius(22.dp).background(BoxFill)
                            .clickable(actionRunCallback<SpeakAction>(
                                actionParametersOf(SpeakParam to card.speak, SpeakDeckParam to deck.name, SpeakFrontParam to card.front),
                            )),
                        contentAlignment = Alignment.Center,
                    ) { Text("🔊", style = TextStyle(fontSize = 18.sp)) }
                    Spacer(GlanceModifier.width(8.dp))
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

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(card.front, style = TextStyle(fontSize = big.sp, color = Ink, textAlign = TextAlign.Center), maxLines = 1)
            Text(card.note, style = TextStyle(fontSize = 13.sp, color = Soft, textAlign = TextAlign.Center), maxLines = 1)
            if (withUses) {
                Spacer(GlanceModifier.height(6.dp))
                card.uses.forEach { u ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(u.reading, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ink))
                        Spacer(GlanceModifier.width(6.dp))
                        Text(
                            (if (narrow) "" else u.whenUsed + ": ") + listOf(u.example, u.gloss).filter { it.isNotEmpty() }.joinToString(" "),
                            style = TextStyle(fontSize = 12.sp, color = Soft), maxLines = 1,
                        )
                    }
                }
            }
            if (withParts) {
                Spacer(GlanceModifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    card.parts.forEachIndexed { i, part ->
                        if (i > 0) Text(" + ", style = TextStyle(fontSize = 12.sp, color = Soft))
                        Row(
                            GlanceModifier.background(Ground).cornerRadius(10.dp).padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(part.char, style = TextStyle(fontSize = 17.sp, color = Ink))
                            if (!narrow || card.parts.size <= 2) {
                                Spacer(GlanceModifier.width(3.dp))
                                Text(part.name, style = TextStyle(fontSize = 12.sp, color = Ink), maxLines = 1)
                            }
                        }
                    }
                }
            }
            if (withHint) {
                Spacer(GlanceModifier.height(4.dp))
                Text(card.hint, style = TextStyle(fontSize = 12.sp, fontStyle = if (isWord) FontStyle.Normal else FontStyle.Italic, color = if (isWord) Ink else Soft, textAlign = TextAlign.Center), maxLines = 2)
            }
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

class FlipAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        change(context, glanceId) { p, _ -> p[ShownKey] = !(p[ShownKey] ?: false) }
}

/** Got it (right) or Again (wrong): moves the deck on and writes the answer to stats.json. */
private suspend fun answer(context: Context, id: GlanceId, right: Boolean) {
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

class DeckAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        change(context, glanceId) { p, decks ->
            p[DeckKey] = (parameters[DeckParam] ?: 0).coerceIn(0, decks.size - 1); p[ShownKey] = false
            p[CardSinceKey] = System.currentTimeMillis()
        }
}

class RestartAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        change(context, glanceId) { p, decks ->
            // "Learn more": another batch of new cards today.
            val d = p.deckIndex(decks)
            Srs.learnMore(context, decks[d])
            p.setQueue(d, Srs.todaysQueue(context, decks[d], d)); p[ShownKey] = false
            p[CardSinceKey] = System.currentTimeMillis()
        }
}

class SpeakAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val text = parameters[SpeakParam] ?: return
        Speaker.say(context, text)
        val deck = parameters[SpeakDeckParam]
        val front = parameters[SpeakFrontParam]
        if (deck != null && front != null) Stats.heard(context, deck, front)
    }
}
