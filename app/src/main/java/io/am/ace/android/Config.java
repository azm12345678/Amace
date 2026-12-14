package io.am.ace.android;

import org.json.JSONObject;

/**
 * Parsed feature switches. Keep the JSON keys in sync with
 * {@code rust/ui/src/config.rs} and {@link ConfigProvider#DEFAULT_JSON}.
 *
 * <p>Every field has a conservative default so a missing file or a partially
 * written JSON document can never crash an injected application.</p>
 */
public final class Config {

    public boolean master = true;
    public boolean unlockSecure = true;
    public boolean toastPrefix = true;
    public boolean clipboardToast = false;
    public boolean activityLog = true;
    public String toastPrefixText = "Amace · ";
    public int logLimit = 400;
    /** Structured logging: on/off, minimum level (1=TRACE..6=FATAL), file cap KB. */
    public boolean logEnabled = true;
    public int logLevel = 3;
    public int logLimitKb = 256;
    public boolean showSystemApps = false;
    /** 隐藏底栏文字（默认 true：只显示图标，图标略放大）。 */
    public boolean navHideLabels = true;
    /** 显示悬浮球（默认 true；关闭后目标应用内不再显示 Amace 悬浮球）。 */
    public boolean showBall = true;
    /** 实验渲染框架解析引擎（默认全部关闭，设置页提供独立开关+风险提示）。 */
    public boolean enableComposeParser = false;
    public boolean enableWebParser = false;
    public boolean enableFlutterParser = false;
    public boolean enableSurfaceParser = false;
    /** Flutter UI theme: true = dark liquid glass, false = white glass. */
    public boolean darkMode = true;
    public long updatedAt = 0;

    public static Config defaults() {
        return new Config();
    }

    public static Config parse(String json) {
        Config c = new Config();
        if (json == null || json.trim().isEmpty()) return c;
        try {
            JSONObject o = new JSONObject(json);
            c.master = o.optBoolean("master", true);
            c.unlockSecure = o.optBoolean("unlock_secure", true);
            c.toastPrefix = o.optBoolean("toast_prefix", true);
            c.clipboardToast = o.optBoolean("clipboard_toast", false);
            c.activityLog = o.optBoolean("activity_log", true);
            String prefix = o.optString("toast_prefix_text", "Amace · ");
            if (prefix == null || prefix.isEmpty()) prefix = "Amace · ";
            c.toastPrefixText = prefix;
            c.logLimit = Math.max(40, Math.min(2000, o.optInt("log_limit", 400)));
            c.logEnabled = o.optBoolean("log_enabled", true);
            c.logLevel = Math.max(1, Math.min(6, o.optInt("log_level", 3)));
            c.logLimitKb = Math.max(32, Math.min(2048, o.optInt("log_limit_kb", 256)));
            c.showSystemApps = o.optBoolean("show_system_apps", false);
            c.navHideLabels = o.optBoolean("nav_hide_labels", true);
            c.showBall = o.optBoolean("show_ball", true);
            c.enableComposeParser = o.optBoolean("enable_compose_parser", false);
            c.enableWebParser = o.optBoolean("enable_web_parser", false);
            c.enableFlutterParser = o.optBoolean("enable_flutter_parser", false);
            c.enableSurfaceParser = o.optBoolean("enable_surface_parser", false);
            c.darkMode = o.optBoolean("dark_mode", true);
            c.updatedAt = o.optLong("updated_at", 0L);
        } catch (Throwable ignored) {
            // Malformed JSON (for example a half-written file) -> defaults.
        }
        return c;
    }

    public int enabledCount() {
        int n = 0;
        if (unlockSecure) n++;
        if (toastPrefix) n++;
        if (clipboardToast) n++;
        if (activityLog) n++;
        return n;
    }
}
