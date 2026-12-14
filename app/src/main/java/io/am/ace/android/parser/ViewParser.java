package io.am.ace.android.parser;

import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONObject;

/**
 * 原生 View 解析器（非实验，始终可用）。
 *
 * <p>产出 VIEW 来源的 {@link SlimNode}；隐藏/恢复直接操作 View 可见性。</p>
 */
public final class ViewParser {

    public static final String TAG = "ViewParser";

    private ViewParser() {
    }

    public static void hideView(Object rawRef) {
        if (!(rawRef instanceof View)) return;
        try {
            View view = (View) rawRef;
            view.setTag(android.R.id.content, "amace_hidden_view");
            view.setVisibility(View.GONE);
            ParserLog.info(TAG, "hide", "隐藏 " + view.getClass().getName());
        } catch (Throwable t) {
            ParserLog.error(TAG, "hide", "隐藏失败", t);
        }
    }

    public static void restoreView(Object rawRef) {
        if (!(rawRef instanceof View)) return;
        try {
            ((View) rawRef).setVisibility(View.VISIBLE);
            ParserLog.info(TAG, "restore", "恢复"
                    + ((View) rawRef).getClass().getSimpleName());
        } catch (Throwable t) {
            ParserLog.error(TAG, "restore", "恢复失败", t);
        }
    }

    /** 递归遍历原生 View 树，产出 VIEW 节点（不含子节点展开限制）。 */
    public static void traverse(Activity activity, int maxDepth) {
        if (activity == null || !ParserConfig.anyEnabled()) return;
        try {
            View decor = activity.getWindow().getDecorView();
            walk(decor, 0, Math.max(6, maxDepth), activity.getPackageName());
        } catch (Throwable t) {
            ParserLog.error(TAG, "traverse", "遍历失败", t);
        }
    }

    private static void walk(View view, int depth, int maxDepth, String pkg) {
        if (view == null || depth > maxDepth) return;
        try {
            if (view.getVisibility() != View.VISIBLE) return;
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            if (view.getWidth() > 2 && view.getHeight() > 2) {
                Rect rect = new Rect(loc[0], loc[1],
                        loc[0] + view.getWidth(), loc[1] + view.getHeight());
                String id = "";
                try {
                    android.content.res.Resources res = view.getResources();
                    if (res != null && view.getId() != View.NO_ID) {
                        id = res.getResourceName(view.getId());
                    }
                } catch (Throwable ignored) {
                }
                String text = view.getContentDescription() == null
                        ? "" : view.getContentDescription().toString();
                SlimNode node = new SlimNode("VIEW", id, text, rect,
                        view.getClass().getName(), view,
                        view instanceof ViewGroup);
                SlimNodePool.addNode("VIEW:" + pkg + ":" + depth + ":"
                        + System.identityHashCode(view), node);
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    walk(group.getChildAt(i), depth + 1, maxDepth, pkg);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 给上层构造一条可保存的规则（sourceType=VIEW）。 */
    public static JSONObject ruleFor(SlimNode node) {
        JSONObject rule = new JSONObject();
        try {
            rule.put("source_type", "VIEW");
            rule.put("class_name", node.className);
            rule.put("view_id", node.nodeId == null ? "" : node.nodeId);
            rule.put("text", node.text == null ? "" : node.text);
            rule.put("bounds", node.bounds.left + "," + node.bounds.top + ","
                    + node.bounds.right + "," + node.bounds.bottom);
        } catch (Throwable ignored) {
        }
        return rule;
    }
}
