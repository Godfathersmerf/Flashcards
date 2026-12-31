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

/** Missed cards need three right answers in a row, cards marked by hand five. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DifficultTest {
    private val app = RuntimeEnvironment.getApplication()
    private val deck get() = CardStore.decks(app)[2]
    private val card get() = deck.cards[0]

    /** Empties what Srs keeps in memory, so it reads its file again. */
    private fun reload() {
        for (name in listOf("cards", "newDone", "extraNew", "rightToday", "difficult", "level")) {
            val f = Srs::class.java.getDeclaredField(name).apply { isAccessible = true }
            (f.get(Srs) as HashMap<*, *>).clear()
        }
        Srs::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(Srs, null)
    }
    @Before @After fun forget() { reload(); File(app.filesDir, "srs.json").writeText("{}") }

    private fun answer(right: Boolean) = Srs.answer(app, deck, card, right)
    private fun inQueue() = 0 in Srs.todaysQueue(app, deck, 2)

    @Test fun passesOnlyAfterFiveInARow() {
        Srs.setDifficult(app, deck, card, true)
        repeat(4) { answer(true) }
        assertEquals(Srs.Mark(4, 5), Srs.difficult(app, deck, card))
        answer(false)
        assertEquals(Srs.Mark(0, 5, true), Srs.difficult(app, deck, card))
        for (n in 1..4) {
            assertFalse(Srs.passesNext(app, deck, card))
            answer(true)
            assertEquals(Srs.Mark(n, 5, true), Srs.difficult(app, deck, card))
            assertTrue(inQueue())
            assertEquals(0, Srs.learned(app, deck))
        }
        reload() // The count is still there after the app restarts.
        assertEquals(1, Srs.level(app, deck, card))
        assertEquals(Srs.Mark(4, 5, true), Srs.difficult(app, deck, card))
        assertTrue(Srs.passesNext(app, deck, card))
        answer(true)
        assertNull(Srs.difficult(app, deck, card))
        assertEquals(1, Srs.learned(app, deck))
        assertFalse(inQueue())
        assertEquals(Stats.today().plusDays(1), Srs.nextDue(app, deck))
    }

    @Test fun aMissRaisesTheLevelAndNeedsThreeInARow() {
        answer(false)
        assertEquals(1, Srs.level(app, deck, card))
        assertEquals(Srs.Mark(0, 3, true), Srs.difficult(app, deck, card))
        answer(true); answer(true)
        answer(false) // The count starts over, one level up.
        assertEquals(2, Srs.level(app, deck, card))
        assertEquals(Srs.Mark(0, 3, true), Srs.difficult(app, deck, card))
        repeat(2) { answer(true); assertTrue(inQueue()); assertEquals(0, Srs.learned(app, deck)) }
        answer(true)
        assertFalse(inQueue())
        assertNull(Srs.difficult(app, deck, card))
        assertEquals(1, Srs.learned(app, deck))
        assertEquals(2, Srs.level(app, deck, card))
    }

    /** Every tab, and also when the card had been marked by hand first. */
    @Test fun aMissedCardCannotSkipItsPasses() {
        for (d in CardStore.decks(app)) for (byHand in listOf(false, true)) {
            val x = d.cards[if (byHand) 1 else 0]
            if (byHand) assertTrue(Srs.setDifficult(app, d, x, true))
            Srs.answer(app, d, x, false)
            assertFalse(d.name, Srs.setDifficult(app, d, x, false))
            val need = if (byHand) 5 else 3
            repeat(need - 1) { Srs.answer(app, d, x, true) }
            assertFalse(d.name, Srs.setDifficult(app, d, x, false))
            assertEquals(d.name, Srs.Mark(need - 1, need, true), Srs.difficult(app, d, x))
            Srs.answer(app, d, x, true)
            assertNull(d.name, Srs.difficult(app, d, x))
        }
    }

    @Test fun takingTheMarkOffPutsTheReviewDateBack() {
        answer(true)
        assertFalse(inQueue())
        Srs.setDifficult(app, deck, card, true)
        assertTrue(inQueue())
        assertEquals(0, Srs.learned(app, deck))
        Srs.setDifficult(app, deck, card, false)
        assertFalse(inQueue())
        assertEquals(1, Srs.learned(app, deck))
        assertEquals(Stats.today().plusDays(1), Srs.nextDue(app, deck))
    }

    @Test fun otherCardsStillPassAtOnce() {
        Srs.setDifficult(app, deck, card, true)
        assertTrue(Srs.passesNext(app, deck, deck.cards[1]))
        Srs.answer(app, deck, deck.cards[1], true)
        assertEquals(1, Srs.learned(app, deck))
    }

    private fun texts(v: View): List<TextView> = when (v) {
        is TextView -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** The mark and the buttons beside it are whole at every size. Saves pictures to look at. */
    @Test fun theMarkFitsOnTheWidget() {
        val dir = File("build/car").apply { mkdirs() }
        // Not marked, marked by hand, and marked by its 12th miss.
        for (marked in listOf("no", "hand", "miss")) {
            forget()
            if (marked == "hand") Srs.setDifficult(app, deck, card, true)
            if (marked == "miss") repeat(12) { answer(false) }
            if (marked != "no") repeat(2) { answer(true) }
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
                File(dir, "difficult-$w-$marked-$shown.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

                val all = texts(root)
                val mark = all.filter { it.text.toString() in listOf("🚩", "2/5", "2/3", "Difficult", "Difficult 2/5", "Level 12 · 2/3") }
                assertEquals("$w $shown", if (shown && w < 250) 0 else 1, mark.size)
                val buttons = mark + all.filter { it.text.toString() in listOf("Show", "Again", "Got it") }
                assertEquals("$w $shown", mark.size + (if (shown) 2 else 1), buttons.size)
                for (t in buttons) {
                    val l = t.layout
                    assertTrue("$w $shown ${t.text} is cut", l.lineCount == 1 && l.getEllipsisCount(0) == 0 && l.getLineWidth(0) <= (t.parent as View).width)
                }
            }
        }
    }
}
