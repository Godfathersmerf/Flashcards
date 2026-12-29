package com.matt.kanacards

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import kotlin.random.Random

/**
 * When each card comes back. A card you get right comes back after 1 day, then about 2.5 times
 * longer each time (1, 3, 8, 20 days...). A card you miss starts again at 1 day. New cards are
 * introduced in deck order, [NEW_PER_DAY] a day per deck unless the deck sets its own, and "Learn more" adds another batch.
 * Kept in srs.json, shared by every widget.
 */
object Srs {
    const val NEW_PER_DAY = 10
    private const val MAX_DAYS = 180

    private class Entry(var interval: Int, var due: LocalDate, var reps: Int, var lapses: Int)

    private var loaded: Context? = null
    private val cards = HashMap<String, Entry>()
    private var newDay = ""
    private val newDone = HashMap<String, Int>()
    private val extraNew = HashMap<String, Int>()

    private fun file(c: Context) = File(c.filesDir, "srs.json")
    fun key(deck: Deck, card: Card) = deck.name + "|" + card.front
    private fun today() = Stats.today()

    @Synchronized
    private fun ensure(c: Context) {
        if (loaded != null) return
        loaded = c.applicationContext
        val f = file(c)
        if (f.exists()) {
            runCatching {
                val o = JSONObject(f.readText())
                val cs = o.optJSONObject("cards") ?: JSONObject()
                for (k in cs.keys()) {
                    val e = cs.getJSONObject(k)
                    cards[k] = Entry(e.optInt("interval"), LocalDate.parse(e.getString("due")), e.optInt("reps"), e.optInt("lapses"))
                }
                newDay = o.optString("newDay")
                o.optJSONObject("newDone")?.let { n -> for (k in n.keys()) newDone[k] = n.getInt(k) }
                o.optJSONObject("extraNew")?.let { n -> for (k in n.keys()) extraNew[k] = n.getInt(k) }
            }
        } else {
            seedFromStats(c)
            save(c)
        }
    }

    /** First run after the update: cards you already got right count as learned, due over the next 3 days. */
    private fun seedFromStats(c: Context) {
        val stats = runCatching { JSONObject(Stats.file(c).readText()) }.getOrNull() ?: return
        val cs = stats.optJSONObject("cards") ?: return
        var i = 0
        for (k in cs.keys()) {
            if (cs.getJSONObject(k).optInt("correct") > 0 && k !in cards) {
                cards[k] = Entry(1, today().plusDays(1L + i++ % 3), 1, 0)
            }
        }
    }

    @Synchronized
    private fun save(c: Context) {
        val cs = JSONObject()
        for ((k, e) in cards) cs.put(k, JSONObject().put("interval", e.interval).put("due", e.due.toString()).put("reps", e.reps).put("lapses", e.lapses))
        val o = JSONObject().put("cards", cs).put("newDay", newDay)
            .put("newDone", JSONObject(newDone as Map<*, *>)).put("extraNew", JSONObject(extraNew as Map<*, *>))
            .put("about", "Each card: interval (days until it comes back), due date, reps (times got right in a row), lapses (times forgotten).")
        file(c).writeText(o.toString(1))
    }

    private fun rollDay() {
        val t = today().toString()
        if (newDay != t) { newDay = t; newDone.clear(); extraNew.clear() }
    }

    /** Cards from an older version of the widget that were already marked known. */
    @Synchronized
    fun seedLearned(c: Context, deck: Deck, indices: Collection<Int>) {
        ensure(c)
        var changed = false
        indices.forEachIndexed { i, idx ->
            val k = key(deck, deck.cards[idx])
            if (k !in cards) { cards[k] = Entry(1, today().plusDays(1L + i % 3), 1, 0); changed = true }
        }
        if (changed) save(c)
    }

    @Synchronized
    fun learned(c: Context, deck: Deck): Int {
        ensure(c)
        return deck.cards.count { cards[key(deck, it)]?.let { e -> e.reps > 0 } == true }
    }

    /** The cards got right at their last answer. */
    @Synchronized
    fun known(c: Context, deck: Deck): List<Int> {
        ensure(c)
        return deck.cards.indices.filter { cards[key(deck, deck.cards[it])]?.let { e -> e.reps > 0 } == true }
    }

    @Synchronized
    fun newLeft(c: Context, deck: Deck): Int {
        ensure(c); rollDay()
        val unseen = deck.cards.count { key(deck, it) !in cards }
        return minOf(unseen, maxOf(0, deck.newPerDay + (extraNew[deck.name] ?: 0) - (newDone[deck.name] ?: 0)))
    }

    /** The day's cards: reviews due (shuffled, the same way all day), then new cards in deck order. */
    @Synchronized
    fun todaysQueue(c: Context, deck: Deck, deckIndex: Int): MutableList<Int> {
        ensure(c); rollDay()
        val t = today()
        val due = deck.cards.indices.filter { cards[key(deck, deck.cards[it])]?.let { e -> !e.due.isAfter(t) } == true }
            .shuffled(Random(t.toEpochDay() * 31 + deckIndex))
        val fresh = deck.cards.indices.filter { key(deck, deck.cards[it]) !in cards }.take(newLeft(c, deck))
        return (due + fresh).toMutableList()
    }

    /** The next date any card in the deck comes back, or null. */
    @Synchronized
    fun nextDue(c: Context, deck: Deck): LocalDate? {
        ensure(c)
        return deck.cards.mapNotNull { cards[key(deck, it)]?.due }.filter { it.isAfter(today()) }.minOrNull()
    }

    @Synchronized
    fun learnMore(c: Context, deck: Deck) {
        ensure(c); rollDay()
        extraNew[deck.name] = (extraNew[deck.name] ?: 0) + deck.newPerDay
        save(c)
    }

    /** Schedules a card after Got it (right) or Again (wrong). */
    @Synchronized
    fun answer(c: Context, deck: Deck, card: Card, right: Boolean) {
        ensure(c); rollDay()
        val k = key(deck, card)
        val e = cards[k] ?: Entry(0, today(), 0, 0).also {
            cards[k] = it
            newDone[deck.name] = (newDone[deck.name] ?: 0) + 1
        }
        if (right) {
            e.interval = if (e.interval < 1) 1 else minOf(MAX_DAYS, Math.round(e.interval * 2.5).toInt())
            e.reps++
            e.due = today().plusDays(e.interval.toLong())
        } else {
            if (e.reps > 0) e.lapses++
            e.interval = 0; e.reps = 0
            e.due = today()
        }
        save(c)
    }
}
