package com.matt.babyfeeding;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.app.Notification;
import java.time.ZoneId;
import java.util.List;

/** The "food expired" reminder and the widget's own clock. Also runs after a restart, an update or a clock change. */
public class Alarms extends BroadcastReceiver {
    private static final String EXPIRED = "com.matt.babyfeeding.EXPIRED", TICK = "com.matt.babyfeeding.TICK", CHANNEL = "expired";

    @Override
    public void onReceive(Context c, Intent i) {
        if (EXPIRED.equals(i.getAction())) remind(c, System.currentTimeMillis());
        else if (!TICK.equals(i.getAction())) SyncJob.keepUp(c);
        App.refresh(c);
    }

    static void plan(Context c) {
        long now = System.currentTimeMillis();
        AlarmManager am = c.getSystemService(AlarmManager.class);
        Entry made = Rules.last(Db.get(c).recent(now), "made");
        Rules.Food food = Rules.food(made, now);

        PendingIntent expired = intent(c, EXPIRED);
        if (food == Rules.Food.FRESH) {
            c.getSystemService(NotificationManager.class).cancel(1);
            long due = made.at + Rules.FRESH;
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, expired);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, expired);
        } else am.cancel(expired);

        // Redraws the widget's bars. Does not wake the phone, so it costs nothing while the screen is off.
        PendingIntent tick = intent(c, TICK);
        if (!BabyWidget.exists(c)) { am.cancel(tick); return; }
        long next = now + (food == Rules.Food.FRESH ? 5 : 15) * Rules.MIN;
        if (food == Rules.Food.EXPIRED) next = Math.min(next, made.at + Rules.STALE);
        ZoneId zone = ZoneId.systemDefault();
        next = Math.min(next, Rules.midnight(Rules.day(now, zone).plusDays(1), zone));
        long picker = BabyWidget.pickerEnds(c);
        if (picker > now) next = Math.min(next, picker);
        am.setWindow(AlarmManager.RTC, next, 30_000, tick);
    }

    static void remind(Context c, long now) {
        List<Entry> log = Db.get(c).recent(now);
        Entry made = Rules.last(log, "made");
        if (Rules.food(made, now) != Rules.Food.EXPIRED) return;
        if (made.id.equals(Db.get(c).state().getString("reminded", null))) return;
        Db.get(c).state().edit().putString("reminded", made.id).apply();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Food expired", NotificationManager.IMPORTANCE_HIGH));
        nm.notify(1, new Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bottle).setColor(c.getColor(R.color.ground))
            .setContentTitle("Baby food expired")
            .setContentText("Made at " + Rules.clock(made.at, ZoneId.systemDefault()) + ". Time to make a new one.")
            .setAutoCancel(true).setContentIntent(open(c, null)).build());
    }

    private static PendingIntent intent(Context c, String action) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, Alarms.class).setAction(action), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Opens the app, on the amount field if what is "fed". */
    static PendingIntent open(Context c, String what) {
        Intent i = new Intent(c, MainActivity.class).setAction(what == null ? Intent.ACTION_MAIN : "open." + what)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (what != null) i.putExtra("open", what);
        return PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Opens the log. Mutable, so a row of the widget's list can add which entry to show. Only used from Android 12. */
    static PendingIntent openEntry(Context c) {
        Intent i = new Intent(c, MainActivity.class).setAction("open.entry").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("open", "log");
        return PendingIntent.getActivity(c, 0, i, (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : PendingIntent.FLAG_IMMUTABLE) | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
