package io.am.ace.android;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.service.XposedService;

/**
 * Single JNI entry point for the Rust UI. Everything that needs Android APIs
 * (framework binder, PackageManager, overlay permission, root actions) is
 * assembled here as JSON, so the native side stays small.
 */
public final class Bridge {

    /** Last successful snapshot, replayed by the Flutter UI on cold start. */
    private static final String SNAPSHOT_CACHE_FILE = "amace_snapshot_cache.json";

    private Bridge() {
    }

    public static String snapshot(Context context) {
        JSONObject root = new JSONObject();
        try {
            String appVersion = "1.1.0";
        try {
            android.content.pm.PackageInfo self = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            if (self != null && self.versionName != null) {
                appVersion = self.versionName;
            }
        } catch (Throwable ignored) {
        }
        root.put("version", appVersion);
            root.put("package", context.getPackageName());
            root.put("apiTarget", 102);
            root.put("root", RootBridge.isAvailable());
            // refreshGranted() re-probes `su` when the app was granted before, so
            // revoking root in the root manager flips this back to false.
            root.put("rootGranted", RootBridge.refreshGranted());
            root.put("rootRevoked", RootBridge.isRevoked());
            root.put("injections", readInjections(context));
            root.put("system", SystemInfo.summary(context));
            try {
                // Carried in the cached snapshot too, so a light-mode user
                // does not see a dark first frame on every cold start.
                JSONObject uiCfg = new JSONObject(config(context));
                root.put("uiDark", uiCfg.optBoolean("dark_mode", true));
            } catch (Throwable ignored) {
            }

            JSONObject fw = new JSONObject();
            boolean live = false;
            XposedService service = FrameworkBridge.get();
            if (service == null) {
                // Compatibility path: Vector can be queried through its CLI
                // with root even when it does not deliver the service binder.
                fw = RootBridge.frameworkInfo(context.getPackageName());
                live = fw.optBoolean("connected", false);
                if (!live) {
                    JSONObject cached = readFrameworkCache(context);
                    if (cached != null) {
                        // A cached answer must never look like a live one: after
                        // the module/framework is disabled this used to keep the
                        // home card showing "已激活".
                        fw = cached;
                        live = false;
                        fw.put("error", "框架服务不可用，当前显示上次读取的缓存");
                    }
                }
            } else {
                live = true;
                fw.put("connected", true);
                fw.put("name", safe(service.getFrameworkName()));
                fw.put("version", safe(service.getFrameworkVersion()));
                fw.put("versionCode", service.getFrameworkVersionCode());
                fw.put("api", service.getApiVersion());
                fw.put("properties", service.getFrameworkProperties());
                JSONArray scope = new JSONArray();
                List<String> packages = service.getScope();
                if (packages != null) {
                    for (String pkg : packages) scope.put(pkg);
                }
                fw.put("scope", scope);
                // The service binder is alive even while the module is disabled
                // in the manager, so ask the CLI whether it is actually enabled.
                String fwName = safe(service.getFrameworkName()).toLowerCase();
                if (!fwName.contains("vector")) {
                    fw.put("connected", true);
                } else {
                JSONObject ms = RootBridge.moduleState(context.getPackageName());
                if (ms.optBoolean("checked", false) && !ms.optBoolean("enabled", true)) {
                    fw.put("connected", false);
                    fw.put("error", "模块未在框架中启用（Vector / LSPosed 里打开 Amace）");
                }
                }
            }
            fw.put("live", live);
            if (live && fw.optBoolean("connected", false)) {
                writeFrameworkCache(context, fw);
            }
            root.put("framework", fw);
        } catch (Throwable t) {
            try {
                root.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        try {
            // Only the framework/activation part matters for the cold-start
            // paint; keep the whole snapshot so the home card renders at once.
            writeText(new File(context.getFilesDir(), SNAPSHOT_CACHE_FILE),
                    root.toString());
        } catch (Throwable ignored) {
        }
        return root.toString();
    }

    /**
     * Cheap replay of the previous snapshot: a single file read, no framework
     * binder and no root calls, so Flutter can show "已激活" on the first frame
     * instead of flashing "未激活" while {@link #snapshot(Context)} runs.
     */
    public static String cachedSnapshot(Context context) {
        try {
            File f = new File(context.getFilesDir(), SNAPSHOT_CACHE_FILE);
            if (!f.exists() || f.length() == 0) return "";
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    /** The module's own launcher icon (base64 PNG) for the home brand header. */
    public static String appIcon(Context context) {
        try {
            android.content.pm.ApplicationInfo ai = context.getPackageManager()
                    .getApplicationInfo(context.getPackageName(), 0);
            return AppQuery.iconBase64(context, ai, 0);
        } catch (Throwable t) {
            return "";
        }
    }

    public static String apps(Context context, String scopeCsv) {
        JSONArray result = new JSONArray();
        try {
            List<String> scope = new ArrayList<>();
            if (scopeCsv != null) {
                for (String part : scopeCsv.split("[,\\n]")) {
                    String trimmed = part.trim();
                    if (!trimmed.isEmpty()) scope.add(trimmed);
                }
            }
            if (scope.isEmpty()) scope.addAll(FrameworkBridge.scope(context));
            if (scope.isEmpty()) scope.addAll(RootBridge.scope(context.getPackageName()));
            JSONObject injections = readInjections(context);
            for (String raw : scope) {
                if (raw == null || raw.isEmpty()) continue;
                result.put(AppQuery.describe(context, raw, injections));
            }
        } catch (Throwable ignored) {
        }
        return result.toString();
    }

    public static String config(Context context) {
        try {
            File f = new File(context.getFilesDir(), ConfigProvider.CONFIG_FILE);
            if (!f.exists() || f.length() == 0) {
                writeText(f, ConfigProvider.DEFAULT_JSON);
                return ConfigProvider.DEFAULT_JSON;
            }
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return ConfigProvider.DEFAULT_JSON;
        }
    }

    public static boolean saveConfig(Context context, String json) {
        try {
            if (json == null || json.trim().isEmpty()) return false;
            new JSONObject(json);
            File f = new File(context.getFilesDir(), ConfigProvider.CONFIG_FILE);
            writeText(f, json);
            ConfigBridge.invalidate();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String logs(Context context) {
        try {
            File f = new File(context.getFilesDir(), ConfigProvider.LOG_FILE);
            if (!f.exists()) return "";
            long length = f.length();
            long start = Math.max(0, length - 128 * 1024);
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r");
            try {
                raf.seek(start);
                byte[] data = new byte[(int) (length - start)];
                raf.readFully(data);
                return new String(data, StandardCharsets.UTF_8);
            } finally {
                raf.close();
            }
        } catch (Throwable t) {
            return "";
        }
    }

    private static void writeText(File f, String text) throws Exception {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File tmp = new File(parent, f.getName() + ".tmp");
        java.io.FileOutputStream out = new java.io.FileOutputStream(tmp, false);
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        } finally {
            out.close();
        }
        if (!tmp.renameTo(f)) {
            f.delete();
            if (!tmp.renameTo(f)) throw new java.io.IOException("rename failed");
        }
    }

    public static String rules(Context context) {
        JSONObject merged = new JSONObject();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        java.util.HashSet<String> authoritative = new java.util.HashSet<>();
        StringBuilder debug = new StringBuilder();
        try {
            java.util.LinkedHashSet<String> packages = new java.util.LinkedHashSet<>();
            try {
                for (String raw : RootBridge.scope(ConfigProvider.PACKAGE)) {
                    if (raw != null && !raw.isEmpty()) packages.add(AppQuery.normalize(raw));
                }
            } catch (Throwable ignored) {
            }
            try {
                for (String raw : FrameworkBridge.scope(context)) {
                    if (raw != null && !raw.isEmpty()) packages.add(AppQuery.normalize(raw));
                }
            } catch (Throwable ignored) {
            }
            // Fallback: if the framework/CLI scope lookup failed, use the last
            // snapshot's scope so saved rules are never silently dropped.
            if (packages.isEmpty()) {
                try {
                    java.io.File cache = new java.io.File(context.getFilesDir(),
                            "amace_snapshot_cache.json");
                    if (cache.exists()) {
                        String text = new String(java.nio.file.Files.readAllBytes(
                                cache.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                        JSONObject obj = new JSONObject(text);
                        JSONObject fw = obj.optJSONObject("framework");
                        JSONArray scope = fw == null ? null : fw.optJSONArray("scope");
                        if (scope != null) {
                            for (int i = 0; i < scope.length(); i++) {
                                String p = AppQuery.normalize(scope.optString(i, ""));
                                if (!p.isEmpty()) packages.add(p);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            HookLog.log("Rules", "collect packages=" + packages);
            debug.append("packages=").append(packages).append('\n');

            for (String pkg : packages) {
                try {
                String path = "/data/data/" + pkg + "/files/" + RuleStore.RULES_FILE;
                String out = readRulesFile(path);
                if (out == null) {
                    String alt = "/data/user/0/" + pkg + "/files/" + RuleStore.RULES_FILE;
                    out = readRulesFile(alt);
                }
                if (out == null) {
                    String plain = RootBridge.exec("cat " + path + " 2>/dev/null", 8);
                    if (plain != null && plain.trim().startsWith("[")) out = plain.trim();
                }
                debug.append(pkg).append(" len=").append(out == null ? -1 : out.trim().length())
                        .append(" head=").append(out == null ? "null"
                                : out.trim().substring(0, Math.min(18, out.trim().length())))
                        .append('\n');
                if (out == null) {
                    appLog(context, 4, "Rules", "读取规则失败 · " + pkg
                            + "（su -M 未返回内容）");
                    continue;
                }
                out = out.trim();
                if (!out.startsWith("[")) continue;
                // A readable on-device file is the source of truth for this app.
                authoritative.add(pkg);
                JSONArray arr = new JSONArray(out);
                syncMirror(context, pkg, arr);
                syncTargetMeta(context, pkg, arr);
                HookLog.log("Rules", "pkg=" + pkg + " rules=" + arr.length());
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject rule = arr.optJSONObject(i);
                    if (rule == null) continue;
                    String rulePkg = AppQuery.normalize(rule.optString("pkg", pkg));
                    String ruleId = rule.optString("id", "");
                    if (!seen.add(rulePkg + "|" + ruleId)) continue;
                    JSONArray list = merged.optJSONArray(rulePkg);
                    if (list == null) {
                        list = new JSONArray();
                        merged.put(rulePkg, list);
                    }
                    enrichRuleJson(context, pkg, rule);
                    list.put(rule);
                }
                } catch (Throwable t) {
                    appLog(context, 5, "Rules", "解析规则失败 · " + pkg + " · " + t);
                }
            }

            try {
                java.io.File local = new java.io.File(context.getFilesDir(), "amace_rules.json");
                if (local.exists()) {
                    String text = new String(java.nio.file.Files.readAllBytes(local.toPath()),
                            java.nio.charset.StandardCharsets.UTF_8);
                    JSONObject obj = new JSONObject(text);
                    java.util.Iterator<String> keys = obj.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        JSONArray src = obj.optJSONArray(key);
                        if (src == null) continue;
                        JSONArray list = merged.optJSONArray(key);
                        if (list == null) {
                            list = new JSONArray();
                            merged.put(key, list);
                        }
                        for (int i = 0; i < src.length(); i++) {
                            JSONObject rule = src.optJSONObject(i);
                            if (rule == null) continue;
                            String rulePkg = AppQuery.normalize(rule.optString("pkg", key));
                            // Deleted rules stay in the local mirror when the
                            // broadcast was missed; the app's own file wins.
                            if (authoritative.contains(rulePkg)) continue;
                            String ruleId = rule.optString("id", "");
                            if (!seen.add(rulePkg + "|" + ruleId)) continue;
                            list.put(rule);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
        // 统一补全详情字段：无论规则来自目标文件、镜像还是缓存，
        // 刷新后都不会丢失 调用堆栈 / View 信息 / XML / DEX。
        try {
            java.util.Iterator<String> keys = merged.keys();
            while (keys.hasNext()) {
                String pkg = keys.next();
                JSONArray list = merged.optJSONArray(pkg);
                if (list == null) continue;
                for (int i = 0; i < list.length(); i++) {
                    JSONObject rule = list.optJSONObject(i);
                    if (rule != null) {
                        try {
                            enrichRuleJson(context, pkg, rule);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        saveEnrichCache(context);
        try {
            java.io.File dbg = new java.io.File(context.getFilesDir(), "rules_debug.txt");
            java.io.FileOutputStream fos = new java.io.FileOutputStream(dbg);
            fos.write(debug.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            fos.close();
        } catch (Throwable ignored) {
        }
        try {
            // 诊断：把最终返回给 UI 的规则 JSON 落盘，便于对比刷新前后字段。
            java.io.File dump = new java.io.File(context.getFilesDir(),
                    "rules_dump.json");
            java.io.FileOutputStream out = new java.io.FileOutputStream(dump);
            out.write(merged.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.close();
        } catch (Throwable ignored) {
        }
        return merged.toString();
    }

    /** Structured log from the module app process (UI side). */
    private static void appLog(Context context, int level, String op, String msg) {
        try {
            org.json.JSONObject entry = new org.json.JSONObject();
            entry.put("ts", System.currentTimeMillis());
            entry.put("lvl", level);
            entry.put("tag", "Amace");
            entry.put("pkg", context.getPackageName());
            entry.put("act", "");
            entry.put("tid", Thread.currentThread().getId());
            entry.put("op", op);
            entry.put("msg", msg == null ? "" : msg);
            android.os.Bundle extras = new android.os.Bundle();
            extras.putString("json", entry.toString());
            context.getContentResolver().call(ConfigProvider.URI,
                    ConfigProvider.METHOD_LOG, null, extras);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Reads another app's rules file through the global mount namespace.
     * KernelSU's su can be slow right after process start, so retry once with a
     * generous timeout before giving up.
     */
    private static String readRulesFile(String path) {
        for (int attempt = 0; attempt < 2; attempt++) {
            String out = RootBridge.execMountMaster("cat " + path + " 2>/dev/null", 8);
            if (out != null) {
                String trimmed = out.trim();
                if (trimmed.startsWith("[")) return trimmed;
            }
        }
        return null;
    }

    /** Mirror the on-device file back into amace_rules.json (self healing). */
    private static void syncMirror(Context context, String pkg, JSONArray rules) {
        try {
            java.io.File mirror = new java.io.File(context.getFilesDir(),
                    ConfigProvider.RULES_FILE);
            JSONObject obj = new JSONObject();
            if (mirror.exists()) {
                String text = new String(java.nio.file.Files.readAllBytes(
                        mirror.toPath()), StandardCharsets.UTF_8);
                obj = new JSONObject(text);
            }
            obj.put(pkg, rules);
            writeText(mirror, obj.toString());
        } catch (Throwable ignored) {
        }
    }

    /** Mirrors a delete/toggle into the local amace_rules.json used by the UI. */
    private static void updateMirror(Context context, String pkg, String id,
                                     String op, boolean enabled) {
        try {
            java.io.File mirror = new java.io.File(context.getFilesDir(),
                    ConfigProvider.RULES_FILE);
            if (!mirror.exists()) return;
            String text = new String(java.nio.file.Files.readAllBytes(mirror.toPath()),
                    StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(text);
            JSONArray arr = obj.optJSONArray(pkg);
            if (arr == null) return;
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject rule = arr.optJSONObject(i);
                if (rule == null) continue;
                if (id.equals(rule.optString("id", ""))) {
                    if ("delete".equals(op)) continue;
                    rule.put("enabled", enabled);
                }
                next.put(rule);
            }
            obj.put(pkg, next);
            writeText(mirror, obj.toString());
        } catch (Throwable ignored) {
        }
    }

    public static JSONObject updateRule(Context context, String arg) {
        JSONObject out = new JSONObject();
        try {
            JSONObject command = new JSONObject(arg == null ? "{}" : arg);
            String pkg = AppQuery.normalize(command.optString("pkg", ""));
            String op = command.optString("op", "");
            String id = command.optString("id", "");
            if (pkg.isEmpty() || id.isEmpty()) {
                out.put("ok", false);
                out.put("message", "规则参数无效");
                return out;
            }
            String path = "/data/data/" + pkg + "/files/" + RuleStore.RULES_FILE;
            String text = RootBridge.execMountMaster("cat " + path + " 2>/dev/null", 3);
            JSONArray all = new JSONArray();
            if (text != null && text.trim().startsWith("[")) {
                all = new JSONArray(text.trim());
            }
            JSONArray next = new JSONArray();
            for (int i = 0; i < all.length(); i++) {
                JSONObject rule = all.optJSONObject(i);
                if (rule == null) continue;
                String rid = rule.optString("id", "");
                if (rid.equals(id) && "delete".equals(op)) continue;
                if (rid.equals(id) && "toggle".equals(op)) {
                    rule.put("enabled", command.optBoolean("enabled", true));
                }
                next.put(rule);
            }
            byte[] bytes = next.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP);
            int uid = context.getPackageManager().getApplicationInfo(pkg, 0).uid;
            String cmd = "echo " + b64 + " | base64 -d > " + path
                    + "; chown " + uid + ":" + uid + " " + path
                    + "; chmod 600 " + path;
            RootBridge.execMountMaster(cmd, 5);
            // Verify by reading back: plain su -c may live in the app's own
            // mount namespace where other apps' data dirs are hidden.
            String check = RootBridge.execMountMaster("cat " + path + " 2>/dev/null", 3);
            boolean ok = check != null && check.trim().equals(next.toString());
            if (ok) {
                updateMirror(context, pkg, id, op,
                        command.optBoolean("enabled", true));
            }
            out.put("ok", ok);
            out.put("message", ok ? "规则已更新" : "规则更新失败，需要 Root");
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("message", "规则更新失败: " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static final String TG_INVITE = "mPwqvJWYOStlNGNl";
    private static final String QQ_GROUP = "282892957";

    /** 直接跳进对应 App 的群聊页面（不是复制文本）。 */
    private static JSONObject openGroup(Context context, String app) {
        JSONObject out = new JSONObject();
        boolean qq = "qq".equals(app);
        String tgUri = "tg://join?invite=" + TG_INVITE;
        String qqUri = "mqqapi://card/show_pslcard?src_type=internal&version=1&uin="
                + QQ_GROUP + "&card_type=group&source=qrcode";
        // 先按“包名/Activity”精确命中（避免系统解析器弹窗），null 表示交给系统解析。
        String[][] attempts = qq
                ? new String[][]{
                    {"com.tencent.mobileqq", null, qqUri},
                    {"com.tencent.tim", null, qqUri},
                    {null, null, qqUri},
                }
                : new String[][]{
                    {"org.telegram.messenger", "org.telegram.ui.LaunchActivity", tgUri},
                    {"org.telegram.group", "org.telegram.ui.LaunchActivity", tgUri},
                    {"org.telegram.messenger.web", "org.telegram.ui.LaunchActivity", tgUri},
                    {"org.telegram.plus", "org.telegram.ui.LaunchActivity", tgUri},
                    {"org.thunderdog.challegram", "org.thunderdog.challegram.MainActivity", tgUri},
                    {"org.telegram.messenger", null, tgUri},
                    {"org.telegram.group", null, tgUri},
                    {null, null, tgUri},
                };
        for (String[] attempt : attempts) {
            // 应用内 startActivity 会被 Android 的后台启动限制静默拦掉，
            // 这里优先用 root 的 am start（模块本身就依赖 root），失败再退回进程内启动。
            try {
                StringBuilder cmd = new StringBuilder("am start -a android.intent.action.VIEW -d '")
                        .append(attempt[2]).append("'");
                if (attempt[0] != null && attempt[1] != null) {
                    cmd.append(" -n ").append(attempt[0]).append("/").append(attempt[1]);
                } else if (attempt[0] != null) {
                    cmd.append(" -p ").append(attempt[0]);
                }
                String result = RootBridge.exec(cmd.toString(), 6);
                boolean started = result != null && !result.contains("Error");
                groupLog(context, (started ? "root-launched " : "root-fail ")
                        + attempt[0] + " / " + attempt[1]);
                if (started) {
                    out.put("ok", true);
                    out.put("message", qq ? "已打开 QQ 群聊" : "已打开 Telegram 群");
                    return out;
                }
            } catch (Throwable t) {
                groupLog(context, "root-exc " + attempt[0] + " / "
                        + t.getClass().getSimpleName());
            }
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(attempt[2]));
                if (attempt[0] != null && attempt[1] != null) {
                    intent.setComponent(new android.content.ComponentName(
                            attempt[0], attempt[1]));
                } else if (attempt[0] != null) {
                    intent.setPackage(attempt[0]);
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
                groupLog(context, "launched " + attempt[0] + " / " + attempt[1]);
                out.put("ok", true);
                out.put("message", qq ? "已打开 QQ 群聊" : "已打开 Telegram 群");
                return out;
            } catch (Throwable t) {
                groupLog(context, "fail " + attempt[0] + " / " + attempt[1]
                        + " · " + t.getClass().getSimpleName());
            }
        }
        try {
            String fallback = qq ? "https://qm.qq.com/q/" + QQ_GROUP
                    : "https://t.me/+" + TG_INVITE;
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(fallback));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            out.put("ok", true);
            out.put("message", qq ? "未安装 QQ，已用浏览器打开" : "未安装 Telegram，已用浏览器打开");
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("message", qq ? "未安装 QQ，无法打开群聊" : "未安装 Telegram，无法打开群聊");
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static final String ENRICH_CACHE_FILE = "rules_enrich_cache.json";
    private static JSONObject enrichCache;
    private static boolean enrichCacheDirty = false;

    private static JSONObject enrichCache(Context context) {
        if (enrichCache != null) return enrichCache;
        try {
            java.io.File file = new java.io.File(context.getFilesDir(), ENRICH_CACHE_FILE);
            if (file.exists()) {
                String text = new String(java.nio.file.Files.readAllBytes(file.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
                enrichCache = new JSONObject(text);
            } else {
                enrichCache = new JSONObject();
            }
        } catch (Throwable t) {
            enrichCache = new JSONObject();
        }
        return enrichCache;
    }

    private static void saveEnrichCache(Context context) {
        if (!enrichCacheDirty || enrichCache == null) return;
        try {
            java.io.File file = new java.io.File(context.getFilesDir(), ENRICH_CACHE_FILE);
            java.io.FileOutputStream out = new java.io.FileOutputStream(file);
            out.write(enrichCache.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.close();
            enrichCacheDirty = false;
        } catch (Throwable ignored) {
        }
    }

    private static final java.util.Map<String, String> APK_PATH_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, String> DEX_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, String> XML_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 补全规则详情：旧规则、移除规则都可能没有 call_stack / view_info /
     * layout_xml / dex_map，这里用包名 + class_name + view_id 静态推导，
     * 保证「详细」页对所有规则展示同样的信息。
     */
    private static void enrichRuleJson(Context context, String pkg,
                                       JSONObject rule) {
        try {
            String className = rule.optString("class_name", "");
            String viewId = rule.optString("view_id", "");
            String text = rule.optString("text", "");
            // 先用持久化缓存补齐：刷新/重启后也不会丢详情。
            JSONObject cache = enrichCache(context);
            JSONObject cached = cache.optJSONObject(rule.optString("id", ""));
            if (cached != null) {
                String[] keys = {"call_stack", "view_info", "layout_xml",
                        "dex_info", "dex_map", "apk"};
                for (String key : keys) {
                    if (rule.optString(key, "").isEmpty()) {
                        String value = cached.optString(key, "");
                        if (!value.isEmpty()) rule.put(key, value);
                    }
                }
            }
            if (rule.optString("call_stack", "").isEmpty() && !className.isEmpty()) {
                String idName = viewId;
                int slash = viewId.indexOf('/');
                if (slash >= 0) idName = viewId.substring(slash + 1);
                rule.put("call_stack", "at " + className
                        + (idName.isEmpty() ? "" : " #" + idName));
            }
            if (rule.optString("view_info", "").isEmpty()) {
                JSONObject info = new JSONObject();
                info.put("class", className);
                if (!viewId.isEmpty()) info.put("id", viewId);
                if (!text.isEmpty()) info.put("text", text);
                rule.put("view_info", info.toString());
            }
            String apk = APK_PATH_CACHE.get(pkg);
            if (apk == null) {
                apk = "";
                try {
                    android.content.pm.ApplicationInfo ai = context.getPackageManager()
                            .getApplicationInfo(pkg, 0);
                    StringBuilder sb = new StringBuilder(
                            ai.sourceDir == null ? "" : ai.sourceDir);
                    if (ai.splitSourceDirs != null) {
                        for (String split : ai.splitSourceDirs) {
                            if (split != null) sb.append(',').append(split);
                        }
                    }
                    apk = sb.toString();
                } catch (Throwable ignored) {
                }
                APK_PATH_CACHE.put(pkg, apk);
            }
            if (apk.isEmpty()) return;
            if (rule.optString("apk", "").isEmpty()) {
                int slash = apk.indexOf(',');
                String first = slash > 0 ? apk.substring(0, slash) : apk;
                int lastSlash = first.lastIndexOf('/');
                rule.put("apk", lastSlash >= 0
                        ? first.substring(lastSlash + 1) : first);
            }
            // 布局 XML：把 view id 解析成资源 id 再扫 APK
            if (rule.optString("layout_xml", "").isEmpty() && !viewId.isEmpty()) {
                String key = pkg + "|" + viewId;
                String xml = XML_CACHE.get(key);
                if (xml == null) {
                    xml = "";
                    try {
                        android.content.res.Resources res = context.getPackageManager()
                                .getResourcesForApplication(pkg);
                        String name = viewId;
                        int slash = viewId.indexOf('/');
                        if (slash >= 0) name = viewId.substring(slash + 1);
                        int resId = res.getIdentifier(name, "id", pkg);
                        xml = io.am.ace.android.parser.ApkInspector
                                .layoutsForIdInApks(apk, resId);
                    } catch (Throwable ignored) {
                    }
                    XML_CACHE.put(key, xml);
                }
                if (!xml.isEmpty()) rule.put("layout_xml", xml);
            }
            // DEX -> 类名
            // 记录到缓存（供下次刷新/重启直接使用）
            try {
                JSONObject entry = cache.optJSONObject(rule.optString("id", ""));
                if (entry == null) entry = new JSONObject();
                String[] keys = {"call_stack", "view_info", "layout_xml",
                        "dex_info", "dex_map", "apk"};
                for (String key : keys) {
                    String value = rule.optString(key, "");
                    if (!value.isEmpty() && !value.equals(entry.optString(key, ""))) {
                        entry.put(key, value);
                        enrichCacheDirty = true;
                    }
                }
                if (entry.length() > 0) cache.put(rule.optString("id", ""), entry);
            } catch (Throwable ignored) {
            }
            if (rule.optString("dex_info", "").isEmpty() && !className.isEmpty()) {
                String dex = DEX_CACHE.get(className);
                if (dex == null) {
                    dex = io.am.ace.android.parser.ApkInspector
                            .dexForClassInApks(apk, className);
                    DEX_CACHE.put(className, dex);
                }
                if (!dex.isEmpty()) {
                    rule.put("dex_info", dex);
                    org.json.JSONArray map = new org.json.JSONArray();
                    JSONObject item = new JSONObject();
                    item.put("dex", dex);
                    item.put("cls", className);
                    map.put(item);
                    rule.put("dex_map", map.toString());
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 读取各目标 App 私有目录里的规则命中记录，供「详细」页展示调用信息。
     * 返回 {"pkg": {"ruleId": {count,last,act,view,vid}}}。
     */
    public static String ruleHits(Context context) {
        JSONObject out = new JSONObject();
        try {
            java.util.LinkedHashSet<String> packages = new java.util.LinkedHashSet<>();
            try {
                for (String raw : RootBridge.scope(ConfigProvider.PACKAGE)) {
                    if (raw != null && !raw.isEmpty()) {
                        packages.add(AppQuery.normalize(raw));
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                for (String raw : FrameworkBridge.scope(context)) {
                    if (raw != null && !raw.isEmpty()) {
                        packages.add(AppQuery.normalize(raw));
                    }
                }
            } catch (Throwable ignored) {
            }
            if (packages.isEmpty()) {
                try {
                    java.io.File cache = new java.io.File(context.getFilesDir(),
                            "amace_snapshot_cache.json");
                    if (cache.exists()) {
                        String text = new String(java.nio.file.Files.readAllBytes(
                                cache.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                        JSONObject obj = new JSONObject(text);
                        JSONObject fw = obj.optJSONObject("framework");
                        org.json.JSONArray scope = fw == null ? null : fw.optJSONArray("scope");
                        if (scope != null) {
                            for (int i = 0; i < scope.length(); i++) {
                                String p = AppQuery.normalize(scope.optString(i, ""));
                                if (!p.isEmpty()) packages.add(p);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            for (String pkg : packages) {
                String text = readHitsFile(pkg);
                if (text == null) continue;
                try {
                    out.put(pkg, new JSONObject(text));
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return out.toString();
    }

    private static String readHitsFile(String pkg) {
        String file = "/data/data/" + pkg + "/files/"
                + LayoutRuleEngine.HITS_FILE;
        String out = readRuleFileRaw(file);
        if (out == null) {
            out = readRuleFileRaw("/data/user/0/" + pkg + "/files/"
                    + LayoutRuleEngine.HITS_FILE);
        }
        return out;
    }

    private static String readRuleFileRaw(String path) {
        for (int attempt = 0; attempt < 2; attempt++) {
            String out = RootBridge.execMountMaster("cat " + path + " 2>/dev/null", 5);
            if (out != null) {
                String trimmed = out.trim();
                if (trimmed.startsWith("{")) return trimmed;
            }
        }
        return null;
    }

    /** Accessibility service state: needed to inspect Compose / self-drawn UI. */
    public static String accessibility(Context context) {
        JSONObject out = new JSONObject();
        try {
            boolean enabled = false;
            try {
                String flat = android.provider.Settings.Secure.getString(
                        context.getContentResolver(),
                        android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                if (flat != null) {
                    enabled = flat.contains(context.getPackageName() + "/"
                            + AmaceAccessibilityService.class.getName())
                            || flat.contains(context.getPackageName()
                            + "/.AmaceAccessibilityService");
                }
            } catch (Throwable ignored) {
            }
            out.put("connected", AmaceAccessibilityService.connected());
            out.put("enabled", enabled || AmaceAccessibilityService.connected());
        } catch (Throwable t) {
            try {
                out.put("connected", false);
                out.put("enabled", false);
            } catch (Throwable ignored) {
            }
        }
        return out.toString();
    }

    private static void groupLog(Context context, String msg) {
        try {
            JSONObject entry = new JSONObject();
            entry.put("ts", System.currentTimeMillis());
            entry.put("lvl", 3);
            entry.put("tag", "Group");
            entry.put("op", "open");
            entry.put("msg", msg);
            ConfigProvider provider = new ConfigProvider();
            provider.attachInfo(context, null);
            provider.writeLogLine(entry.toString());
        } catch (Throwable ignored) {
        }
    }

    /** 把悬浮球显隐写到作用域内所有目标 App 的 files/amace_ball.json。 */
    public static JSONObject syncBallSetting(Context context, boolean show) {
        JSONObject out = new JSONObject();
        try {
            java.util.LinkedHashSet<String> packages = new java.util.LinkedHashSet<>();
            try {
                for (String raw : RootBridge.scope(ConfigProvider.PACKAGE)) {
                    if (raw != null && !raw.isEmpty()) packages.add(AppQuery.normalize(raw));
                }
            } catch (Throwable ignored) {
            }
            try {
                for (String raw : FrameworkBridge.scope(context)) {
                    if (raw != null && !raw.isEmpty()) packages.add(AppQuery.normalize(raw));
                }
            } catch (Throwable ignored) {
            }
            int ok = 0;
            for (String pkg : packages) {
                if (writeBallSetting(context, pkg, show)) ok++;
            }
            out.put("ok", ok > 0 || packages.isEmpty());
            out.put("message", show ? "悬浮球已开启" : "已隐藏悬浮球");
            out.put("count", ok);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("message", "同步悬浮球失败: " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** 通知栏「显示悬浮球」按钮 / UI 开关：改配置 + 写所有目标 App + 撤通知。 */
    public static void applyBallSetting(Context context, boolean show) {
        try {
            JSONObject cfg = new JSONObject(config(context));
            cfg.put("show_ball", show);
            saveConfig(context, cfg.toString());
        } catch (Throwable ignored) {
        }
        syncBallSetting(context, show);
        try {
            BallNotifier.setHidden(context, !show);
        } catch (Throwable ignored) {
        }
    }

    private static boolean writeBallSetting(Context context, String pkg, boolean show) {
        try {
            if (!RootBridge.isGranted()) return false;
            String path = "/data/data/" + pkg + "/files/amace_ball.json";
            String body = "{\"show\":" + show + "}";
            String b64 = android.util.Base64.encodeToString(
                    body.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    android.util.Base64.NO_WRAP);
            RootBridge.execMountMaster("echo " + b64 + " | base64 -d > " + path
                    + "; chmod 644 " + path, 5);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static final String META_CACHE_FILE = "amace_meta_cache.json";

    /**
     * 写目标 App 指纹（Application 类名 / 特征类 / 签名哈希）到它自己的
     * files/amace_target_meta.json，供注入进程做「特征类 + 类名 + 签名」识别。
     */
    private static void syncTargetMeta(Context context, String pkg, JSONArray rules) {
        try {
            if (!RootBridge.isGranted()) return;
            android.content.pm.ApplicationInfo ai =
                    context.getPackageManager().getApplicationInfo(pkg, 0);
            JSONObject meta = new JSONObject();
            meta.put("application", ai.className == null ? "" : ai.className);
            meta.put("signature", TargetDetector.apkSignatureHash(ai.sourceDir));
            java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
            if (ai.className != null && !ai.className.isEmpty()) set.add(ai.className);
            for (int i = 0; i < rules.length(); i++) {
                JSONObject r = rules.optJSONObject(i);
                if (r == null) continue;
                String act = r.optString("activity", "");
                if (!act.isEmpty()) set.add(act);
                String cls = r.optString("class_name", "");
                if (!cls.isEmpty() && !cls.startsWith("android.")
                        && !cls.startsWith("java.")) {
                    set.add(cls);
                }
            }
            JSONArray features = new JSONArray();
            for (String f : set) features.put(f);
            meta.put("features", features);
            String text = meta.toString();
            java.io.File cacheFile = new java.io.File(context.getFilesDir(), META_CACHE_FILE);
            JSONObject cache = new JSONObject();
            if (cacheFile.exists()) {
                try {
                    String cached = new String(java.nio.file.Files.readAllBytes(
                            cacheFile.toPath()), java.nio.charset.StandardCharsets.UTF_8).trim();
                    if (cached.startsWith("{")) cache = new JSONObject(cached);
                } catch (Throwable ignored) {
                }
            }
            if (text.equals(cache.optString(pkg, ""))) return;
            String path = "/data/data/" + pkg + "/files/" + TargetDetector.META_FILE;
            String b64 = android.util.Base64.encodeToString(
                    text.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    android.util.Base64.NO_WRAP);
            RootBridge.execMountMaster("echo " + b64 + " | base64 -d > " + path
                    + "; chmod 644 " + path, 5);
            cache.put(pkg, text);
            writeText(cacheFile, cache.toString());
        } catch (Throwable ignored) {
        }
    }

    public static String action(Context context, String op, String arg) {
        JSONObject out = new JSONObject();
        try {
            if ("rule_update".equals(op)) {
                out = updateRule(context, arg);
            } else if ("sync_ball".equals(op)) {
                out = syncBallSetting(context, "1".equals(arg));
            } else if ("open_group".equals(op)) {
                out = openGroup(context, arg == null ? "" : arg.trim());
            } else if ("open_a11y_settings".equals(op)) {
                try {
                    Intent intent = new Intent(
                            android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(intent);
                    out.put("ok", true);
                    out.put("message", "请在无障碍设置中开启 Amace");
                } catch (Throwable t) {
                    out.put("ok", false);
                    out.put("message", "无法打开无障碍设置: " + t.getMessage());
                }
            } else if ("clear_logs".equals(op)) {
                try {
                    File f = new File(context.getFilesDir(), ConfigProvider.LOG_FILE);
                    if (f.exists()) {
                        java.io.FileOutputStream outStream =
                                new java.io.FileOutputStream(f, false);
                        outStream.close();
                    }
                    out.put("ok", true);
                    out.put("message", "日志已清空");
                } catch (Throwable t) {
                    out.put("ok", false);
                    out.put("message", "清空失败: " + t.getMessage());
                }
            } else if ("open_url".equals(op)) {
                String url = arg == null ? "" : arg.trim();
                if (!(url.startsWith("https://") || url.startsWith("http://")
                        || url.startsWith("tg://") || url.startsWith("mqqapi://"))) {
                    out.put("ok", false);
                    out.put("message", "链接无效");
                } else {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(intent);
                    out.put("ok", true);
                }
            } else if ("restart_scope".equals(op)) {
                // 未授权时先触发一次 root 授权（弹窗），避免直接返回“0 个应用已重启”。
                if (!RootBridge.isGranted()) RootBridge.checkRoot();
                out = RootBridge.restartScope(context);
                if (!RootBridge.isGranted()) {
                    out.put("ok", false);
                    out.put("message", "需要 Root 授权：请点「授权 ROOT」并在 root 管理器中允许");
                }
            } else if ("restart_systemui".equals(op)) {
                if (!RootBridge.isGranted()) RootBridge.checkRoot();
                out = RootBridge.restartSystemUi();
                if (!RootBridge.isGranted()) {
                    out.put("ok", false);
                    out.put("message", "需要 Root 授权：请点「授权 ROOT」并在 root 管理器中允许");
                }
            } else if ("open_app".equals(op) || "start_capture".equals(op)) {
                String pkg = AppQuery.normalize(arg);
                RuleStore.setControl(context, pkg, true);
                RuleStore.setCapture(context, pkg, false);
                try {
                    boolean ballOn = Config.parse(config(context)).showBall;
                    writeBallSetting(context, pkg, ballOn);
                    if (ballOn) BallNotifier.cancel(context);
                } catch (Throwable ignored) {
                }
                Intent launch = context.getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch == null && "com.android.settings".equals(pkg)) {
                    launch = new Intent(android.provider.Settings.ACTION_SETTINGS);
                }
                if (launch == null) {
                    out.put("ok", false);
                    out.put("message", "无法启动 " + pkg + "，请手动打开该应用");
                } else {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    boolean forced = false;
                    boolean rootLaunch = false;
                    if (RootBridge.isGranted()) {
                        // Use the shell launcher through root. This is much
                        // more reliable than startActivity from a native
                        // callback on OEM builds, and keeps the delay bounded.
                        String command;
                        if ("com.android.settings".equals(pkg)) {
                            command = "am force-stop " + pkg
                                    + "; am start -a android.settings.SETTINGS";
                        } else {
                            command = "am force-stop " + pkg
                                    + "; monkey -p " + pkg
                                    + " -c android.intent.category.LAUNCHER 1";
                        }
                        String r = RootBridge.exec(command, 5);
                        forced = !r.startsWith("__");
                        rootLaunch = forced && !r.contains("No activities found")
                                && !r.contains("aborted");
                    }
                    if (!rootLaunch) {
                        final Intent finalLaunch = launch;
                        new android.os.Handler(android.os.Looper.getMainLooper())
                                .post(new Runnable() {
                                    @Override
                                    public void run() {
                                        try {
                                            context.startActivity(finalLaunch);
                                        } catch (Throwable ignored) {
                                        }
                                    }
                                });
                    }
                    out.put("ok", true);
                    out.put("message", rootLaunch
                            ? "已重启并打开应用，应用内会出现 Amace 悬浮图标"
                            : "正在打开应用；若未出现 Amace 悬浮图标，请手动强制停止后重开");
                }
            } else if ("stop_capture".equals(op)) {
                RuleStore.setCapture(context, AppQuery.normalize(arg), false);
                out.put("ok", true);
                out.put("message", "已退出捕获模式");
            } else if ("root_check".equals(op)) {
                boolean granted = RootBridge.checkRoot();
                RootBridge.frameworkInfo(context.getPackageName());
                out.put("ok", granted);
                out.put("root", RootBridge.isAvailable());
                out.put("rootGranted", granted);
                out.put("message", granted ? "Root 已授权" : "Root 未授权");
            } else {
                out.put("ok", false);
                out.put("message", "未知操作");
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("message", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return out.toString();
    }

    private static JSONObject readInjections(Context context) {
        JSONObject empty = new JSONObject();
        try {
            File f = new File(context.getFilesDir(), ConfigProvider.INJECTIONS_FILE);
            if (!f.exists()) return empty;
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            if (text.trim().isEmpty()) return empty;
            return new JSONObject(text);
        } catch (Throwable t) {
            return empty;
        }
    }

    private static JSONObject readFrameworkCache(Context context) {
        try {
            File f = new File(context.getFilesDir(), "amace_framework_cache.json");
            if (!f.exists()) return null;
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            if (text.trim().isEmpty()) return null;
            return new JSONObject(text);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeFrameworkCache(Context context, JSONObject fw) {
        try {
            File f = new File(context.getFilesDir(), "amace_framework_cache.json");
            Files.write(f.toPath(), fw.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
