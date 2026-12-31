package com.matt.kanacards

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/**
 * Speaks Japanese. First choice is Google Translate's voice: the clip is downloaded once and kept, so a
 * card heard before plays offline too. If that fails (no internet, or Google changes the link), the
 * phone's own text-to-speech voice says it instead.
 */
object Speaker {
    private const val PREFS = "voice"
    private const val USE_GOOGLE = "useGoogle"
    private const val AUTOPLAY = "autoplay"

    fun usesGoogle(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(USE_GOOGLE, true)

    fun setUsesGoogle(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(USE_GOOGLE, on).apply()

    /** Whether a kanji or word card says its word by itself when the answer shows. */
    fun autoplays(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(AUTOPLAY, true)

    fun setAutoplays(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(AUTOPLAY, on).apply()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var auto: Job? = null

    /**
     * Says [text] without making the caller wait: Android holds back the next widget tap until the one before
     * it is finished, so waiting for the word would make Got it feel stuck.
     */
    @Synchronized
    fun autoplay(context: Context, text: String) {
        auto?.cancel()
        val app = context.applicationContext
        auto = scope.launch { say(app, text) }
    }

    @Synchronized
    fun stopAutoplay() { auto?.cancel(); auto = null }

    private var tts: TextToSpeech? = null
    private var ready = CompletableDeferred<Boolean>()

    /** Starts the voice engine early, so the first tap speaks quickly. */
    fun warmUp(context: Context) {
        if (tts != null) return
        ready = CompletableDeferred()
        val r = ready
        tts = TextToSpeech(context.applicationContext) { status -> r.complete(status == TextToSpeech.SUCCESS) }
    }

    /** Returns the voice engine's answer for Japanese, or null if the engine didn't start. */
    suspend fun japaneseStatus(context: Context): Int? {
        warmUp(context)
        val ok = withTimeoutOrNull(5000) { ready.await() } ?: false
        return if (ok) tts?.isLanguageAvailable(Locale.JAPAN) else null
    }

    suspend fun say(context: Context, text: String) {
        if (usesGoogle(context) && playGoogle(context, text)) return
        sayWithPhone(context, text)
    }

    /** Plays Google Translate's Japanese voice for [text]. Returns false if it couldn't. */
    private suspend fun playGoogle(context: Context, text: String): Boolean {
        val got = withContext(Dispatchers.IO) { runCatching { googleClip(context, text) } }
        val clip = got.getOrElse { note(context, "Couldn't get Google's clip for $text: ${it.message ?: it.javaClass.simpleName}"); return false }
        val done = CompletableDeferred<Boolean>()
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            player.setDataSource(clip.path)
            player.setOnCompletionListener { done.complete(true) }
            player.setOnErrorListener { _, _, _ -> done.complete(false); true }
            player.prepare()
            player.start()
            val ok = withTimeoutOrNull(10000) { done.await() } ?: true
            note(context, if (ok) null else "Google's clip for $text wouldn't play")
            ok
        } catch (e: CancellationException) {
            throw e // Paused or skipped mid-word: the clip is fine, so keep it.
        } catch (e: Exception) {
            clip.delete()
            note(context, "Google's clip for $text wouldn't play: ${e.message}")
            false
        } finally {
            player.release()
        }
    }

    /** Remembers the last time the Google voice failed (null = it just worked), for the app screen. */
    private fun note(context: Context, problem: String?) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lastProblem", problem).apply()

    fun lastProblem(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lastProblem", null)

    private fun clipFile(context: Context, text: String): File {
        val dir = File(context.filesDir, "voice").apply { mkdirs() }
        val name = MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$name.mp3")
    }

    fun hasClip(context: Context, text: String) = clipFile(context, text).length() > 0

    /**
     * Downloads Google's clip for every card that doesn't have one yet. Run while the app is open:
     * Android can block the internet for a widget tap, but a saved clip plays without it.
     * Returns how many failed.
     */
    suspend fun downloadAll(context: Context, texts: List<String>, progress: (done: Int, total: Int) -> Unit): Int {
        val missing = texts.distinct().filterNot { hasClip(context, it) }
        var failed = 0
        missing.forEachIndexed { i, t ->
            val ok = withContext(Dispatchers.IO) { runCatching { googleClip(context, t) }.isSuccess }
            if (!ok) failed++
            progress(i + 1, missing.size)
            delay(120) // Go gently, so Google doesn't refuse.
        }
        return failed
    }

    /** The saved clip for [text], downloading it the first time. */
    private fun googleClip(context: Context, text: String): File {
        val file = clipFile(context, text)
        val dir = file.parentFile!!
        val name = file.nameWithoutExtension
        if (file.length() > 0) return file
        val url = "https://translate.google.com/translate_tts?ie=UTF-8&tl=ja&client=tw-ob&q=" +
            URLEncoder.encode(text, "UTF-8")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 4000
        conn.readTimeout = 5000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
        try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            check(conn.contentType?.startsWith("audio") == true) { "Not audio" }
            val tmp = File(dir, "$name.part")
            conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(tmp.length() > 0) { "Empty clip" }
            tmp.renameTo(file)
        } finally {
            conn.disconnect()
        }
        return file
    }

    /** Says an English meaning with the phone's voice, or nothing if it has no English. */
    suspend fun sayEnglish(context: Context, text: String) = sayWithPhone(context, text, Locale.US)

    /** Says [text] with the phone's own text-to-speech voice. */
    suspend fun sayWithPhone(context: Context, text: String, locale: Locale = Locale.JAPAN) {
        warmUp(context)
        val ok = withTimeoutOrNull(5000) { ready.await() } ?: false
        val t = tts
        if (!ok || t == null) {
            tts?.shutdown(); tts = null
            toast(context, "The phone's voice didn't start. Open Kana Cards to check it.")
            return
        }
        val lang = t.setLanguage(locale)
        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
            if (locale == Locale.JAPAN) toast(context, "No Japanese voice yet. Open Kana Cards to install it.")
            return
        }
        val done = CompletableDeferred<Unit>()
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { done.complete(Unit) }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { done.complete(Unit) }
        })
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "card")
        // Stay alive until the word is spoken, so the phone doesn't stop the app mid-word.
        try {
            withTimeoutOrNull(8000) { done.await() }
        } catch (e: CancellationException) {
            t.stop() // Paused or skipped mid-word.
            throw e
        }
    }

    private fun toast(context: Context, text: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
        }
    }
}
