package io.am.ace.android.parser;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import org.json.JSONObject;

import io.am.ace.android.AmaceManifest;

/**
 * 生成规则详情需要的附加信息：
 * <ul>
 *   <li>调用堆栈：从被隐藏控件向上到窗口根的所有 View 层级；</li>
 *   <li>View 查看：类名、id、尺寸、padding/margin、可点击、可见性、文本；</li>
 *   <li>布局 XML 与 DEX：由 {@link ApkInspector} 扫描目标 APK 得到。</li>
 * </ul>
 * 全部字段都只是字符串，随规则一起保存，供「详细」页展示。
 */
public final class RuleExtras {

    private RuleExtras() {
    }

    public static JSONObject build(Activity activity, View view) {
        JSONObject out = new JSONObject();
        try {
            out.put("call_stack", callStack(activity, view));
            out.put("view_info", viewInfo(view).toString());
            int id = view == null ? View.NO_ID : view.getId();
            out.put("layout_xml",
                    id == View.NO_ID ? "" : ApkInspector.layoutsForId(activity, id));
            // DEX -> 完整类名映射（详情页在 dex 下方显示对应类名）。
            org.json.JSONArray dexMap = new org.json.JSONArray();
            java.util.LinkedHashSet<String> dexNames = new java.util.LinkedHashSet<>();
            String activityClass = activity.getClass().getName();
            String activityDex = ApkInspector.dexForClass(activity, activityClass);
            if (!activityDex.isEmpty()) {
                dexNames.add(activityDex);
                org.json.JSONObject item = new org.json.JSONObject();
                item.put("dex", activityDex);
                item.put("cls", activityClass);
                dexMap.put(item);
            }
            if (view != null) {
                String viewClass = view.getClass().getName();
                String viewDex = ApkInspector.dexForClass(activity, viewClass);
                if (!viewDex.isEmpty()) {
                    dexNames.add(viewDex);
                    org.json.JSONObject item = new org.json.JSONObject();
                    item.put("dex", viewDex);
                    item.put("cls", viewClass);
                    dexMap.put(item);
                }
            }
            StringBuilder dex = new StringBuilder();
            for (String name : dexNames) {
                if (dex.length() > 0) dex.append('\n');
                dex.append(name);
            }
            out.put("dex_info", dex.toString());
            out.put("dex_map", dexMap.toString());
            out.put("apk", ApkInspector.shortApk(activity));
            org.json.JSONObject mi = AmaceManifest.build(activity);
            out.put("manifest", mi.optString("manifest", ""));
            out.put("intent", mi.optString("intent", ""));
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 语义节点（Compose/Web）没有真实 View 时，用类名 + 矩形补一份最小信息。 */
    public static JSONObject fromNode(Activity activity, String className,
                                      String text, int left, int top, int right, int bottom) {
        JSONObject out = new JSONObject();
        try {
            JSONObject info = new JSONObject();
            info.put("class", className == null ? "" : className);
            info.put("text", text == null ? "" : text);
            info.put("bounds", left + "," + top + "," + right + "," + bottom);
            info.put("width", Math.max(0, right - left) + "px");
            info.put("height", Math.max(0, bottom - top) + "px");
            out.put("view_info", info.toString());
            out.put("call_stack", "at " + (className == null ? "节点" : className));
            out.put("layout_xml", "");
            out.put("dex_info", "");
            out.put("apk", ApkInspector.shortApk(activity));
            org.json.JSONObject mi = AmaceManifest.build(activity);
            out.put("manifest", mi.optString("manifest", ""));
            out.put("intent", mi.optString("intent", ""));
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String callStack(Activity activity, View view) {
        StringBuilder sb = new StringBuilder();
        try {
            View current = view;
            int depth = 0;
            // 完整调用堆栈：一直向上到窗口根（限制 60 层防异常数据）。
            while (current != null && depth < 60) {
                if (sb.length() > 0) sb.append('\n');
                sb.append("at ").append(current.getClass().getName());
                int id = current.getId();
                if (id != View.NO_ID) {
                    try {
                        String name = current.getResources().getResourceName(id);
                        int slash = name.indexOf('/');
                        sb.append(" #").append(slash >= 0 ? name.substring(slash + 1) : name);
                    } catch (Throwable ignored) {
                    }
                }
                ViewParent parent = current.getParent();
                if (!(parent instanceof View)) break;
                current = (View) parent;
                depth++;
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    private static JSONObject viewInfo(View view) {
        JSONObject info = new JSONObject();
        if (view == null) return info;
        try {
            float density = view.getResources().getDisplayMetrics().density;
            info.put("class", view.getClass().getName());
            int id = view.getId();
            if (id != View.NO_ID) {
                try {
                    info.put("id", view.getResources().getResourceName(id));
                } catch (Throwable ignored) {
                }
            }
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            info.put("bounds", loc[0] + "," + loc[1] + ","
                    + (loc[0] + view.getWidth()) + "," + (loc[1] + view.getHeight()));
            info.put("width", view.getWidth() + "px ("
                    + Math.round(view.getWidth() / density) + "dp)");
            info.put("height", view.getHeight() + "px ("
                    + Math.round(view.getHeight() / density) + "dp)");
            info.put("padding", view.getPaddingLeft() + " / " + view.getPaddingTop()
                    + " / " + view.getPaddingRight() + " / " + view.getPaddingBottom());
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mp = (ViewGroup.MarginLayoutParams) lp;
                info.put("margin", mp.leftMargin + " / " + mp.topMargin
                        + " / " + mp.rightMargin + " / " + mp.bottomMargin);
            }
            info.put("clickable", String.valueOf(view.isClickable()));
            info.put("visible", view.getVisibility() == View.VISIBLE ? "VISIBLE" : "GONE/INVISIBLE");
            CharSequence text = view.getContentDescription();
            if (text != null && text.length() > 0) {
                info.put("desc", shorten(text.toString(), 80));
            }
            if (view instanceof android.widget.TextView) {
                CharSequence content = ((android.widget.TextView) view).getText();
                if (content != null && content.length() > 0) {
                    info.put("text", shorten(content.toString(), 80));
                }
            }
        } catch (Throwable ignored) {
        }
        return info;
    }

    private static String simple(String className) {
        if (className == null) return "";
        int dot = className.lastIndexOf('.');
        return dot > 0 ? className.substring(dot + 1) : className;
    }

    private static String shorten(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}
