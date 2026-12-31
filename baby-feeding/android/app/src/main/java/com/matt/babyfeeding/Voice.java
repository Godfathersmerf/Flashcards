package com.matt.babyfeeding;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Listens for one spoken command and logs it. Opens from the microphone button, and by itself when Gemini opened the app
 * ("Hey Google, open Baby Feeding"), because Gemini only runs commands inside apps from its preview program for Google Play.
 * The phone's speech service does the listening, so the app needs no microphone permission.
 */
public class Voice extends Activity {
    private static final long CLOSE = 8_000;
    private final Handler later = new Handler(Looper.getMainLooper());
    private final Runnable close = this::finish;
    private List<Commands.Command> waiting = Collections.emptyList(); // a feed that still needs its amount
    private TextToSpeech speech;
    private String toSay;
    private boolean canSpeak;

    /** Whether Gemini or the Assistant opened the app, and not a tap on its icon, the widget or a reminder. */
    static boolean askedFor(Intent i, Uri from) {
        return i != null && from != null && Intent.ACTION_MAIN.equals(i.getAction()) && !i.hasExtra("open")
            && (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0
            && ("com.google.android.googlequicksearchbox".equals(from.getHost()) || "com.google.android.apps.bard".equals(from.getHost()));
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        speech = new TextToSpeech(getApplicationContext(), status -> {
            canSpeak = status == TextToSpeech.SUCCESS;
            if (canSpeak) speech.setLanguage(Locale.US);
            if (toSay != null) say(toSay);
        });
        if (saved == null) listen("Say: fed 4 ounces, asleep, awake, or made a bottle");
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        waiting = Collections.emptyList();
        listen("Say: fed 4 ounces, asleep, awake, or made a bottle");
    }

    private void listen(String prompt) {
        later.removeCallbacks(close);
        if (speech != null) speech.stop();
        toSay = null;
        try {
            startActivityForResult(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US").putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt), 1);
        } catch (ActivityNotFoundException e) {
            show(new Commands.Reply("This phone has no speech service. Install or turn on the Google app.", false, Collections.emptyList()));
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        List<String> heard = data == null ? null : data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (result != RESULT_OK || heard == null || heard.isEmpty()) { finish(); return; }
        Db db = Db.get(this);
        long now = System.currentTimeMillis();
        ZoneId zone = ZoneId.systemDefault();
        boolean again = !waiting.isEmpty();
        List<Commands.Command> list = Commands.parse(heard, again, db.unit(), now, zone);
        if (again && !list.isEmpty()) list = fill(waiting, list);
        if (list.isEmpty()) { waiting = Collections.emptyList(); show(new Commands.Reply("Nothing logged. I heard “" + heard.get(0) + "”.", false, Collections.emptyList())); return; }
        for (Commands.Command x : list) if (x.kind.equals("fed") && x.amount == null) {
            if (again) { waiting = Collections.emptyList(); show(new Commands.Reply("Nothing logged. I didn't catch how much.", false, Collections.emptyList())); }
            else { waiting = list; listen("How much? Say the " + (db.unit().equals("oz") ? "ounces" : "milliliters")); }
            return;
        }
        waiting = Collections.emptyList();
        Commands.Reply r = Commands.run(db, list, now, zone);
        if (r.ok && !list.get(0).kind.equals("ask")) { App.changed(this); SyncJob.now(this); }
        show(r);
    }

    /** Puts the answer to "How much?" into the first command, which may also hold a time or a second thing to log. */
    static List<Commands.Command> fill(List<Commands.Command> first, List<Commands.Command> answer) {
        String amount = null;
        for (Commands.Command x : answer) {
            if (x.kind.equals("ask") || x.kind.equals("undo")) return answer;
            if (x.kind.equals("fed")) amount = x.amount;
        }
        List<Commands.Command> out = new ArrayList<>();
        for (Commands.Command x : first) out.add(x.kind.equals("fed") ? new Commands.Command("fed", amount, x.at) : x);
        return out;
    }

    private void show(Commands.Reply r) {
        setContentView(card(r));
        say(Commands.aloud(r.text));
        later.removeCallbacks(close);
        later.postDelayed(close, CLOSE);
    }

    View card(Commands.Reply r) {
        int dp = Math.round(getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.w_box);
        box.setPadding(24 * dp, 24 * dp, 24 * dp, 16 * dp);
        box.setClickable(true);
        TextView text = new TextView(this);
        text.setText(r.text);
        text.setTextSize(22);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextColor(getColor(r.ok ? R.color.text : R.color.warn));
        text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(text);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END);
        row.setPadding(0, 16 * dp, 0, 0);
        if (!r.logged.isEmpty()) button(row, "Undo", () -> {
            List<Entry> gone = new ArrayList<>();
            for (Entry e : r.logged) gone.add(e.undone());
            Db.get(this).put(gone);
            App.changed(this);
            SyncJob.now(this);
            show(new Commands.Reply("Removed.", true, Collections.emptyList()));
        });
        button(row, r.ok ? "Say more" : "Try again", () -> listen("Say: fed 4 ounces, asleep, awake, or made a bottle"));
        button(row, "Done", this::finish);
        box.addView(row);
        LinearLayout page = new LinearLayout(this);
        page.setGravity(Gravity.BOTTOM);
        page.setPadding(16 * dp, 16 * dp, 16 * dp, 40 * dp);
        page.setOnClickListener(v -> finish());
        page.addView(box, new LinearLayout.LayoutParams(-1, -2));
        return page;
    }

    private void button(LinearLayout row, String label, Runnable tap) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(getColor(R.color.accent));
        b.setOnClickListener(v -> tap.run());
        row.addView(b);
    }

    private void say(String text) {
        toSay = text;
        if (canSpeak) speech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reply");
    }

    @Override
    protected void onDestroy() {
        later.removeCallbacks(close);
        speech.shutdown();
        super.onDestroy();
    }
}
