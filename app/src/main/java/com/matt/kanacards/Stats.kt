package com.matt.kanacards

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters

/**
 * Keeps a running record in stats.json: right and wrong answers and time per card, plus a day-by-day
 * and week-by-week summary. Time on a card counts only answers given in under 10 seconds, because a
 * longer wait usually means the phone was put down.
 */
object Stats {
    // Answers that take this long or longer don't count toward time, e.g. the card left open at the end
    // of a review. Change this one number to move the cutoff.
    const val TIME_LIMIT_MS = 10_000L
    private const val RECENT_TIMES = 10
    private val lock = Mutex()

    fun file(context: Context) = File(context.filesDir, "stats.json")

    private fun read(context: Context): JSONObject =
        runCatching { JSONObject(file(context).readText()) }.getOrElse { JSONObject() }

    fun today(): LocalDate = LocalDate.now(ZoneId.systemDefault())

    fun weekKey(day: LocalDate): String =
        "%d-W%02d".format(day.get(IsoFields.WEEK_BASED_YEAR), day.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))

    /** Records one answer: Got it (right = true) or Again (right = false). */
    suspend fun record(
        context: Context, deck: Deck, card: Card, right: Boolean, msOnCard: Long?, known: Int,
    ) = lock.withLock {
        val root = read(context)
        val now = Instant.now().toString()
        val timed = msOnCard != null && msOnCard in 1 until TIME_LIMIT_MS

        val cards = root.optJSONObject("cards") ?: JSONObject()
        val key = deck.name + "|" + card.front
        val c = cards.optJSONObject(key) ?: JSONObject().apply {
            put("deck", deck.name); put("front", card.front); put("reading", card.reading)
        }
        c.bump(if (right) "correct" else "incorrect")
        if (timed) {
            c.bump("timedAnswers"); c.put("totalMs", c.optLong("totalMs") + msOnCard!!)
            c.put("averageSeconds", round1(c.optLong("totalMs") / 1000.0 / c.optInt("timedAnswers")))
            if (!c.has("fastestMs") || msOnCard < c.optLong("fastestMs")) c.put("fastestMs", msOnCard)
            // The last few times, oldest first: they should shrink as you learn the card.
            val recent = c.optJSONArray("recentSeconds") ?: org.json.JSONArray()
            recent.put(round1(msOnCard / 1000.0))
            while (recent.length() > RECENT_TIMES) recent.remove(0)
            c.put("recentSeconds", recent)
        } else if (msOnCard != null) {
            c.bump("slowAnswersSkipped")
        }
        if (right) c.put("lastCorrect", now)
        c.put("lastSeen", now)
        cards.put(key, c)
        root.put("cards", cards)

        val days = root.optJSONObject("days") ?: JSONObject()
        val d = days.optJSONObject(today().toString()) ?: JSONObject()
        d.bump(if (right) "correct" else "incorrect")
        if (timed) { d.bump("timedAnswers"); d.put("totalMs", d.optLong("totalMs") + msOnCard!!) }
        days.put(today().toString(), d)
        root.put("days", days)

        val decks = root.optJSONObject("decks") ?: JSONObject()
        decks.put(deck.name, JSONObject().put("knownThisRound", known).put("total", deck.cards.size))
        root.put("decks", decks)

        root.put("weeks", weeksOf(days))
        root.put("about", "correct = Got it, incorrect = Again. Every answer counts as right or wrong; " +
            "time only counts answers under timeCutoffSeconds. recentSeconds = last $RECENT_TIMES times on that card.")
        root.put("timeCutoffSeconds", TIME_LIMIT_MS / 1000)
        root.put("updated", now)
        file(context).writeText(root.toString(1))
    }

    /** Totals by ISO week (Monday to Sunday), newest last. */
    private fun weeksOf(days: JSONObject): JSONObject {
        val weeks = sortedMapOf<String, JSONObject>()
        for (k in days.keys()) {
            val day = runCatching { LocalDate.parse(k) }.getOrNull() ?: continue
            val d = days.getJSONObject(k)
            val w = weeks.getOrPut(weekKey(day)) {
                JSONObject().put("from", day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString())
            }
            w.add("correct", d.optInt("correct")); w.add("incorrect", d.optInt("incorrect"))
            w.add("timedAnswers", d.optInt("timedAnswers")); w.put("totalMs", w.optLong("totalMs") + d.optLong("totalMs"))
            w.bump("daysStudied")
        }
        val out = JSONObject()
        for ((k, w) in weeks) {
            val all = w.optInt("correct") + w.optInt("incorrect")
            w.put("answers", all)
            w.put("percentCorrect", if (all == 0) 0 else Math.round(w.optInt("correct") * 100.0 / all))
            if (w.optInt("timedAnswers") > 0) w.put("averageSeconds", round1(w.optLong("totalMs") / 1000.0 / w.optInt("timedAnswers")))
            out.put(k, w)
        }
        return out
    }

    /** Answers per day for the last [n] days, oldest first, for the widget's tracker. */
    fun lastDays(context: Context, n: Int): List<Pair<LocalDate, Int>> {
        val days = read(context).optJSONObject("days") ?: JSONObject()
        val today = today()
        return (n - 1 downTo 0).map { back ->
            val day = today.minusDays(back.toLong())
            val d = days.optJSONObject(day.toString())
            day to ((d?.optInt("correct") ?: 0) + (d?.optInt("incorrect") ?: 0))
        }
    }

    /** A few plain lines for the app screen: this week, recent weeks, and the most missed cards. */
    fun summary(context: Context): String {
        val root = read(context)
        val weeks = root.optJSONObject("weeks") ?: JSONObject()
        if (weeks.length() == 0) return "No answers yet. Tap Got it or Again on the widget to start."
        val lines = mutableListOf<String>()
        val keys = weeks.keys().asSequence().sorted().toList().takeLast(4).reversed()
        for (k in keys) {
            val w = weeks.getJSONObject(k)
            val label = if (k == weekKey(today())) "This week" else "Week of " + LocalDate.parse(w.optString("from")).format(DateTimeFormatter.ofPattern("d MMM"))
            val avg = if (w.has("averageSeconds")) ", ${w.optDouble("averageSeconds")} s a card" else ""
            lines += "$label: ${w.optInt("answers")} answers, ${w.optInt("percentCorrect")}% right, ${w.optInt("daysStudied")} days$avg"
        }
        val cards = root.optJSONObject("cards") ?: JSONObject()
        val missed = cards.keys().asSequence().map { cards.getJSONObject(it) }
            .filter { it.optInt("incorrect") > 0 }
            .sortedByDescending { it.optInt("incorrect") - it.optInt("correct") / 2.0 }
            .take(5).toList()
        if (missed.isNotEmpty()) {
            lines += ""
            lines += "Most missed: " + missed.joinToString("  ") { "${it.optString("front")} (${it.optInt("incorrect")}×)" }
        }
        return lines.joinToString("\n")
    }

    private fun JSONObject.bump(k: String) = put(k, optInt(k) + 1)
    private fun JSONObject.add(k: String, n: Int) = put(k, optInt(k) + n)
    private fun round1(x: Double) = Math.round(x * 10) / 10.0
}
