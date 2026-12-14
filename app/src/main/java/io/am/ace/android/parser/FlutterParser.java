package io.am.ace.android.parser;

import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;

import java.io.File;
import java.io.FileInputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * 解析器 3：Flutter 语义（实验开关 {@code enable_flutter_parser}）。
 *
 * <p>目标容器：{@code io.flutter.embedding.android.FlutterView} /
 * {@code FlutterSurfaceView} / {@code FlutterTextureView}。</p>
 *
 * <p>原理：Flutter 内部渲染树不对外暴露，唯一相对稳定的入口是系统的无障碍
 * Accessibility 语义树（不是 Hook Flutter 内部 Dart/引擎 API）。本模块的无障碍
 * 服务运行在 Amace 进程，会把焦点窗口的语义树快照写进目标 App 的私有目录，
 * 这里读取该快照并筛选落在 FlutterView 范围内的语义节点。</p>
 *
 * <p><b>硬性限制（重要）</b>：
 * <ol>
 *   <li>用户必须在系统设置里手动开启 Amace 的无障碍服务，否则本解析器完全不工作；</li>
 *   <li>只能拿到标记了语义的控件，纯色背景、装饰图片、无语义组件抓不到；</li>
 *   <li>无障碍是全局数据流，必须做包名过滤，只处理目标 App；</li>
 *   <li><b>致命短板</b>：无障碍 API 只有读能力，没有修改 Flutter 渲染属性的接口，
 *       无法稳定隐藏内部子控件；</li>
 *   <li>妥协方案（保底）：隐藏内部控件时降级为隐藏外层 FlutterView 整块；</li>
 *   <li>风险：无障碍权限容易被系统判定风险，部分设备会弹窗警告。</li>
 * </ol></p>
 */
public final class FlutterParser {

    public static final String TAG = "FlutterParser";
    private static final String[] FLUTTER_CLASSES = {
            "io.flutter.embedding.android.FlutterView",
            "io.flutter.embedding.android.FlutterSurfaceView",
            "io.flutter.embedding.android.FlutterTextureView"
    };
    /** 无障碍快照文件（由 AmaceAccessibilityService 发布到目标 App 私有目录）。 */
    private static final String SNAPSHOT = "amace_a11y_tree.json";
    private static volatile boolean listenerRegistered = false;
    private static volatile WeakReference<Activity> lastActivity = new WeakReference<>(null);

    private FlutterParser() {
    }

    /** 注册无障碍监听（模块侧只表示「允许读取已发布的快照」）。 */
    public static void registerAccessibilityListener() {
        if (listenerRegistered) return;
        listenerRegistered = true;
        ParserLog.info(TAG, "a11y", "注册无障碍语义监听（需要用户在系统设置开启 Amace 无障碍服务）");
    }

    public static void unregisterAccessibilityListener() {
        if (!listenerRegistered) return;
        listenerRegistered = false;
        SlimNodePool.clearBySource("FLUTTER");
        ParserLog.info(TAG, "a11y", "注销无障碍语义监听");
    }

    // ------------------------------------------------------------------
    // 遍历
    // ------------------------------------------------------------------

    public static void traverse(Activity activity) {
        if (!ParserConfig.flutter() || activity == null) return;
        lastActivity = new WeakReference<>(activity);
        registerAccessibilityListener();
        try {
            List<View> containers = new ArrayList<>();
            findFlutterViews(activity.getWindow().getDecorView(), containers, 0);
            for (View view : containers) {
                publishContainerNodes(activity, view);
            }
            ParserLog.debug(TAG, "traverse", "Flutter 容器 " + containers.size() + " 个");
        } catch (Throwable t) {
            ParserLog.warn(TAG, "traverse", "Flutter 遍历失败");
        }
    }

