package io.am.ace.android;

import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.Process;

/**
 * Reports "this scoped process has really been injected" back to the module
 * app. The UI combines this heartbeat with the framework-provided scope list
 * to show per-app activation status.
 */
public final class InjectionReporter {

    private static volatile long lastReport = 0L;

    private InjectionReporter() {
    }

    public static void report(Application app) {
        if (app == null) return;
        long now = System.currentTimeMillis();
        // Application.onCreate fires once; keep a small guard for weird ROMs.
        if (now - lastReport < 500L) return;
        lastReport = now;
        try {
            Bundle extras = new Bundle();
            extras.putString("pkg", app.getPackageName());
            extras.putString("process", app.getProcessName());
            extras.putInt("uid", Process.myUid());
            extras.putInt("pid", Process.myPid());
            extras.putLong("time", now);
            Context context = app.getApplicationContext();
            if (context == null) context = app;
            context.getContentResolver().call(
                    ConfigProvider.URI, "hello", null, extras);
        } catch (Throwable ignored) {
        }
    }
}
