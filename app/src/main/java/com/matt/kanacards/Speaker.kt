package com.matt.kanacards

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** Speaks Japanese with the phone's own text-to-speech voice. */
object Speaker {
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
        warmUp(context)
        val ok = withTimeoutOrNull(5000) { ready.await() } ?: false
        val t = tts
        if (!ok || t == null) {
            tts?.shutdown(); tts = null
            toast(context, "The phone's voice didn't start. Open Kana Cards to check it.")
            return
        }
        val lang = t.setLanguage(Locale.JAPAN)
        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
            toast(context, "No Japanese voice yet. Open Kana Cards to install it.")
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
        withTimeoutOrNull(8000) { done.await() }
    }

    private fun toast(context: Context, text: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
        }
    }
}
