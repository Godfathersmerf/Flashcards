package com.matt.babyfeeding;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Lets the app update itself from its own GitHub release. The build publishes version.json next to the APK:
 * {"code": 12, "apk": "App.apk", "sha256": "..."}. A higher code than the installed one is an update.
 * Android only accepts it if it is signed with the same key as the installed app.
 * Self-contained, so both apps can use the same file: it needs only the strings update_feed and update_open,
 * and the entries for this class in the manifest.
 */
final class Updater {
    private static final int JOB = 3, NOTE = 3;
    private static final long DAY = 24 * 60 * 60 * 1000L;

    /** Told how an install went: "" when Android is asking the user, otherwise what went wrong. */
    interface Listener { void onResult(String problem); }

    static volatile Listener listener;

    static final class Update {
        final long code;
        final String url, sha256;
        Update(long code, String url, String sha256) { this.code = code; this.url = url; this.sha256 = sha256; }
    }

    private Updater() {}

    static long installed(Context c) {
        try {
            PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Asks GitHub. Returns null when this is the newest version. Call off the main thread. */
    static Update check(Context c) throws IOException, JSONException {
        String feed = c.getString(R.string.update_feed);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = open(feed)) { copy(in, out); }
        return newer(feed, out.toString("UTF-8"), installed(c));
    }

    static Update newer(String feed, String json, long installed) throws JSONException {
        JSONObject o = new JSONObject(json);
        long code = o.getLong("code");
        String apk = o.getString("apk"), sha = o.getString("sha256");
        if (!apk.matches("[\\w.-]+") || !sha.matches("[0-9a-f]{64}")) throw new JSONException("Unexpected version file");
        return code > installed ? new Update(code, feed.substring(0, feed.lastIndexOf('/') + 1) + apk, sha) : null;
    }

    /** Android asks for this once per app before it may install anything. */
    static boolean allowed(Context c) { return c.getPackageManager().canRequestPackageInstalls(); }

    static Intent allowScreen(Context c) {
        return new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** Downloads, checks and hands the update to Android, which confirms with the user. Call off the main thread. */
    static void install(Context c, Update u) throws Exception {
        File file = new File(c.getCacheDir(), "update.apk");
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            try (InputStream in = open(u.url); OutputStream out = new FileOutputStream(file)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) { out.write(buf, 0, n); sha.update(buf, 0, n); }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : sha.digest()) hex.append(String.format("%02x", b));
            if (!hex.toString().equals(u.sha256)) throw new IOException("The download was damaged. Try again.");

            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            p.setAppPackageName(c.getPackageName());
            // From Android 12, once this app has installed its own update, later ones need no second tap.
            if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            int id = pi.createSession(p);
            try (PackageInstaller.Session s = pi.openSession(id)) {
                try (InputStream in = new FileInputStream(file); OutputStream out = s.openWrite("app", 0, file.length())) {
                    copy(in, out);
                    s.fsync(out);
                }
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0); // Android fills in the result
                s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, Result.class), flags).getIntentSender());
            }
        } finally {
            file.delete();
        }
    }

    private static InputStream open(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15_000);
        h.setReadTimeout(30_000);
        h.setUseCaches(false);
        if (h.getResponseCode() != 200) { int code = h.getResponseCode(); h.disconnect(); throw new IOException("GitHub answered " + code); }
        return h.getInputStream();
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    /** What Android says about the install. */
    public static class Result extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            Listener l = listener;
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (ask != null) c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                if (l != null) l.onResult("");
            } else if (status != PackageInstaller.STATUS_SUCCESS && l != null) {
                l.onResult(status == PackageInstaller.STATUS_FAILURE_ABORTED ? "Update canceled."
                    : status == PackageInstaller.STATUS_FAILURE_CONFLICT ? "This update was signed with a different key, so Android refused it."
                    : "Android could not install the update: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            }
        }
    }

    /** Looks once a day and shows a notification. It never installs without a tap. */
    static void watch(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == JOB) return;
        js.schedule(new JobInfo.Builder(JOB, new ComponentName(c, Daily.class)).setPeriodic(DAY).setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build());
    }

    public static class Daily extends JobService {
        @Override
        public boolean onStartJob(JobParameters params) {
            new Thread(() -> {
                try {
                    Update u = check(this);
                    if (u != null) tell(this, u);
                } catch (Exception e) {
                    Log.w("Updater", "Could not check for an update", e);
                }
                jobFinished(params, false);
            }, "update").start();
            return true;
        }

        @Override
        public boolean onStopJob(JobParameters params) { return false; }
    }

    private static void tell(Context c, Update u) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("updates", "App updates", NotificationManager.IMPORTANCE_LOW));
        Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
        open.setAction("open.update").putExtra("open", c.getString(R.string.update_open));
        nm.notify(NOTE, new Notification.Builder(c, "updates")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(c.getApplicationInfo().loadLabel(c.getPackageManager()) + " has an update")
            .setContentText("Tap to install build " + u.code + ".")
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(c, NOTE, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
    }
}
