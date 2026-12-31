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

/** Missed cards need three right answers in a row. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MissedTest {
    private val app = RuntimeEnvironment.getApplication()
    private val deck get() = CardStore.decks(app)[2]
    private val card get() = deck.cards[0]

    /** Empties what Srs keeps in memory, so it reads its file again. */
    private fun reload() {
        for (name in listOf("cards", "newDone", "extraNew", "rightToday", "missed", "level")) {
            val f = Srs::class.java.getDeclaredField(name).apply { isAccessible = true }
            (f.get(Srs) as HashMap<*, *>).clear()
        }
        Srs::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(Srs, null)
    }
    @Before @After fun forget() { reload(); File(app.filesDir, "srs.json").writeText("{}") }

    private fun answer(right: Boolean) = Srs.answer(app, deck, card, right)
    private fun inQueue() = 0 in Srs.todaysQueue(app, deck, 2)

    @Test fun aMissRaisesTheLevelAndNeedsThreeInARow() {
        answer(false)
        assertEquals(1, Srs.level(app, deck, card))
        answer(true); answer(true)
        answer(false) // The count starts over, one level up.
        assertEquals(2, Srs.level(app, deck, card))
        assertEquals(0, Srs.passes(app, deck, card))
        for (n in 1..2) {
            assertFalse(Srs.passesNext(app, deck, card))
            answer(true)
            assertEquals(n, Srs.passes(app, deck, card))
            assertTrue(inQueue())
            assertEquals(0, Srs.learned(app, deck))
        }
        reload() // Still there after the app restarts.
        assertEquals(2, Srs.passes(app, deck, card))
        assertTrue(Srs.passesNext(app, deck, card))
        answer(true)
        assertNull(Srs.passes(app, deck, card))
        assertEquals(1, Srs.learned(app, deck))
        assertFalse(inQueue())
        assertEquals(Stats.today().plusDays(1), Srs.nextDue(app, deck))
        assertEquals(2, Srs.level(app, deck, card))
    }

    @Test fun everyTabNeedsThePasses() {
        for (d in CardStore.decks(app)) {
            Srs.answer(app, d, d.cards[1], true)
            assertNull(d.name, Srs.passes(app, d, d.cards[1])) // Never missed: one is enough.
            Srs.answer(app, d, d.cards[0], false)
            repeat(2) { Srs.answer(app, d, d.cards[0], true); assertNotNull(d.name, Srs.passes(app, d, d.cards[0])) }
            Srs.answer(app, d, d.cards[0], true)
            assertNull(d.name, Srs.passes(app, d, d.cards[0]))
        }
    }

    /** Build 36 could mark cards by hand, with 5 passes. */
    @Test fun marksFromTheLastBuildFindAWayOut() {
        val k = { i: Int -> Srs.key(deck, deck.cards[i]) }
        File(app.filesDir, "srs.json").writeText("""{"level": {"${k(1)}": 2, "${k(2)}": 1}, "difficult": {
            "${k(0)}": {"right": 4, "need": 5}, "${k(1)}": {"right": 4, "need": 5}, "${k(2)}": {"right": 1, "need": 3}}}""")
        assertNull(Srs.passes(app, deck, deck.cards[0]))
        assertEquals(2, Srs.passes(app, deck, deck.cards[1]))
        assertEquals(1, Srs.passes(app, deck, deck.cards[2]))
    }

    private fun texts(v: View): List<TextView> = when (v) {
        is TextView -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** The line about the passes and the buttons are whole at every size. Saves pictures to look at. */
    @Test fun thePassesFitOnTheWidget() {
        val dir = File("build/car").apply { mkdirs() }
        for (missed in listOf(false, true)) {
            forget()
            if (missed) { repeat(12) { answer(false) }; repeat(2) { answer(true) } }
            for ((w, h) in listOf(160 to 160, 250 to 250, 340 to 400, 428 to 704)) for (shown in listOf(false, true)) {
                val state = preferencesOf(
                    intPreferencesKey("deck") to 2, booleanPreferencesKey("shown") to shown,
                    stringPreferencesKey("queue2") to "0,1,2", stringPreferencesKey("day2") to Stats.today().toString(),
                )
                val remote = runBlocking { KanaWidget().compose(app, size = DpSize(w.dp, h.dp), state = state) }
                val root = FrameLayout(app)
                root.addView(remote.apply(app, root))
                root.measure(View.MeasureSpec.makeMeasureSpec(w * 2, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h * 2, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, w * 2, h * 2)
                val bmp = Bitmap.createBitmap(w * 2, h * 2, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bmp))
                File(dir, "missed-$w-$missed-$shown.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

                val all = texts(root)
                val line = all.filter { "passes" in it.text }
                assertEquals("$w $shown", if (missed) listOf(if (w < 200) "2/3 passes" else "Missed: level 12 · 2 of 3 passes") else emptyList<String>(), line.map { it.text.toString() })
                val buttons = all.filter { it.text.toString() in listOf("Show", "Again", "Got it") }
                assertEquals("$w $shown", if (shown) 2 else 1, buttons.size)
                for (t in line + buttons) {
                    val l = t.layout
                    assertTrue("$w $shown ${t.text} is cut", l.lineCount == 1 && l.getEllipsisCount(0) == 0 && l.getLineWidth(0) <= (t.parent as View).width)
                }
            }
        }
    }
}
