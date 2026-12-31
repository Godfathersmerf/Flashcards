package com.matt.kanacards

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.appwidget.compose
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SentencesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val decks get() = CardStore.decks(app)
    private val words get() = decks.single { it.name == CardStore.WORDS }
    private val deck get() = decks.last()
    private val bank get() = deck.bank!!
    private val at = 5

    /** Srs keeps its cards in memory, so each test starts and ends with it empty. */
    @Before @After fun forget() {
        for (name in listOf("cards", "newDone", "extraNew", "rightToday", "difficult", "level")) {
            val f = Srs::class.java.getDeclaredField(name).apply { isAccessible = true }
            (f.get(Srs) as HashMap<*, *>).clear()
        }
        Srs::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(Srs, null)
        File(app.filesDir, "srs.json").writeText("{}")
    }

    private fun meet(vararg w: String) = w.forEach { x -> Srs.answer(app, words, words.cards.single { it.front == x }, true) }
    private fun queue() = Srs.todaysQueue(app, deck, at)

    /** Checked against forms made by a separate conjugation tool (japanese-verb-conjugator-v2). */
    @Test fun everyVerbFormMatchesAnotherTool() {
        val lines = javaClass.getResource("/verb-forms.txt")!!.readText().trim().lines().map { it.split(" ") }
        assertTrue(lines.size == 27)
        for (l in lines) Form.VERB.forEachIndexed { i, f -> assertEquals("${l[0]} $f", l[i + 2], Conjugate.verb(l[0], l[1], f)) }
    }

    @Test fun adjectivesIncludeTheOddOnes() {
        fun forms(w: String) = Form.ADJ.map { Conjugate.adjective(w, it) }
        assertEquals(listOf("高くない", "高かった", "高くなかった"), forms("高い"))
        assertEquals(listOf("よくない", "よかった", "よくなかった"), forms("いい"))
        assertEquals(listOf("元気じゃない", "元気だった", "元気じゃなかった"), forms("元気"))
    }

    @Test fun rulesUseOnlyWordsFromTheWordsTab() {
        assertEquals("文", deck.key)
        assertEquals(bank.rules.size, bank.rules.map { it.name }.toSet().size)
        val front = words.cards.map { it.front }.toSet()
        assertTrue(front.containsAll(bank.verbWords))
        // With no word met but one, every rule that is ready can make a sentence from that word.
        for (w in front) for (r in bank.rules.filter { r -> bank.ready(r) { it == w } }) assertTrue(bank.sentence(r, 0) { it == w }.text.isNotEmpty())
        for (r in bank.rules) for (s in bank.everySentence(r)) {
            assertTrue("$s", s.answer.isNotEmpty() && s.kana.isNotEmpty() && s.english.endsWith(".") || s.english.endsWith(")"))
            assertFalse("$s", "_" in s.english || "(past)" in s.english.removeSuffix(" (past)"))
        }
        // Forms that mean something else for a verb are left out: 行っている is "has gone".
        assertFalse(bank.rules.flatMap { bank.everySentence(it) }.any { it.answer in setOf("行っている", "あっている", "帰っている") })
    }

    @Test fun opensAfterFiveVerbs() {
        meet("する", "食べる", "飲む", "読む")
        assertTrue(queue().isEmpty())
        meet("見る")
        val q = queue().map { deck.cards[it].front }
        assertEquals(listOf("Negative (食べる type)", "Negative (most verbs)", "Negative (する)"), q.sortedBy { n -> bank.rules.indexOfFirst { it.name == n } })
        // The other tabs' queues don't change.
        assertEquals(10, Srs.todaysQueue(app, decks[0], 0).size)
    }

    @Test fun aMissChangesTheVerbAndARightAnswerCountsForTheDay() {
        meet("する", "食べる", "飲む", "読む", "見る")
        val card = deck.cards.single { it.front == "Past (む verbs)" }
        val first = Sentences.now(app, deck, card)
        assertEquals(first, Sentences.now(app, deck, card))
        Srs.answer(app, deck, card, false)
        val second = Sentences.now(app, deck, card)
        assertNotEquals(first.why, second.why)
        assertTrue(second.answer.endsWith("んだ"))
        // Only one verb of its kind: the sentence changes instead.
        val suru = deck.cards.single { it.front == "Past (する)" }
        val a = Sentences.now(app, deck, suru)
        Srs.answer(app, deck, suru, false)
        assertNotEquals(a.text, Sentences.now(app, deck, suru).text)
    }

    @Test fun oneNewFormAtATimeAndTenADay() {
        meet(*bank.verbWords.toTypedArray(), "高い", "いい", "元気")
        var answered = 0
        val forms = mutableListOf<Form>()
        while (true) {
            val q = queue()
            val unseen = q.map { bank.rules[it].form }.filter { it !in forms }.toSet()
            assertTrue("$unseen", unseen.size <= 1)
            val i = q.firstOrNull() ?: break
            forms += bank.rules[i].form
            Srs.answer(app, deck, deck.cards[i], true)
            answered++
        }
        assertEquals(5, answered) // Five new rules a day.
        assertTrue(Srs.moreSentences(app, deck))
        Srs.learnMore(app, deck)
        assertEquals(5, queue().size)
        // Many reviews due: still no more than the day's limit.
        forget()
        meet(*bank.verbWords.toTypedArray())
        deck.cards.take(20).forEach { Srs.answer(app, deck, it, false) }
        assertEquals(10, queue().size)
    }

    @Test fun introShowsOnceForEachForm() {
        val card = deck.cards[0]
        assertEquals("New form: negative", Sentences.intro(app, deck, card)!!.title)
        Sentences.introRead(app, deck, card)
        assertNull(Sentences.intro(app, deck, deck.cards[1]))
        assertNotNull(Sentences.intro(app, deck, deck.cards.single { it.front == "Past (む verbs)" }))
    }

    @Test fun resultsByForm() = runBlocking {
        fun card(n: String) = deck.cards.single { it.front == n }
        repeat(4) { Stats.record(app, deck, card("Negative (most verbs)"), true, 2000, 1) }
        repeat(2) { Stats.record(app, deck, card("Past (む verbs)"), false, 2000, 1) }
        repeat(2) { Stats.record(app, deck, card("Past (する)"), true, 2000, 1) }
        val r = Stats.formResults(app, deck)
        assertEquals(listOf("Negative" to 100, "Past" to 50), r.forms)
        assertEquals("Past (む verbs)", r.weakest)
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun widget(w: Int, h: Int, card: Int?, shown: Boolean, name: String): List<String> {
        val state = preferencesOf(
            intPreferencesKey("deck") to at, booleanPreferencesKey("shown") to shown,
            stringPreferencesKey("queue$at") to (card?.let { "$it,1,2" } ?: ""), stringPreferencesKey("day$at") to Stats.today().toString(),
        )
        val remote = runBlocking { KanaWidget().compose(app, size = DpSize(w.dp, h.dp), state = state) }
        val root = FrameLayout(app)
        root.addView(remote.apply(app, root))
        root.measure(View.MeasureSpec.makeMeasureSpec(w * 2, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h * 2, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w * 2, h * 2)
        val bmp = Bitmap.createBitmap(w * 2, h * 2, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File("build/car").apply { mkdirs() }.resolve("sentence-${w}x$h-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return texts(root)
    }

    @Test fun drawsSentences() {
        assertTrue(widget(340, 300, null, false, "locked").any { "Study 5 verbs" in it })
        meet(*bank.verbWords.toTypedArray(), "高い")
        fun at(n: String) = deck.cards.indexOfFirst { it.front == n }
        assertTrue(widget(340, 300, at("Past (む verbs)"), false, "intro").contains("Start"))
        widget(160, 160, at("Past (む verbs)"), false, "intro")
        Form.entries.forEach { f -> Sentences.introRead(app, deck, deck.cards[bank.rules.indexOfFirst { it.form == f }]) }
        val show = listOf("past" to at("Past (む verbs)"), "and" to at("And then (食べる type)"), "adj" to at("Adjective past negative (い type)"), "part" to at("Particles (で, where you do it)"))
        for ((w, h) in listOf(160 to 160, 250 to 250, 340 to 300, 340 to 400)) for ((n, i) in show) for (shown in listOf(false, true)) {
            val t = widget(w, h, i, shown, "$n-$shown")
            val s = Sentences.now(app, deck, deck.cards[i])
            assertEquals("$w $n $shown", shown, s.answer in t)
            assertTrue(t.contains(if (shown) "🔊" else "🔇"))
            assertTrue(t.contains(if (shown) s.english else if (w == 160 && n == "and") "食べる → and then…" else s.cue))
            if (w == 160) assertTrue("文 ›" in t) else assertTrue(t.containsAll(listOf("あ", "ア", "N5", "N4", "語", "文")))
        }
        runBlocking {
            for ((n, right, wrong) in listOf(Triple("Want to (most verbs)", 9, 1), Triple("Negative (most verbs)", 8, 1), Triple("Polite (する)", 5, 1), Triple("Past (む verbs)", 2, 3))) {
                repeat(right) { Stats.record(app, deck, deck.cards[at(n)], true, 2000, 1) }
                repeat(wrong) { Stats.record(app, deck, deck.cards[at(n)], false, 2000, 1) }
            }
        }
        assertTrue(widget(340, 400, null, false, "done").contains("Work on: Past (む verbs)"))
        widget(250, 250, null, false, "done"); widget(160, 160, null, false, "done"); widget(340, 520, null, false, "done")
    }
}
