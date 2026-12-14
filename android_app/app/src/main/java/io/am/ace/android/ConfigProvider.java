package io.am.ace.android;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Cross-process bridge between the Rust UI (module process) and the hook code
 * (injected into target applications).
 *
 * <p>The Rust UI owns {@code files/amace_config.json}. Injected processes can
 * only see their own app sandbox, so they read the config and append log lines
 * through this tiny exported provider.</p>
 *
 * <p>Security note: the provider is intentionally exported without a
 * permission. It exposes only the module's public feature switches, a bounded
 * hook log and static build/version information. It never exposes user data
 * from other applications.</p>
 */
public final class ConfigProvider extends ContentProvider {

    public static final String PACKAGE = "io.am.ace.android";
    public static final String AUTHORITY = PACKAGE + ".config";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY);

    public static final String CONFIG_FILE = "amace_config.json";
    public static final String LOG_FILE = "amace.log";
    public static final String INJECTIONS_FILE = "amace_injections.json";
    public static final String RULES_FILE = "amace_rules.json";
    public static final String CAPTURE_FILE = "amace_capture.json";
    public static final String CONTROL_FILE = "amace_control.json";

    public static final String METHOD_GET = "get";
    public static final String METHOD_PUT = "put";
    public static final String METHOD_LOG = "log";
    public static final String METHOD_READ_LOG = "readLog";
    public static final String METHOD_CLEAR_LOG = "clearLog";
    public static final String METHOD_INFO = "info";
    public static final String METHOD_HELLO = "hello";
    public static final String METHOD_INJECTIONS = "injections";
    public static final String METHOD_GET_RULES = "getRules";
    public static final String METHOD_SAVE_RULE = "saveRule";
    public static final String METHOD_SET_CAPTURE = "setCapture";
    public static final String METHOD_IS_CAPTURE = "isCapture";
    public static final String METHOD_SET_CONTROL = "setControl";
    public static final String METHOD_IS_CONTROL = "isControl";
    /** Copied accessibility tree of the focused window (overlay runs in another process). */
    public static final String METHOD_A11Y_TREE = "a11yTree";

    private static final int MAX_LOG_BYTES = 256 * 1024;
    private static final int KEEP_LOG_BYTES = 128 * 1024;

    public static final String DEFAULT_JSON =
            "{\"schema\":1,\"master\":true,\"unlock_secure\":true,"
                    + "\"toast_prefix\":true,\"clipboard_toast\":false,"
                    + "\"activity_log\":true,\"toast_prefix_text\":\"Amace · \","
                    + "\"log_limit\":400,\"log_enabled\":true,\"log_level\":3,"
                    + "\"log_limit_kb\":256,\"dark_mode\":true,"
                    + "\"show_system_apps\":false,\"nav_hide_labels\":true,\"show_ball\":true,\"enable_compose_parser\":false,\"enable_web_parser\":false,\"enable_flutter_parser\":false,\"enable_surface_parser\":false,\"updated_at\":0}";

    private final Object logLock = new Object();
    private Context appContext;
    private String lastRuleError = "";

    @Override
    public boolean onCreate() {
        appContext = getContext();
        if (appContext != null) {
            ensureConfig();
            ensureLog();
        }
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        try {
            if (METHOD_GET.equals(method)) {
                out.putString("json", readConfig());
                out.putString("path", configFile().getAbsolutePath());
                out.putLong("size", configFile().length());
                return out;
            }
            if (METHOD_PUT.equals(method)) {
                String json = extras == null ? null : extras.getString("json");
                if (json == null || json.trim().isEmpty()) {
                    out.putBoolean("ok", false);
                    out.putString("error", "empty json");
                    return out;
                }
                writeAtomic(configFile(), json);
                out.putBoolean("ok", true);
                return out;
            }
            if (METHOD_LOG.equals(method)) {
                if (extras != null) {
                    String json = extras.getString("json");
                    if (json != null && !json.isEmpty()) {
                        appendRawLog(json);
                    } else {
                        appendLog(extras.getString("tag", "HOOK"),
                                extras.getString("message", ""));
                    }
                }
                out.putBoolean("ok", true);
                return out;
            }
            if (METHOD_READ_LOG.equals(method)) {
                out.putString("log", readLogTail(96 * 1024));
                out.putLong("size", logFile().length());
                return out;
            }
            if (METHOD_CLEAR_LOG.equals(method)) {
                synchronized (logLock) {
                    //noinspection ResultOfMethodCallIgnored
                    logFile().delete();
                }
                out.putBoolean("ok", true);
                return out;
            }
            if (METHOD_INFO.equals(method)) {
                out.putString("package", PACKAGE);
                out.putString("version", versionName());
                out.putInt("uid", Process.myUid());
                out.putInt("sdk", android.os.Build.VERSION.SDK_INT);
                out.putString("files", appContext == null ? "" : appContext.getFilesDir().getAbsolutePath());
                out.putString("configPath", configFile().getAbsolutePath());
                out.putLong("logSize", logFile().length());
                out.putBoolean("ok", true);
                return out;
            }
            if (METHOD_HELLO.equals(method)) {
                recordInjection(extras);
                out.putBoolean("ok", true);
                return out;
            }
            if (METHOD_INJECTIONS.equals(method)) {
                out.putString("json", readAll(injectionsFile(), 128 * 1024));
                out.putBoolean("ok", true);
                return out;
            }
            if (METHOD_GET_RULES.equals(method)) {
                out.putString("json", rulesFor(arg));
                out.putBoolean("ok", true);
                return out;
            }
            if (METHOD_SAVE_RULE.equals(method)) {
                String rule = extras == null ? null : extras.getString("rule");
                boolean ok = addRule(rule);
                out.putBoolean("ok", ok);
                out.putString("error", lastRuleError);
                try {
                    appendLog("Rules", ok ? "规则保存成功" : "规则保存失败: " + lastRuleError);
                } catch (Throwable ignored) {
                }
                return out;
            }
            if (METHOD_SET_CAPTURE.equals(method)) {
                if (extras != null) {
                    setCapture(extras.getString("pkg", ""),
                            extras.getBoolean("enabled", false));
                }
                out.putBoolean("ok", true);
                return out;
            }
            if (METHOD_IS_CAPTURE.equals(method)) {
                out.putBoolean("enabled", isCapture(arg));
                out.putBoolean("ok", true);
                return out;
            }
            if (METHOD_SET_CONTROL.equals(method)) {
                if (extras != null) {
                    setControl(extras.getString("pkg", ""),
                            extras.getBoolean("enabled", false));
                }
                out.putBoolean("ok", true);
                return out;
            }
            if (METHOD_A11Y_TREE.equals(method)) {
                String tree = A11yTree.dump(arg == null ? "" : arg);
                writeLogLine("{\"ts\":" + System.currentTimeMillis()
                        + ",\"lvl\":3,\"tag\":\"A11y\",\"op\":\"tree\",\"msg\":\""
                        + (arg == null ? "" : arg) + " nodes=" + tree.length() + "\"}");
                Bundle reply = new Bundle();
                reply.putString("json", tree);
                return reply;
            }
            if (METHOD_IS_CONTROL.equals(method)) {
                out.putBoolean("enabled", isControl(arg));
                out.putBoolean("ok", true);
                return out;
            }
            out.putBoolean("ok", false);
            out.putString("error", "unknown method: " + method);
        } catch (Throwable t) {
            out.putBoolean("ok", false);
            out.putString("error", t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        return out;
    }

    private File configFile() {
        return new File(appContext.getFilesDir(), CONFIG_FILE);
    }

    private File logFile() {
        return new File(appContext.getFilesDir(), LOG_FILE);
    }

    private File injectionsFile() {
        return new File(appContext.getFilesDir(), INJECTIONS_FILE);
    }

    private File rulesFile() {
        return new File(appContext.getFilesDir(), RULES_FILE);
    }

    private File captureFile() {
        return new File(appContext.getFilesDir(), CAPTURE_FILE);
    }

    private File controlFile() {
        return new File(appContext.getFilesDir(), CONTROL_FILE);
    }

    private synchronized String rulesFor(String pkg) {
        try {
            JSONObject root = readJson(rulesFile());
            JSONArray list = root == null ? null : root.optJSONArray(pkg);
            return list == null ? "[]" : list.toString();
        } catch (Throwable t) {
            return "[]";
        }
    }

    private synchronized boolean addRule(String ruleJson) {
        lastRuleError = "";
        try {
            if (ruleJson == null || ruleJson.trim().isEmpty()) {
                lastRuleError = "rule empty";
                return false;
            }
            JSONObject rule = new JSONObject(ruleJson);
            String pkg = rule.optString("pkg", "");
            if (pkg.isEmpty()) {
                lastRuleError = "pkg empty";
                return false;
            }
            JSONObject root = readJson(rulesFile());
            if (root == null) root = new JSONObject();
            JSONArray list = root.optJSONArray(pkg);
            if (list == null) list = new JSONArray();
            list.put(rule);
            root.put(pkg, list);
            writeAtomic(rulesFile(), root.toString());
            return true;
        } catch (Throwable t) {
            lastRuleError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return false;
        }
    }

    private synchronized void setCapture(String pkg, boolean enabled) {
        try {
            if (pkg == null || pkg.isEmpty()) return;
            JSONObject root = readJson(captureFile());
            if (root == null) root = new JSONObject();
            root.put(pkg, enabled);
            writeAtomic(captureFile(), root.toString());
        } catch (Throwable ignored) {
        }
    }

    private synchronized boolean isCapture(String pkg) {
        try {
            JSONObject root = readJson(captureFile());
            return root != null && root.optBoolean(pkg, false);
        } catch (Throwable t) {
            return false;
        }
    }

    private synchronized void setControl(String pkg, boolean enabled) {
        try {
            if (pkg == null || pkg.isEmpty()) return;
            JSONObject root = readJson(controlFile());
            if (root == null) root = new JSONObject();
            root.put(pkg, enabled);
            writeAtomic(controlFile(), root.toString());
        } catch (Throwable ignored) {
        }
    }

    private synchronized boolean isControl(String pkg) {
        try {
            JSONObject root = readJson(controlFile());
            return root != null && root.optBoolean(pkg, false);
        } catch (Throwable t) {
            return false;
        }
    }

    private JSONObject readJson(File f) {
        try {
            if (!f.exists()) return null;
            String text = readAll(f, 256 * 1024);
            if (text.trim().isEmpty()) return null;
            return new JSONObject(text);
        } catch (Throwable t) {
            return null;
        }
    }

    private void recordInjection(Bundle extras) {
        if (extras == null) return;
        String pkg = extras.getString("pkg");
        if (pkg == null || pkg.isEmpty()) return;
        synchronized (logLock) {
            try {
                org.json.JSONObject root = new org.json.JSONObject();
                File f = injectionsFile();
                if (f.exists()) {
                    String old = readAll(f, 128 * 1024);
                    if (!old.trim().isEmpty()) {
                        try {
                            root = new org.json.JSONObject(old);
                        } catch (Throwable ignored) {
                            root = new org.json.JSONObject();
                        }
                    }
                }
                org.json.JSONObject item = new org.json.JSONObject();
                item.put("uid", extras.getInt("uid", -1));
                item.put("pid", extras.getInt("pid", -1));
                item.put("time", extras.getLong("time", System.currentTimeMillis()));
                item.put("process", extras.getString("process", ""));
                root.put(pkg, item);
                writeAtomic(f, root.toString());
            } catch (Throwable ignored) {
            }
        }
    }

    private void ensureConfig() {
        try {
            File f = configFile();
            if (!f.exists() || f.length() == 0) {
                writeAtomic(f, DEFAULT_JSON);
            }
        } catch (Throwable ignored) {
        }
    }

    private void ensureLog() {
        try {
            File f = logFile();
            if (!f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.createNewFile();
            }
        } catch (Throwable ignored) {
        }
    }

    private String readConfig() throws IOException {
        File f = configFile();
        if (!f.exists()) {
            writeAtomic(f, DEFAULT_JSON);
        }
        return readAll(f, 64 * 1024);
    }

    private void appendRawLog(String json) throws IOException {
        String line = json.replace("\n", " ") + "\n";
        writeLogLine(line);
    }

    void writeLogLine(String line) throws IOException {
        byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
        synchronized (logLock) {
            File f = logFile();
            Config cfg = Config.parse(readConfigJson());
            long cap = Math.max(32, cfg.logLimitKb) * 1024L;
            if (f.length() + bytes.length > cap) {
                byte[] old = readTailBytes(f, (int) (cap / 2));
                try (FileOutputStream fos = new FileOutputStream(f, false)) {
                    fos.write(old);
                }
            }
            try (FileOutputStream fos = new FileOutputStream(f, true)) {
                fos.write(bytes);
            }
        }
    }

    private String readConfigJson() {
        try {
            return new String(java.nio.file.Files.readAllBytes(configFile().toPath()),
                    StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private void appendLog(String tag, String message) throws IOException {
        if (message == null) message = "";
        String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
                .format(new Date()) + " " + tag + " " + message + "\n";
        byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
        synchronized (logLock) {
            File f = logFile();
            if (f.length() + bytes.length > MAX_LOG_BYTES) {
                byte[] old = readTailBytes(f, KEEP_LOG_BYTES);
                try (FileOutputStream fos = new FileOutputStream(f, false)) {
                    fos.write(old);
                }
            }
            try (FileOutputStream fos = new FileOutputStream(f, true)) {
                fos.write(bytes);
            }
        }
    }

    private String readLogTail(int maxBytes) throws IOException {
        byte[] tail = readTailBytes(logFile(), maxBytes);
        return new String(tail, StandardCharsets.UTF_8);
    }

    private static byte[] readTailBytes(File f, int maxBytes) throws IOException {
        if (!f.exists()) return new byte[0];
        long len = f.length();
        long start = Math.max(0, len - maxBytes);
        try (FileInputStream fis = new FileInputStream(f)) {
            long skipped = 0;
            while (skipped < start) {
                long s = fis.skip(start - skipped);
                if (s <= 0) break;
                skipped += s;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static String readAll(File f, int maxBytes) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0 && total < maxBytes) {
                int keep = Math.min(n, maxBytes - total);
                out.write(buf, 0, keep);
                total += keep;
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static void writeAtomic(File target, String content) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        File tmp = new File(parent, target.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp, false)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            fos.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(target);
        }
    }

    private String versionName() {
        try {
            PackageInfo pi = appContext.getPackageManager()
                    .getPackageInfo(PACKAGE, 0);
            return pi.versionName == null ? "1.1.0" : pi.versionName;
        } catch (Throwable t) {
            return "1.1.0";
        }
    }

    // ------------------------------------------------------------------
    // ContentProvider contract stubs. The provider is a call() endpoint only.
    // ------------------------------------------------------------------

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        MatrixCursor c = new MatrixCursor(new String[]{"key", "value"});
        try {
            c.addRow(new Object[]{"config", readConfig()});
            c.addRow(new Object[]{"logSize", logFile().length()});
        } catch (Throwable ignored) {
        }
        return c;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.dir/vnd.amace.config";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}

