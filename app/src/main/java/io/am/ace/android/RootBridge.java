package io.am.ace.android;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Small root bridge used only for convenience actions the user explicitly taps:
 * restarting scoped apps so a newly enabled module takes effect immediately,
 * and restarting SystemUI without rebooting the phone. No root command runs on
 * startup.
 */
public final class RootBridge {

    private static final String VECTOR_CLI = "/data/adb/modules/zygisk_vector/cli";
    private static volatile Boolean available;
    private static volatile Boolean granted;
    private static volatile JSONObject cachedFramework;
    private static volatile long cachedAt = 0L;
    private static volatile long grantedCheckedAt = 0L;
    /**
     * Set when a re-probe failed: do not pop the root prompt again until the
     * user taps "授权 ROOT" (checkRoot resets it).
     */
    private static volatile boolean grantedProbeFailed = false;
    private static android.content.SharedPreferences prefs;

    private RootBridge() {
    }

    public static void init(android.content.Context context) {
        try {
            prefs = context.getSharedPreferences("amace_root", android.content.Context.MODE_PRIVATE);
            if (prefs.getBoolean("granted", false)) {
                granted = Boolean.TRUE;
            }
        } catch (Throwable ignored) {
        }
    }

    /** True when root was granted before but is no longer available (revoked). */
    public static boolean isRevoked() {
        if (grantedProbeFailed) return true;
        try {
            return prefs != null
                    && prefs.getBoolean("ever_granted", false)
                    && !isGranted()
                    && isAvailable();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isGranted() {
        Boolean value = granted;
        if (value != null) return value;
        try {
            if (prefs != null && prefs.getBoolean("granted", false)) {
                granted = Boolean.TRUE;
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Verify a previously granted permission again. Android caches the grant in
     * SharedPreferences, so revoking root in the root manager would otherwise
     * keep reporting "granted" forever. The probe is throttled, and a failure
     * sets {@link #grantedProbeFailed} so the su prompt is not shown again until
     * the user explicitly taps the grant button.
     */
    public static boolean refreshGranted() {
        long now = System.currentTimeMillis();
        boolean cachedTrue = Boolean.TRUE.equals(granted);
        // 已授权：每 30s 实测一次，撤销后会翻回未授权。
        if (cachedTrue) {
            if (!grantedProbeFailed && now - grantedCheckedAt < 30_000L) return true;
        } else {
            // 探测被拒绝后不再自动弹 root 授权框，等用户点「授权 ROOT / 重新授权」。
            if (grantedProbeFailed) return false;
            // 未授权或从未探测：首次自动探测一次（会触发 root 管理器的授权弹窗）；
            // 短暂失败则 10s 后再试。
            if (now - grantedCheckedAt < 10_000L) return false;
        }
        grantedCheckedAt = now;
        String out = null;
        try {
            out = exec("id");
        } catch (Throwable ignored) {
        }
        boolean ok = out != null && out.contains("uid=0") && !out.startsWith("__");
        granted = ok;
        try {
            if (prefs != null) {
                prefs.edit().putBoolean("granted", ok)
                        .putBoolean("ever_granted", prefs.getBoolean("ever_granted", false) || ok)
                        .commit();
            }
        } catch (Throwable ignored) {
        }
        if (ok) {
            grantedProbeFailed = false;
            cachedFramework = null;
            cachedAt = 0L;
        } else {
            // 只有 su 真实存在时才算“被拒绝”，避免无 root 设备进入异常态。
            grantedProbeFailed = isAvailable();
        }
        return ok;
    }

    /** Run one su call; the root manager may show its normal grant prompt. */
    public static boolean checkRoot() {
        // 用户显式点击「授权 ROOT / 重新授权」：无论缓存状态如何都实测一次。
        grantedCheckedAt = System.currentTimeMillis();
        String out = null;
        try {
            out = exec("id");
        } catch (Throwable ignored) {
        }
        boolean ok = out != null && out.contains("uid=0");
        granted = ok;
        grantedProbeFailed = false;
        try {
            if (prefs != null) {
                prefs.edit().putBoolean("granted", ok)
                        .putBoolean("ever_granted", prefs.getBoolean("ever_granted", false) || ok)
                        .commit();
            }
        } catch (Throwable ignored) {
        }
        if (ok) {
            cachedFramework = null;
            cachedAt = 0L;
            moduleStateCache = null;
            moduleStateAt = 0L;
        }
        return ok;
    }

    public static boolean isAvailable() {
        Boolean cached = available;
        if (cached != null) return cached;
        boolean found = new File("/system/bin/su").exists()
                || new File("/system/xbin/su").exists()
                || new File("/sbin/su").exists()
                || new File("/debug_ramdisk/su").exists()
                || new File("/data/adb/ksu/bin/su").exists()
                || new File("/data/adb/ap/bin/su").exists();
        if (!found) {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c", "command -v su"});
                BufferedReader r = new BufferedReader(
                        new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                String line = r.readLine();
                r.close();
                p.waitFor(2, TimeUnit.SECONDS);
                found = line != null && !line.trim().isEmpty();
            } catch (Throwable ignored) {
            }
        }
        available = found;
        return found;
    }

    /**
     * Read module state + scope from Vector's CLI when the libxposed service
     * binder is unavailable. This is the compatibility path for frameworks
     * that support modern hooks but not the service interface.
     */
    public static JSONObject frameworkInfo(String modulePkg) {
        JSONObject cached = cachedFramework;
        if (cached != null && System.currentTimeMillis() - cachedAt < 2_000L) {
            return cached;
        }
        JSONObject out = new JSONObject();
        try {
            out.put("connected", false);
            out.put("name", "Vector");
            out.put("version", "");
            out.put("api", 0);
            out.put("scope", new JSONArray());
            out.put("error", "");
            if (!isGranted()) {
                out.put("error", "需要授权 Root 才能读取作用域");
                cachedFramework = out;
                cachedAt = System.currentTimeMillis();
                return out;
            }
            String probe = exec("test -x " + VECTOR_CLI + " && echo ok");
            if (!probe.contains("ok")) {
                out.put("error", "未找到 Vector CLI");
                cachedFramework = out;
                cachedAt = System.currentTimeMillis();
                return out;
            }

            String combined = exec(VECTOR_CLI + " status; echo __AMACE__; "
                    + VECTOR_CLI + " modules ls --json; echo __AMACE__; "
                    + VECTOR_CLI + " scope ls --json " + modulePkg);
            if (combined.startsWith("__")) {
                out.put("error", combined);
                cachedFramework = out;
                cachedAt = System.currentTimeMillis();
                return out;
            }
            String[] parts = combined.split("__AMACE__");
            String status = parts.length > 0 ? parts[0] : "";
            String modules = parts.length > 1 ? parts[1].trim() : "";
            String scopeJson = parts.length > 2 ? parts[2].trim() : "";
            if (status.startsWith("__")) {
                out.put("error", status);
                cachedFramework = out;
                cachedAt = System.currentTimeMillis();
                return out;
            }
            for (String line : status.split("\n")) {
                if (line.startsWith("Framework Version:")) {
                    out.put("version", line.substring(line.indexOf(':') + 1).trim());
                } else if (line.startsWith("API Version:")) {
                    out.put("api", Integer.parseInt(line.substring(line.indexOf(':') + 1).trim()));
                }
            }

            boolean enabled = false;
            if (modules.startsWith("{")) {
                JSONArray data = new JSONObject(modules).optJSONArray("data");
                if (data != null) {
                    for (int i = 0; i < data.length(); i++) {
                        JSONObject item = data.optJSONObject(i);
                        if (item != null && modulePkg.equals(item.optString("PACKAGE"))
                                && "enabled".equals(item.optString("STATUS"))) {
                            enabled = true;
                            break;
                        }
                    }
                }
            }
            out.put("connected", enabled);
            if (!enabled) {
                out.put("error", "模块未在框架中启用");
            }

            JSONArray scope = new JSONArray();
            if (scopeJson.startsWith("{")) {
                JSONArray data = new JSONObject(scopeJson).optJSONArray("data");
                if (data != null) {
                    for (int i = 0; i < data.length(); i++) {
                        JSONObject item = data.optJSONObject(i);
                        if (item == null) continue;
                        String pkg = item.optString("APP_PACKAGE");
                        if (pkg.isEmpty()) continue;
                        int user = item.optInt("USER_ID", 0);
                        scope.put(pkg + "/" + user);
                    }
                }
            }
            out.put("scope", scope);
        } catch (Throwable t) {
            try {
                out.put("connected", false);
                out.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        cachedFramework = out;
        cachedAt = System.currentTimeMillis();
        return out;
    }

    private static volatile JSONObject moduleStateCache;
    private static volatile long moduleStateAt = 0L;

    /**
     * Whether the module is enabled in the framework, read from the Vector CLI.
     * The libxposed service binder is provided even when the module itself is
     * disabled, so this is the only way to tell "framework connected" from
     * "module actually enabled". Returns checked=false when root is missing,
     * in which case callers must not assume the module is off.
     */
    public static JSONObject moduleState(String modulePkg) {
        JSONObject cached = moduleStateCache;
        if (cached != null && System.currentTimeMillis() - moduleStateAt < 10_000L) {
            return cached;
        }
        JSONObject out = new JSONObject();
        try {
            out.put("checked", false);
            out.put("enabled", true);
            if (isGranted()) {
                String json = exec(VECTOR_CLI + " modules ls --json", 6);
                if (json != null && json.trim().startsWith("{")) {
                    boolean enabled = false;
                    boolean found = false;
                    JSONArray data = new JSONObject(json.trim()).optJSONArray("data");
                    if (data != null) {
                        for (int i = 0; i < data.length(); i++) {
                            JSONObject item = data.optJSONObject(i);
                            if (item == null) continue;
                            if (modulePkg.equals(item.optString("PACKAGE"))) {
                                found = true;
                                enabled = "enabled".equals(item.optString("STATUS"));
                                break;
                            }
                        }
                    }
                    out.put("checked", true);
                    out.put("enabled", enabled);
                    out.put("found", found);
                }
            }
        } catch (Throwable ignored) {
        }
        moduleStateCache = out;
        moduleStateAt = System.currentTimeMillis();
        return out;
    }

    public static java.util.List<String> scope(String modulePkg) {        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        try {
            JSONArray scope = frameworkInfo(modulePkg).optJSONArray("scope");
            if (scope != null) {
                for (int i = 0; i < scope.length(); i++) list.add(scope.optString(i));
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    public static String exec(String command) {
        return exec(command, 25);
    }

    public static String exec(String command, int timeoutSeconds) {
        return run(new String[]{"su", "-c", command}, timeoutSeconds);
    }

    /**
     * Runs the command in the <b>global mount namespace</b> ({@code su -M}).
     * Android gives every app a private mount namespace where /data/data only
     * exposes its own directory, so reading another app's files needs this.
     */
    public static String execMountMaster(String command, int timeoutSeconds) {
        return run(new String[]{"su", "-M", "-c", command}, timeoutSeconds);
    }

    private static String run(String[] argv, int timeoutSeconds) {
        try {
            ProcessBuilder pb = new ProcessBuilder(argv);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            if (!p.waitFor(Math.max(1, timeoutSeconds), TimeUnit.SECONDS)) {
                p.destroy();
                return "__TIMEOUT__";
            }
            return out.toString();
        } catch (Throwable t) {
            return "__ERROR__ " + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    public static JSONObject restartScope(Context context) {
        JSONObject result = new JSONObject();
        JSONArray restarted = new JSONArray();
        JSONArray failed = new JSONArray();
        try {
            List<String> scope = FrameworkBridge.scope(context);
            if (scope.isEmpty()) {
                scope = scope(ConfigProvider.PACKAGE);
            }
            for (String raw : scope) {
                String pkg = AppQuery.normalize(raw);
                if (pkg.isEmpty() || pkg.equals(ConfigProvider.PACKAGE)) continue;
                if ("android".equals(pkg) || "system".equals(pkg)) {
                    failed.put(pkg);
                    continue;
                }
                try {
                    if ("com.android.systemui".equals(pkg)) {
                        exec("pkill -f com.android.systemui");
                    } else {
                        String out = exec("am force-stop " + pkg);
                        if (out.startsWith("__")) {
                            failed.put(pkg);
                            continue;
                        }
                    }
                    restarted.put(pkg);
                } catch (Throwable t) {
                    failed.put(pkg);
                }
            }
            result.put("ok", failed.length() == 0);
            result.put("restarted", restarted);
            result.put("failed", failed);
            result.put("root", isAvailable());
            result.put("message", restarted.length() + " 个应用已重启"
                    + (failed.length() > 0 ? "，" + failed.length() + " 个需要手动处理" : ""));
        } catch (Throwable t) {
            try {
                result.put("ok", false);
                result.put("message", t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return result;
    }

    public static JSONObject restartSystemUi() {
        JSONObject result = new JSONObject();
        try {
            String out = exec("pkill -f com.android.systemui");
            result.put("ok", !out.startsWith("__"));
            result.put("message", out.startsWith("__") ? out : "SystemUI 已重启");
        } catch (Throwable t) {
            try {
                result.put("ok", false);
                result.put("message", t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return result;
    }
}
