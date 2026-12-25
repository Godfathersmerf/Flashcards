package com.matt.babyfeeding;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class)
public class StoreTest {
    private static final String CODE = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNO-_";

    private static String code(String action, String link) { return BabyPlugin.joinCode(new Intent(action, Uri.parse(link))); }

    @Test
    public void inviteLinksGiveTheFamilyCode() {
        assertEquals(CODE, code(Intent.ACTION_VIEW, "https://x.web.app/join#" + CODE));
        assertEquals(CODE, code(Intent.ACTION_VIEW, "babyfeeding://join/" + CODE));
        assertNull("cut short", code(Intent.ACTION_VIEW, "https://x.web.app/join#" + CODE.substring(1)));
        assertNull("too long", code(Intent.ACTION_VIEW, "https://x.web.app/join#a" + CODE));
        assertNull(code(Intent.ACTION_MAIN, "https://x.web.app/join#" + CODE));
        assertNull(BabyPlugin.joinCode(new Intent(Intent.ACTION_MAIN)));
    }

    /** Google Play turns the app down for these. */
    @Test
    public void asksForNothingGooglePlayForbids() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), PackageManager.GET_PERMISSIONS);
        List<String> asked = Arrays.asList(p.requestedPermissions);
        assertTrue(asked.contains("android.permission.SCHEDULE_EXACT_ALARM"));
        for (String no : new String[] {"USE_EXACT_ALARM", "REQUEST_INSTALL_PACKAGES", "UPDATE_PACKAGES_WITHOUT_USER_ACTION"})
            assertFalse(no, asked.contains("android.permission." + no));
    }
}
