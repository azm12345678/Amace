package io.am.ace.android;

/** Replaces the legacy XposedBridge logger with Android log + provider file. */
public final class HookLog {

    private static final java.util.concurrent.ExecutorService EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(
                    new java.util.concurrent.ThreadFactory() {
                        private final java.util.concurrent.atomic.AtomicInteger n =
                                new java.util.concurrent.atomic.AtomicInteger();

                        @Override
                        public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "pool-" + n.incrementAndGet() + "-thread");
                            t.setDaemon(true);
                            t.setPriority(Thread.MIN_PRIORITY);
                            return t;
                        }
                    });

    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private HookLog() {
    }

    /** Legacy entry point — routes to the structured logger at INFO level. */
    public static void log(String tag, String message) {
        AmaceLog.info(tag, message);
    }

    public static void trace(String tag, String message) {
        AmaceLog.trace(tag, message);
    }

    public static void debug(String tag, String message) {
        AmaceLog.debug(tag, message);
    }

    public static void warn(String tag, String message) {
        AmaceLog.warn(tag, message);
    }

    public static void error(String tag, String message) {
        AmaceLog.error(tag, message);
    }

    public static void error(String tag, String message, Throwable t) {
        AmaceLog.error(tag, message, t);
    }

    public static void fatal(String tag, String message, Throwable t) {
        AmaceLog.fatal(tag, message, t);
    }

    public static void toast(android.content.Context context, String message) {
        if (context == null || message == null) return;
        final android.content.Context app = context.getApplicationContext();
        if (app == null) return;
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                try {
                    android.widget.Toast.makeText(app, message,
                            android.widget.Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
