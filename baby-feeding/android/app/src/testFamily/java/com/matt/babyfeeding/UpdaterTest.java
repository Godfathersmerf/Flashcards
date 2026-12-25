package com.matt.babyfeeding;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class)
public class UpdaterTest {
    @Test
    public void onlyAHigherBuildIsAnUpdate() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        String feed = c.getString(R.string.update_feed), sha = new String(new char[64]).replace('\0', 'a');
        String json = "{\"code\": 7, \"apk\": \"BabyFeeding.apk\", \"sha256\": \"" + sha + "\"}";
        assertNull(Updater.newer(feed, json, 7));
        assertNull(Updater.newer(feed, json, 8));
        Updater.Update u = Updater.newer(feed, json, 6);
        assertEquals(feed.replace("version.json", "BabyFeeding.apk"), u.url);
        assertThrows(org.json.JSONException.class, () -> Updater.newer(feed, json.replace("BabyFeeding.apk", "../x.apk"), 6));
    }
}
