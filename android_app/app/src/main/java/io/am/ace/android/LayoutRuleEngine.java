package io.am.ace.android;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Applies saved layout rules inside a hooked app process and opens the capture
 * overlay when the user requested it from the Amace UI.
 */
public final class LayoutRuleEngine {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final WeakReference<Activity> NONE = new WeakReference<>(null);
    private static WeakReference<Activity> lastActivity = NONE;
    private static WeakReference<Activity> currentActivity = NONE;
    private static long lastApply = 0L;
    private static final List<View> hiddenViews = new ArrayList<>();
    /** ruleId -> 被隐藏的真实 View，用于撤销/恢复（不再使用遮罩层）。 */
    private static final java.util.Map<String, View> hiddenByRule =
            new java.util.HashMap<>();
    private static boolean rulesEnabled = true;
    /** 每个 Activity 的规则缓存：View.onAttachedToWindow 里要极快地判断是否命中。 */
    private static volatile org.json.JSONArray cachedRules;
    private static volatile String cachedRuleActivity = "";
    private static volatile String cachedRulePkg = "";
    private static volatile long cachedRulesAt = 0L;

    /** 当前展示中的 Dialog 窗口栈：弹窗窗口在 Activity 窗口之上，悬浮球/捕获层需要搬到弹窗窗口。 */
    private static final List<WeakReference<ViewGroup>> dialogStack = new ArrayList<>();

