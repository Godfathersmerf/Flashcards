package com.matt.kanacards

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerTest {
    private val app = RuntimeEnvironment.getApplication()

    @Test fun carListsEveryDeck() {
        val s = Robolectric.setupService(PlayerService::class.java)
        assertTrue(s.children(PlayerService.ROOT).all { it.isBrowsable })
        val items = s.children(PlayerService.FOLDER)
        assertTrue(items.all { it.isPlayable })
        assertEquals(listOf("Kanji and words") + CardStore.decks(app).filter { it.bank == null }.map { it.name }, items.map { it.description.title.toString() })
    }

    @Test fun playsKanjiAndWordsUnlessYouPickKana() {
        val s = Robolectric.setupService(PlayerService::class.java)
        val decks = CardStore.decks(app)
        fun playing() = s.list.map { decks[it.deck].name }
        assertEquals(setOf("Kanji N5", "Kanji N4", "Words"), playing().toSet())
        assertEquals("every deck gets a turn at the start", 3, playing().take(3).toSet().size)
        s.start(PlayerService.DECK + 1)
        assertEquals(setOf("Katakana"), playing().toSet())
        s.start(PlayerService.TODAY)
        assertEquals(setOf("Kanji N5", "Kanji N4", "Words"), playing().toSet())
        s.pause()
    }

    @Test fun showsTheCardThenTheAnswerAndSkips() {
        Speaker.setUsesGoogle(app, false)
        val s = Robolectric.setupService(PlayerService::class.java)
        assertFalse(s.playing)
        s.start(PlayerService.DECK + 0) // Hiragana
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(s.playing)
        assertEquals("あ", s.title)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PlayerService.THINK_MS + 100))
        assertEquals("あ  a", s.title)
        s.next()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("い", s.title)
        assertTrue(s.playing)
        s.pause()
        assertFalse(s.playing)
    }

    private fun player(id: String) = Robolectric.setupService(PlayerService::class.java).also {
        Speaker.setUsesGoogle(app, false)
        it.start(id); settle()
    }
    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun nextShowsTheAnswerThenMeansGotIt() {
        val s = player(PlayerService.DECK + 0)
        val deck = CardStore.decks(app)[0]
        assertEquals("あ", s.title)
        s.next(); settle()
        assertEquals("あ  a", s.title)
        assertTrue(Srs.isForToday(app, deck, deck.cards[0])) // Only looked at so far.
        s.next(); settle()
        assertEquals("い", s.title)
        assertTrue(s.playing)
        assertEquals(1, Srs.learned(app, deck))
        assertFalse(Srs.isForToday(app, deck, deck.cards[0]))
        // The same while paused, without starting to play.
        s.pause()
        s.next()
        assertEquals("い  i", s.title)
        s.next()
        assertEquals("う", s.title)
        assertFalse(s.playing)
        assertEquals(2, Srs.learned(app, deck))
    }

    @Test fun backMeansMissedAndTheCardComesBack() {
        val s = player(PlayerService.DECK + 0)
        val deck = CardStore.decks(app)[0]
        s.pause()
        s.missed() // On the question: it shows the answer.
        assertEquals("あ  a", s.title)
        assertEquals(1, Srs.level(app, deck, deck.cards[0]))
        s.next() // Already marked, so this only moves on.
        assertEquals("い", s.title)
        assertEquals(0, Srs.passes(app, deck, deck.cards[0]))
        assertEquals(listOf(0, 1, 2, 3, 0), s.list.take(5).map { it.card })
        s.next(); s.missed() // On the answer: straight to the next card.
        assertEquals("う", s.title)
        assertEquals(1, Srs.level(app, deck, deck.cards[1]))
        // Right the next time round: one pass of three, and it comes back again.
        repeat(4) { s.next() }
        assertEquals("あ", s.title)
        s.next(); s.next()
        assertEquals(1, Srs.passes(app, deck, deck.cards[0]))
        assertTrue(CardRef(0, 0) in s.list.drop(5))
    }

    @Test fun listeningMarksNothingAndExtraRoundsKeepTheDate() {
        val s = player(PlayerService.DECK + 0)
        val deck = CardStore.decks(app)[0]
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20)) }
        assertEquals(0, Srs.learned(app, deck))
        assertTrue(deck.cards.none { Srs.has(app, Srs.key(deck, it)) })
        s.pause()
        deck.cards.forEach { Srs.answer(app, deck, it, true) }
        s.start(PlayerService.DECK + 0); s.pause()
        val due = Srs.nextDue(app, deck)
        s.next(); s.next()
        assertEquals(due, Srs.nextDue(app, deck))
        assertEquals(deck.cards.size, Srs.learned(app, deck))
    }

    /** Leaves no review records behind, for this test or the next. */
    @Before @After fun forget() {
        for (name in listOf("cards", "newDone", "extraNew", "rightToday", "missed", "level")) {
            val f = Srs::class.java.getDeclaredField(name).apply { isAccessible = true }
            (f.get(Srs) as HashMap<*, *>).clear()
        }
        Srs::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(Srs, null)
        File(app.filesDir, "srs.json").writeText("{}")
    }

    @Test fun providerServesOnlyCards() {
        val p = Robolectric.setupContentProvider(ArtProvider::class.java, "com.matt.kanacards.art")
        val bmp = ParcelFileDescriptor.AutoCloseInputStream(p.openFile(CarArt.uri(app, CardRef(2, 0), true), "r")).use { BitmapFactory.decodeStream(it) }
        assertEquals(800, bmp.width)
        for (bad in listOf("9/0/0", "0/999/0", "0/0", "..%2F..%2Fstats.json/0/0")) {
            assertThrows(FileNotFoundException::class.java) { p.openFile(Uri.parse("content://com.matt.kanacards.art/$bad"), "r") }
        }
    }

    /** Pictures to look at after a build. */
    @Test fun drawsPictures() {
        val dir = File("build/car").apply { mkdirs() }
        val decks = CardStore.decks(app)
        for ((d, i) in listOf(0 to 0, 2 to 0, 2 to 96, 3 to 0)) for (shown in listOf(false, true)) {
            File(dir, "$d-$i-$shown.png").outputStream().use { CarArt.draw(decks[d].cards[i], shown).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        // The longest meanings, to see that they still fit.
        val long = decks.filter { it.bank == null }.flatMap { it.cards }.maxBy { it.meaning.length }
        File(dir, "long.png").outputStream().use { CarArt.draw(long, true).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
