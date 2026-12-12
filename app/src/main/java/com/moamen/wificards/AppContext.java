package com.moamen.wificards;

import android.content.Context;

public class AppContext {
    private static Context ctx;

    public static void set(Context c) {
        if (c != null) ctx = c.getApplicationContext();
    }

    public static Context get() {
        return ctx;
    }
}
