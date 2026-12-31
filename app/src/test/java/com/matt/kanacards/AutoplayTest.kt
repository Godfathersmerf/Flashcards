package com.matt.kanacards

import android.app.Application
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Kanji and word cards say their word when the answer shows, and only then. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AutoplayTest {
    private val app = RuntimeEnvironment.getApplication()
    private val decks get() = CardStore.decks(app)

    /** What plays with the deck's third card on the widget. */
    private fun said(d: Int, shown: Boolean) = autoplayText(app, preferencesOf(
        intPreferencesKey("deck") to d, booleanPreferencesKey("shown") to shown,
        stringPreferencesKey("queue$d") to "2,0,1", stringPreferencesKey("day$d") to Stats.today().toString(),
    ), decks)

    @After fun on() = Speaker.setAutoplays(app, true)

    @Test fun onlyKanjiAndWordsAndOnlyOnShow() {
        val speaking = decks.indices.filter { said(it, true) != null }
        assertEquals(listOf("Kanji N5", "Kanji N4", "Words"), speaking.map { decks[it].name })
        for (d in speaking) assertEquals(decks[d].cards[2].speak, said(d, true))
        for (d in decks.indices) assertNull(decks[d].name, said(d, false))
    }

    @Test fun canBeTurnedOff() {
        Speaker.setAutoplays(app, false)
        for (d in decks.indices) assertNull(said(d, true))
    }
}
