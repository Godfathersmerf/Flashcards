package com.matt.babyfeeding;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Intent;
import android.os.Build;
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

    static void tell(String event) {
        BabyPlugin p = open;
        if (p != null) p.notifyListeners(event, new JSObject());
    }

    @Override
    public void load() {
        open = this;
        want(getActivity().getIntent());
    }

    @Override
    protected void handleOnNewIntent(Intent i) {
        super.handleOnNewIntent(i);
        want(i);
        if (wanted != null) tell("open");
    }

    private void want(Intent i) {
        if (i == null || i.getStringExtra("open") == null) return;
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
        if (open == this) open = null;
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
    public void noteState(PluginCall call) {
        boolean on = getContext().getSystemService(NotificationManager.class).areNotificationsEnabled();
        call.resolve(new JSObject().put("on", on));
    }

    @PluginMethod
    public void askNotes(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 33) requestPermissionForAlias("notes", call, "asked");
        else noteState(call);
    }

    @PermissionCallback
    private void asked(PluginCall call) { noteState(call); }
}
