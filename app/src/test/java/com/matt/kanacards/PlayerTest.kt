package com.matt.kanacards

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.time.Duration
import org.junit.Assert.*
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
        assertEquals(listOf("Today's cards") + CardStore.decks(app).map { it.name }, items.map { it.description.title.toString() })
    }

    @Test fun showsTheCardThenTheAnswerAndSkips() {
        Speaker.setUsesGoogle(app, false)
        val s = Robolectric.setupService(PlayerService::class.java)
        val c = MediaController(app, s.sessionToken!!)
        fun title() = shadowlessTitle(c)
        assertEquals(PlaybackState.STATE_PAUSED, c.playbackState!!.state)
        s.play()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(PlaybackState.STATE_PLAYING, c.playbackState!!.state)
        assertEquals("あ", title())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PlayerService.THINK_MS + 100))
        assertEquals("あ  a", title())
        s.skip(1)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("い", title())
        assertEquals(PlaybackState.STATE_PLAYING, c.playbackState!!.state)
        s.pause()
        assertEquals(PlaybackState.STATE_PAUSED, c.playbackState!!.state)
        s.skip(-1)
        assertEquals("あ", title())
    }

    private fun shadowlessTitle(c: MediaController) = c.metadata!!.getString(MediaMetadata.METADATA_KEY_TITLE)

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
        val long = decks.flatMap { it.cards }.maxBy { it.meaning.length }
        File(dir, "long.png").outputStream().use { CarArt.draw(long, true).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
