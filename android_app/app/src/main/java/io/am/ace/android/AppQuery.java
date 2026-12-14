package io.am.ace.android;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Build;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.concurrent.ConcurrentHashMap;

/** Builds the per-app detail rows for the "应用" page. */
public final class AppQuery {

    /** Decoded launcher icons, keyed by package@versionCode; capped to bound RAM. */
    private static final ConcurrentHashMap<String, String> ICON_CACHE =
            new ConcurrentHashMap<>();
    private static final int ICON_SIZE_PX = 160;
    private static final int ICON_CACHE_LIMIT = 80;

    private AppQuery() {
    }

    public static JSONObject describe(Context context, String rawPackage, JSONObject injections) {
        JSONObject o = new JSONObject();
        String pkg = normalize(rawPackage);
        try {
            o.put("package", pkg);
            o.put("scope", rawPackage);
            o.put("installed", false);
            o.put("system", false);
            o.put("label", pkg);
            o.put("version", "—");
            o.put("versionCode", 0);
            o.put("size", 0);
            o.put("uid", -1);
            o.put("installedAt", 0);
            o.put("updatedAt", 0);
            o.put("injected", false);
            o.put("lastSeen", 0);
            o.put("pid", -1);
            o.put("process", "");

            PackageManager pm = context.getPackageManager();
            PackageInfo pi;
            try {
                pi = pm.getPackageInfo(pkg, 0);
            } catch (PackageManager.NameNotFoundException e) {
                return o;
            }
            ApplicationInfo ai = pi.applicationInfo;
            if (ai == null) return o;

            o.put("installed", true);
            o.put("system", (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0);
            o.put("label", String.valueOf(pm.getApplicationLabel(ai)));
            o.put("version", pi.versionName == null ? "—" : pi.versionName);
            o.put("versionCode", android.os.Build.VERSION.SDK_INT >= 28
                    ? pi.getLongVersionCode() : pi.versionCode);
            o.put("uid", ai.uid);
            o.put("installedAt", pi.firstInstallTime);
            o.put("updatedAt", pi.lastUpdateTime);
            o.put("size", apkSize(ai));
            o.put("targetSdk", ai.targetSdkVersion);
            if (Build.VERSION.SDK_INT >= 24) {
                try {
                    o.put("minSdk", ai.minSdkVersion);
                } catch (Throwable ignored) {
                }
            }
            o.put("icon", iconBase64(context, ai, o.optLong("versionCode", 0)));
            hardening(ai, o);

            if (injections != null && injections.has(pkg)) {
                JSONObject item = injections.optJSONObject(pkg);
                if (item != null) {
                    long lastSeen = item.optLong("time", 0L);
                    o.put("lastSeen", lastSeen);
                    o.put("pid", item.optInt("pid", -1));
                    o.put("process", item.optString("process", ""));
                    long age = System.currentTimeMillis() - lastSeen;
                    o.put("injected", age >= 0 && age < 10 * 60 * 1000L);
                }
            }
        } catch (Throwable t) {
            try {
                o.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return o;
    }

    /**
     * Well-known APK packers. A hardened app ships one of these native shells
     * and encrypts the real dex, so the signature exists inside the base APK's
     * zip directory and can be detected without root.
     */
    private static final String[][] PACKER_MARKERS = {
            {"libjiagu", "360 加固"},
            {"libshella", "腾讯乐固"},
            {"libshellx", "腾讯乐固"},
            {"libnesec", "网易易盾"},
            {"libsecexe", "梆梆加固"},
            {"libsecmain", "梆梆加固"},
            {"libdexhelper", "梆梆加固"},
            {"libmobisec", "阿里聚安全"},
            {"libexecmain", "爱加密"},
            {"libbaiduprotect", "百度加固"},
            {"libdxprotect", "顶象加固"},
            {"libdexprotector", "DexProtector"},
            {"libvirbox", "Virbox"},
            {"libchaosvmp", "娜迦加固"},
            {"libnagaina", "娜迦加固"},
            {"libapkprotect", "APKProtect"},
            {"libcoral", "珊瑚加固"},
            {"libnqshield", "网秦加固"},
            {"librisingshield", "瑞星加固"},
            {"libkgprotect", "加固壳"},
            {"libtup.so", "腾讯御安全"},
    };

    private static void hardening(ApplicationInfo ai, JSONObject o) {
        try {
            o.put("hardened", false);
            o.put("packer", "");
        } catch (Throwable ignored) {
            return;
        }
        if (ai == null || ai.sourceDir == null) return;
        java.util.zip.ZipFile zip = null;
        try {
            zip = new java.util.zip.ZipFile(new File(ai.sourceDir));
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName()
                        .toLowerCase(java.util.Locale.ROOT);
                if (!name.startsWith("lib/")) continue;
                for (String[] marker : PACKER_MARKERS) {
                    if (name.contains(marker[0])) {
                        o.put("hardened", true);
                        o.put("packer", marker[1]);
                        return;
                    }
                }
            }
        } catch (Throwable ignored) {
            // Unreadable APK -> report "not hardened", never crash the page.
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * Real launcher icon as a base64 PNG, so the Flutter card can show the app's
     * actual icon instead of a letter placeholder. Icons are cached per
     * package+versionCode; a full cache is simply dropped.
     */
    static String iconBase64(Context context, ApplicationInfo ai, long versionCode) {
        if (context == null || ai == null) return "";
        String key = ai.packageName + "@" + versionCode + "@" + ai.uid;
        String cached = ICON_CACHE.get(key);
        if (cached != null) return cached;
        try {
            Drawable drawable = context.getPackageManager().getApplicationIcon(ai);
            Bitmap bitmap = Bitmap.createBitmap(
                    ICON_SIZE_PX, ICON_SIZE_PX, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, ICON_SIZE_PX, ICON_SIZE_PX);
            drawable.draw(canvas);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
            bitmap.recycle();
            String encoded = android.util.Base64.encodeToString(
                    out.toByteArray(), android.util.Base64.NO_WRAP);
            if (ICON_CACHE.size() > ICON_CACHE_LIMIT) ICON_CACHE.clear();
            ICON_CACHE.put(key, encoded);
            return encoded;
        } catch (Throwable t) {
            return "";
        }
    }

    private static long apkSize(ApplicationInfo ai) {
        long total = 0;
        try {
            if (ai.sourceDir != null) total += new File(ai.sourceDir).length();
            if (ai.splitSourceDirs != null) {
                for (String split : ai.splitSourceDirs) {
                    if (split != null) total += new File(split).length();
                }
            }
        } catch (Throwable ignored) {
        }
        return total;
    }

    public static String normalize(String raw) {
        if (raw == null) return "";
        int slash = raw.indexOf('/');
        return slash > 0 ? raw.substring(0, slash) : raw;
    }
}
