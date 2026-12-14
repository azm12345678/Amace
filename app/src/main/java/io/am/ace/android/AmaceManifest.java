package io.am.ace.android;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 生成规则详情里的「AndroidManifest.xml」声明 + 页面「调用内容」（Intent）。
 *
 * <p>运行在目标应用进程内，直接通过 PackageManager 读取当前页面所属 Activity 的
 * 声明字段（exported / launchMode / process / taskAffinity / permission / theme /
 * screenOrientation / configChanges / softInputMode / parentActivityName 等）、
 * 应用节点与 uses-permission，并读取启动该页面的 Intent（action / categories /
 * data / component / flags / extras）——等价于 AndroidManifest 中该 Activity
 * 的声明及其调用方式，随规则一起保存到详情里。</p>
 */
public final class AmaceManifest {

    private AmaceManifest() {
    }

    public static JSONObject build(Activity activity) {
        JSONObject out = new JSONObject();
        if (activity == null) return out;
        try {
            out.put("manifest", describe(activity));
        } catch (Throwable ignored) {
        }
        try {
            out.put("intent", intentOf(activity));
        } catch (Throwable ignored) {
        }
        return out;
    }

    // ---------------------------------------------------------------- manifest

    private static String describe(Activity activity) {
        StringBuilder sb = new StringBuilder();
        PackageManager pm = activity.getPackageManager();
        String pkg = activity.getPackageName();
        PackageInfo pi = null;
        try {
            pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
        } catch (Throwable ignored) {
        }
        ApplicationInfo app = pi == null ? null : pi.applicationInfo;
        if (app == null) {
            try {
                app = pm.getApplicationInfo(pkg, 0);
            } catch (Throwable ignored) {
            }
        }
        sb.append("<!-- ").append(pkg).append(" · AndroidManifest.xml（PackageManager 解析） -->\n");
        sb.append("<manifest package=\"").append(pkg).append('"');
        if (pi != null) {
            sb.append(" android:versionName=\"").append(safe(pi.versionName)).append('"');
            long versionCode = android.os.Build.VERSION.SDK_INT >= 28
                    ? pi.getLongVersionCode() : (long) pi.versionCode;
            sb.append(" android:versionCode=\"").append(versionCode).append('"');
        }
        if (app != null) {
            sb.append(" android:minSdkVersion=\"").append(app.minSdkVersion).append('"');
            sb.append(" android:targetSdkVersion=\"").append(app.targetSdkVersion).append('"');
        }
        sb.append(">\n");

        if (pi != null && pi.requestedPermissions != null) {
            int count = 0;
            for (String perm : pi.requestedPermissions) {
                if (perm == null || perm.isEmpty()) continue;
                if (count >= 16) {
                    sb.append("    <!-- … 其余 ").append(pi.requestedPermissions.length - count)
                            .append(" 项 uses-permission 省略 -->\n");
                    break;
                }
                sb.append("    <uses-permission android:name=\"").append(perm).append("\" />\n");
                count++;
            }
        }

        sb.append("    <application");
        if (app != null) {
            sb.append(" android:name=\"").append(safe(app.className)).append('"');
            String label = labelOf(activity, app.labelRes, app.nonLocalizedLabel);
            if (!label.isEmpty()) sb.append(" android:label=\"").append(label).append('"');
            String theme = resourceName(activity, app.theme);
            if (!theme.isEmpty()) sb.append(" android:theme=\"").append(theme).append('"');
            if (app.processName != null && !app.processName.equals(pkg)) {
                sb.append(" android:process=\"").append(app.processName).append('"');
            }
            sb.append(" android:allowBackup=\"").append((app.flags & ApplicationInfo.FLAG_ALLOW_BACKUP) != 0).append('"');
            sb.append(" android:debuggable=\"").append((app.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0).append('"');
            sb.append(" android:hardwareAccelerated=\"").append((app.flags & ApplicationInfo.FLAG_HARDWARE_ACCELERATED) != 0).append('"');
        }
        sb.append(">\n");

        ActivityInfo ai = null;
        try {
            ai = pm.getActivityInfo(activity.getComponentName(), 0);
        } catch (Throwable ignored) {
        }
        String actName = ai != null ? ai.name : activity.getClass().getName();
        sb.append("        <activity android:name=\"").append(actName).append("\"\n");
        if (ai != null) {
            sb.append("            android:exported=\"").append(ai.exported).append("\"\n");
            // ...
            sb.append("            android:enabled=\"").append(ai.enabled).append("\"\n");
            sb.append("            android:launchMode=\"").append(launchMode(ai.launchMode)).append("\"\n");
            if (ai.processName != null && !ai.processName.isEmpty()) {
                sb.append("            android:process=\"").append(ai.processName).append("\"\n");
            }
            if (ai.taskAffinity != null && !ai.taskAffinity.isEmpty()) {
                sb.append("            android:taskAffinity=\"").append(ai.taskAffinity).append("\"\n");
            }
            if (ai.permission != null && !ai.permission.isEmpty()) {
                sb.append("            android:permission=\"").append(ai.permission).append("\"\n");
            }
            String theme = resourceName(activity, ai.theme);
            if (!theme.isEmpty()) sb.append("            android:theme=\"").append(theme).append("\"\n");
            String orient = orientation(ai.screenOrientation);
            if (!orient.isEmpty()) sb.append("            android:screenOrientation=\"").append(orient).append("\"\n");
            String cfg = configChanges(ai.configChanges);
            if (!cfg.isEmpty()) sb.append("            android:configChanges=\"").append(cfg).append("\"\n");
            String soft = softInput(ai.softInputMode);
            if (!soft.isEmpty()) sb.append("            android:softInputMode=\"").append(soft).append("\"\n");
            if (ai.parentActivityName != null && !ai.parentActivityName.isEmpty()) {
                sb.append("            android:parentActivityName=\"").append(ai.parentActivityName).append("\"\n");
            }
            sb.append("            android:noHistory=\"").append((ai.flags & ActivityInfo.FLAG_NO_HISTORY) != 0).append("\"\n");
            sb.append("            android:finishOnTaskLaunch=\"").append((ai.flags & ActivityInfo.FLAG_FINISH_ON_TASK_LAUNCH) != 0).append("\"\n");
            sb.append("            android:excludeFromRecents=\"").append((ai.flags & ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS) != 0).append("\"\n");
        } else {
            sb.append("            <!-- 未取到 ActivityInfo，仅类名 -->\n");
        }
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\n') {
            sb.setLength(sb.length() - 1);
        }
        sb.append(" />\n");
        sb.append("    </application>\n");
        sb.append("</manifest>");
        return sb.toString();
    }

