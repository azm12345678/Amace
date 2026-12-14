package io.am.ace.android;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;

import java.lang.ref.WeakReference;

/**
 * Thread-safe config reader used from hook callbacks.
 *
 * <p>Calls are cached for 2 seconds because some hooks (Activity.onResume,
 * Toast.setText) run on the main thread. The cache means a newly toggled
 * switch is picked up almost immediately without paying a binder round trip
 * for every event.</p>
 */
public final class ConfigBridge {

    private static final long CACHE_MS = 2_000L;

    private static volatile Config cached = Config.defaults();
    private static volatile long cachedAt = 0L;
    private static volatile WeakReference<Context> appContext = new WeakReference<>(null);

    private ConfigBridge() {
    }

    /** Remember the first real application context seen in an injected process. */
    public static void remember(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (app != null && appContext.get() == null) {
            appContext = new WeakReference<>(app);
        }
    }

    public static Context peekContext() {
        return appContext.get();
    }

    public static Config get() {
        return get(peekContext());
    }

    public static Config get(Context context) {
        if (context != null) remember(context);
        long now = SystemClock.elapsedRealtime();
        Config snapshot = cached;
        if (snapshot != null && now - cachedAt < CACHE_MS) {
            return snapshot;
        }
        Context ctx = context != null ? context.getApplicationContext() : peekContext();
        if (ctx == null) {
            return snapshot == null ? Config.defaults() : snapshot;
        }
        try {
            Bundle reply = ctx.getContentResolver().call(
                    Uri.parse("content://" + ConfigProvider.AUTHORITY),
                    ConfigProvider.METHOD_GET, null, null);
            String json = reply == null ? null : reply.getString("json");
            snapshot = Config.parse(json);
        } catch (Throwable t) {
            // Provider not reachable (module disabled, package visibility...).
            // Keep the last good value, or fall back to defaults.
            if (snapshot == null) snapshot = Config.defaults();
        }
        cached = snapshot;
        cachedAt = now;
        AmaceLog.configure(snapshot.logEnabled, snapshot.logLevel);
        return snapshot;
    }

    /** Force the next get() to hit the provider again. */
    public static void invalidate() {
        cachedAt = 0L;
    }
}
