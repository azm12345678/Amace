package io.am.ace.android;

import android.content.pm.ApplicationInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 目标进程识别。
 *
 * <p>不再用 {@code lpparam.packageName} 做任何相等比较来判定“是不是目标”：
 * 包名只用于读取该应用自己的文件（规则/指纹）和取 Context，不参与判断。
 * 判定顺序：</p>
 *
 * <ol>
 *   <li>特征类存在：{@code Class.forName(cls, false, classLoader) != null}
 *       （等价于 XposedHelpers.findClassIfExists）；</li>
 *   <li>Application 类名匹配（等价于
 *       {@code TARGET_APP_CLASS.equals(lpparam.appInfo.className)}）；</li>
 *   <li>签名指纹兜底：目标 APK 的签名证书 SHA-256 与 Amace 记录的指纹一致。</li>
 * </ol>
 *
 * <p>指纹/特征类由 Amace 主程序在读到规则后写入目标 App 自己的
 * {@code files/amace_target_meta.json}；首次运行（还没有指纹）时放行，
 * 这样目标 App 才能被 Hook 并产生第一条规则。</p>
 */
public final class TargetDetector {

    /** 模块自身的 Application 类名（用于排除模块自身进程，不用包名比较）。 */
    private static final String SELF_APPLICATION_CLASS = "io.am.ace.android.AmaceApp";

    static final String META_FILE = "amace_target_meta.json";
    private static final String RULES_FILE = "amace_target_rules.json";

    private TargetDetector() {
    }

    /** 是否为模块自身进程（Application 类名判定，不比较包名）。 */
    public static boolean isSelf(ApplicationInfo info) {
        return info != null && SELF_APPLICATION_CLASS.equals(info.className);
    }

    /**
     * 是否应在该进程安装 Hook。识别失败（异常/读不到文件）时放行，避免误伤。
     */
    public static boolean isTarget(ApplicationInfo info, ClassLoader cl) {
        try {
            if (info == null) return true;
            if (isSelf(info)) return false;
            String dataDir = info.dataDir;
            if (dataDir == null || dataDir.isEmpty()) return true;
            File files = new File(dataDir, "files");
            if (!files.isDirectory()) return true;

            JSONObject meta = readJson(new File(files, META_FILE));

            // 1) 特征类：记录的 Activity / 控件类在当前进程的 classLoader 中是否存在。
            if (meta != null) {
                JSONArray features = meta.optJSONArray("features");
                if (features != null) {
                    for (int i = 0; i < features.length(); i++) {
                        String name = features.optString(i, "");
                        if (!name.isEmpty() && classExists(name, cl)) return true;
                    }
                }
            }
            // 规则里记录的 Activity 类也算特征类（指纹尚未写入时的兜底）。
            JSONArray rules = readArray(new File(files, RULES_FILE));
            if (rules != null) {
                for (int i = 0; i < rules.length(); i++) {
                    JSONObject r = rules.optJSONObject(i);
                    if (r == null) continue;
                    String act = r.optString("activity", "");
                    if (!act.isEmpty() && classExists(act, cl)) return true;
                }
            }
            if (meta == null) {
                // 首次运行：还没有任何指纹，放行以便 Hook 产生规则。
                return true;
            }
            // 2) Application 类名匹配。
            String appClass = meta.optString("application", "");
            if (!appClass.isEmpty() && appClass.equals(info.className)) return true;
            // 3) 签名指纹兜底。
            String sig = meta.optString("signature", "");
            String current = apkSignatureHash(info.sourceDir);
            if (!sig.isEmpty() && !current.isEmpty()) {
                if (sig.equals(current)) return true;
                // 有指纹但特征类 / Application 类名 / 签名全部不匹配 → 非目标。
                return false;
            }
            // 签名读不到时无法用签名否决：保留特征类/类名判定失败的结果但放行，
            // 避免把无 v1 签名的正常目标挡在门外。
            return true;
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean classExists(String name, ClassLoader cl) {
        try {
            Class.forName(name, false, cl);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static JSONObject readJson(File file) {
        try {
            if (!file.exists() || file.length() == 0) return null;
            String text = new String(java.nio.file.Files.readAllBytes(file.toPath()),
                    StandardCharsets.UTF_8).trim();
            if (!text.startsWith("{")) return null;
            return new JSONObject(text);
        } catch (Throwable t) {
            return null;
        }
    }

    private static JSONArray readArray(File file) {
        try {
            if (!file.exists() || file.length() == 0) return null;
            String text = new String(java.nio.file.Files.readAllBytes(file.toPath()),
                    StandardCharsets.UTF_8).trim();
            if (!text.startsWith("[")) return null;
            return new JSONArray(text);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * APK 签名证书 SHA-256（小写十六进制）。等价于签名校验：读取 APK 里
     * META-INF/*.RSA|DSA|EC 的 X.509 证书并做摘要；读不到时返回空串。
     */
    public static String apkSignatureHash(String apkPath) {
        if (apkPath == null || apkPath.isEmpty()) return "";
        try (ZipFile zip = new ZipFile(apkPath)) {
            java.security.MessageDigest md = MessageDigest.getInstance("SHA-256");
            boolean any = false;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName().toUpperCase();
                if (!name.startsWith("META-INF/")) continue;
                if (!(name.endsWith(".RSA") || name.endsWith(".DSA") || name.endsWith(".EC"))) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    CertificateFactory cf = CertificateFactory.getInstance("X.509");
                    Certificate cert = cf.generateCertificate(in);
                    md.update(cert.getEncoded());
                    any = true;
                } catch (Throwable ignored) {
                }
            }
            if (!any) return "";
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}
