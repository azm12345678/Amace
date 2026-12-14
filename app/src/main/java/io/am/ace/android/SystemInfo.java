package io.am.ace.android;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.text.TextUtils;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** System facts shown on the home page. */
public final class SystemInfo {

    private SystemInfo() {
    }

    public static JSONObject summary(Context context) {
        JSONObject o = new JSONObject();
        try {
            o.put("android", Build.VERSION.RELEASE);
            o.put("sdk", Build.VERSION.SDK_INT);
            o.put("model", Build.MODEL);
            o.put("brand", Build.BRAND);
            o.put("manufacturer", Build.MANUFACTURER);
            o.put("fingerprint", Build.FINGERPRINT);
            o.put("kernel", kernel());
            o.put("selinux", selinux());
            o.put("abi", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "");
            o.put("securityPatch", Build.VERSION.SECURITY_PATCH);
            o.put("cpu", cpu());
            o.put("cores", Runtime.getRuntime().availableProcessors());
            o.put("process", processName(context));
            o.put("uid", android.os.Process.myUid());
            o.put("root", RootBridge.isAvailable());
        } catch (Throwable t) {
            try {
                o.put("error", t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return o;
    }

    /**
     * SoC model + vendor + core count, e.g. "SM8750 · Qualcomm · 8 核".
     * SOC_MODEL exists from API 31; older devices fall back to Build.HARDWARE.
     */
    private static String cpu() {
        String model = "";
        String maker = "";
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                model = Build.SOC_MODEL;
                maker = Build.SOC_MANUFACTURER;
            }
        } catch (Throwable ignored) {
        }
        if (TextUtils.isEmpty(model) || "unknown".equalsIgnoreCase(model)) {
            model = Build.HARDWARE;
        }
        if (maker == null || "unknown".equalsIgnoreCase(maker)) maker = "";
        StringBuilder sb = new StringBuilder();
        if (!TextUtils.isEmpty(model)) sb.append(model);
        if (!maker.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(maker);
        }
        int cores = Runtime.getRuntime().availableProcessors();
        if (cores > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(cores).append(" 核");
        }
        return sb.length() == 0 ? "未知" : sb.toString();
    }

    private static String kernel() {        String version = System.getProperty("os.version");
        if (!TextUtils.isEmpty(version)) return version;
        try {
            java.lang.Process p = Runtime.getRuntime().exec(new String[]{"uname", "-r"});
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String line = r.readLine();
            r.close();
            if (!TextUtils.isEmpty(line)) return line.trim();
        } catch (Throwable ignored) {
        }
        return "未知";
    }

    private static String selinux() {
        try {
            java.lang.Process p = Runtime.getRuntime().exec(new String[]{"getenforce"});
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String line = r.readLine();
            r.close();
            if (!TextUtils.isEmpty(line)) {
                String value = line.trim();
                if ("Enforcing".equalsIgnoreCase(value)) return "Enforcing";
                if ("Permissive".equalsIgnoreCase(value)) return "Permissive";
                if ("Disabled".equalsIgnoreCase(value)) return "Disabled";
                return value;
            }
        } catch (Throwable ignored) {
        }
        if (RootBridge.isGranted()) {
            try {
                String value = RootBridge.exec("getenforce").trim();
                if (!value.isEmpty() && !value.startsWith("__")) return value;
                String raw = RootBridge.exec("cat /sys/fs/selinux/enforce").trim();
                if ("1".equals(raw)) return "Enforcing";
                if ("0".equals(raw)) return "Permissive";
            } catch (Throwable ignored) {
            }
        }
        try {
            java.io.File f = new java.io.File("/sys/fs/selinux/enforce");
            if (f.exists()) {
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                int c = in.read();
                in.close();
                return c == '1' ? "Enforcing" : "Permissive";
            }
        } catch (Throwable ignored) {
        }
        return "未知";
    }

    private static String processName(Context context) {
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(
                    Context.ACTIVITY_SERVICE);
            if (am != null) {
                for (ActivityManager.RunningAppProcessInfo info : am.getRunningAppProcesses()) {
                    if (info.pid == android.os.Process.myPid()) return info.processName;
                }
            }
        } catch (Throwable ignored) {
        }
        return context.getPackageName();
    }
}
