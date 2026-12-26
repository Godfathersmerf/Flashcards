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
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The home screen widget: food countdown, today, and one-tap logging. */
public class BabyWidget extends AppWidgetProvider {
    static final String MADE = "MADE", FED = "FED", AMOUNT = "AMOUNT", BACK = "BACK", SLEEP = "SLEEP", UNDO = "UNDO", SYNC = "SYNC", RETIME = "RETIME", TIME = "TIME", VIEW = "VIEW";
    private static final long PICKER = Rules.MIN, CONFIRM = 10_000;
    private static final int BIG = 370, MOST_ROWS = 120;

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
        m.updateAppWidget(id, build(c, System.currentTimeMillis(), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)));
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
            case VIEW: s.putString("view", amount); logged = false; break;
            case FED: s.putLong("picker", now + PICKER); logged = false; break;
            default: logged = false;
        }
        s.commit();
        if (logged) App.changed(c); else App.refresh(c);
        if (logged || action.equals(SYNC)) SyncJob.now(c);
    }

    static RemoteViews build(Context c, long now, int widthDp, int heightDp) {
        Db db = Db.get(c);
        ZoneId zone = ZoneId.systemDefault();
        List<Entry> log = db.recent(now);
        Entry made = Rules.last(log, "made");
        Rules.Food food = Rules.food(made, now);
        boolean fresh = food == Rules.Food.FRESH, none = food == Rules.Food.NONE;
        boolean middle = heightDp == 0 || heightDp >= 180, count = heightDp == 0 || heightDp >= 200, tall = heightDp == 0 || heightDp >= 240, big = heightDp / large(c) >= BIG;
        RemoteViews v = new RemoteViews(c.getPackageName(), big ? R.layout.baby_widget_big : R.layout.baby_widget);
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
        v.setTextViewText(R.id.fed, big && fed != null ? Rules.fedAt(fed, now, zone) : Rules.fedLine(fed, now, zone));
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
        if (big) big(c, v, log, now, zone, widthDp, heightDp, timer, fed);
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

    /** How much bigger the phone's text setting makes everything. */
    private static float large(Context c) { return Math.max(1, c.getResources().getConfiguration().fontScale); }

    /** What only the large size has: past feeds, the whole log, or the last 7 days as charts. */
    private static void big(Context c, RemoteViews v, List<Entry> log, long now, ZoneId zone, int widthDp, int heightDp, boolean timer, Entry fed) {
        Db db = Db.get(c);
        String view = db.state().getString("view", "feeds"), unit = db.unit();
        boolean trends = view.equals("trends");
        show(v, R.id.fed_amount, fed != null);
        if (fed != null) v.setTextViewText(R.id.fed_amount, fed.amount);
        show(v, R.id.fix, timer);
        // The charts take more room than a list, which can shrink. Leave out other parts before the buttons get cut off.
        float room = heightDp / large(c) - (trends ? 90 : 0);
        show(v, R.id.line, room >= 450);
        show(v, R.id.tiles, !trends || room >= 380);
        tab(c, v, R.id.v_feeds, "feeds", view);
        tab(c, v, R.id.v_all, "all", view);
        tab(c, v, R.id.v_trends, "trends", view);

        List<Rules.Day> days = Rules.days(log, now, zone);
        show(v, R.id.trends, trends);
        if (trends) charts(c, v, days, Rules.day(now, zone), widthDp == 0 ? 340 : widthDp, unit);

        List<RemoteViews> rows = new ArrayList<>();
        if (trends) for (Rules.Day d : days) rows.add(dayRow(c, d, now, zone, unit));
        else {
            LocalDate last = null;
            for (int i = 0; i < log.size() && rows.size() < MOST_ROWS; i++) {
                Entry e = log.get(i);
                if (e.at <= db.cleared()) break;
                if (view.equals("feeds") && !e.kind.equals("fed")) continue;
                LocalDate date = Rules.day(e.at, zone);
                if (!date.equals(last)) for (Rules.Day d : days) if (d.date.equals(date)) rows.add(dayRow(c, d, now, zone, unit));
                last = date;
                rows.add(entryRow(c, e, Rules.gap(log, i), db, zone));
            }
        }
        show(v, R.id.empty, rows.isEmpty());
        v.setTextViewText(R.id.empty, db.cleared() > 0 ? "Nothing since you cleared the list" : trends || !view.equals("feeds") ? "Nothing logged yet" : "No feeds logged yet");
        boolean scrolls = Build.VERSION.SDK_INT >= 31;
        show(v, R.id.list, scrolls && !rows.isEmpty());
        show(v, R.id.rows, !scrolls && !rows.isEmpty());
        if (scrolls) {
            RemoteViews.RemoteCollectionItems.Builder items = new RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(2);
            for (int i = 0; i < rows.size(); i++) items.addItem(i, rows.get(i));
            v.setRemoteAdapter(R.id.list, items.build());
            v.setPendingIntentTemplate(R.id.list, trends ? Alarms.open(c, "trends") : Alarms.openEntry(c));
        } else {
            v.removeAllViews(R.id.rows);
            for (int i = 0; i < Math.min(rows.size(), 20); i++) v.addView(R.id.rows, rows.get(i));
            v.setOnClickPendingIntent(R.id.rows, Alarms.open(c, trends ? "trends" : "log"));
        }
    }

    private static void tab(Context c, RemoteViews v, int id, String name, String view) {
        v.setInt(id, "setBackgroundResource", name.equals(view) ? R.drawable.w_tab_on : 0);
        v.setTextColor(id, c.getColor(name.equals(view) ? R.color.text : R.color.soft));
        v.setOnClickPendingIntent(id, tap(c, VIEW, name));
    }

    private static RemoteViews dayRow(Context c, Rules.Day d, long now, ZoneId zone, String unit) {
        RemoteViews r = new RemoteViews(c.getPackageName(), R.layout.w_day);
        r.setTextViewText(R.id.d_name, Rules.dayName(d.date, now, zone));
        r.setTextViewText(R.id.d_total, d.line(unit));
        r.setOnClickFillInIntent(R.id.row, new Intent());
        return r;
    }

    private static RemoteViews entryRow(Context c, Entry e, String gap, Db db, ZoneId zone) {
        RemoteViews r = new RemoteViews(c.getPackageName(), R.layout.w_entry);
        boolean food = e.kind.equals("fed") || e.kind.equals("made"), theirs = db.shared() && e.by != null && !e.by.equals(db.name());
        r.setImageViewResource(R.id.e_icon, e.kind.equals("fed") ? R.drawable.w_fed : e.kind.equals("made") ? R.drawable.w_made : e.kind.equals("slept") ? R.drawable.w_moon : R.drawable.w_sun);
        r.setInt(R.id.e_icon, "setColorFilter", c.getColor(food ? R.color.accent : R.color.soft));
        r.setTextViewText(R.id.e_what, Rules.label(e));
        r.setTextViewText(R.id.e_more, theirs ? gap.isEmpty() ? e.by : gap + " · " + e.by : gap);
        r.setTextViewText(R.id.e_time, Rules.clock(e.at, zone));
        r.setOnClickFillInIntent(R.id.row, new Intent().putExtra("entry", e.id));
        return r;
    }

    private static void charts(Context c, RemoteViews v, List<Rules.Day> days, LocalDate today, int widthDp, String unit) {
        double[] eaten = new double[7], slept = new double[7];
        double ml = 0, feeds = 0, ms = 0;
        int logged = 0;
        for (Rules.Day d : days) {
            int i = 6 - (int) ChronoUnit.DAYS.between(d.date, today);
            if (i < 0 || i > 6) continue;
            logged++;
            ml += eaten[i] = d.ml;
            feeds += d.feeds;
            ms += slept[i] = d.slept;
        }
        boolean amounts = ml > 0;
        String[] top = new String[7], bottom = new String[7];
        if (!amounts) for (Rules.Day d : days) {
            int i = 6 - (int) ChronoUnit.DAYS.between(d.date, today);
            if (i >= 0 && i <= 6) eaten[i] = d.feeds;
        }
        for (int i = 0; i < 7; i++) {
            top[i] = eaten[i] == 0 ? "" : amounts ? Rules.amount(eaten[i], unit) : Rules.round(eaten[i], 0);
            bottom[i] = slept[i] == 0 ? "" : Rules.hours(slept[i]);
        }
        int n = Math.max(1, logged);
        v.setTextViewText(R.id.eaten_title, amounts ? "Eaten · avg " + Rules.amount(ml / n, unit) + " " + unit : "Feeds · avg " + Rules.round(feeds / n, 1));
        v.setTextViewText(R.id.slept_title, ms > 0 ? "Sleep · avg " + Rules.hours(ms / n) + " h" : "Sleep");
        v.setImageViewBitmap(R.id.eaten, bars(c, eaten, top, today, widthDp, R.color.accent));
        v.setImageViewBitmap(R.id.slept, bars(c, slept, bottom, today, widthDp, R.color.soft));
    }

    /** Seven bars with their values and weekdays. Today's bar is faded, because the day is not over. */
    private static Bitmap bars(Context c, double[] values, String[] labels, LocalDate today, int widthDp, int color) {
        float dp = c.getResources().getDisplayMetrics().density, w = Math.max(80, (widthDp - 40) / 2f) * dp, h = 84 * dp, step = w / 7;
        Bitmap b = Bitmap.createBitmap((int) w, (int) h, Bitmap.Config.ARGB_8888);
        Canvas g = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextAlign(Paint.Align.CENTER);
        double most = 0;
        for (double x : values) most = Math.max(most, x);
        float base = h - 17 * dp, room = base - 16 * dp;
        for (int i = 0; i < 7; i++) {
            float x = step * (i + 0.5f), bar = most == 0 ? 0 : (float) (values[i] / most) * room;
            p.setColor(c.getColor(bar > 0 ? color : R.color.track));
            if (i == 6 && bar > 0) p.setAlpha(150);
            g.drawRoundRect(x - step * 0.34f, base - Math.max(bar, 2 * dp), x + step * 0.34f, base, 3 * dp, 3 * dp, p);
            p.setColor(c.getColor(R.color.text));
            p.setTextSize(11 * dp);
            p.setTextSize(Math.min(11 * dp, 11 * dp * (step - dp) / Math.max(1, p.measureText(labels[i]))));
            g.drawText(labels[i], x, base - bar - 4 * dp, p);
            p.setTextSize(12 * dp);
            p.setColor(c.getColor(i == 6 ? R.color.text : R.color.soft));
            g.drawText(today.minusDays(6 - i).getDayOfWeek().getDisplayName(TextStyle.NARROW, Locale.US), x, h - 4 * dp, p);
        }
        return b;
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
