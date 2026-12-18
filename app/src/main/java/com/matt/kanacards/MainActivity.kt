package com.matt.kanacards

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A small setup screen: check the Japanese voice, add the widget, get new cards. */
class MainActivity : Activity() {
    private val scope: CoroutineScope = MainScope()
    private lateinit var voiceStatus: TextView
    private lateinit var cardStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
            setBackgroundColor(Color.parseColor("#4C5A16"))
        }
        fun text(s: String, size: Float, color: String = "#FFFFFF") = TextView(this).apply {
            text = s; textSize = size; setTextColor(Color.parseColor(color)); setPadding(0, pad / 2, 0, pad / 2)
        }.also { col.addView(it) }
        fun button(s: String, onClick: () -> Unit) = Button(this).apply {
            text = s; isAllCaps = false; setOnClickListener { onClick() }
        }.also { col.addView(it) }

        text("Kana Cards", 28f)
        text("Hiragana, katakana and N5 kanji on your home screen. Tap 🔊 on a card to hear it.", 16f, "#CBCFBB")

        text("Voice", 20f)
        voiceStatus = text("Checking the Japanese voice…", 15f, "#CBCFBB")
        button("Test the voice") { scope.launch { Speaker.say(this@MainActivity, "こんにちは") } }
        button("Install Japanese voice") {
            runCatching { startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
        }
        button("Open voice settings") {
            runCatching { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                .onFailure { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
        }

        text("Widget", 20f)
        text("Long-press your home screen, tap Widgets, and find Kana Cards. Or tap below.", 15f, "#CBCFBB")
        button("Add the widget to my home screen") {
            val mgr = AppWidgetManager.getInstance(this)
            if (mgr.isRequestPinAppWidgetSupported) mgr.requestPinAppWidget(ComponentName(this, KanaWidgetReceiver::class.java), null, null)
        }

        text("Cards", 20f)
        cardStatus = text(countText(), 15f, "#CBCFBB")
        button("Check for new cards") { refresh() }

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#4C5A16")); addView(col) }
        setContentView(scroll)
        col.gravity = Gravity.START
    }

    override fun onResume() {
        super.onResume()
        scope.launch {
            voiceStatus.text = when (Speaker.japaneseStatus(this@MainActivity)) {
                null -> "The phone's voice engine didn't start. Try Open voice settings and pick Speech Services by Google."
                TextToSpeech.LANG_MISSING_DATA, TextToSpeech.LANG_NOT_SUPPORTED ->
                    "No Japanese voice yet. Tap Install Japanese voice, or in voice settings install Japanese voice data."
                else -> "Japanese voice is ready ✓"
            }
        }
    }

    private fun countText(): String {
        val decks = CardStore.decks(this)
        return decks.joinToString(" · ") { "${it.name} ${it.cards.size}" }
    }

    private fun refresh() {
        cardStatus.text = "Checking…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { CardStore.refresh(this@MainActivity) } }
            result.onSuccess {
                KanaWidget().updateAll(this@MainActivity)
                cardStatus.text = "Updated ✓  " + countText()
            }.onFailure {
                cardStatus.text = "Couldn't get new cards (${it.message}). New cards also come with each app update.\n" + countText()
            }
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
