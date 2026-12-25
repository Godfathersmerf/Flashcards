package com.matt.babyfeeding;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

/** Google Play installs the updates and does not allow an app to do it itself. The family version has the real one. */
final class Updater {
    interface Listener { void onResult(String problem); }

    static volatile Listener listener;

    static final class Update { long code; }

    private Updater() {}

    static long installed(Context c) {
        try {
            PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    static void watch(Context c) {}

    static Update check(Context c) { return null; }

    static boolean allowed(Context c) { return false; }

    static Intent allowScreen(Context c) { throw new UnsupportedOperationException(); }

    static void install(Context c, Update u) { throw new UnsupportedOperationException(); }
}
