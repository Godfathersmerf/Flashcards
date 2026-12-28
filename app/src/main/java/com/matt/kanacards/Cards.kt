package com.matt.kanacards

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** One reading of a kanji and when it's used, e.g. もく, "in words", 木曜日, Thursday. */
data class Use(val reading: String, val whenUsed: String, val example: String, val gloss: String)
/** One part of a kanji, e.g. 亻 "person". */
data class Part(val char: String, val name: String)

data class Card(
    val front: String, val reading: String, val note: String, val speak: String,
    val uses: List<Use> = emptyList(), val parts: List<Part> = emptyList(), val hint: String = "",
)
data class Deck(val name: String, val key: String, val cards: List<Card>)

/** The decks come from cards.json: a downloaded copy if there is one, otherwise the one built into the app. */
object CardStore {
    // Where "Check for new cards" looks. It only works while the repo is public.
    const val CARDS_URL =
        "https://raw.githubusercontent.com/Godfathersmerf/flashcards/main/app/src/main/assets/cards.json"

    @Volatile private var cached: List<Deck>? = null

    private fun downloaded(context: Context) = File(context.filesDir, "cards.json")

    fun decks(context: Context): List<Deck> = cached ?: synchronized(this) {
        cached ?: load(context).also { cached = it }
    }

    /** The newer of the built-in list and a downloaded one, by their "version" number. */
    private fun load(context: Context): List<Deck> {
        val builtIn = context.assets.open("cards.json").bufferedReader().use { it.readText() }
        val file = downloaded(context)
        if (file.exists()) runCatching {
            val text = file.readText()
            if (version(text) >= version(builtIn)) return parse(text)
        }
        return parse(builtIn)
    }

    private fun version(text: String) = runCatching { JSONObject(text).optInt("version", 0) }.getOrDefault(0)

    fun parse(text: String): List<Deck> {
        val decks = JSONObject(text).getJSONArray("decks")
        return (0 until decks.length()).map { i ->
            val d = decks.getJSONObject(i)
            val cards = d.getJSONArray("cards")
            Deck(
                name = d.getString("name"),
                key = d.optString("key", d.getString("name").take(1)),
                cards = (0 until cards.length()).map { j ->
                    val c = cards.getJSONObject(j)
                    val uses = c.optJSONArray("uses")
                    val parts = c.optJSONArray("parts")
                    Card(
                        front = c.getString("front"),
                        reading = c.optString("reading"),
                        note = c.optString("note"),
                        speak = c.optString("speak", c.getString("front")),
                        uses = (0 until (uses?.length() ?: 0)).map { k ->
                            val u = uses!!.getJSONObject(k)
                            Use(u.optString("r"), u.optString("when"), u.optString("ex"), u.optString("gloss"))
                        },
                        parts = (0 until (parts?.length() ?: 0)).map { k ->
                            val x = parts!!.getJSONObject(k)
                            Part(x.optString("c"), x.optString("n"))
                        },
                        hint = c.optString("hint"),
                    )
                },
            )
        }.filter { it.cards.isNotEmpty() }
    }

    /** Downloads the card list. Returns how many cards it has, or throws if it can't. Call off the main thread. */
    fun refresh(context: Context): Int {
        val conn = URL(CARDS_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        val text = try {
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
        val decks = parse(text)
        require(decks.isNotEmpty()) { "No cards in the list" }
        downloaded(context).writeText(text)
        cached = decks
        return decks.sumOf { it.cards.size }
    }
}
