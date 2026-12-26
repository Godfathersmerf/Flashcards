package com.matt.babyfeeding;

import android.content.Context;

/** Ties the parts together when the log changes outside the page. */
final class App {
    private App() {}

    /** Redraws the widget and moves the reminder. */
    static void refresh(Context c) {
        Alarms.plan(c);
        BabyWidget.drawAll(c);
    }

    /** As refresh, and tells the page if it is open. */
    static void changed(Context c) {
        refresh(c);
        BabyPlugin.tell("changed");
    }
}
