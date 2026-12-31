package com.matt.babyfeeding;

import org.json.JSONException;
import org.json.JSONObject;

/** One line of the log. The same shape is used by the web page and the shared database. */
final class Entry {
    final String id;
    final long at;
    final String kind; // made, fed, slept, woke
    final String amount; // only on "fed"
    final String by; // who logged it, or null
    final boolean deleted; // undone; kept as a marker so another phone can't bring it back
    final boolean pending; // not sent to the shared database yet
    final String food; // details of a solid food, as the page wrote them, or null

    Entry(String id, long at, String kind, String amount, String by, boolean deleted, boolean pending) {
        this(id, at, kind, amount, by, deleted, pending, null);
    }

    Entry(String id, long at, String kind, String amount, String by, boolean deleted, boolean pending, String food) {
        this.id = id;
        this.at = at;
        this.kind = kind;
        this.amount = amount;
        this.by = by;
        this.deleted = deleted;
        this.pending = pending;
        this.food = food;
    }

    Entry undone() {
        return new Entry(id, at, kind, amount, by, true, true, food);
    }

    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject().put("id", id).put("at", at).put("k", kind);
        if (amount != null) o.put("t", amount);
        if (by != null) o.put("by", by);
        if (food != null) o.put("f", new JSONObject(food));
        if (deleted) o.put("del", 1);
        if (pending) o.put("p", 1);
        return o;
    }

    /** Returns null if the data is not a usable entry. Mirrors clean() in index.html. */
    static Entry fromJson(String id, JSONObject o) {
        String kind = o.optString("k");
        long at = o.optLong("at");
        if (id == null || !id.matches("[\\w-]{1,80}") || at <= 0) return null;
        if (!kind.equals("made") && !kind.equals("fed") && !kind.equals("slept") && !kind.equals("woke")) return null;
        String amount = null, food = null;
        if (kind.equals("fed")) {
            amount = cut(o.optString("t"), 40);
            if (amount.isEmpty()) amount = "some";
            JSONObject f = o.optJSONObject("f");
            if (f != null && f.toString().length() <= 1200) food = f.toString();
        }
        String by = cut(o.optString("by"), 20);
        return new Entry(id, at, kind, amount, by.isEmpty() ? null : by, o.optInt("del") == 1, o.optInt("p") == 1, food);
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
