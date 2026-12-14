package io.am.ace.android;

import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Flattens the accessibility tree of the focused window into JSON.
 *
 * <p>The capture overlay runs inside the target app process, but the
 * accessibility service lives in the Amace process. The overlay therefore asks
 * this provider-side helper (through ContentResolver.call) for a flattened list
 * of nodes; the JSON keeps only what the overlay needs: class, text,
 * description, view id, clickable flag and screen bounds.</p>
 */
public final class A11yTree {

    private static final int MAX_NODES = 1500;
    private static final int MAX_DEPTH = 40;

    /** Name of the JSON snapshot read by the capture overlay of other apps. */
    public static final String FILE = "a11y_tree.json";

    /** Dumps the tree and mirrors it into the module's private files dir. */
    public static void dumpToFile() {
        try {
            AmaceAccessibilityService service = AmaceAccessibilityService.get();
            if (service == null) return;
            String json = dump("");
            java.io.File out = new java.io.File(service.getFilesDir(), FILE);
            java.io.File temp = new java.io.File(service.getFilesDir(), FILE + ".tmp");
            java.io.FileOutputStream stream = new java.io.FileOutputStream(temp);
            stream.write(json.getBytes("UTF-8"));
            stream.close();
            if (out.exists()) out.delete();
            temp.renameTo(out);
        } catch (Throwable ignored) {
        }
    }

    /** Name of the snapshot copied into the foreground app's files dir. */
    public static final String SHARED_FILE = "amace_a11y_tree.json";

    /**
     * Copies the latest snapshot into the foreground app's private files dir so
     * its in-process capture overlay can read it without any permission. The
     * module app has root, the overlay does not.
     */
    public static void publishTo(String targetPkg) {
        if (targetPkg == null || targetPkg.isEmpty()
                || targetPkg.equals(ConfigProvider.PACKAGE)) {
            return;
        }
        AmaceAccessibilityService service = AmaceAccessibilityService.get();
        if (service == null) return;
        try {
            java.io.File local = new java.io.File(service.getFilesDir(), FILE);
            if (!local.exists() || local.length() < 10) return;
            String dir = "/data/data/" + targetPkg + "/files";
            // 目录属于目标 App（属主已经是它），文件由 root 写入后 644 即可被它读取；
            // 去掉 chown/stat，减少一次进程调度，单次 su 完成拷贝。
            String cmd = "cp " + local.getAbsolutePath() + " " + dir + "/"
                    + SHARED_FILE + " && chmod 644 " + dir + "/" + SHARED_FILE;
            RootBridge.execMountMaster(cmd, 2);
        } catch (Throwable ignored) {
        }
    }

    public static String dump(String targetPkg) {
        AmaceAccessibilityService service = AmaceAccessibilityService.get();
        if (service == null) {
            return "[]";
        }
        AccessibilityNodeInfo root;
        try {
            root = service.root();
        } catch (Throwable t) {
            return "[]";
        }
        if (root == null) {
            return "[]";
        }
        JSONArray out = new JSONArray();
        int[] counter = {0};
        try {
            walk(root, 0, null, out, counter);
        } catch (Throwable ignored) {
        }
        return out.toString();
    }

    private static void walk(AccessibilityNodeInfo node, int depth, String rootPkg,
                             JSONArray out, int[] counter) {
        if (node == null || depth > MAX_DEPTH || counter[0] >= MAX_NODES) {
            return;
        }
        counter[0]++;
        try {
            CharSequence pkgName = node.getPackageName();
            if (rootPkg == null) {
                rootPkg = pkgName == null ? "" : pkgName.toString();
            }
            String pkg = pkgName == null ? "" : pkgName.toString();
            boolean ownProcess = pkg.equals(ConfigProvider.PACKAGE);
            CharSequence cls = node.getClassName();
            CharSequence text = node.getText();
            CharSequence desc = node.getContentDescription();
            String viewId = node.getViewIdResourceName();
            android.graphics.Rect r = new android.graphics.Rect();
            node.getBoundsInScreen(r);
            boolean hasLabel = (text != null && text.length() > 0)
                    || (desc != null && desc.length() > 0);
            if (!ownProcess && r.width() > 2 && r.height() > 2
                    && (hasLabel || node.isClickable())) {
                JSONObject item = new JSONObject();
                item.put("cls", cls == null ? "" : cls.toString());
                item.put("text", text == null ? "" : text.toString());
                item.put("desc", desc == null ? "" : desc.toString());
                item.put("id", viewId == null ? "" : viewId);
                item.put("click", node.isClickable());
                item.put("l", r.left);
                item.put("t", r.top);
                item.put("r", r.right);
                item.put("b", r.bottom);
                out.put(item);
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                walk(node.getChild(i), depth + 1, rootPkg, out, counter);
            }
        } catch (Throwable ignored) {
        }
    }
}
