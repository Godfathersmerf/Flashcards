package com.matt.babyfeeding;

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Lets the page share its log with the widget, the reminder and background sync. */
@CapacitorPlugin(name = "BabyNative", permissions = @Permission(alias = "notes", strings = {Manifest.permission.POST_NOTIFICATIONS}))
// PluginCall.getLong() ignores small numbers, so numbers are read from getData().
public class BabyPlugin extends Plugin {
    private static volatile BabyPlugin open;
    private String wanted;
    private volatile Updater.Update update;

    static void tell(String event) {
        BabyPlugin p = open;
        if (p != null) p.notifyListeners(event, new JSObject());
    }

    @Override
    public void load() {
        open = this;
        Updater.watch(getContext());
        Updater.listener = problem -> notifyListeners("updated", new JSObject().put("problem", problem));
        want(getActivity().getIntent());
    }

    @Override
    protected void handleOnNewIntent(Intent i) {
        super.handleOnNewIntent(i);
        want(i);
        if (wanted != null) tell("open");
    }

    /** The family code in an invite link, or null. */
    static String joinCode(Intent i) {
        if (!BuildConfig.STORE || i.getData() == null || !Intent.ACTION_VIEW.equals(i.getAction())) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[#/]([\\w-]{43})$").matcher(i.getData().toString());
        return m.find() ? m.group(1) : null;
    }

    private void want(Intent i) {
        if (i == null) return;
        String code = joinCode(i);
        if (code != null) { wanted = "join:" + code; i.setData(null); return; }
        if (i.getStringExtra("open") == null) return;
        wanted = i.getStringExtra("open");
        i.removeExtra("open");
    }

    @Override
    protected void handleOnPause() {
        super.handleOnPause();
        if (!Db.get(getContext()).pending(1).isEmpty()) SyncJob.now(getContext()); // finish sending in the background
    }

    @Override
    protected void handleOnDestroy() {
        if (open == this) { open = null; Updater.listener = null; }
        super.handleOnDestroy();
    }

    @PluginMethod
    public void put(PluginCall call) throws JSONException {
        JSONArray in = call.getArray("entries", new JSArray());
        List<Entry> list = new ArrayList<>();
        for (int i = 0; i < in.length(); i++) {
            JSONObject o = in.getJSONObject(i);
            Entry e = Entry.fromJson(o.optString("id"), o);
            if (e != null) list.add(e);
        }
        if (Db.get(getContext()).put(list)) App.refresh(getContext());
        call.resolve();
    }

    @PluginMethod
    public void changes(PluginCall call) throws JSONException {
        Db db = Db.get(getContext());
        JSArray out = new JSArray();
        long seq = db.seq(); // read first, so a change in between is sent twice and not missed
        for (Entry e : db.since(call.getData().optLong("since"))) out.put(e.toJson());
        call.resolve(new JSObject().put("entries", out).put("seq", seq));
    }

    @PluginMethod
    public void config(PluginCall call) {
        Db db = Db.get(getContext());
        db.configure(call.getString("url"), call.getString("secret"), call.getString("name"), call.getString("unit", "oz"), call.getData().optLong("cleared"));
        SyncJob.keepUp(getContext());
        App.refresh(getContext());
        call.resolve();
    }

    /** What a tap on the widget asked the app to show. Answers once. */
    @PluginMethod
    public void launch(PluginCall call) {
        call.resolve(new JSObject().put("open", wanted == null ? "" : wanted));
        wanted = null;
    }

    @PluginMethod
    public void version(PluginCall call) {
        JSObject r = new JSObject().put("build", Updater.installed(getContext()));
        if (BuildConfig.STORE) r.put("store", new JSObject().put("url", BuildConfig.STORE_DATABASE).put("site", BuildConfig.STORE_SITE));
        call.resolve(r);
    }

    /** Answers with the newer build number, or 0. */
    @PluginMethod
    public void checkUpdate(PluginCall call) {
        new Thread(() -> {
            try {
                update = Updater.check(getContext());
                call.resolve(new JSObject().put("build", update == null ? 0 : update.code));
            } catch (Exception e) {
                call.reject("Could not check for updates. " + (e instanceof java.net.UnknownHostException ? "There is no internet." : e.getMessage()));
            }
        }, "check").start();
    }

    /** Answers with allowed: false when Android's one-time permission screen was opened instead. */
    @PluginMethod
    public void installUpdate(PluginCall call) {
        Updater.Update u = update;
        if (u == null) { call.reject("Check for updates first."); return; }
        if (!Updater.allowed(getContext())) {
            getContext().startActivity(Updater.allowScreen(getContext()));
            call.resolve(new JSObject().put("allowed", false));
            return;
        }
        new Thread(() -> {
            try {
                Updater.install(getContext(), u);
                call.resolve(new JSObject().put("allowed", true));
            } catch (Exception e) {
                call.reject("The update did not download. " + e.getMessage());
            }
        }, "install").start();
    }

    @PluginMethod
    public void noteState(PluginCall call) {
        boolean on = getContext().getSystemService(NotificationManager.class).areNotificationsEnabled();
        boolean exact = Build.VERSION.SDK_INT < 31 || getContext().getSystemService(AlarmManager.class).canScheduleExactAlarms();
        call.resolve(new JSObject().put("on", on).put("exact", exact));
    }

    /** Opens Android's screen where the user lets the reminder come exactly on time. */
    @PluginMethod
    public void askExact(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 31) getActivity().startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getContext().getPackageName())));
        call.resolve();
    }

    @PluginMethod
    public void askNotes(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 33) requestPermissionForAlias("notes", call, "asked");
        else noteState(call);
    }

    @PermissionCallback
    private void asked(PluginCall call) { noteState(call); }
}
