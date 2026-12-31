package com.matt.kanacards

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.glance.appwidget.compose
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WordsTest {
    private val app = RuntimeEnvironment.getApplication()

    @After fun showAgain() = CardStore.setShowsWords(app, true)

    private fun words() = CardStore.decks(app).single { it.name == CardStore.WORDS }

    @Test fun wordsAreCompleteAndLast() {
        assertEquals(listOf(CardStore.WORDS, "Sentences"), CardStore.decks(app).map { it.name }.takeLast(2))
        val words = words()
        assertEquals(50, words.cards.size)
        assertEquals(50, words.cards.map { it.front }.toSet().size)
        for (c in words.cards) {
            assertTrue(c.front, c.meaning.isNotEmpty() && c.reading.isNotEmpty() && c.speak.isNotEmpty() && c.hint.isNotEmpty())
        }
    }

    @Test fun formsAreRight() {
        val words = words().cards.associateBy { it.front }
        fun forms(w: String) = words.getValue(w).uses.map { it.example.ifEmpty { it.reading } }
        assertEquals(listOf("食べます", "食べない", "食べた", "食べたい"), forms("食べる"))
        assertEquals(listOf("飲みます", "飲まない", "飲んだ", "飲みたい"), forms("飲む"))
        assertEquals(listOf("行きます", "行かない", "行った", "行きたい"), forms("行く"))
        assertEquals(listOf("帰ります", "帰らない", "帰った", "帰りたい"), forms("帰る"))
        assertEquals(listOf("買います", "買わない", "買った", "買いたい"), forms("買う"))
        assertEquals(listOf("あります", "ない", "あった"), forms("ある"))
        assertEquals(listOf("よくない", "よかった"), forms("いい"))
        assertEquals("こない", words.getValue("来る").uses[1].reading)
    }

    @Test fun wordsHaveTheirOwnLimitAndLeaveTheOthersAlone() {
        val decks = CardStore.decks(app)
        val before = decks.dropLast(2).mapIndexed { i, d -> Srs.todaysQueue(app, d, i) }
        assertTrue(before.all { it.size == 10 })
        val words = words()
        assertEquals(5, Srs.todaysQueue(app, words, 4).size)
        Srs.answer(app, words, words.cards[0], true)
        assertEquals(4, Srs.newLeft(app, words))
        assertEquals(before, decks.dropLast(2).mapIndexed { i, d -> Srs.todaysQueue(app, d, i) })
    }

    @Test fun hidingWordsKeepsEverythingElseInPlace() {
        val all = CardStore.decks(app)
        CardStore.setShowsWords(app, false)
        assertEquals(all.dropLast(2), CardStore.decks(app))
        CardStore.setShowsWords(app, true)
        assertEquals(all, CardStore.decks(app))
    }

    /** Pictures of the widget to look at after a build. */
    @Test fun drawsTheWidget() {
        val dir = File("build/car").apply { mkdirs() }
        // 食べる before and after Show, then the longest sentence, then a kanji.
        val views = listOf(Triple(4, 3, false), Triple(4, 3, true), Triple(4, 38, true), Triple(2, 90, true))
        for ((w, h) in listOf(160 to 160, 250 to 250, 250 to 400, 340 to 300, 340 to 400)) for ((deck, card, shown) in views) {
            val state = preferencesOf(
                intPreferencesKey("deck") to deck, booleanPreferencesKey("shown") to shown,
                androidx.datastore.preferences.core.stringPreferencesKey("queue$deck") to "$card,6,18",
                androidx.datastore.preferences.core.stringPreferencesKey("day$deck") to Stats.today().toString(),
            )
            val remote = runBlocking { KanaWidget().compose(app, size = DpSize(w.dp, h.dp), state = state) }
            val root = FrameLayout(app)
            root.addView(remote.apply(app, root))
            val px = { dp: Int -> dp * 2 }
            root.measure(View.MeasureSpec.makeMeasureSpec(px(w), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(px(h), View.MeasureSpec.EXACTLY))
            root.layout(0, 0, px(w), px(h))
            val bmp = Bitmap.createBitmap(px(w), px(h), Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
            File(dir, "widget-${w}x$h-deck$deck-$card-$shown.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
