package io.am.ace.android;

import android.content.Context;
import android.os.Bundle;

import org.json.JSONObject;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Structured, leveled logger for injected applications.
 *
 * <p>Levels follow TRACE &lt; DEBUG &lt; INFO &lt; WARN &lt; ERROR &lt; FATAL.
 * Writes happen on a single background thread; the caller (often the app's main
 * thread inside a hook) only builds a small JSON object and enqueues it.
 * Duplicate messages within a short window are throttled, and INFO gets an
 * additional burst limit so a busy page cannot flood the log.</p>
 *
 * <p>View objects are never stored or printed — callers pass the class name and
 * resource id strings only.</p>
 */
public final class AmaceLog {

    public static final int TRACE = 1;
    public static final int DEBUG = 2;
    public static final int INFO = 3;
    public static final int WARN = 4;
    public static final int ERROR = 5;
    public static final int FATAL = 6;

    private static final ExecutorService EXECUTOR =
            Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                private final AtomicInteger n = new AtomicInteger();

                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "pool-" + n.incrementAndGet() + "-thread");
                    t.setDaemon(true);
                    t.setPriority(Thread.MIN_PRIORITY);
                    return t;
                }
            });

    private static volatile boolean enabled = true;
    private static volatile int level = INFO;

    private static volatile String pkg = "";
    private static volatile String activity = "";

    private static final ConcurrentHashMap<Integer, Long> LAST =
            new ConcurrentHashMap<>();
    private static final long THROTTLE_MS = 1_200L;

    private static long windowStart = 0L;
    private static int windowCount = 0;
    private static final long WINDOW_MS = 3_000L;
    private static final int WINDOW_MAX = 12;

    private AmaceLog() {
    }

    /** Called by {@link ConfigBridge} whenever the config snapshot is refreshed. */
    public static void configure(boolean logEnabled, int logLevel) {
        enabled = logEnabled;
        level = Math.max(TRACE, Math.min(FATAL, logLevel));
    }

    /** Current target package / Activity for context fields. */
    public static void updateContext(String packageName, String activityName) {
        if (packageName != null) pkg = packageName;
        if (activityName != null) activity = activityName;
    }

    public static void trace(String op, String msg) {
        log(TRACE, op, null, null, null, msg, null);
    }

    public static void debug(String op, String msg) {
        log(DEBUG, op, null, null, null, msg, null);
    }

    public static void info(String op, String msg) {
        log(INFO, op, null, null, null, msg, null);
    }

    public static void warn(String op, String msg) {
        log(WARN, op, null, null, null, msg, null);
    }

    public static void error(String op, String msg) {
        log(ERROR, op, null, null, null, msg, null);
    }

    public static void error(String op, String msg, Throwable t) {
        log(ERROR, op, null, null, null, msg, t);
    }

    public static void fatal(String op, String msg, Throwable t) {
        log(FATAL, op, null, null, null, msg, t);
    }

    /**
     * Core entry. {@code viewClass}/{@code viewId}/{@code ruleId} are optional
     * context strings; never pass a View instance.
     */
    public static void log(int lvl, String op, String viewClass, String viewId,
                           String ruleId, String msg, Throwable t) {
        if (!enabled || lvl < level) return;
        long now = System.currentTimeMillis();
        if (lvl == INFO) {
            synchronized (AmaceLog.class) {
                if (now - windowStart > WINDOW_MS) {
                    windowStart = now;
                    windowCount = 0;
                }
                if (++windowCount > WINDOW_MAX) return;
            }
        }
        String key = lvl + "|" + op + "|" + (viewClass == null ? "" : viewClass)
                + "|" + msg;
        Long last = LAST.get(key.hashCode());
        if (last != null && now - last < THROTTLE_MS) return;
        if (LAST.size() > 800) LAST.clear();
        LAST.put(key.hashCode(), now);

        final JSONObject entry = new JSONObject();
        try {
            entry.put("ts", now);
            entry.put("lvl", lvl);
            entry.put("tag", "Sys");
            entry.put("pkg", pkg == null ? "" : pkg);
            entry.put("act", activity == null ? "" : activity);
            entry.put("tid", Thread.currentThread().getId());
            entry.put("op", op == null ? "" : op);
            if (viewClass != null && !viewClass.isEmpty()) entry.put("view", viewClass);
            if (viewId != null && !viewId.isEmpty()) entry.put("vid", viewId);
            if (ruleId != null && !ruleId.isEmpty()) entry.put("rid", ruleId);
            entry.put("msg", msg == null ? "" : msg);
            if (t != null && lvl >= ERROR) entry.put("stack", stackOf(t));
        } catch (Throwable ignored) {
        }

        final Context ctx = ConfigBridge.peekContext();
        if (ctx == null) {
            try {
                // No logcat output from injected processes (anti-detection).
            } catch (Throwable ignored) {
            }
            return;
        }
        try {
            EXECUTOR.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        Bundle extras = new Bundle();
                        extras.putString("json", entry.toString());
                        ctx.getContentResolver().call(ConfigProvider.URI,
                                ConfigProvider.METHOD_LOG, null, extras);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static String stackOf(Throwable t) {
        try {
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            String s = sw.toString();
            return s.length() > 2000 ? s.substring(0, 2000) : s;
        } catch (Throwable ignored) {
            return t.getClass().getName();
        }
    }
}