    // ---------------------------------------------------------------- intent

    private static String intentOf(Activity activity) {
        Intent intent = activity.getIntent();
        StringBuilder sb = new StringBuilder();
        sb.append("页面：").append(activity.getClass().getName()).append('\n');
        if (intent == null) {
            sb.append("Intent：null（无启动 Intent）");
            return sb.toString();
        }
        sb.append("Component：").append(intent.getComponent() == null
                ? "(隐式)" : intent.getComponent().flattenToShortString()).append('\n');
        sb.append("Action：").append(safe(intent.getAction())).append('\n');
        java.util.Set<String> cats = intent.getCategories();
        sb.append("Categories：").append(cats == null || cats.isEmpty() ? "—" : String.join(" | ", cats)).append('\n');
        if (intent.getData() != null) {
            sb.append("Data：").append(intent.getData()).append('\n');
        }
        if (intent.getType() != null) {
            sb.append("Type：").append(intent.getType()).append('\n');
        }
        sb.append("Flags：").append(flags(intent.getFlags())).append('\n');
        Bundle extras = null;
        try {
            extras = intent.getExtras();
        } catch (Throwable ignored) {
        }
        if (extras == null || extras.isEmpty()) {
            sb.append("Extras：—");
        } else {
            sb.append("Extras：");
            List<String> keys = new ArrayList<>();
            try {
                for (String k : extras.keySet()) keys.add(k);
            } catch (Throwable ignored) {
            }
            int shown = 0;
            for (String k : keys) {
                if (shown >= 12) {
                    sb.append("\n  … 其余 ").append(keys.size() - shown).append(" 项省略");
                    break;
                }
                Object v;
                try {
                    v = extras.get(k);
                } catch (Throwable t) {
                    v = null;
                }
                String text;
                if (v == null) {
                    text = "null";
                } else if (v instanceof String || v instanceof Number || v instanceof Boolean
                        || v instanceof Character) {
                    text = v.toString();
                } else if (v instanceof Bundle) {
                    text = "{Bundle}";
                } else if (v.getClass().isArray()) {
                    text = "[" + v.getClass().getSimpleName() + "]";
                } else {
                    text = "{" + v.getClass().getSimpleName() + "}";
                }
                sb.append("\n  ").append(k).append(" = ").append(trim(text, 90));
                shown++;
            }
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- helpers

    private static String launchMode(int mode) {
        switch (mode) {
            case ActivityInfo.LAUNCH_SINGLE_TOP: return "singleTop";
            case ActivityInfo.LAUNCH_SINGLE_TASK: return "singleTask";
            case ActivityInfo.LAUNCH_SINGLE_INSTANCE: return "singleInstance";
            case 4: return "singleInstancePerTask";
            default: return "standard";
        }
    }

    private static String configChanges(int bits) {
        String[][] table = {
                {"mcc", "0x0001"}, {"mnc", "0x0002"}, {"locale", "0x0004"},
                {"touchscreen", "0x0008"}, {"keyboard", "0x0010"},
                {"keyboardHidden", "0x0020"}, {"navigation", "0x0040"},
                {"orientation", "0x0080"}, {"screenLayout", "0x0100"},
                {"uiMode", "0x0200"}, {"screenSize", "0x0400"},
                {"smallestScreenSize", "0x0800"}, {"density", "0x1000"},
                {"layoutDirection", "0x2000"}, {"colorMode", "0x4000"},
                {"fontScale", "0x40000000"},
        };
        StringBuilder sb = new StringBuilder();
        for (String[] row : table) {
            int flag = (int) Long.parseLong(row[1].substring(2), 16);
            if ((bits & flag) != 0) {
                if (sb.length() > 0) sb.append('|');
                sb.append(row[0]);
            }
        }
        return sb.toString();
    }

    private static String orientation(int value) {
        switch (value) {
            case ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED: return "";
            case ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE: return "landscape";
            case ActivityInfo.SCREEN_ORIENTATION_PORTRAIT: return "portrait";
            case ActivityInfo.SCREEN_ORIENTATION_USER: return "user";
            case ActivityInfo.SCREEN_ORIENTATION_BEHIND: return "behind";
            case ActivityInfo.SCREEN_ORIENTATION_SENSOR: return "sensor";
            case ActivityInfo.SCREEN_ORIENTATION_NOSENSOR: return "nosensor";
            case ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE: return "sensorLandscape";
            case ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT: return "sensorPortrait";
            case ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE: return "reverseLandscape";
            case ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT: return "reversePortrait";
            case ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR: return "fullSensor";
            case ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE: return "userLandscape";
            case ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT: return "userPortrait";
            case ActivityInfo.SCREEN_ORIENTATION_FULL_USER: return "fullUser";
            case ActivityInfo.SCREEN_ORIENTATION_LOCKED: return "locked";
            default: return String.valueOf(value);
        }
    }

    private static String softInput(int mode) {
        int adjust = mode & 0xF0;
        String a = "";
        switch (adjust) {
            case 0x10: a = "adjustResize"; break;
            case 0x20: a = "adjustPan"; break;
            case 0x30: a = "adjustNothing"; break;
            default: break;
        }
        int state = mode & 0x0F;
        String s = "";
        switch (state) {
            case 2: s = "stateHidden"; break;
            case 3: s = "stateAlwaysHidden"; break;
            case 4: s = "stateVisible"; break;
            case 5: s = "stateAlwaysVisible"; break;
            default: break;
        }
        if (a.isEmpty()) return s;
        if (s.isEmpty()) return a;
        return a + "|" + s;
    }

    private static String flags(int flags) {
        if (flags == 0) return "0x0";
        String[][] table = {
                {"FLAG_ACTIVITY_NEW_TASK", "0x10000000"},
                {"FLAG_ACTIVITY_SINGLE_TOP", "0x20000000"},
                {"FLAG_ACTIVITY_CLEAR_TOP", "0x04000000"},
                {"FLAG_ACTIVITY_CLEAR_TASK", "0x00008000"},
                {"FLAG_ACTIVITY_RESET_TASK_IF_NEEDED", "0x00200000"},
                {"FLAG_ACTIVITY_NO_HISTORY", "0x40000000"},
                {"FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS", "0x00800000"},
                {"FLAG_ACTIVITY_REORDER_TO_FRONT", "0x02000000"},
                {"FLAG_ACTIVITY_FORWARD_RESULT", "0x00020000"},
                {"FLAG_ACTIVITY_MULTIPLE_TASK", "0x08000000"},
                {"FLAG_ACTIVITY_NEW_DOCUMENT", "0x00080000"},
                {"FLAG_ACTIVITY_TASK_ON_HOME", "0x00004000"},
                {"FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY", "0x00100000"},
                {"FLAG_ACTIVITY_NO_ANIMATION", "0x00010000"},
        };
        StringBuilder sb = new StringBuilder();
        int rest = flags;
        for (String[] row : table) {
            int f = (int) Long.parseLong(row[1].substring(2), 16);
            if ((flags & f) != 0) {
                if (sb.length() > 0) sb.append('|');
                sb.append(row[0]);
                rest &= ~f;
            }
        }
        if (rest != 0) {
            if (sb.length() > 0) sb.append('|');
            sb.append("0x").append(Integer.toHexString(rest));
        }
        return sb.toString();
    }

    private static String resourceName(Activity activity, int resId) {
        if (resId == 0) return "";
        try {
            return activity.getResources().getResourceName(resId);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String labelOf(Activity activity, int labelRes, CharSequence nonLocalized) {
        try {
            if (nonLocalized != null && nonLocalized.length() > 0) {
                return trim(nonLocalized.toString(), 40);
            }
            if (labelRes != 0) {
                return trim(activity.getResources().getString(labelRes), 40);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String trim(String s, int max) {
        if (s == null) return "";
        s = s.replace('\n', ' ').replace('\r', ' ').replace('"', '\'');
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