    private static void findFlutterViews(View view, List<View> out, int depth) {
        if (view == null || depth > 24) return;
        try {
            String cls = view.getClass().getName();
            for (String target : FLUTTER_CLASSES) {
                if (cls.equals(target)) {
                    out.add(view);
                    return;
                }
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    findFlutterViews(group.getChildAt(i), out, depth + 1);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void publishContainerNodes(Activity activity, View flutterView) {
        try {
            int[] loc = new int[2];
            flutterView.getLocationOnScreen(loc);
            Rect bounds = new Rect(loc[0], loc[1],
                    loc[0] + flutterView.getWidth(), loc[1] + flutterView.getHeight());
            SlimNode container = new SlimNode("FLUTTER", "", "Flutter",
                    bounds, flutterView.getClass().getName(), flutterView, true);
            SlimNodePool.addNode("FLUTTER:" + activity.getPackageName()
                    + ":" + System.identityHashCode(flutterView), container);

            // 语义子节点：只读，来自无障碍快照；隐藏时会降级为整块 FlutterView。
            List<SlimNode> semantics = traverseAccessibilityNodeInfo(bounds);
            int i = 0;
            for (SlimNode node : semantics) {
                SlimNodePool.addNode("FLUTTER:" + activity.getPackageName()
                        + ":sem:" + i, node);
                i++;
            }
        } catch (Throwable t) {
            ParserLog.warn(TAG, "publish", "容器节点生成失败");
        }
    }

    /** 从已发布的快照里筛选落在 FlutterView 范围内的语义节点。 */
    static List<SlimNode> traverseAccessibilityNodeInfo(Rect containerBounds) {
        List<SlimNode> out = new ArrayList<>();
        try {
            Activity activity = lastActivity.get();
            if (activity == null) return out;
            File file = new File(activity.getFilesDir(), SNAPSHOT);
            if (!file.exists() || file.length() < 10) return out;
            byte[] bytes = new byte[(int) file.length()];
            FileInputStream in = new FileInputStream(file);
            int read = in.read(bytes);
            in.close();
            String json = new String(bytes, 0, Math.max(read, 0), "UTF-8").trim();
            if (!json.startsWith("[")) return out;
            org.json.JSONArray array = new org.json.JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                org.json.JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                Rect rect = new Rect(item.optInt("l"), item.optInt("t"),
                        item.optInt("r"), item.optInt("b"));
                if (!Rect.intersects(containerBounds, rect)) continue;
                String text = item.optString("text", "");
                if (text.isEmpty()) text = item.optString("desc", "");
                if (text.isEmpty()) continue;
                out.add(new SlimNode("FLUTTER",
                        item.optString("id", ""), text, rect,
                        item.optString("cls", ""), null, false));
            }
        } catch (Throwable t) {
            ParserLog.warn(TAG, "a11y", "读取无障碍快照失败（是否未开启无障碍服务？）");
        }
        return out;
    }

    // ------------------------------------------------------------------
    // 隐藏 / 恢复（内部节点无稳定接口，降级整块隐藏）
    // ------------------------------------------------------------------

    /** 说明：Flutter 内部节点没有原生修改接口，这里降级为隐藏外层 FlutterView。 */
    public static void hideSemanticsNode(SlimNode node) {
        ParserLog.warn(TAG, "hide", "Flutter 内部节点无法单独隐藏，降级为整块隐藏");
        View container = findContainer(node);
        if (container != null) {
            hideWholeView(container);
        }
    }

    public static void restoreSemanticsNode(SlimNode node) {
        View container = findContainer(node);
        if (container != null) {
            container.setVisibility(View.VISIBLE);
            ParserLog.info(TAG, "restore", "恢复 FlutterView");
        }
    }

    private static View findContainer(SlimNode node) {
        try {
            for (SlimNode candidate : SlimNodePool.getAllNodes()) {
                if (!"FLUTTER".equals(candidate.sourceType)) continue;
                if (!(candidate.rawRef instanceof View)) continue;
                if (node != null && node.rawRef instanceof View) {
                    return (View) node.rawRef;
                }
                return (View) candidate.rawRef;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void hideWholeView(View view) {
        try {
            view.setVisibility(View.GONE);
            ParserLog.info(TAG, "hide", "隐藏 FlutterView 整块");
        } catch (Throwable t) {
            ParserLog.error(TAG, "hide", "隐藏 FlutterView 失败", t);
        }
    }

    public static void clear() {
        SlimNodePool.clearBySource("FLUTTER");
    }
}
