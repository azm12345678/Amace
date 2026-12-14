package io.am.ace.android.parser;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 规则详情用的静态分析工具：从目标 App 的 APK 里找出
 * 「布局 ID 对应的 XML 布局文件」和「类所在的 DEX 文件」。
 *
 * <p>运行时无法直接询问系统「这个 id 是哪个 XML 声明的」，所以这里直接扫描
 * APK：layout 的二进制 XML 里以 4 字节小端存放资源 id，命中即可确定 XML；
 * DEX 则在字符串池里搜类的描述符，命中即可确定 classesN.dex。</p>
 *
 * <p>所有方法都做了长度/数量限制，失败返回空字符串，不影响捕获流程。</p>
 */
public final class ApkInspector {

    private static final int MAX_LAYOUTS = 3;
    private static final long MAX_DEX_SCAN_BYTES = 48L * 1024 * 1024;

    private ApkInspector() {
    }

    /** APK 路径（含 split apk 时用逗号分隔）。 */
    public static String apkPaths(Context context) {
        try {
            ApplicationInfo info = context.getApplicationInfo();
            StringBuilder sb = new StringBuilder(info.sourceDir == null ? "" : info.sourceDir);
            if (info.splitSourceDirs != null) {
                for (String split : info.splitSourceDirs) {
                    if (split != null) sb.append(',').append(split);
                }
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 找出声明该资源 id 的 layout XML 文件名（如 activity_main）。 */
    public static String layoutsForId(Context context, int resourceId) {
        return layoutsForIdInApks(apkPaths(context), resourceId);
    }

    /** 指定 APK 路径列表（逗号分隔）扫描 layout XML。 */
    public static String layoutsForIdInApks(String apkPaths, int resourceId) {
        if (resourceId <= 0 || apkPaths == null) return "";
        Set<String> names = new LinkedHashSet<>();
        try {
            byte[] needle = new byte[]{
                    (byte) (resourceId & 0xFF),
                    (byte) ((resourceId >> 8) & 0xFF),
                    (byte) ((resourceId >> 16) & 0xFF),
                    (byte) ((resourceId >> 24) & 0xFF)};
            for (String path : apkPaths.split(",")) {
                if (path.isEmpty()) continue;
                ZipFile zip = null;
                try {
                    zip = new ZipFile(path);
                    java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements() && names.size() < MAX_LAYOUTS) {
                        ZipEntry entry = entries.nextElement();
                        String name = entry.getName();
                        if (!name.startsWith("res/") || !name.endsWith(".xml")) continue;
                        if (!name.contains("/layout")) continue;
                        if (entry.getSize() <= 0 || entry.getSize() > 2 * 1024 * 1024) continue;
                        byte[] data = read(zip.getInputStream(entry), 2 * 1024 * 1024);
                        if (contains(data, needle)) {
                            // 直接展示真实文件名（含 .xml 后缀）。
                            names.add(name.substring(name.lastIndexOf('/') + 1));
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (zip != null) {
                        try {
                            zip.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
                if (names.size() >= MAX_LAYOUTS) break;
            }
        } catch (Throwable ignored) {
        }
        return join(names, "\n");
    }

    /** 找出包含该类的 DEX 文件名（如 classes2.dex）。 */
    public static String dexForClass(Context context, String className) {
        return dexForClassInApks(apkPaths(context), className);
    }

    /** 指定 APK 路径列表（逗号分隔）扫描 DEX。 */
    public static String dexForClassInApks(String apkPaths, String className) {
        if (className == null || className.isEmpty() || apkPaths == null) return "";
        String descriptor = "L" + className.replace('.', '/') + ";";
        try {
            for (String path : apkPaths.split(",")) {
                if (path.isEmpty()) continue;
                ZipFile zip = null;
                try {
                    zip = new ZipFile(path);
                    java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry entry = entries.nextElement();
                        String name = entry.getName();
                        if (!name.endsWith(".dex")) continue;
                        InputStream in = zip.getInputStream(entry);
                        byte[] data = read(in, MAX_DEX_SCAN_BYTES);
                        if (contains(data, descriptor.getBytes(StandardCharsets.UTF_8))) {
                            return name;
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (zip != null) {
                        try {
                            zip.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static byte[] read(InputStream in, long limit) {
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
                total += read;
                if (total >= limit) break;
            }
            in.close();
            return out.toByteArray();
        } catch (Throwable ignored) {
            try {
                in.close();
            } catch (Throwable ignored2) {
            }
            return new byte[0];
        }
    }

    private static boolean contains(byte[] data, byte[] needle) {
        if (data == null || needle == null || needle.length == 0
                || data.length < needle.length) {
            return false;
        }
        int last = data.length - needle.length;
        outer:
        for (int i = 0; i <= last; i++) {
            if (data[i] != needle[0]) continue;
            for (int j = 1; j < needle.length; j++) {
                if (data[i + j] != needle[j]) continue outer;
            }
            return true;
        }
        return false;
    }

    private static String join(Set<String> values, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String value : values) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(value);
        }
        return sb.toString();
    }

    /** APK 字符串小工具：给详情页展示用（截断到 120 字符）。 */
    public static String shortApk(Context context) {
        String paths = apkPaths(context);
        int comma = paths.indexOf(',');
        String first = comma > 0 ? paths.substring(0, comma) : paths;
        int slash = first.lastIndexOf('/');
        String name = slash >= 0 ? first.substring(slash + 1) : first;
        return name.length() > 120 ? name.substring(0, 120) : name;
    }
}
