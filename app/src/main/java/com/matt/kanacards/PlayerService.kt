package com.matt.kanacards

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser.MediaItem
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.service.media.MediaBrowserService
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Plays the cards like songs, so Android Auto gives them its full-screen music player with play, next and
 * back. The card is drawn as the cover picture (see CarArt). It shows a card, waits, then says the answer:
 *  - kana: the character, a pause, then its sound
 *  - kanji: the character and its Japanese readings, a pause, then the English meaning
 * Next shows the answer first, and goes to the next card once the answer is showing.
 * It never marks a card right or wrong, so listening doesn't change the review dates.
 */
class PlayerService : MediaBrowserService() {
    private val scope = MainScope()
    private var job: Job? = null
    private lateinit var session: MediaSession
    private lateinit var audio: AudioManager
    private lateinit var focus: AudioFocusRequest
    private var resumeOnFocus = false
    private var noisyOn = false

    private var listId = TODAY
    internal var list: List<CardRef> = emptyList()
        private set
    private var pos = 0
    private var shown = false
    /** The title now on the player. */
    internal var title = ""
        private set

    // Headphones or the car disconnected: stop talking instead of switching to the phone's speaker.
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Cards playing", NotificationManager.IMPORTANCE_LOW))
        audio = getSystemService(AudioManager::class.java)
        // Spoken words can't be talked over, so directions pause the cards instead of only lowering them.
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) play()
                    AudioManager.AUDIOFOCUS_LOSS -> pause()
                    else -> if (playing) { halt(); resumeOnFocus = true }
                }
            }
            .build()
        session = MediaSession(this, "KanaCards").apply {
            setCallback(Controls())
            setSessionActivity(
                PendingIntent.getActivity(this@PlayerService, 0, Intent(this@PlayerService, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
            isActive = true
        }
        sessionToken = session.sessionToken
        load(getSharedPreferences(PREFS, MODE_PRIVATE).getString("list", TODAY) ?: TODAY)
        publish()
    }

    override fun onDestroy() {
        pause()
        scope.cancel()
        session.release()
        super.onDestroy()
    }

    // ---- Android Auto's list of what can be played ----

    // The lists hold only the card decks, nothing personal, so any player may read them.
    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?) = BrowserRoot(ROOT, null)

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaItem>>) = result.sendResult(children(parentId))

    /** Android Auto wants only folders at the top, so the decks sit in one. */
    internal fun children(parentId: String): MutableList<MediaItem> = when (parentId) {
        ROOT -> mutableListOf(item(FOLDER, "Flash cards", null, MediaItem.FLAG_BROWSABLE))
        FOLDER -> {
            val decks = decks()
            val today = decks.mapIndexed { i, d -> Srs.todaysQueue(this, d, i).size }
            val items = mutableListOf(item(TODAY, "Kanji and words", "${usual(decks).sumOf { today[it] }} for today", MediaItem.FLAG_PLAYABLE))
            decks.forEachIndexed { i, d -> items += item(DECK + i, d.name, "${today[i]} for today", MediaItem.FLAG_PLAYABLE) }
            items
        }
        else -> mutableListOf()
    }

    private fun item(id: String, title: String, subtitle: String?, flag: Int) =
        MediaItem(MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(subtitle).build(), flag)

    // ---- Which cards, in which order ----

    /** Sentences are left out: hearing one would give its answer away. They come last, so the other decks keep their numbers. */
    private fun decks() = CardStore.decks(this).filter { it.bank == null }

    /** What plays unless you pick a deck: every deck but hiragana and katakana, whose cards have no meaning. */
    private fun usual(decks: List<Deck>) = decks.indices.filter { d -> decks[d].cards.any { it.meaning.isNotEmpty() } }

    /** Today's cards first, taking turns between the decks so a short drive has some of each, then the ones already learned, mixed. */
    private fun load(id: String) {
        val decks = decks()
        val only = id.removePrefix(DECK).toIntOrNull()?.takeIf { it in decks.indices }
        val which = if (only != null) listOf(only) else usual(decks)
        val today = which.flatMap { d -> Srs.todaysQueue(this, decks[d], d).mapIndexed { turn, i -> turn to CardRef(d, i) } }
            .sortedBy { it.first }.map { it.second }
        val known = which.flatMap { d -> Srs.known(this, decks[d]).map { CardRef(d, it) } }.shuffled()
        listId = if (only != null) id else TODAY
        list = (today + known).distinct().ifEmpty { which.flatMap { d -> decks[d].cards.indices.map { CardRef(d, it) } } }
        pos = 0
        shown = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("list", listId).apply()
    }

    private fun step(by: Int) {
        shown = false
        if (pos + by >= list.size) load(listId) else pos = maxOf(0, pos + by)
    }

    private fun card(): Card = list[pos].let { CardStore.all(this)[it.deck].cards[it.card] }

    // ---- Playing ----

    internal val playing get() = job?.isActive == true

    /** Plays from the current card. [flip] skips its question and goes straight to the answer. */
    internal fun play(flip: Boolean = false) {
        if (playing) return
        resumeOnFocus = false
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        // Keeps the cards going with the phone's screen off. While the car is connected they play even if Android says no.
        runCatching { startForegroundService(Intent(this, PlayerService::class.java)); foreground() }
        if (!noisyOn) {
            ContextCompat.registerReceiver(this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            noisyOn = true
        }
        job = scope.launch {
            var ask = !flip
            while (true) {
                val c = card()
                val kana = c.meaning.isEmpty()
                if (ask) {
                    shown = false; publish(true)
                    if (!kana) Speaker.say(this@PlayerService, c.speak)
                    delay(THINK_MS)
                }
                ask = true
                shown = true; publish(true)
                if (kana) Speaker.say(this@PlayerService, c.speak) else Speaker.sayEnglish(this@PlayerService, c.meaning)
                delay(NEXT_MS)
                step(1)
            }
        }
    }

    /** Stops the voice but keeps the place, and stays ready to go on. */
    private fun halt() {
        job?.cancel()
        job = null
        publish()
    }

    internal fun pause() {
        resumeOnFocus = false
        halt()
        audio.abandonAudioFocusRequest(focus)
        if (noisyOn) { unregisterReceiver(noisy); noisyOn = false }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
    }

    /** Next on a question flips the card. Otherwise it moves to another card. */
    internal fun skip(by: Int) {
        val was = playing
        val flip = by > 0 && !shown
        job?.cancel()
        job = null
        if (flip) shown = true else step(by)
        if (was) play(flip) else publish()
    }

    internal fun start(id: String) {
        job?.cancel()
        job = null
        load(id)
        play()
    }

    private inner class Controls : MediaSession.Callback() {
        override fun onPlay() = play()
        override fun onPause() = pause()
        override fun onStop() {
            pause()
            ServiceCompat.stopForeground(this@PlayerService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        override fun onSkipToNext() = skip(1)
        override fun onSkipToPrevious() = skip(-1)
        override fun onPlayFromMediaId(mediaId: String, extras: Bundle?) = start(mediaId)
        /** "Play kanji on Kana Cards". Anything it doesn't know plays kanji and words. */
        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            val i = decks().indexOfFirst { query.orEmpty().contains(it.name.substringBefore(' '), ignoreCase = true) }
            start(if (i >= 0) DECK + i else TODAY)
        }
    }

    // ---- What the car and the phone show ----

    private fun publish(isPlaying: Boolean = playing) {
        val ref = list[pos]
        val c = card()
        val deck = CardStore.all(this)[ref.deck].name
        title = if (shown && c.reading != c.front) "${c.front}  ${c.reading}" else c.front
        val line = when {
            !shown && c.meaning.isEmpty() -> "How do you say it?"
            !shown -> "What does it mean?"
            else -> c.meaning.ifEmpty { c.note }
        }
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "${ref.deck}/${ref.card}")
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, line)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, deck)
                .putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, CarArt.uri(this, ref, shown).toString())
                .build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or PlaybackState.ACTION_PLAY_FROM_SEARCH,
                )
                .setState(
                    if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (isPlaying) 1f else 0f,
                )
                .build(),
        )
        if (noisyOn) getSystemService(NotificationManager::class.java).notify(NOTE_ID, notification(title, line, isPlaying))
    }

    private fun foreground() {
        val c = card()
        ServiceCompat.startForeground(
            this, NOTE_ID, notification(c.front, CardStore.all(this)[list[pos].deck].name, true),
            if (android.os.Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
        )
    }

    private fun notification(title: String, line: String, isPlaying: Boolean): Notification {
        fun act(icon: Int, name: String, action: String) = Notification.Action.Builder(
            Icon.createWithResource(this, icon), name,
            PendingIntent.getForegroundService(this, 0, Intent(this, PlayerService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_cards)
            .setContentTitle(title).setContentText(line)
            .setContentIntent(session.controller.sessionActivity)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .addAction(act(android.R.drawable.ic_media_previous, "Back", BACK))
            .addAction(if (isPlaying) act(android.R.drawable.ic_media_pause, "Pause", PAUSE) else act(android.R.drawable.ic_media_play, "Play", PLAY))
            .addAction(act(android.R.drawable.ic_media_next, "Next", NEXT))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    /** Buttons on the phone's notification, and Play in the app. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        // Android requires this for every start, even one that ends up paused.
        runCatching { foreground() }
        when (action) {
            PLAY -> play()
            PAUSE -> pause()
            NEXT -> skip(1)
            BACK -> skip(-1)
        }
        if (!playing) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        return START_NOT_STICKY
    }

    companion object {
        /** Time to think before the answer, and to take it in before the next card. */
        const val THINK_MS = 2000L
        const val NEXT_MS = 2500L

        const val PLAY = "play"
        private const val PAUSE = "pause"
        private const val NEXT = "next"
        private const val BACK = "back"
        internal const val ROOT = "root"
        internal const val FOLDER = "cards"
        internal const val TODAY = "today"
        internal const val DECK = "deck:"
        private const val PREFS = "player"
        private const val CHANNEL = "player"
        private const val NOTE_ID = 20
    }
}
