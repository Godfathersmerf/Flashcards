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
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Text on a big widget has to be big, whole and inside its card. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextSizeTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun widget(w: Int, h: Int, deck: Int, card: Int, shown: Boolean): FrameLayout {
        val state = preferencesOf(
            intPreferencesKey("deck") to deck, booleanPreferencesKey("shown") to shown,
            stringPreferencesKey("queue$deck") to "$card,1,2", stringPreferencesKey("day$deck") to Stats.today().toString(),
        )
        val remote = runBlocking { KanaWidget().compose(app, size = DpSize(w.dp, h.dp), state = state) }
        return FrameLayout(app).apply {
            addView(remote.apply(app, this))
            measure(View.MeasureSpec.makeMeasureSpec(w * 2, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h * 2, View.MeasureSpec.EXACTLY))
            layout(0, 0, w * 2, h * 2)
        }
    }

    private fun texts(v: View): List<TextView> = when (v) {
        is TextView -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** The texts that are cut short: with "…", or by an edge of a view around them. */
    private fun cut(root: ViewGroup) = texts(root).filter { t ->
        val l = t.layout ?: return@filter false
        var bad = (0 until l.lineCount).any { l.getEllipsisCount(it) > 0 } || l.height > t.height
        var y = 0; var v: View = t
        while (v !== root) { y += v.top; v = v.parent as View; if (y < 0 || y + t.height > v.height) bad = true }
        bad
    }.map { it.text.toString() }

    private fun save(root: View, name: String) {
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File("build/car").apply { mkdirs() }.resolve("size-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun answersOnABigWidgetAreBigAndWhole() {
        val decks = CardStore.decks(app)
        Form.entries.forEach { f -> decks[5].bank!!.rules.indexOfFirst { it.form == f }.let { Sentences.introRead(app, decks[5], decks[5].cards[it]) } }
        val problems = mutableListOf<String>()
        for ((w, h) in listOf(428 to 704, 360 to 500)) for (d in decks.indices) {
            // Every word and sentence rule at Matt's size; a sample of the rest.
            for (i in decks[d].cards.indices step (if (w < 428) 7 else if (d >= 4) 1 else 5)) {
                val root = widget(w, h, d, i, true)
                cut(root).forEach { problems += "$w ${decks[d].cards[i].front}: $it" }
                // What Matt couldn't read was 12 and 13 sp. The count and the week chart (on the kana tabs) are not part of the answer.
                if (w == 428 && d >= 2) texts(root).filter { it.text.any { c -> c.isLetter() } && it.textSize / 2 < 15 && !it.text.contains("/") }
                    .forEach { problems += "small ${it.textSize / 2} ${decks[d].cards[i].front}: ${it.text}" }
            }
        }
        assertTrue(problems.size.toString() + " " + problems.take(40).joinToString("\n"), problems.isEmpty())
    }

    @Test fun drawsBigWidgets() {
        val decks = CardStore.decks(app)
        save(widget(428, 704, 5, 0, false), "intro")
        Form.entries.forEach { f -> decks[5].bank!!.rules.indexOfFirst { it.form == f }.let { Sentences.introRead(app, decks[5], decks[5].cards[it]) } }
        val and = decks[5].cards.indexOfFirst { it.front == "And then (食べる type)" }
        for ((d, i) in listOf(4 to 6, 4 to 3, 4 to 38, 2 to 0, 3 to 5, 0 to 0, 5 to 5, 5 to and)) for (shown in listOf(false, true)) save(widget(428, 704, d, i, shown), "428-$d-$i-$shown")
        for ((d, i) in listOf(4 to 6, 4 to 3, 5 to and, 2 to 0)) for ((w, h) in listOf(250 to 250, 340 to 400, 360 to 500)) save(widget(w, h, d, i, true), "$w-$d-$i-true")
    }
}
