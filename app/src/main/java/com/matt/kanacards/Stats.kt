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
    // The answer log keeps this many of the newest answers, enough for months of study (about 1 MB).
    private const val LOG_LIMIT = 15_000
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
        // A slip: missing a card you had already got right before.
        if (!right && c.has("lastCorrect")) c.bump("slips")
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
        val ds = decks.optJSONObject(deck.name) ?: JSONObject()
        ds.put("learned", known).put("total", deck.cards.size)
        ds.bump(if (right) "correct" else "incorrect")
        val all = ds.optInt("correct") + ds.optInt("incorrect")
        ds.put("percentCorrect", Math.round(ds.optInt("correct") * 100.0 / all))
        decks.put(deck.name, ds)
        root.put("decks", decks)

        // Every answer, newest last, so new kinds of analysis can be worked out later.
        val log = root.optJSONArray("log") ?: org.json.JSONArray()
        log.put(JSONObject().put("at", java.time.LocalDateTime.now().withNano(0).toString())
            .put("deck", deck.name).put("card", card.front).put("right", right)
            .apply { if (msOnCard != null) put("seconds", round1(msOnCard / 1000.0)) })
        while (log.length() > LOG_LIMIT) log.remove(0)
        root.put("log", log)

        root.put("streakDays", streak(days))
        root.put("weeks", weeksOf(days))
        root.put("about", "correct = Got it, incorrect = Again. Every answer counts as right or wrong; " +
            "time only counts answers under timeCutoffSeconds. recentSeconds = last $RECENT_TIMES times on that card.")
        root.put("timeCutoffSeconds", TIME_LIMIT_MS / 1000)
        root.put("updated", now)
        file(context).writeText(root.toString(1))
    }

    /** Records a tap on the speaker for a card. */
    suspend fun heard(context: Context, deckName: String, front: String) = lock.withLock {
        val root = read(context)
        val cards = root.optJSONObject("cards") ?: JSONObject()
        val key = "$deckName|$front"
        val c = cards.optJSONObject(key) ?: JSONObject().put("deck", deckName).put("front", front)
        c.bump("speakerTaps")
        cards.put(key, c)
        root.put("cards", cards)
        file(context).writeText(root.toString(1))
    }

    /** Days in a row with at least one answer, up to today (or yesterday, if today has none yet). */
    private fun streak(days: JSONObject): Int {
        var day = today()
        if (!days.has(day.toString())) day = day.minusDays(1)
        var n = 0
        while (days.has(day.toString())) { n++; day = day.minusDays(1) }
        return n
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

    /** Percent right for each sentence form over the last 7 days, best first, and the weakest rule. */
    class FormResults(val forms: List<Pair<String, Int>>, val weakest: String?)

    fun formResults(context: Context, deck: Deck): FormResults {
        val log = read(context).optJSONArray("log") ?: return FormResults(emptyList(), null)
        val from = today().minusDays(6).toString()
        val byRule = HashMap<String, IntArray>()
        for (i in log.length() - 1 downTo 0) {
            val e = log.getJSONObject(i)
            if (e.optString("at") < from) break
            if (e.optString("deck") != deck.name) continue
            byRule.getOrPut(e.optString("card")) { IntArray(2) }.let { it[1]++; if (e.optBoolean("right")) it[0]++ }
        }
        fun percent(n: IntArray) = Math.round(n[0] * 100.0 / n[1]).toInt()
        val forms = byRule.entries.groupBy { it.key.substringBefore(" (") }
            .map { (form, rules) -> form to percent(intArrayOf(rules.sumOf { it.value[0] }, rules.sumOf { it.value[1] })) }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
        val weakest = byRule.entries.filter { it.value[1] >= 2 && percent(it.value) < 80 }.minByOrNull { percent(it.value) }?.key
        return FormResults(forms, weakest)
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
        lines += ""
        val days = root.optJSONObject("days") ?: JSONObject()
        lines += "Streak: ${streak(days)} days in a row"

        val decks = root.optJSONObject("decks") ?: JSONObject()
        val deckLine = decks.keys().asSequence().map { k -> "$k ${decks.getJSONObject(k).optInt("percentCorrect")}%" }.toList()
        if (deckLine.isNotEmpty()) lines += "Right by deck: " + deckLine.joinToString(" · ")

        val cards = root.optJSONObject("cards") ?: JSONObject()
        val all = cards.keys().asSequence().map { cards.getJSONObject(it) }.toList()
        val hardest = all.filter { it.optInt("incorrect") > 0 }
            .sortedByDescending { it.optInt("incorrect") - it.optInt("correct") / 2.0 }.take(5)
        if (hardest.isNotEmpty()) lines += "Most missed: " + hardest.joinToString("  ") { "${it.optString("front")} (${it.optInt("incorrect")}×)" }
        val slowest = all.filter { it.optInt("timedAnswers") >= 2 }.sortedByDescending { it.optDouble("averageSeconds") }.take(5)
        if (slowest.isNotEmpty()) lines += "Slowest: " + slowest.joinToString("  ") { "${it.optString("front")} (${it.optDouble("averageSeconds")} s)" }
        val slipped = all.filter { it.optInt("slips") > 0 }.sortedByDescending { it.optInt("slips") }.take(5)
        if (slipped.isNotEmpty()) lines += "Slipped after learning: " + slipped.joinToString("  ") { it.optString("front") }

        // Best time of day, once each part of the day has 20 answers.
        val log = root.optJSONArray("log")
        if (log != null) {
            val parts = linkedMapOf("Morning" to IntArray(2), "Afternoon" to IntArray(2), "Evening" to IntArray(2), "Night" to IntArray(2))
            for (i in 0 until log.length()) {
                val e = log.getJSONObject(i)
                val hour = e.optString("at").substringAfter('T').take(2).toIntOrNull() ?: continue
                val part = when (hour) { in 5..11 -> "Morning"; in 12..16 -> "Afternoon"; in 17..21 -> "Evening"; else -> "Night" }
                parts.getValue(part).let { it[1]++; if (e.optBoolean("right")) it[0]++ }
            }
            val best = parts.filter { it.value[1] >= 20 }.maxByOrNull { it.value[0].toDouble() / it.value[1] }
            if (best != null) lines += "Best time of day: ${best.key.lowercase()}, ${Math.round(best.value[0] * 100.0 / best.value[1])}% right"
        }
        return lines.joinToString("\n")
    }

    private fun JSONObject.bump(k: String) = put(k, optInt(k) + 1)
    private fun JSONObject.add(k: String, n: Int) = put(k, optInt(k) + n)
    private fun round1(x: Double) = Math.round(x * 10) / 10.0
}
