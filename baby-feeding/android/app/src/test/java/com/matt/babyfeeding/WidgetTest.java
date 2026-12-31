package com.matt.babyfeeding;

import static org.junit.Assert.*;

import android.app.AlarmManager;
import android.app.Application;
import android.app.NotificationManager;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class, qualifiers = "w400dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class WidgetTest {
    private static final ZoneId LA = ZoneId.of("America/Los_Angeles");
    private Context c;
    private Db db;

    @Before
    public void setUp() throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(LA));
        c = RuntimeEnvironment.getApplication();
        db = Db.get(c);
    }

    @After
    public void tearDown() throws Exception {
        db.close();
        java.lang.reflect.Field f = Db.class.getDeclaredField("instance");
        f.setAccessible(true);
        f.set(null, null);
    }

    private static long at(int day, int hour, int min) { return ZonedDateTime.of(2026, 12, day, hour, min, 0, 0, LA).toInstant().toEpochMilli(); }

    private View draw(long now, int height) {
        return draw(now, 340, height);
    }

    private View draw(long now, int width, int height) {
        return BabyWidget.build(c, now, width, height).apply(c, new android.appwidget.AppWidgetHostView(c)); // the list only fills inside a host view
    }

    private static String text(View v, int id) { return ((TextView) v.findViewById(id)).getText().toString(); }

    private static boolean shown(View v, int id) { return v.findViewById(id).getVisibility() == View.VISIBLE; }

    @Test
    public void foodGoesFromFreshToExpiredToNone() {
        assertEquals("None made", text(draw(at(20, 7, 0), 300), R.id.hero));
        BabyWidget.act(c, BabyWidget.MADE, null, at(20, 7, 55));
        View v = draw(at(20, 8, 25), 300);
        assertTrue(shown(v, R.id.count));
        assertEquals("Made 7:55 AM · Bad 8:55 AM", text(v, R.id.made));
        assertEquals("Expired", text(draw(at(20, 8, 55), 300), R.id.hero));
        assertEquals("None made", text(draw(at(20, 10, 55), 300), R.id.hero));
    }

    @Test
    public void amountsAddUpWhenTheUnitIsTheSame() {
        BabyWidget.act(c, BabyWidget.FED, null, at(20, 8, 0));
        assertTrue(shown(draw(at(20, 8, 0), 300), R.id.amounts));
        assertFalse("picker closes by itself", shown(draw(at(20, 8, 2), 300), R.id.amounts));
        BabyWidget.act(c, BabyWidget.AMOUNT, "3 oz", at(20, 8, 0));
        BabyWidget.act(c, BabyWidget.AMOUNT, "2.5 oz", at(20, 9, 0));
        View v = draw(at(20, 9, 0), 300);
        assertFalse(shown(v, R.id.amounts));
        assertEquals("2 feeds today · 5.5 oz", text(v, R.id.today));
        assertEquals("Fed at 9:00 AM · 2.5 oz", text(draw(at(20, 10, 30), 300), R.id.fed));
        assertEquals("1:30:00", text(draw(at(20, 10, 30), 300), R.id.fed_timer));
        assertEquals("small widget shows it too", "Fed at 9:00 AM · 2.5 oz", text(draw(at(20, 10, 30), 120), R.id.made));
        assertEquals("Fed at Sun 9:00 AM · 2.5 oz", text(draw(at(21, 1, 0), 300), R.id.fed));
        db.log("fed", "90 ml", at(20, 10, 0));
        assertEquals("3 feeds today", text(draw(at(20, 10, 0), 300), R.id.today));
        assertEquals(Arrays.asList("2.5 oz", "3 oz", "4 oz"), Rules.quickAmounts(db.recent(at(20, 10, 0)), "oz"));
        assertEquals(Arrays.asList("60 ml", "90 ml", "120 ml"), Rules.quickAmounts(db.recent(at(20, 10, 0)), "ml"));
    }

    @Test
    public void sleepButtonTogglesAcrossMidnight() {
        BabyWidget.act(c, BabyWidget.SLEEP, null, at(20, 23, 0));
        View v = draw(at(21, 1, 0), 300);
        assertEquals("Wake", text(v, R.id.t_sleep));
        assertTrue(shown(v, R.id.timer));
        assertEquals("Asleep since Sun 11:00 PM", text(v, R.id.state));
        assertEquals("2:00:00", text(v, R.id.timer));
        BabyWidget.act(c, BabyWidget.SLEEP, null, at(21, 2, 0));
        assertEquals("Awake since 2:00 AM", Rules.sleepLine(db.recent(at(21, 2, 0)), at(21, 2, 0), LA));
        assertFalse("past a day it is no timer", shown(draw(at(22, 2, 1), 300), R.id.timer));
    }

    @Test
    public void sleepTimeCanBeCorrected() {
        db.log("woke", null, at(20, 12, 50));
        BabyWidget.act(c, BabyWidget.SLEEP, null, at(20, 13, 0));
        View v = draw(at(20, 13, 0), 300);
        assertTrue("times open right after the tap", shown(v, R.id.amounts));
        assertEquals("5 min\nago", text(v, R.id.q0));
        assertFalse("15 min ago is before the baby woke up", shown(v, R.id.q1));
        Entry e = Rules.last(db.recent(at(20, 13, 0)), "slept");
        assertFalse(db.retime(e.id, at(20, 12, 45), at(20, 13, 0)));
        assertFalse(db.retime(e.id, at(20, 13, 1), at(20, 13, 0)));
        BabyWidget.setTime(c, e.id, at(20, 12, 55), at(20, 13, 0));
        List<Entry> log = db.recent(at(20, 13, 0));
        assertEquals("replaced, not added", 2, log.size());
        assertEquals(at(20, 12, 55), log.get(0).at);
        assertFalse(shown(draw(at(20, 13, 0), 300), R.id.amounts));
        BabyWidget.setTime(c, e.id, at(20, 12, 52), at(20, 13, 0));
        assertEquals("an old button does nothing", at(20, 12, 55), db.recent(at(20, 13, 0)).get(0).at);
        BabyWidget.act(c, BabyWidget.RETIME, null, at(20, 14, 0));
        v = draw(at(20, 14, 0), 300);
        assertEquals("5 min\nlater", text(v, R.id.q0));
        assertFalse(shown(v, R.id.q1));
        assertTrue("small widget shows the sleep", text(draw(at(20, 14, 0), 120), R.id.made).startsWith("Asleep since 12:55"));
    }

    @Test
    public void undoStopsAtClearAndAsksAboutTheOtherParent() {
        db.configure("https://x.firebaseio.com", "s", "Matt", "oz", at(20, 8, 30));
        db.log("fed", "3 oz", at(20, 8, 0));
        BabyWidget.act(c, BabyWidget.UNDO, null, at(20, 9, 0));
        assertEquals("before the clear", 1, db.recent(at(20, 9, 0)).size());
        db.receive(Collections.singletonList(new Entry("a", at(20, 9, 1), "fed", "4 oz", "Sam", false, false)));
        BabyWidget.act(c, BabyWidget.UNDO, null, at(20, 9, 2));
        View v = draw(at(20, 9, 2), 300);
        assertEquals("Remove?", text(v, R.id.t_undo));
        assertEquals("Sam logged “Ate 4 oz”", text(v, R.id.state));
        BabyWidget.act(c, BabyWidget.UNDO, null, at(20, 9, 3));
        assertEquals("too late, asks again", 2, db.recent(at(20, 9, 3)).size());
        BabyWidget.act(c, BabyWidget.UNDO, null, at(20, 9, 3) + 2000);
        assertEquals(1, db.recent(at(20, 9, 4)).size());
    }

    @Test
    public void undoAlwaysWinsAndTheOtherPhonesAreTold() {
        Entry e = new Entry("a", at(20, 9, 0), "made", null, "Sam", false, false);
        List<Entry> one = Collections.singletonList(e);
        assertTrue(db.receive(one));
        assertFalse("nothing new", db.receive(one));
        db.put(Collections.singletonList(e.undone()));
        db.sent(db.pending(10));
        assertTrue(db.pending(10).isEmpty());
        db.receive(one);
        assertTrue(db.recent(at(20, 10, 0)).isEmpty());
        assertEquals("sent again", 1, db.pending(10).size());
        assertFalse("the page can't bring it back", db.put(one));
        long seq = db.seq();
        db.log("made", null, at(20, 10, 0));
        assertEquals("page sees only what is new", 1, db.since(seq).size());
    }

    @Test
    public void reminderFollowsTheNewestFoodAndShowsOnce() {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        long now = System.currentTimeMillis();
        db.receive(Collections.singletonList(new Entry("a", now - 20 * Rules.MIN, "made", null, "Sam", false, false)));
        Alarms.plan(c);
        assertEquals(now + 40 * Rules.MIN, Shadows.shadowOf(am).peekNextScheduledAlarm().getTriggerAtMs());
        Alarms.remind(c, now + 39 * Rules.MIN);
        assertEquals("not early", 0, Shadows.shadowOf(nm).size());
        Alarms.remind(c, now + 40 * Rules.MIN);
        Alarms.remind(c, now + 41 * Rules.MIN);
        assertEquals(1, Shadows.shadowOf(nm).size());
        db.log("made", null, now);
        Alarms.plan(c);
        assertEquals("new food clears it", 0, Shadows.shadowOf(nm).size());
        assertEquals(1, Shadows.shadowOf(am).getScheduledAlarms().size());
        assertEquals(now + Rules.HOUR, Shadows.shadowOf(am).peekNextScheduledAlarm().getTriggerAtMs());
    }

    @Test
    public void tapsAreWiredUp() {
        int id = Shadows.shadowOf(AppWidgetManager.getInstance(c)).createWidget(BabyWidget.class, R.layout.baby_widget);
        BabyWidget.drawAll(c);
        View v = Shadows.shadowOf(AppWidgetManager.getInstance(c)).getViewFor(id);
        v.findViewById(R.id.b_made).performClick();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(1, db.recent(System.currentTimeMillis()).size());
        v = Shadows.shadowOf(AppWidgetManager.getInstance(c)).getViewFor(id);
        assertTrue("countdown shows after the tap", shown(v, R.id.count));
        v.findViewById(R.id.q1).performClick();
        v.findViewById(R.id.q2).performClick();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        List<Entry> log = db.recent(System.currentTimeMillis());
        assertEquals("each amount logs itself", 3, log.size());
        assertNotEquals(log.get(0).amount, log.get(1).amount);
    }

    @Test
    public void onlyAHigherBuildIsAnUpdate() throws Exception {
        String feed = c.getString(R.string.update_feed), sha = new String(new char[64]).replace('\0', 'a');
        String json = "{\"code\": 7, \"apk\": \"BabyFeeding.apk\", \"sha256\": \"" + sha + "\"}";
        assertNull(Updater.newer(feed, json, 7));
        assertNull(Updater.newer(feed, json, 8));
        Updater.Update u = Updater.newer(feed, json, 6);
        assertEquals(feed.replace("version.json", "BabyFeeding.apk"), u.url);
        assertThrows(org.json.JSONException.class, () -> Updater.newer(feed, json.replace("BabyFeeding.apk", "../x.apk"), 6));
    }

    @Test
    public void solidFoodIsAFeedButNoMilk() throws Exception {
        String f = "{\"n\":\"4 oz Peas\",\"s\":113,\"q\":0.5,\"v\":{\"kcal\":60}}";
        Entry e = Entry.fromJson("p1", new org.json.JSONObject().put("at", at(20, 9, 0)).put("k", "fed").put("t", "Food: 4 oz Peas").put("f", new org.json.JSONObject(f)));
        Entry bare = new Entry("p1", e.at, "fed", e.amount, null, false, false);
        db.receive(Collections.singletonList(bare)); // as an older version kept it
        assertTrue("details are added later", db.receive(Collections.singletonList(e)));
        assertFalse("once", db.receive(Collections.singletonList(e)));
        assertFalse("and stay", db.receive(Collections.singletonList(bare)));
        db.log("fed", "3 oz", at(20, 10, 0));
        Entry kept = db.recent(at(20, 11, 0)).get(1);
        assertEquals(60, new org.json.JSONObject(kept.food).getJSONObject("v").getInt("kcal"));
        assertEquals("4 oz Peas", new SyncClient("https://x", "s").unseal("p1", new SyncClient("https://x", "s").seal(kept)).toJson().getJSONObject("f").getString("n"));
        assertEquals("2 feeds today · 3 oz", text(draw(at(20, 11, 0), 300), R.id.today));
    }

    @Test
    public void oldLogsGetTheFoodColumn() {
        db.close();
        android.database.sqlite.SQLiteDatabase old = c.openOrCreateDatabase("log.db", 0, null);
        old.execSQL("DROP TABLE IF EXISTS entries");
        old.execSQL("CREATE TABLE entries(id TEXT PRIMARY KEY, at INTEGER NOT NULL, k TEXT NOT NULL, t TEXT, by TEXT, del INTEGER NOT NULL, p INTEGER NOT NULL, seq INTEGER NOT NULL)");
        old.execSQL("INSERT INTO entries VALUES('a', " + at(20, 9, 0) + ", 'fed', '3 oz', NULL, 0, 0, 1)");
        old.setVersion(1);
        old.close();
        db.setCursor(99);
        assertEquals("3 oz", db.recent(at(20, 10, 0)).get(0).amount);
        assertEquals("fetches the shared log again", 0, db.cursor());
    }

    @Test
    public void onlyTheFoodDatabasesAreAsked() {
        assertTrue(Scanner.allowed("https://world.openfoodfacts.org/api/v2/product/1.json"));
        assertFalse(Scanner.allowed("https://world.openfoodfacts.org.evil.example/api/"));
    }

    private Commands.Reply say(String words, long now) { return Commands.run(db, Commands.parse(Collections.singletonList(words), false, "oz", now, LA), now, LA); }

    @Test
    public void spokenCommandsUseTheSameLog() {
        assertEquals("Ate 4 oz, 9:40 AM.", say("fed 4 ounces 20 minutes ago", at(20, 10, 0)).text);
        assertEquals("Fed at 9:40 AM · 4 oz", text(draw(at(20, 10, 0), 300), R.id.fed));
        assertEquals("Fell asleep, 10:05 AM.", say("asleep", at(20, 10, 5)).text);
        Commands.Reply r = say("asleep", at(20, 10, 6));
        assertFalse(r.ok);
        assertEquals("Nothing logged. Asleep since 10:05 AM already.", r.text);
        assertFalse("before the last sleep entry", say("woke up 2 hours ago", at(20, 10, 30)).ok);
        assertEquals(2, db.recent(at(20, 11, 0)).size());
        assertEquals("Woke up, 11:00 AM.\nAte 3 oz, 11:00 AM.", say("woke up and ate 3 ounces", at(20, 11, 0)).text);
        assertEquals("Fed at 11:00 AM · 3 oz.\n2 feeds today · 7 oz.\nAwake since 11:00 AM.", say("when was the last feed", at(20, 11, 5)).text);
        assertTrue(say("undo", at(20, 11, 6)).ok);
        assertEquals(3, db.recent(at(20, 11, 7)).size());
        assertEquals("Ate 4 ounces, 9:40 AM. 2 feeds today, 7 ounces.", Commands.aloud("Ate 4 oz, 9:40 AM.\n2 feeds today · 7 oz."));
    }

    @Test
    @Config(sdk = 34)
    public void voiceScreenListensLogsAndUndoes() throws Exception {
        org.robolectric.android.controller.ActivityController<Voice> v = org.robolectric.Robolectric.buildActivity(Voice.class).setup();
        org.robolectric.shadows.ShadowActivity s = Shadows.shadowOf(v.get());
        org.robolectric.shadows.ShadowActivity.IntentForResult ask = s.getNextStartedActivityForResult();
        assertEquals(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH, ask.intent.getAction());
        s.receiveResult(ask.intent, android.app.Activity.RESULT_OK, heard("fed"));
        ask = s.getNextStartedActivityForResult();
        assertEquals("How much? Say the ounces", ask.intent.getStringExtra(android.speech.RecognizerIntent.EXTRA_PROMPT));
        s.receiveResult(ask.intent, android.app.Activity.RESULT_OK, heard("four"));
        long now = System.currentTimeMillis();
        assertEquals("4 oz", db.recent(now).get(0).amount);
        View page = v.get().findViewById(android.R.id.content);
        page.measure(View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY));
        page.layout(0, 0, 1200, 900);
        Bitmap b = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888);
        page.draw(new Canvas(b));
        new File("build/widget").mkdirs();
        try (FileOutputStream o = new FileOutputStream("build/widget/voice.png")) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
        java.util.ArrayList<View> undo = new java.util.ArrayList<>();
        page.findViewsWithText(undo, "Undo", View.FIND_VIEWS_WITH_TEXT);
        undo.get(0).performClick();
        assertTrue(db.recent(now).isEmpty());
        v.destroy();
    }

    @Test
    public void onlyGeminiStartsListening() {
        android.net.Uri gemini = android.net.Uri.parse("android-app://com.google.android.googlequicksearchbox"), home = android.net.Uri.parse("android-app://com.google.android.apps.nexuslauncher");
        android.content.Intent open = new android.content.Intent(android.content.Intent.ACTION_MAIN);
        assertTrue(Voice.askedFor(open, gemini));
        assertTrue(Voice.askedFor(open, android.net.Uri.parse("android-app://com.google.android.apps.bard")));
        assertFalse("icon", Voice.askedFor(open, home));
        assertFalse("unknown", Voice.askedFor(open, null));
        assertFalse("widget", Voice.askedFor(new android.content.Intent("open.fed").putExtra("open", "fed"), gemini));
        assertFalse("recent apps", Voice.askedFor(new android.content.Intent(open).addFlags(android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY), gemini));
    }

    private static android.content.Intent heard(String words) {
        return new android.content.Intent().putStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS, new java.util.ArrayList<>(Collections.singletonList(words)));
    }

    /** The rows of the large widget as text, top to bottom. */
    private List<String> rows(View v) {
        android.widget.ListAdapter a = ((android.widget.ListView) v.findViewById(R.id.list)).getAdapter();
        List<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < a.getCount(); i++) {
            View r = a.getView(i, null, new FrameLayout(c));
            out.add(r.findViewById(R.id.d_name) != null ? text(r, R.id.d_name) + " | " + text(r, R.id.d_total)
                : text(r, R.id.e_what) + " | " + text(r, R.id.e_more) + " | " + text(r, R.id.e_time));
        }
        return out;
    }

    @Test
    public void largeWidgetListsPastFeeds() {
        assertEquals("No feeds logged yet", text(draw(at(20, 7, 0), 600), R.id.empty));
        db.configure("https://x.firebaseio.com", "s", "Matt", "oz", 0);
        db.log("fed", "4.5 oz", at(19, 21, 0));
        db.log("slept", null, at(19, 22, 0));
        db.log("woke", null, at(20, 1, 0));
        db.receive(Collections.singletonList(new Entry("a", at(20, 1, 10), "fed", "3.5 oz", "Sam", false, false)));
        db.log("made", null, at(20, 7, 50));
        db.log("fed", "3 oz", at(20, 8, 0));
        long now = at(20, 9, 0);
        View v = draw(now, 600);
        assertEquals("Fed at 8:00 AM", text(v, R.id.fed));
        assertEquals("3 oz", text(v, R.id.fed_amount));
        assertEquals(Arrays.asList("Today | 2 feeds · 6.5 oz · 1 h sleep", "Ate 3 oz | after 6 h 50 min | 8:00 AM", "Ate 3.5 oz | after 4 h 10 min · Sam | 1:10 AM",
            "Yesterday | 1 feed · 4.5 oz · 2 h sleep", "Ate 4.5 oz |  | 9:00 PM"), rows(v));
        BabyWidget.act(c, BabyWidget.VIEW, "all", now);
        List<String> all = rows(draw(now, 600));
        assertEquals(8, all.size());
        assertEquals("Woke up | after 3 h | 1:00 AM", all.get(4));
        BabyWidget.act(c, BabyWidget.VIEW, "trends", now);
        v = draw(now, 600);
        assertTrue(shown(v, R.id.trends));
        assertEquals("Eaten · avg 5.5 oz", text(v, R.id.eaten_title));
        assertEquals("Sleep · avg 1.5 h", text(v, R.id.slept_title));
        assertEquals(2, rows(v).size());
        db.configure("https://x.firebaseio.com", "s", "Matt", "oz", at(20, 2, 0));
        BabyWidget.act(c, BabyWidget.VIEW, "feeds", now);
        assertEquals("a cleared list stays cleared, the totals stay whole", Arrays.asList("Today | 2 feeds · 6.5 oz · 1 h sleep", "Ate 3 oz | after 6 h 50 min | 8:00 AM"), rows(draw(now, 600)));
    }

    /** Pictures of the widget, kept with the build so its look can be checked. */
    @Test
    public void pictures() throws Exception {
        db.configure("https://x.firebaseio.com", "s", "Matt", "oz", 0);
        long[][] naps = {{1, 5}, {7, 9}};
        for (long[] n : naps) { db.log("slept", null, at(20, (int) n[0], 0)); db.log("woke", null, at(20, (int) n[1], 10)); }
        for (int h : new int[] {0, 6, 9, 12}) db.log("fed", h == 9 ? "2.5 oz" : "3 oz", at(20, h, 20));
        db.log("made", null, at(20, 13, 5));
        long now = at(20, 13, 30);
        save("fresh", now, 340, 240);
        save("middle", now, 340, 180);
        save("count", now, 340, 200);
        save("small", now, 260, 120);
        save("smallfed", at(20, 17, 0), 260, 120);
        save("expired", at(20, 14, 20), 340, 250);
        BabyWidget.act(c, BabyWidget.FED, null, now);
        save("amounts", now, 340, 250);
        BabyWidget.act(c, BabyWidget.SLEEP, null, at(20, 13, 32));
        save("times", at(20, 13, 32), 340, 225);
        RuntimeEnvironment.setQualifiers("+night");
        BabyWidget.act(c, BabyWidget.BACK, null, now);
        save("dark", at(20, 17, 0), 340, 250);
        for (int d = 13; d < 20; d++) {
            db.log("slept", null, at(d, 0, 30));
            db.log("woke", null, at(d, 5 + d % 3, 40));
            for (int h : new int[] {0, 6, 9, 12, 16, 20}) db.log("fed", h == 9 ? "2.5 oz" : d % 2 == 0 ? "3 oz" : "4 oz", at(d, h, 5 + d));
        }
        save("big-none", at(20, 17, 0), 376, 620);
        save("big-370", now, 340, 370);
        RuntimeEnvironment.setQualifiers("+notnight");
        save("big-feeds", now, 376, 620);
        BabyWidget.act(c, BabyWidget.VIEW, "all", now);
        save("big-all", now, 376, 620);
        BabyWidget.act(c, BabyWidget.VIEW, "trends", now);
        save("big-trends", now, 376, 620);
        BabyWidget.act(c, BabyWidget.FED, null, now);
        save("big-amounts", at(20, 14, 5) - 35 * Rules.MIN, 340, 470);
        save("big-trends-370", now, 340, 370);
        RuntimeEnvironment.setFontScale(1.3f);
        save("big-trends-text", now, 376, 620);
        BabyWidget.act(c, BabyWidget.VIEW, "all", now);
        save("big-all-text", now, 376, 620);
    }

    private void save(String name, long now, int w, int h) throws Exception {
        float d = c.getResources().getDisplayMetrics().density;
        View v = draw(now, w, h);
        v.measure(View.MeasureSpec.makeMeasureSpec((int) (w * d), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((int) (h * d), View.MeasureSpec.EXACTLY));
        v.layout(0, 0, v.getMeasuredWidth(), v.getMeasuredHeight());
        Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        File dir = new File("build/widget");
        dir.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }
}
