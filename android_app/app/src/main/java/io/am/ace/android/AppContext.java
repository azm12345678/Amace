package io.am.ace.android;

import android.app.Application;

import java.lang.reflect.Method;

/**
 * Resolve the current Application without the legacy AndroidAppHelper API.
 *
 * <p>Modern API 102 deliberately removes XposedHelpers/AndroidAppHelper, so we
 * use the same ActivityThread accessor that Android itself uses. Cache only
 * non-null values; an app process can be very early in startup when a hook
 * first runs.</p>
 */
public final class AppContext {

    private static volatile Application cached;

    private AppContext() {
    }

    public static Application get() {
        Application app = cached;
        if (app != null) return app;
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method current = activityThread.getDeclaredMethod("currentApplication");
            current.setAccessible(true);
            Object value = current.invoke(null);
            if (value instanceof Application) {
                app = (Application) value;
                cached = app;
            }
        } catch (Throwable ignored) {
        }
        return app;
    }

    public static void set(Application app) {
        if (app != null) cached = app;
    }
}