    /** 顶层窗口：有弹窗（Dialog）时返回弹窗的 decor，否则返回 Activity decor。 */
    public static ViewGroup topWindow(Activity activity) {
        try {
            synchronized (dialogStack) {
                for (int i = dialogStack.size() - 1; i >= 0; i--) {
                    ViewGroup v = dialogStack.get(i).get();
                    if (v != null && v.isAttachedToWindow()) return v;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            if (activity != null) return (ViewGroup) activity.getWindow().getDecorView();
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Dialog.show() 之后调用：把悬浮球/捕获层挂到弹窗窗口，避免被弹窗挡住。 */
    public static void onDialogShown(Dialog dialog) {
        if (dialog == null) return;
        try {
            View decor = dialog.getWindow() == null ? null : dialog.getWindow().getDecorView();
            if (!(decor instanceof ViewGroup)) return;
            ViewGroup parent = (ViewGroup) decor;
            synchronized (dialogStack) {
                for (int i = dialogStack.size() - 1; i >= 0; i--) {
                    if (dialogStack.get(i).get() == parent) dialogStack.remove(i);
                }
                dialogStack.add(new WeakReference<>(parent));
                if (dialogStack.size() > 8) dialogStack.remove(0);
            }
            LayoutControl.moveTo(parent);
            CaptureOverlay.moveTo(parent);
        } catch (Throwable ignored) {
        }
    }

    /** Dialog.dismiss() 之后调用：把悬浮球/捕获层搬回下一个顶层窗口。 */
    public static void onDialogDismissed(Dialog dialog) {
        if (dialog == null) return;
        try {
            View decor = dialog.getWindow() == null ? null : dialog.getWindow().getDecorView();
            if (!(decor instanceof ViewGroup)) return;
            ViewGroup parent = (ViewGroup) decor;
            synchronized (dialogStack) {
                for (int i = dialogStack.size() - 1; i >= 0; i--) {
                    if (dialogStack.get(i).get() == parent) dialogStack.remove(i);
                }
            }
            ViewGroup target = topWindow(currentActivity.get());
            if (target != null && target != parent) {
                LayoutControl.moveTo(target);
                CaptureOverlay.moveTo(target);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 立即隐藏刚 attach 的 View（在首帧绘制前，避免规则生效前的 0.5~1s 闪现）。 */
    public static void onViewAttached(View view) {
        if (view == null || !rulesEnabled) return;
        try {
            Activity activity = currentActivity.get();
            if (activity == null || activity.isFinishing()) return;
            org.json.JSONArray rules = ruleCache(activity);
            if (rules == null || rules.length() == 0) return;
            for (int i = 0; i < rules.length(); i++) {
                JSONObject rule = rules.optJSONObject(i);
                if (rule == null || !rule.optBoolean("enabled", true)) continue;
                if (rule.optBoolean("a11y", false)) continue;
                String activityName = rule.optString("activity", "");
                if (!TextUtils.isEmpty(activityName)
                        && !activityName.equals(activity.getClass().getName())) {
                    continue;
                }
                if (!matches(activity, view, rule)) continue;
                if ("remove".equals(rule.optString("mode", "hide"))) {
                    ViewParent parent = view.getParent();
                    if (parent instanceof ViewGroup) {
                        ((ViewGroup) parent).removeView(view);
                    } else {
                        view.setVisibility(View.GONE);
                    }
                } else {
                    view.setVisibility(View.GONE);
                }
                if (!hiddenViews.contains(view)) hiddenViews.add(view);
                return;
            }
        } catch (Throwable ignored) {
        }
    }

    private static org.json.JSONArray ruleCache(Activity activity) {
        long now = System.currentTimeMillis();
        if (cachedRules != null && now - cachedRulesAt < 3000L
                && activity.getClass().getName().equals(cachedRuleActivity)) {
            return cachedRules;
        }
        try {
            cachedRules = RuleStore.rules(activity, activity.getPackageName());
            cachedRuleActivity = activity.getClass().getName();
            cachedRulePkg = activity.getPackageName();
            cachedRulesAt = now;
        } catch (Throwable ignored) {
        }
        return cachedRules;
    }

    private LayoutRuleEngine() {
    }

    public static boolean isRulesEnabled() {
        return rulesEnabled;
    }

    public static void setRulesEnabled(Activity activity, boolean enabled) {
        rulesEnabled = enabled;
        if (enabled) {
            apply(activity);
        } else {
            restoreHidden();
        }
    }

    public static void onActivityResumed(Activity activity) {
        if (activity == null) return;
        String pkg = activity.getPackageName();
        if (currentActivity.get() != activity) {
            currentActivity = new WeakReference<>(activity);
            synchronized (dialogStack) {
                dialogStack.clear();
            }
            restoreHidden();
        }
        try {
            if (RuleStore.isCapture(activity, pkg)) {
                CaptureOverlay.show(activity, pkg);
            }
        } catch (Throwable ignored) {
        }

        if (rulesEnabled) {
            // Apply once immediately and twice more for RecyclerView/async content.
            apply(activity);
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    apply(activity);
                }
            }, 350L);
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    apply(activity);
                }
            }, 1200L);
            // 只补一轮异步内容；其余交给 View.onAttachedToWindow 即时命中，
            // 避免每个页面反复全树扫描造成的卡顿。
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    apply(activity);
                }
            }, 2000L);
        }
        LayoutControl.watchBallFile(activity);
        LayoutControl.showIfNeeded(activity, pkg);
    }

    private static void restoreHidden() {
        for (View view : new ArrayList<>(hiddenViews)) {
            try {
                view.setVisibility(View.VISIBLE);
            } catch (Throwable ignored) {
            }
        }
        hiddenViews.clear();
        for (View view : new ArrayList<>(hiddenByRule.values())) {
            try {
                view.setVisibility(View.VISIBLE);
            } catch (Throwable ignored) {
            }
        }
        hiddenByRule.clear();
    }

    /**
     * 隐藏一条 a11y / 解析器规则对应的真实控件（不再叠加黑色遮罩层）。
     *
     * <p>不同来源的处理：
     * <ul>
     *   <li>WEB：向 WebView 注入 JS 把元素 display:none；</li>
     *   <li>COMPOSE：Compose 是单画布，无法单独移除语义节点，这里隐藏包含该
     *       节点的 AndroidComposeView 整块（真隐藏，无遮挡层）；</li>
     *   <li>FLUTTER/SURFACE：按类名隐藏整块容器；</li>
     *   <li>旧版 a11y 规则：先按类名找，再按坐标找包含它的容器 View。</li>
     * </ul>
     */
    public static boolean hideBySavedRule(Activity activity, JSONObject rule) {
        try {
            String source = rule.optString("source_type", "");
            if ("WEB".equals(source)) {
                return io.am.ace.android.parser.WebParser.hideByRule(activity, rule);
            }
            String className = rule.optString("class_name", "");
            View decor = activity.getWindow().getDecorView();
            View target = findContainerForRule(decor, rule, className);
            if (target == null || target == decor) return false;
            // 保护：不要因为坐标误判把整页盖掉（整页 GONE 会全黑）。
            Rect screen = screenRect(target);
            Rect decorRect = screenRect(decor);
            if (screen != null && decorRect != null) {
                long area = (long) screen.width() * screen.height();
                long total = (long) decorRect.width() * decorRect.height();
                if (total > 0 && area > total * 70 / 100) {
                    HookLog.log("Layout", "跳过整页级目标 · "
                            + target.getClass().getName());
                    return false;
                }
            }
            HookLog.log("Layout", "隐藏 " + target.getClass().getName()
                    + " · rule=" + rule.optString("id", ""));
            target.setVisibility(View.GONE);
            if (!hiddenViews.contains(target)) hiddenViews.add(target);
            String id = rule.optString("id", "");
            if (!id.isEmpty()) hiddenByRule.put(id, target);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 撤销单条规则：让被隐藏的 View 重新可见。 */
    public static void restoreByRule(String ruleId) {
        if (ruleId == null) return;
        try {
            View view = hiddenByRule.remove(ruleId);
            if (view != null) {
                view.setVisibility(View.VISIBLE);
                hiddenViews.remove(view);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 选择真正要隐藏的 View。
     *
     * <p>Compose/WebView/Surface 这类单画布容器只能整块隐藏（没有叠加遮罩），
     * 因此优先选择包含目标坐标的「宿主容器」，其次是任何包含该坐标的 View。</p>
     */
    private static View findContainerForRule(View decor, JSONObject rule, String className) {
        java.util.List<View> views = new ArrayList<>();
        collect(decor, views);
        Rect want = rectOf(rule.optString("bounds", ""));
        View preferred = null;
        long preferredArea = Long.MAX_VALUE;
        View fallback = null;
        long fallbackArea = Long.MAX_VALUE;
        for (View view : views) {
            if (view == null || view == decor) continue;
            String name = view.getClass().getName();
            Rect r = screenRect(view);
            if (want != null) {
                if (r == null || !r.contains(want)) continue;
                long area = (long) r.width() * r.height();
                boolean host = name.endsWith("AndroidComposeView")
                        || name.endsWith("ComposeView")
                        || name.endsWith("WebView")
                        || name.contains("FlutterView")
                        || name.endsWith("SurfaceView")
                        || name.endsWith("TextureView");
                if (host) {
                    if (area < preferredArea) {
                        preferredArea = area;
                        preferred = view;
                    }
                } else if (area < fallbackArea) {
                    fallbackArea = area;
                    fallback = view;
                }
            } else if (!className.isEmpty() && name.equals(className)) {
                preferred = view;
                break;
            }
        }
        return preferred != null ? preferred : fallback;
    }

    private static Rect rectOf(String bounds) {
        try {
            String[] parts = bounds.split(",");
            if (parts.length != 4) return null;
            int l = Integer.parseInt(parts[0].trim());
            int t = Integer.parseInt(parts[1].trim());
            int r = Integer.parseInt(parts[2].trim());
            int b = Integer.parseInt(parts[3].trim());
            if (r <= l || b <= t) return null;
            return new Rect(l, t, r, b);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Rect screenRect(View view) {
        try {
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            if (view.getWidth() <= 0 || view.getHeight() <= 0) return null;
            return new Rect(loc[0], loc[1],
                    loc[0] + view.getWidth(), loc[1] + view.getHeight());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void apply(Activity activity) {
        if (activity == null || activity.isFinishing() || !rulesEnabled) return;
        long now = System.currentTimeMillis();
        if (now - lastApply < 120L && lastActivity.get() == activity) return;
        lastApply = now;
        lastActivity = new WeakReference<>(activity);

        try {
            JSONArray rules = RuleStore.rules(activity, activity.getPackageName());
            if (rules.length() == 0) return;
            View decor = activity.getWindow().getDecorView();
            List<View> views = new ArrayList<>();
            collect(decor, views);
            int applied = 0;
            for (int i = 0; i < rules.length(); i++) {
                JSONObject rule = rules.optJSONObject(i);
                if (rule == null || !rule.optBoolean("enabled", true)) continue;
                String activityName = rule.optString("activity", "");
                if (!TextUtils.isEmpty(activityName)
                        && !activityName.equals(activity.getClass().getName())) {
                    continue;
                }
                String sourceType = rule.optString("source_type", "");
                if ("SURFACE".equals(sourceType) || "FLUTTER".equals(sourceType)) {
                    // 画布 / Flutter 容器无法按坐标遮罩，恢复时按类名重新隐藏整块。
                    String cls = rule.optString("class_name", "");
                    for (View view : views) {
                        if (view != null && view.getClass().getName().equals(cls)) {
                            view.setVisibility(View.GONE);
                            if (!hiddenViews.contains(view)) hiddenViews.add(view);
                            applied++;
                        }
                    }
                    continue;
                }
                if (rule.optBoolean("a11y", false)) {
                    // 不再叠加遮罩：直接隐藏真正持有该内容的控件。
                    if (hideBySavedRule(activity, rule)) {
                        applied++;
                        logRuleHit(rule, rule.optString("class_name", ""),
                                rule.optString("view_id", ""));
                    }
                    continue;
                }
                for (View view : views) {
                    if (view == decor || view == null) continue;
                    if (!matches(activity, view, rule)) continue;
                    // 旧规则/移除规则可能没有详情字段：命中时补全一次。
                    if (rule.optString("call_stack", "").isEmpty()
                            || rule.optString("view_info", "").isEmpty()) {
                        try {
                            java.util.LinkedHashMap<String, String> missing =
                                    new java.util.LinkedHashMap<>();
                            org.json.JSONObject extras =
                                    io.am.ace.android.parser.RuleExtras
                                            .build(activity, view);
                            RuleStore.enrichRule(activity,
                                    rule.optString("id", ""), extras);
                            rule.put("call_stack", extras.optString("call_stack", ""));
                            rule.put("view_info", extras.optString("view_info", ""));
                            rule.put("layout_xml", extras.optString("layout_xml", ""));
                            rule.put("dex_info", extras.optString("dex_info", ""));
                            rule.put("dex_map", extras.optString("dex_map", ""));
                            rule.put("apk", extras.optString("apk", ""));
                        } catch (Throwable ignored) {
                        }
                    }
                    if ("remove".equals(rule.optString("mode", "hide"))) {
                        ViewParent parent = view.getParent();
                        if (parent instanceof ViewGroup) {
                            ((ViewGroup) parent).removeView(view);
                        } else {
                            view.setVisibility(View.GONE);
                        }
                    } else {
                        view.setVisibility(View.GONE);
                    }
                    if (!hiddenViews.contains(view)) {
                        hiddenViews.add(view);
                    }
                    applied++;
                    logRuleHit(rule, view.getClass().getName(), "");
                }
            }
            if (applied > 0) {
                HookLog.log("Layout", "已隐藏 " + applied + " 个布局 · "
                        + activity.getClass().getSimpleName());
            }
        } catch (Throwable ignored) {
        }
    }

    /** 规则命中日志文件名（写在目标 App 自己的 files 目录，Amace 用 root 读）。 */
    public static final String HITS_FILE = "amace_rule_hits.json";
    private static final java.util.Map<String, Long> lastHitWrite =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 记录一次规则命中：写入目标 App 私有目录的 amace_rule_hits.json。
     *
     * <p>注入进程无法访问 Amace 的 ContentProvider（包可见性限制），
     * 所以调用信息写在本进程的文件里，Amace 侧再用 root 读出来聚合。</p>
     */
    public static void logRuleHit(JSONObject rule, String className, String viewId) {
        logRuleHit(currentActivity.get(), rule, className, viewId);
    }

    /** 记录一次规则命中（捕获面板保存时也调用，详细页调用次数立即可见）。 */
    public static void logRuleHit(Activity activity, JSONObject rule,
                                  String className, String viewId) {
        try {
            String ruleId = rule.optString("id", "");
            if (ruleId.isEmpty() || activity == null) return;
            long now = System.currentTimeMillis();
            Long last = lastHitWrite.get(ruleId);
            if (last != null && now - last < 600L) return;
            lastHitWrite.put(ruleId, now);
            if (lastHitWrite.size() > 500) lastHitWrite.clear();

            java.io.File file = new java.io.File(activity.getFilesDir(), HITS_FILE);
            JSONObject root = new JSONObject();
            if (file.exists()) {
                try {
                    byte[] bytes = new byte[(int) file.length()];
                    java.io.FileInputStream in = new java.io.FileInputStream(file);
                    int read = in.read(bytes);
                    in.close();
                    root = new JSONObject(new String(bytes, 0,
                            Math.max(read, 0), "UTF-8"));
                } catch (Throwable ignored) {
                }
            }
            JSONObject entry = root.optJSONObject(ruleId);
            if (entry == null) entry = new JSONObject();
            entry.put("count", entry.optInt("count", 0) + 1);
            entry.put("last", now);
            entry.put("act", activity.getClass().getName());
            entry.put("view", className == null ? "" : className);
            entry.put("vid", viewId == null ? "" : viewId);
            root.put(ruleId, entry);
            java.io.File tmp = new java.io.File(activity.getFilesDir(),
                    HITS_FILE + ".tmp");
            java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
            out.write(root.toString().getBytes("UTF-8"));
            out.close();
            if (file.exists()) file.delete();
            tmp.renameTo(file);
            AmaceLog.log(AmaceLog.INFO, "Rule", className, viewId, ruleId,
                    "命中并隐藏 · " + ruleId, null);
        } catch (Throwable ignored) {
        }
    }

    private static boolean matches(Activity activity, View view, JSONObject rule) {
        try {
            String id = rule.optString("view_id", "");
            String className = rule.optString("class_name", "");
            String text = rule.optString("text", "");
            String desc = rule.optString("desc", "");
            String path = rule.optString("path", "");

            if (!TextUtils.isEmpty(className)
                    && !className.equals(view.getClass().getName())) {
                return false;
            }

            boolean hasStrong = !TextUtils.isEmpty(id)
                    || !TextUtils.isEmpty(text) || !TextUtils.isEmpty(desc);
            if (hasStrong) {
                if (!TextUtils.isEmpty(id)) {
                    String actual = "";
                    try {
                        actual = activity.getResources().getResourceName(view.getId());
                    } catch (Throwable ignored) {
                    }
                    if (!id.equals(actual)) return false;
                }
                if (!TextUtils.isEmpty(text) && !containsText(view, text, 0)) {
                    return false;
                }
                if (!TextUtils.isEmpty(desc) && !containsDesc(view, desc, 0)) {
                    return false;
                }
                // Strong selectors are enough. Paths change when a
                // RecyclerView recycles a row, so do not require them.
                return true;
            }

            if (!TextUtils.isEmpty(path)) {
                String actualPath = pathOf(activity.getWindow().getDecorView(), view);
                if (!path.equals(actualPath)) return false;
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean containsText(View view, String expected, int depth) {
        if (view == null || depth > 6) return false;
        if (view instanceof TextView) {
            CharSequence value = ((TextView) view).getText();
            if (value != null) {
                String actual = value.toString();
                if (expected.equals(actual) || actual.contains(expected)) return true;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsText(group.getChildAt(i), expected, depth + 1)) return true;
            }
        }
        return false;
    }

    private static boolean containsDesc(View view, String expected, int depth) {
        if (view == null || depth > 6) return false;
        CharSequence value = view.getContentDescription();
        if (value != null) {
            String actual = value.toString();
            if (expected.equals(actual) || actual.contains(expected)) return true;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsDesc(group.getChildAt(i), expected, depth + 1)) return true;
            }
        }
        return false;
    }

    private static void collect(View view, List<View> out) {
        if (view == null || view.getVisibility() != View.VISIBLE) return;
        if (view.getWidth() <= 0 || view.getHeight() <= 0) return;
        if (view.getTag() instanceof String
                && ("amace_capture_overlay".equals(view.getTag())
                || "amace_control".equals(view.getTag()))) return;
        out.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collect(group.getChildAt(i), out);
            }
        }
    }

    private static String pathOf(View root, View target) {
        Deque<Integer> indexes = new ArrayDeque<>();
        View current = target;
        while (current != null && current != root) {
            ViewParent parent = current.getParent();
            if (!(parent instanceof ViewGroup)) return "";
            ViewGroup group = (ViewGroup) parent;
            indexes.addFirst(group.indexOfChild(current));
            current = group;
        }
        StringBuilder sb = new StringBuilder();
        for (Integer index : indexes) {
            if (sb.length() > 0) sb.append('/');
            sb.append(index);
        }
        return sb.toString();
    }
}
