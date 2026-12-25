package com.matt.babyfeeding;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.util.Log;
import java.io.IOException;
import java.util.List;

/** Syncs while the app is closed: about every 15 minutes, and right after a tap on the widget. */
public class SyncJob extends JobService {
    private static final int REGULAR = 1, NOW = 2;
    private static final Object ONE_AT_A_TIME = new Object();

    /** Android allows no regular job more often than every 15 minutes, and may wait longer to save battery. */
    static void keepUp(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (!Db.get(c).shared()) { js.cancel(REGULAR); js.cancel(NOW); return; }
        for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == REGULAR) return;
        js.schedule(job(c, REGULAR).setPeriodic(15 * Rules.MIN).setPersisted(true).build());
    }

    static void now(Context c) {
        if (!Db.get(c).shared()) return;
        JobInfo.Builder b = job(c, NOW);
        if (Build.VERSION.SDK_INT >= 31) b.setExpedited(true);
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.schedule(b.build()) != JobScheduler.RESULT_SUCCESS) js.schedule(job(c, NOW).build());
    }

    private static JobInfo.Builder job(Context c, int id) {
        return new JobInfo.Builder(id, new ComponentName(c, SyncJob.class)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            boolean retry = false;
            try {
                if (sync(this)) App.changed(this);
            } catch (SyncClient.Refused e) {
                Log.w("BabyFeeding", "The shared database refused", e);
            } catch (IOException e) {
                retry = true;
            } catch (Exception e) {
                Log.w("BabyFeeding", "Sync failed", e);
            }
            jobFinished(params, retry && params.getJobId() == NOW);
        }, "sync").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) { return params.getJobId() == NOW; }

    static boolean sync(Context c) throws Exception {
        synchronized (ONE_AT_A_TIME) {
            Db db = Db.get(c);
            String url = db.url(), secret = db.secret();
            if (url == null || secret == null) return false;
            return new SyncClient(url, secret).run(new SyncClient.Store() {
                private void check() { if (!secret.equals(db.secret())) throw new IllegalStateException("Sharing changed"); }
                @Override public long cursor() { return db.cursor(); }
                @Override public void setCursor(long v) { check(); db.setCursor(v); }
                @Override public boolean receive(List<Entry> l) { check(); return db.receive(l); }
                @Override public List<Entry> pending(int max) { check(); return db.pending(max); }
                @Override public void sent(List<Entry> l) { check(); db.sent(l); }
            });
        }
    }
}
