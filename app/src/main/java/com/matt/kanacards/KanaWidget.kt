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
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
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
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlin.random.Random

// The same olive and lime look as the Claude Kana widget.
private val Ground = ColorProvider(Color(0xFF4C5A16))
private val BoxFill = ColorProvider(Color(0xFF3B4611))
private val Ink = ColorProvider(Color(0xFFFFFFFF))
private val Soft = ColorProvider(Color(0xFFCBCFBB))
private val Accent = ColorProvider(Color(0xFFE4F2A0))
private val OnAccent = ColorProvider(Color(0xFF2B340B))

private val DeckKey = intPreferencesKey("deck")
private val ShownKey = booleanPreferencesKey("shown")
private fun queueKey(d: Int) = stringPreferencesKey("queue$d")

private val DeckParam = ActionParameters.Key<Int>("deck")
private val SpeakParam = ActionParameters.Key<String>("speak")

/** The order still to go through in a deck: card numbers, front of the line first. */
private fun queueOf(p: Preferences, d: Int, size: Int): MutableList<Int> {
    val saved = p[queueKey(d)] ?: return (0 until size).shuffled(Random(7919 * (d + 1))).toMutableList()
    if (saved.isEmpty()) return mutableListOf()
    return saved.split(",").mapNotNull { it.toIntOrNull() }.filter { it in 0 until size }.toMutableList()
}

private fun MutablePreferences.setQueue(d: Int, q: List<Int>) { this[queueKey(d)] = q.joinToString(",") }

class KanaWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val decks = CardStore.decks(context)
        provideContent { Content(decks) }
    }

    @Composable
    private fun Content(decks: List<Deck>) {
        val p = currentState<Preferences>()
        val size = LocalSize.current
        val d = (p[DeckKey] ?: 0).coerceIn(0, decks.size - 1)
        val deck = decks[d]
        val q = queueOf(p, d, deck.cards.size)
        val card = q.firstOrNull()?.let { deck.cards[it] }
        val shown = (p[ShownKey] ?: false) && card != null
        val known = deck.cards.size - q.size
        val small = size.width < 200.dp || size.height < 200.dp

        Column(
            GlanceModifier.fillMaxSize().background(Ground).cornerRadius(24.dp).padding(if (small) 10.dp else 14.dp),
        ) {
            // Deck buttons and the count of known cards.
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                decks.forEachIndexed { i, dk ->
                    val on = i == d
                    Box(
                        GlanceModifier.size(if (small) 34.dp else 40.dp).cornerRadius(12.dp)
                            .background(if (on) Accent else BoxFill)
                            .clickable(actionRunCallback<DeckAction>(actionParametersOf(DeckParam to i))),
                        contentAlignment = Alignment.Center,
                    ) { Text(dk.key, style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (on) OnAccent else Ink)) }
                    Spacer(GlanceModifier.width(6.dp))
                }
                Spacer(GlanceModifier.defaultWeight())
                Text("$known/${deck.cards.size}", style = TextStyle(fontSize = 14.sp, color = Soft))
            }
            Spacer(GlanceModifier.height(8.dp))

            // The card.
            Box(
                GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(16.dp).background(BoxFill).padding(8.dp)
                    .clickable(if (card == null) actionRunCallback<RestartAction>() else actionRunCallback<FlipAction>()),
                contentAlignment = Alignment.Center,
            ) {
                if (card == null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("All known!", style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Accent))
                        Text("Tap for a new round", style = TextStyle(fontSize = 14.sp, color = Soft))
                    }
                } else {
                    val cardH = size.height.value - 140
                    val big = when {
                        cardH > 220 -> 84
                        cardH > 150 -> 64
                        cardH > 90 -> 48
                        else -> 34
                    }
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

            // Buttons: speak, then Show or Again / Got it.
            if (card != null) {
                val h = if (small) 38.dp else 44.dp
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        GlanceModifier.size(h).cornerRadius(22.dp).background(BoxFill)
                            .clickable(actionRunCallback<SpeakAction>(actionParametersOf(SpeakParam to card.speak))),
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

class GotAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        change(context, glanceId) { p, decks ->
            val d = p.deckIndex(decks)
            val q = queueOf(p, d, decks[d].cards.size)
            if (q.isNotEmpty()) q.removeAt(0)
            p.setQueue(d, q); p[ShownKey] = false
        }
}

class AgainAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        change(context, glanceId) { p, decks ->
            val d = p.deckIndex(decks)
            val q = queueOf(p, d, decks[d].cards.size)
            if (q.isNotEmpty()) { val c = q.removeAt(0); q.add(minOf(3, q.size), c) }
            p.setQueue(d, q); p[ShownKey] = false
        }
}

class DeckAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        change(context, glanceId) { p, decks ->
            p[DeckKey] = (parameters[DeckParam] ?: 0).coerceIn(0, decks.size - 1); p[ShownKey] = false
        }
}

class RestartAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        change(context, glanceId) { p, decks ->
            val d = p.deckIndex(decks)
            p.setQueue(d, (0 until decks[d].cards.size).shuffled()); p[ShownKey] = false
        }
}

class SpeakAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        parameters[SpeakParam]?.let { Speaker.say(context, it) }
    }
}
