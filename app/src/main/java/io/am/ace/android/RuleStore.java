package io.am.ace.android;

import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Rule & flag storage inside the <b>target app's own files directory</b>.
 *
 * <p>A ContentProvider is not reliably visible to apps targeting Android 11+
 * (Bilibili reports "Unknown authority"), and libxposed remote preferences are
 * read-only for injected processes. The target's own files are always writable
 * by injected code, survive restarts, and can be read by Amace through root for
 * the Rust rules page.</p>
 */
public final class RuleStore {

    public static final String ACTION_RULE = "io.am.ace.android.RULE";
    public static final String RULES_FILE = "amace_target_rules.json";
    private static final long TTL_MS = 2_000L;

    private static String cachedPkg = "";
    private static JSONArray cachedRules = new JSONArray();
    private static long cachedAt = 0L;
    private static volatile String lastError = "";

    private RuleStore() {
    }

    private static File rulesFile(Context context) {
        return new File(context.getFilesDir(), RULES_FILE);
    }

    private static synchronized JSONArray allRules(Context context) throws Exception {
        File f = rulesFile(context);
        if (f.exists() && f.length() > 0) {
            String text = new String(readAll(f), StandardCharsets.UTF_8);
            return new JSONArray(text);
        }
        // One-time migration from the first implementation which used
        // SharedPreferences inside the target process.
        JSONArray migrated = new JSONArray();
        try {
            android.content.SharedPreferences p =
                    context.getSharedPreferences("amace_target", Context.MODE_PRIVATE);
            for (String key : p.getAll().keySet()) {
                if (!key.startsWith("rules_")) continue;
                Object v = p.getAll().get(key);
                if (v instanceof String) {
                    JSONArray arr = new JSONArray((String) v);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject r = arr.optJSONObject(i);
                        if (r != null) migrated.put(r);
                    }
                }
            }
            if (migrated.length() > 0) writeAtomic(f, migrated.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
        return migrated;
    }

    private static synchronized void saveAll(Context context, JSONArray rules) throws IOException {
        writeAtomic(rulesFile(context), rules.toString().getBytes(StandardCharsets.UTF_8));
    }

    public static synchronized JSONArray rules(Context context, String pkg) {
        long now = System.currentTimeMillis();
        if (pkg.equals(cachedPkg) && now - cachedAt < TTL_MS) {
            return cachedRules;
        }
        JSONArray filtered = new JSONArray();
        try {
            JSONArray all = allRules(context);
            for (int i = 0; i < all.length(); i++) {
                JSONObject r = all.optJSONObject(i);
                if (r != null && pkg.equals(r.optString("pkg", ""))) {
                    filtered.put(r);
                }
            }
        } catch (Throwable t) {
            lastError = "读取规则失败: " + t.getMessage();
        }
        cachedPkg = pkg;
        cachedRules = filtered;
        cachedAt = now;
        return filtered;
    }

    public static boolean isCapture(Context context, String pkg) {
        try {
            return context.getSharedPreferences("amace_target", Context.MODE_PRIVATE)
                    .getBoolean("capture_" + pkg, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isControl(Context context, String pkg) {
        try {
            return context.getSharedPreferences("amace_target", Context.MODE_PRIVATE)
                    .getBoolean("control_" + pkg, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void setControl(Context context, String pkg, boolean enabled) {
        try {
            context.getSharedPreferences("amace_target", Context.MODE_PRIVATE)
                    .edit().putBoolean("control_" + pkg, enabled).apply();
        } catch (Throwable ignored) {
        }
    }

    public static void setCapture(Context context, String pkg, boolean enabled) {
        try {
            context.getSharedPreferences("amace_target", Context.MODE_PRIVATE)
                    .edit().putBoolean("capture_" + pkg, enabled).apply();
            invalidate();
        } catch (Throwable ignored) {
        }
    }

    public static String lastError() {
        return lastError;
    }

    public static boolean saveRule(Context context, JSONObject rule) {
        lastError = "";
        try {
            String pkg = rule.optString("pkg", "");
            if (pkg.isEmpty()) {
                lastError = "pkg empty";
                return false;
            }
            JSONArray all = allRules(context);
            // Do not accumulate duplicates when the user taps Save repeatedly
            // after a layout did not visually change (e.g. a recycled row).
            JSONArray deduped = new JSONArray();
            String signature = signature(rule);
            for (int i = 0; i < all.length(); i++) {
                JSONObject existing = all.optJSONObject(i);
                if (existing == null) continue;
                if (signature.equals(signature(existing))) continue;
                deduped.put(existing);
            }
            deduped.put(rule);
            saveAll(context, deduped);
            invalidate();
            broadcastRule(context, rule);
            return true;
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return false;
        }
    }

    /** Delete one rule from this app's own rules file (used by the undo chip). */
    public static synchronized boolean deleteRule(Context context, String id) {
        if (id == null || id.isEmpty()) return false;
        try {
            JSONArray rules = allRules(context);
            JSONArray kept = new JSONArray();
            boolean removed = false;
            for (int i = 0; i < rules.length(); i++) {
                JSONObject rule = rules.optJSONObject(i);
                if (rule == null) continue;
                if (id.equals(rule.optString("id", ""))) {
                    removed = true;
                } else {
                    kept.put(rule);
                }
            }
            if (!removed) return false;
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            out.write(kept.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            writeAtomic(rulesFile(context), out.toByteArray());
            invalidate();
            // Tell the UI so its list can drop the rule too.
            try {
                Intent intent = new Intent(ACTION_RULE);
                intent.setPackage(ConfigProvider.PACKAGE);
                intent.putExtra("delete_id", id);
                context.sendBroadcast(intent);
            } catch (Throwable ignored) {
            }
            return true;
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return false;
        }
    }

    public static boolean updateRule(Context context, JSONObject command) {
        try {
            String pkg = command.optString("pkg", "");
            String op = command.optString("op", "");
            String id = command.optString("id", "");
            if (pkg.isEmpty()) return false;
            JSONArray all = allRules(context);
            JSONArray next = new JSONArray();
            for (int i = 0; i < all.length(); i++) {
                JSONObject r = all.optJSONObject(i);
                if (r == null) continue;
                boolean mine = pkg.equals(r.optString("pkg", ""));
                String rid = r.optString("id", "");
                if (mine && "delete".equals(op) && rid.equals(id)) continue;
                if (mine && "toggle".equals(op) && rid.equals(id)) {
                    r.put("enabled", command.optBoolean("enabled", true));
                }
                next.put(r);
            }
            saveAll(context, next);
            invalidate();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 给旧规则补全详情字段（调用堆栈 / View 信息 / XML / DEX）。
     * 规则命中时由引擎调用，只有字段缺失才写盘一次。
     */
    public static boolean enrichRule(android.content.Context context, String id,
                                     JSONObject extras) {
        try {
            if (id == null || id.isEmpty() || extras == null) return false;
            JSONArray all = allRules(context);
            boolean changed = false;
            for (int i = 0; i < all.length(); i++) {
                JSONObject r = all.optJSONObject(i);
                if (r == null) continue;
                if (!id.equals(r.optString("id", ""))) continue;
                String[] keys = {"call_stack", "view_info", "layout_xml", "dex_info", "dex_map"};
                for (String key : keys) {
                    String value = extras.optString(key, "");
                    if (!value.isEmpty() && r.optString(key, "").isEmpty()) {
                        r.put(key, value);
                        changed = true;
                    }
                }
                if (!extras.optString("apk", "").isEmpty()
                        && r.optString("apk", "").isEmpty()) {
                    r.put("apk", extras.optString("apk", ""));
                    changed = true;
                }
            }
            if (!changed) return false;
            saveAll(context, all);
            invalidate();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String signature(JSONObject rule) {
        return rule.optString("pkg", "") + "|"
                + rule.optString("activity", "") + "|"
                + rule.optString("view_id", "") + "|"
                + rule.optString("class_name", "") + "|"
                + rule.optString("text", "") + "|"
                + rule.optString("desc", "") + "|"
                + rule.optString("path", "");
    }

    private static void broadcastRule(Context context, JSONObject rule) {        try {
            Intent intent = new Intent(ACTION_RULE);
            intent.setPackage(ConfigProvider.PACKAGE);
            intent.putExtra("rule", rule.toString());
            context.sendBroadcast(intent);
        } catch (Throwable t) {
            lastError = "规则已保存，但 UI 同步广播失败: " + t.getMessage();
        }
    }

    private static byte[] readAll(File f) throws IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            byte[] data = new byte[(int) f.length()];
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n <= 0) break;
                off += n;
            }
            return data;
        } finally {
            in.close();
        }
    }

    private static void writeAtomic(File target, byte[] data) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File tmp = new File(parent, target.getName() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp, false);
        try {
            out.write(data);
            out.flush();
            out.getFD().sync();
        } finally {
            out.close();
        }
        if (!tmp.renameTo(target)) {
            target.delete();
            if (!tmp.renameTo(target)) {
                throw new IOException("rename failed");
            }
        }
    }

    private static void invalidate() {
        cachedAt = 0L;
    }
}
