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
    private lateinit var difficultText: TextView
    private lateinit var formBars: LinearLayout
    private lateinit var voiceChoice: Button
    private lateinit var autoplayChoice: Button
    private lateinit var clipStatus: TextView
    private lateinit var wordsChoice: Button
    private var downloading = false
    private lateinit var updateStatus: TextView
    private lateinit var updateButton: Button
    private var update: Updater.Update? = null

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
        text("Hiragana, katakana, kanji and common words on your home screen. Tap 🔊 on a card to hear it in Google Translate's voice. Clips are saved, so cards you've heard play offline.", 16f, "#CBCFBB")

        text("Voice", 20f)
        voiceStatus = text("Checking the Japanese voice…", 15f, "#CBCFBB")
        voiceChoice = button("") {
            Speaker.setUsesGoogle(this, !Speaker.usesGoogle(this)); showVoiceChoice()
        }
        showVoiceChoice()
        autoplayChoice = button("") {
            Speaker.setAutoplays(this, !Speaker.autoplays(this)); showAutoplayChoice()
        }
        showAutoplayChoice()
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

        text("Words and sentences", 20f)
        text("The 語 tab teaches common words, with their forms, their kanji and a sentence: up to 5 new words a day. " +
            "The 文 tab uses those words in sentences: you fill in a verb form, an adjective or a particle, up to 10 a day. It opens once you've studied ${Sentences.VERBS_NEEDED} verbs in 語. " +
            "Turn both off to go back to only kana and kanji. Your progress in every tab is kept either way.", 15f, "#CBCFBB")
        wordsChoice = button("") {
            CardStore.setShowsWords(this, !CardStore.showsWords(this))
            showWordsChoice()
            cardStatus.text = countText()
            showClipStatus()
            if (Speaker.usesGoogle(this)) downloadClips()
            scope.launch { redrawAll(this@MainActivity) }
        }
        showWordsChoice()

        text("Difficult cards", 20f)
        text("Each time you miss a card, its level goes up by one and it needs ${Srs.MISSED_RIGHT} right answers in a row before it counts as known. " +
            "To mark a card yourself, tap Difficult (or 🚩 on a smaller widget): it then needs ${Srs.DIFFICULT_RIGHT}. Another miss starts the count over. " +
            "A marked card keeps coming round, a few cards apart, and carries on the next day if you stop. " +
            "Once it passes, the mark clears itself and the card is back the next day. Tap the mark to take it off sooner.", 15f, "#CBCFBB")
        difficultText = text("", 15f)

        text("In the car", 20f)
        text("Kana Cards shows up in Android Auto as a music app: the card fills the player, then the answer is spoken. " +
            "The first time, in the phone's Android Auto settings, tap Version and permission info about 10 times, open the menu (three dots), Developer settings, " +
            "and turn on Unknown sources. Listening doesn't change your review dates.", 15f, "#CBCFBB")
        button("Play the cards on this phone") {
            startForegroundService(Intent(this, PlayerService::class.java).setAction(PlayerService.PLAY))
        }

        text("Progress", 20f)
        statsText = text("", 15f, "#FFFFFF")
        formBars = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { col.addView(it) }
        text("The app keeps these stats by itself, inside the app. Nothing to save by hand. Updates keep them.", 14f, "#CBCFBB")
        button("Export a copy of the stats file (optional)") {
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "kana-stats-${Stats.today()}.json"),
                SAVE_STATS,
            )
        }

        text("Updates", 20f)
        updateStatus = text("Build ${Updater.installed(this)}", 15f, "#CBCFBB")
        updateButton = button("Check for updates") { if (update != null) installUpdate() else checkUpdate() }

        text("Cards", 20f)
        cardStatus = text(countText(), 15f, "#CBCFBB")
        button("Check for new cards") { refresh() }

        // Looks for a new build once a day and shows a notification when there is one.
        Updater.watch(this)
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#4C5A16")); addView(col) }
        setContentView(scroll)
        col.gravity = Gravity.START
    }

    private fun showVoiceChoice() {
        voiceChoice.text = if (Speaker.usesGoogle(this)) "Voice: Google Translate (tap to use the phone's voice)"
        else "Voice: phone's voice (tap to use Google Translate)"
    }

    private fun showAutoplayChoice() {
        autoplayChoice.text = if (Speaker.autoplays(this)) "Say kanji and words by themselves on Show: on (tap to turn off)"
        else "Say kanji and words by themselves on Show: off (tap to turn on)"
    }

    private fun showWordsChoice() {
        wordsChoice.text = if (CardStore.showsWords(this)) "語 and 文 tabs: on (tap to hide them)" else "語 and 文 tabs: off (tap to show them)"
    }

    override fun onPause() { Updater.listener = null; super.onPause() }

    /** Asks GitHub whether a newer build is out. */
    private fun checkUpdate() {
        updateStatus.text = "Build ${Updater.installed(this)} · checking…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Updater.check(this@MainActivity) } }
            r.onSuccess { u ->
                update = u
                updateStatus.text = if (u == null) "Build ${Updater.installed(this@MainActivity)} · up to date ✓"
                else "Build ${u.code} is ready (you have ${Updater.installed(this@MainActivity)})."
                updateButton.text = if (u == null) "Check for updates" else "Install build ${u.code}"
            }.onFailure {
                updateStatus.text = "Build ${Updater.installed(this@MainActivity)} · couldn't check (${it.message})"
            }
        }
    }

    /** Downloads the new build and hands it to Android, which asks you to confirm. */
    private fun installUpdate() {
        val u = update ?: return
        if (!Updater.allowed(this)) {
            updateStatus.text = "Allow Kana Cards to install updates, then come back and tap Install again."
            startActivity(Updater.allowScreen(this))
            return
        }
        updateStatus.text = "Downloading build ${u.code}…"
        updateButton.isEnabled = false
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Updater.install(this@MainActivity, u) } }
            updateButton.isEnabled = true
            r.onFailure { updateStatus.text = it.message ?: "The update didn't download. Try again." }
        }
    }

    private fun allSpeech() = CardStore.decks(this).filter { it.bank == null }.flatMap { d -> d.cards.map { it.speak } }.distinct()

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
        // Sentences change every time, so only the ones coming up today are saved.
        val all = allSpeech() + Sentences.upcoming(this)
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
        val marked = CardStore.decks(this).flatMap { d -> d.cards.mapNotNull { x -> Srs.difficult(this, d, x)?.let { m -> "${x.front} ${m.right}/${m.need}" + Srs.level(this, d, x).let { if (it > 0) " (level $it)" else "" } } } }
        difficultText.text = if (marked.isEmpty()) "No cards marked now." else "Marked now: " + marked.joinToString(" · ")
        showForms()
        cardStatus.text = countText()
        showClipStatus()
        if (Speaker.usesGoogle(this)) downloadClips()
        Updater.listener = Updater.Listener { problem -> runOnUiThread { if (problem.isNotEmpty()) updateStatus.text = problem } }
        checkUpdate()
        scope.launch {
            voiceStatus.text = when (Speaker.japaneseStatus(this@MainActivity)) {
                null -> "The phone's voice engine didn't start. Try Open voice settings and pick Speech Services by Google."
                TextToSpeech.LANG_MISSING_DATA, TextToSpeech.LANG_NOT_SUPPORTED ->
                    "No Japanese voice yet. Tap Install Japanese voice, or in voice settings install Japanese voice data."
                else -> "Phone's Japanese voice is ready ✓ (used when Google Translate can't be reached)"
            }
        }
    }

    /** This week's sentence results: a bar for each form, and the rule to work on. */
    private fun showForms() {
        formBars.removeAllViews()
        val deck = CardStore.decks(this).firstOrNull { it.bank != null } ?: return
        val results = Stats.formResults(this, deck)
        if (results.forms.isEmpty()) return
        val dp = resources.displayMetrics.density
        fun line(s: String, size: Float) = TextView(this).apply { text = s; textSize = size; setTextColor(Color.WHITE); setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt()) }
        formBars.addView(line("Sentences this week, right by form", 16f))
        for ((form, percent) in results.forms) {
            val color = Color.parseColor(if (percent < 70) "#E4F2A0" else "#CBCFBB")
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply { text = form; textSize = 14f; setTextColor(color) }, LinearLayout.LayoutParams((130 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
            val track = LinearLayout(this).apply { weightSum = 100f }
            track.addView(android.view.View(this).apply { setBackgroundColor(color) }, LinearLayout.LayoutParams(0, (10 * dp).toInt(), maxOf(2, percent).toFloat()))
            row.addView(track, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply { text = "$percent%"; textSize = 14f; setTextColor(color); gravity = Gravity.END }, LinearLayout.LayoutParams((48 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
            formBars.addView(row)
        }
        results.weakest?.let { formBars.addView(line("Work on: $it", 14f)) }
    }

    private fun countText(): String {
        val decks = CardStore.decks(this)
        return decks.joinToString("\n") { if (it.bank != null) "${it.name}: ${Srs.learned(this, it)} of ${it.cards.size} rules learned, up to ${it.bank.perDay} sentences a day" else "${it.name}: ${Srs.learned(this, it)} of ${it.cards.size} learned, up to ${it.newPerDay} new a day" } +
            "\nCards you know come back after 1 day, then about 3, 8, 20 days and so on."
    }

    private fun refresh() {
        cardStatus.text = "Checking…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { CardStore.refresh(this@MainActivity) } }
            result.onSuccess {
                redrawAll(this@MainActivity)
                cardStatus.text = "Updated ✓  " + countText()
            }.onFailure {
                cardStatus.text = "Couldn't get new cards (${it.message}). New cards also come with each app update.\n" + countText()
            }
        }
    }

    companion object { private const val SAVE_STATS = 7 }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
