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
    private lateinit var statsText: TextView
    private lateinit var voiceChoice: Button
    private lateinit var clipStatus: TextView
    private var downloading = false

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
        text("Hiragana, katakana and N5 kanji on your home screen. Tap 🔊 on a card to hear it in Google Translate's voice. Clips are saved, so cards you've heard play offline.", 16f, "#CBCFBB")

        text("Voice", 20f)
        voiceStatus = text("Checking the Japanese voice…", 15f, "#CBCFBB")
        voiceChoice = button("") {
            Speaker.setUsesGoogle(this, !Speaker.usesGoogle(this)); showVoiceChoice()
        }
        showVoiceChoice()
        button("Test the voice") { scope.launch { Speaker.say(this@MainActivity, "こんにちは") } }
        clipStatus = text("", 14f, "#CBCFBB")
        button("Download Google voice for all cards") { downloadClips() }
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

        text("Progress", 20f)
        statsText = text("", 15f, "#FFFFFF")
        text("Every Got it and Again is saved in stats.json: right and wrong per card, time per card (only answers under 10 seconds), and totals by day and week.", 14f, "#CBCFBB")
        button("Save stats.json to my phone") {
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "kana-stats-${Stats.today()}.json"),
                SAVE_STATS,
            )
        }

        text("Cards", 20f)
        cardStatus = text(countText(), 15f, "#CBCFBB")
        button("Check for new cards") { refresh() }

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#4C5A16")); addView(col) }
        setContentView(scroll)
        col.gravity = Gravity.START
    }

    private fun showVoiceChoice() {
        voiceChoice.text = if (Speaker.usesGoogle(this)) "Voice: Google Translate (tap to use the phone's voice)"
        else "Voice: phone's voice (tap to use Google Translate)"
    }

    private fun allSpeech() = CardStore.decks(this).flatMap { d -> d.cards.map { it.speak } }.distinct()

    private fun showClipStatus(extra: String? = null) {
        val all = allSpeech()
        val have = all.count { Speaker.hasClip(this, it) }
        val problem = Speaker.lastProblem(this)
        clipStatus.text = listOfNotNull(
            "Google voice saved for $have of ${all.size} cards. Saved clips play on the widget even without internet.",
            extra,
            problem?.let { "Last voice problem: $it" },
        ).joinToString("\n")
    }

    /** Saves Google's clip for every card while the app is open, so the widget never needs the internet. */
    private fun downloadClips() {
        if (downloading) return
        val all = allSpeech()
        if (all.all { Speaker.hasClip(this, it) }) return
        downloading = true
        scope.launch {
            val failed = Speaker.downloadAll(this@MainActivity, all) { done, total ->
                runOnUiThread { showClipStatus("Downloading $done of $total…") }
            }
            downloading = false
            showClipStatus(if (failed > 0) "$failed couldn't download. Tap Download to try again." else "All downloaded ✓")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != SAVE_STATS || resultCode != RESULT_OK || uri == null) return
        val ok = runCatching {
            val file = Stats.file(this)
            contentResolver.openOutputStream(uri)!!.use { out ->
                if (file.exists()) file.inputStream().use { it.copyTo(out) } else out.write("{}".toByteArray())
            }
        }.isSuccess
        android.widget.Toast.makeText(this, if (ok) "Saved stats.json" else "Couldn't save the file", android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        statsText.text = Stats.summary(this)
        showClipStatus()
        if (Speaker.usesGoogle(this)) downloadClips()
        scope.launch {
            voiceStatus.text = when (Speaker.japaneseStatus(this@MainActivity)) {
                null -> "The phone's voice engine didn't start. Try Open voice settings and pick Speech Services by Google."
                TextToSpeech.LANG_MISSING_DATA, TextToSpeech.LANG_NOT_SUPPORTED ->
                    "No Japanese voice yet. Tap Install Japanese voice, or in voice settings install Japanese voice data."
                else -> "Phone's Japanese voice is ready ✓ (used when Google Translate can't be reached)"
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

    companion object { private const val SAVE_STATS = 7 }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
