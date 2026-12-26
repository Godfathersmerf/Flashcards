package com.matt.babyfeeding;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;
import java.time.ZoneId;
import java.util.List;

/** The home screen widget: food countdown, today, and one-tap logging. */
public class BabyWidget extends AppWidgetProvider {
    static final String MADE = "MADE", FED = "FED", AMOUNT = "AMOUNT", BACK = "BACK", SLEEP = "SLEEP", UNDO = "UNDO", SYNC = "SYNC", RETIME = "RETIME", TIME = "TIME";
    private static final long PICKER = Rules.MIN, CONFIRM = 10_000;

    static int[] ids(Context c) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, BabyWidget.class));
    }

    static boolean exists(Context c) { return ids(c).length > 0; }

    /** When the row of amounts or times closes by itself. Only one of them is open at a time. */
    static long pickerEnds(Context c) { return Math.max(Db.get(c).state().getLong("picker", 0), Db.get(c).state().getLong("timing", 0)); }

    static void drawAll(Context c) {
        for (int id : ids(c)) draw(c, AppWidgetManager.getInstance(c), id);
    }

    private static void draw(Context c, AppWidgetManager m, int id) {
        Bundle o = m.getAppWidgetOptions(id);
        m.updateAppWidget(id, build(c, System.currentTimeMillis(), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)));
    }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) { SyncJob.keepUp(c); App.refresh(c); }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) { draw(c, m, id); }

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (a == null || a.startsWith("android.")) { super.onReceive(c, i); return; }
        if (a.equals(TIME)) setTime(c, i.getStringExtra("id"), i.getLongExtra("at", 0), System.currentTimeMillis());
        else act(c, a, i.getStringExtra("amount"), System.currentTimeMillis());
    }

    /** Corrects the last sleep or wake to one of the suggested times. */
    static void setTime(Context c, String id, long at, long now) {
        Db db = Db.get(c);
        db.state().edit().remove("timing").commit();
        if (!db.retime(id, at, now)) { App.refresh(c); return; }
        App.changed(c);
        SyncJob.now(c);
    }

    static void act(Context c, String action, String amount, long now) {
        Db db = Db.get(c);
        SharedPreferences.Editor s = db.state().edit().remove("picker").remove("timing").remove("undo").remove("undoUntil");
        boolean logged = true;
        switch (action) {
            case MADE: db.log("made", null, now); break;
            case AMOUNT: db.log("fed", amount, now); break;
            case SLEEP: db.log(Rules.asleep(db.recent(now)) ? "woke" : "slept", null, now); s.putLong("timing", now + PICKER); break;
            case RETIME: s.putLong("timing", now + PICKER); logged = false; break;
            case UNDO:
                Entry e = db.undoable();
                if (e == null) { logged = false; break; }
                boolean theirs = db.shared() && e.by != null && !e.by.equals(db.name());
                boolean asked = e.id.equals(db.state().getString("undo", null)) && now < db.state().getLong("undoUntil", 0);
                if (theirs && !asked) { s.putString("undo", e.id).putLong("undoUntil", now + CONFIRM); logged = false; }
                else db.put(java.util.Collections.singletonList(e.undone()));
                break;
            case FED: s.putLong("picker", now + PICKER); logged = false; break;
            default: logged = false;
        }
        s.commit();
        if (logged) App.changed(c); else App.refresh(c);
        if (logged || action.equals(SYNC)) SyncJob.now(c);
    }

    static RemoteViews build(Context c, long now, int heightDp) {
        Db db = Db.get(c);
        ZoneId zone = ZoneId.systemDefault();
        List<Entry> log = db.recent(now);
        Entry made = Rules.last(log, "made");
        Rules.Food food = Rules.food(made, now);
        boolean fresh = food == Rules.Food.FRESH, none = food == Rules.Food.NONE;
        boolean middle = heightDp == 0 || heightDp >= 180, count = heightDp == 0 || heightDp >= 200, tall = heightDp == 0 || heightDp >= 240;
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.baby_widget);
        v.setOnClickPendingIntent(R.id.root, Alarms.open(c, null));

        v.setTextViewText(R.id.made, none ? "Baby food" : "Made " + Rules.clock(made.at, zone) + (fresh ? " · Bad " + Rules.clock(made.at + Rules.FRESH, zone) : ""));
        Entry nap = Rules.last(log, "slept", "woke");
        boolean asleep = Rules.asleep(log);
        // The small size has one timer. It goes to the sleep when there is no food to watch.
        boolean napOnTop = none && !middle && asleep;
        if (napOnTop) v.setTextViewText(R.id.made, "Asleep since " + Rules.clock(nap.at, zone));
        Entry fed = Rules.last(log, "fed");
        if (none && !middle && !asleep && fed != null) v.setTextViewText(R.id.made, Rules.fedLine(fed, now, zone));
        show(v, R.id.count, fresh || napOnTop);
        show(v, R.id.hero, !fresh && !napOnTop);
        if (fresh) {
            v.setChronometerCountDown(R.id.count, true);
            v.setChronometer(R.id.count, SystemClock.elapsedRealtime() + made.at + Rules.FRESH - now, "%s left", true);
        } else if (napOnTop) {
            v.setChronometerCountDown(R.id.count, false);
            v.setChronometer(R.id.count, SystemClock.elapsedRealtime() - (now - nap.at), null, true);
        } else {
            v.setChronometer(R.id.count, 0, null, false);
            v.setTextViewText(R.id.hero, none ? "None made" : "Expired");
            v.setTextColor(R.id.hero, c.getColor(none ? R.color.text : R.color.warn));
        }
        show(v, R.id.sync, db.shared());
        v.setOnClickPendingIntent(R.id.sync, tap(c, SYNC, null));

        show(v, R.id.lane, middle && !none);
        if (middle && !none) v.setImageViewBitmap(R.id.lane, lane(c, made, now));
        show(v, R.id.day, middle);
        show(v, R.id.today, count);
        show(v, R.id.strip, tall);
        v.setTextViewText(R.id.fed, Rules.fedLine(fed, now, zone));
        boolean sinceFed = fed != null && now - fed.at < 24 * Rules.HOUR;
        show(v, R.id.fed_timer, sinceFed);
        v.setChronometer(R.id.fed_timer, sinceFed ? SystemClock.elapsedRealtime() - (now - fed.at) : 0, null, sinceFed);
        v.setTextViewText(R.id.today, Rules.today(log, now, zone));
        Entry undo = db.undoable();
        boolean confirm = undo != null && undo.id.equals(db.state().getString("undo", null)) && now < db.state().getLong("undoUntil", 0);
        v.setTextViewText(R.id.state, confirm ? undo.by + " logged “" + Rules.label(undo) + "”" : Rules.sleepLine(log, now, zone));
        // How long the baby has been asleep or awake, counting up. Past a day it is a forgotten entry, not a timer.
        boolean timer = nap != null && !confirm && now - nap.at < 24 * Rules.HOUR;
        show(v, R.id.timer, timer);
        if (timer) v.setChronometer(R.id.timer, SystemClock.elapsedRealtime() - (now - nap.at), null, true);
        else v.setChronometer(R.id.timer, 0, null, false);
        v.setOnClickPendingIntent(R.id.day, nap == null ? Alarms.open(c, null) : tap(c, RETIME, null));
        if (tall) v.setImageViewBitmap(R.id.strip, strip(c, log, now, zone));

        boolean picking = pickerEnds(c) > now;
        show(v, R.id.actions, !picking);
        show(v, R.id.amounts, picking);
        button(c, v, R.id.b_made, R.id.i_made, R.id.t_made, !fresh, R.drawable.w_made, R.drawable.w_made_on, tap(c, MADE, null));
        button(c, v, R.id.b_fed, R.id.i_fed, R.id.t_fed, fresh, R.drawable.w_fed, R.drawable.w_fed_on, tap(c, FED, null));
        v.setImageViewResource(R.id.i_sleep, asleep ? R.drawable.w_sun : R.drawable.w_moon);
        v.setTextViewText(R.id.t_sleep, asleep ? "Wake" : "Sleep");
        v.setOnClickPendingIntent(R.id.b_sleep, tap(c, SLEEP, null));
        v.setTextViewText(R.id.t_undo, confirm ? "Remove?" : "Undo");
        v.setOnClickPendingIntent(R.id.b_undo, tap(c, UNDO, null));

        int[] q = {R.id.q0, R.id.q1, R.id.q2};
        if (nap != null && db.state().getLong("timing", 0) > now) {
            List<Rules.Choice> times = Rules.sleepChoices(log, now);
            for (int n = 0; n < 3; n++) {
                show(v, q[n], n < times.size());
                if (n >= times.size()) continue;
                v.setTextViewText(q[n], times.get(n).label);
                Intent i = new Intent(c, BabyWidget.class).setAction(TIME).putExtra("id", nap.id).putExtra("at", times.get(n).at).addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
                v.setOnClickPendingIntent(q[n], PendingIntent.getBroadcast(c, n, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            }
            v.setOnClickPendingIntent(R.id.q_other, Alarms.open(c, "sleep"));
        } else {
            List<String> quick = Rules.quickAmounts(log, db.unit());
            for (int n = 0; n < 3; n++) {
                show(v, q[n], true);
                v.setTextViewText(q[n], quick.get(n));
                v.setOnClickPendingIntent(q[n], tap(c, AMOUNT, quick.get(n)));
            }
            v.setOnClickPendingIntent(R.id.q_other, Alarms.open(c, "fed"));
        }
        v.setOnClickPendingIntent(R.id.q_back, tap(c, BACK, null));
        return v;
    }

    private static void show(RemoteViews v, int id, boolean on) { v.setViewVisibility(id, on ? View.VISIBLE : View.GONE); }

    private static void button(Context c, RemoteViews v, int box, int icon, int text, boolean main, int plain, int filled, PendingIntent tap) {
        v.setInt(box, "setBackgroundResource", main ? R.drawable.w_pill_on : R.drawable.w_pill);
        v.setImageViewResource(icon, main ? filled : plain);
        v.setTextColor(text, c.getColor(main ? R.color.on_accent : R.color.text));
        v.setOnClickPendingIntent(box, tap);
    }

    private static PendingIntent tap(Context c, String action, String amount) {
        Intent i = new Intent(c, BabyWidget.class).setAction(action).addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        if (amount != null) i.putExtra("amount", amount);
        // The amount is part of the request code, because extras alone don't make two taps different.
        return PendingIntent.getBroadcast(c, amount == null ? 0 : amount.hashCode(), i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /* The two bars, as pictures. 1000 wide, stretched to fit. */
    private static final int W = 1000;

    private static Bitmap lane(Context c, Entry made, long now) {
        Bitmap b = Bitmap.createBitmap(W, 32, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float x = 16 + (W - 32) * Math.max(0, Math.min(1, (now - made.at) / (float) Rules.FRESH));
        p.setColor(c.getColor(R.color.track));
        g.drawRoundRect(0, 6, W, 26, 10, 10, p);
        p.setColor(c.getColor(now - made.at < Rules.FRESH ? R.color.accent : R.color.warn));
        g.drawRoundRect(0, 6, x, 26, 10, 10, p);
        p.setColor(c.getColor(R.color.box));
        for (int i = 1; i < 4; i++) g.drawRect(W * i / 4f - 2, 6, W * i / 4f + 2, 26, p);
        p.setColor(c.getColor(R.color.text));
        g.drawCircle(x, 16, 16, p);
        return b;
    }

    private static Bitmap strip(Context c, List<Entry> log, long now, ZoneId zone) {
        Bitmap b = Bitmap.createBitmap(W, 48, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        long from = Rules.midnight(Rules.day(now, zone), zone), to = Rules.midnight(Rules.day(now, zone).plusDays(1), zone);
        float k = W / (float) (to - from);
        p.setColor(c.getColor(R.color.track));
        g.drawRoundRect(0, 14, W, 34, 10, 10, p);
        p.setColor(c.getColor(R.color.soft));
        for (long[] s : Rules.sleeps(log, now))
            if (s[1] > from) g.drawRoundRect((Math.max(from, s[0]) - from) * k, 14, Math.max((s[1] - from) * k, (Math.max(from, s[0]) - from) * k + 6), 34, 6, 6, p);
        p.setColor(c.getColor(R.color.text));
        g.drawRect((now - from) * k - 2, 2, (now - from) * k + 2, 46, p);
        for (Entry e : log) {
            if (!e.kind.equals("fed") || e.at < from) continue;
            float x = Math.max(15, Math.min(W - 15, (e.at - from) * k));
            p.setColor(c.getColor(R.color.box));
            g.drawCircle(x, 24, 15, p);
            p.setColor(c.getColor(R.color.accent));
            g.drawCircle(x, 24, 11, p);
        }
        return b;
    }
}
