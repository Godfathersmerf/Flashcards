package com.matt.babyfeeding;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/**
 * The copy of the log that the widget and background sync use while the app is closed.
 * The page keeps its own copy and the two are matched up whenever the app is open.
 * "seq" goes up with every change, so the page can ask for what it has not seen.
 */
final class Db extends SQLiteOpenHelper implements SyncClient.Store {
    private static Db instance;
    private final SharedPreferences prefs;

    static synchronized Db get(Context c) {
        if (instance == null) instance = new Db(c.getApplicationContext());
        return instance;
    }

    private Db(Context c) {
        super(c, "log.db", null, 2);
        prefs = c.getSharedPreferences("baby", Context.MODE_PRIVATE);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE entries(id TEXT PRIMARY KEY, at INTEGER NOT NULL, k TEXT NOT NULL, t TEXT, by TEXT, del INTEGER NOT NULL, p INTEGER NOT NULL, seq INTEGER NOT NULL, f TEXT)");
        db.execSQL("CREATE INDEX by_time ON entries(at)");
        db.execSQL("CREATE INDEX by_seq ON entries(seq)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int from, int to) {
        db.execSQL("ALTER TABLE entries ADD COLUMN f TEXT");
        prefs.edit().remove("cursor").commit(); // the version before dropped food details, so fetch everything once more
    }

    /* ---------- Settings the page passes on ---------- */
    String url() { return prefs.getString("url", null); }
    String secret() { return prefs.getString("secret", null); }
    String name() { return prefs.getString("name", null); }
    String unit() { return prefs.getString("unit", "oz"); }
    long cleared() { return prefs.getLong("cleared", 0); }
    boolean shared() { return url() != null && secret() != null; }

    /** Returns true if the shared database is a different one than before. */
    synchronized boolean configure(String url, String secret, String name, String unit, long cleared) {
        boolean moved = !java.util.Objects.equals(url, url()) || !java.util.Objects.equals(secret, secret());
        SharedPreferences.Editor e = prefs.edit().putString("url", url).putString("secret", secret).putString("name", name).putString("unit", unit).putLong("cleared", cleared);
        if (moved) e.remove("cursor");
        e.commit();
        return moved;
    }

    /** Small widget state: the open amount picker, an undo waiting for its second tap, the last reminder. */
    SharedPreferences state() { return prefs; }

    /* ---------- Entries ---------- */
    private static final String COLS = "SELECT id, at, k, t, by, del, p, f FROM entries ";

    private List<Entry> read(String rest, String... args) {
        List<Entry> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(COLS + rest, args)) {
            while (c.moveToNext()) out.add(new Entry(c.getString(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getInt(5) == 1, c.getInt(6) == 1, c.getString(7)));
        }
        return out;
    }

    /** The last two weeks, newest first, without undone entries. */
    synchronized List<Entry> recent(long now) {
        return read("WHERE del = 0 AND at > ? ORDER BY at DESC, id DESC", String.valueOf(now - 14 * 24 * Rules.HOUR));
    }

    synchronized List<Entry> since(long seq) { return read("WHERE seq > ? ORDER BY seq", String.valueOf(seq)); }

    synchronized long seq() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT IFNULL(MAX(seq), 0) FROM entries", null)) {
            c.moveToFirst();
            return c.getLong(0);
        }
    }

    private Entry find(String id) {
        List<Entry> l = read("WHERE id = ?", id);
        return l.isEmpty() ? null : l.get(0);
    }

    private void write(Entry e, long seq) {
        ContentValues v = new ContentValues();
        v.put("id", e.id);
        v.put("at", e.at);
        v.put("k", e.kind);
        v.put("t", e.amount);
        v.put("by", e.by);
        v.put("del", e.deleted ? 1 : 0);
        v.put("p", e.pending ? 1 : 0);
        v.put("seq", seq);
        v.put("f", e.food);
        getWritableDatabase().insertWithOnConflict("entries", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private interface Change { boolean apply(Entry incoming, Entry mine, long seq); }

    private synchronized boolean each(List<Entry> entries, Change change) {
        SQLiteDatabase db = getWritableDatabase();
        boolean any = false;
        db.beginTransaction();
        try {
            long seq = seq();
            for (Entry e : entries) if (change.apply(e, find(e.id), seq + 1)) { seq++; any = true; }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return any;
    }

    /** From the page, which also knows whether an entry was sent. */
    boolean put(List<Entry> entries) {
        return each(entries, (e, mine, seq) -> {
            if (mine != null && mine.deleted && !e.deleted) return false;
            if (mine != null && mine.deleted == e.deleted && mine.pending == e.pending && (e.food == null || mine.food != null) && java.util.Objects.equals(mine.by, e.by)) return false;
            write(e, seq);
            return true;
        });
    }

    @Override
    public boolean receive(List<Entry> entries) {
        return each(entries, (e, mine, seq) -> {
            if (mine == null || (e.deleted && !mine.deleted)) { write(e, seq); return true; }
            if (!e.deleted && !mine.deleted && e.food != null && mine.food == null) { write(new Entry(mine.id, mine.at, mine.kind, mine.amount, mine.by, false, mine.pending, e.food), seq); return true; }
            if (mine.deleted && !e.deleted && !mine.pending) { write(mine.undone(), seq); return true; } // tell the others again
            return false;
        });
    }

    Entry log(String kind, String amount, long now) {
        Entry e = new Entry(newId(now), now, kind, amount, shared() ? name() : null, false, true);
        put(java.util.Collections.singletonList(e));
        return e;
    }

    /**
     * Corrects when the last sleep or wake happened. Entries never change once logged, so the old one is undone
     * and a new one takes its place. That way every phone, also one with an older version, ends up the same.
     */
    synchronized boolean retime(String id, long at, long now) {
        List<Entry> log = recent(now);
        Entry e = Rules.last(log, "slept", "woke");
        if (e == null || !e.id.equals(id) || at > now || at <= Rules.sleepFloor(log)) return false;
        return put(java.util.Arrays.asList(e.undone(), new Entry(newId(now), at, e.kind, null, shared() ? name() : null, false, true)));
    }

    private static String newId(long now) {
        byte[] r = new byte[8];
        new SecureRandom().nextBytes(r);
        return Long.toString(now, 36) + "-" + Long.toString(new java.math.BigInteger(1, r).longValue() & Long.MAX_VALUE, 36);
    }

    /** The entry Undo would remove. Never one from before the list was cleared. */
    synchronized Entry undoable() {
        List<Entry> l = read("WHERE del = 0 AND at > ? ORDER BY at DESC, id DESC LIMIT 1", String.valueOf(cleared()));
        return l.isEmpty() ? null : l.get(0);
    }

    @Override
    public synchronized List<Entry> pending(int max) { return read("WHERE p = 1 LIMIT " + max); }

    @Override
    public void sent(List<Entry> entries) {
        each(entries, (e, mine, seq) -> {
            if (mine == null || mine.deleted != e.deleted) return false;
            write(new Entry(mine.id, mine.at, mine.kind, mine.amount, mine.by, mine.deleted, false, mine.food), seq);
            return true;
        });
    }

    @Override public long cursor() { return prefs.getLong("cursor", 0); }
    @Override public void setCursor(long v) { prefs.edit().putLong("cursor", v).commit(); }
}
