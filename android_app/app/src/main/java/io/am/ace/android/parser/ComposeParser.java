package io.am.ace.android.parser;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.List;

import io.am.ace.android.LayoutRuleEngine;

/**
 * 解析器 1：Compose 语义树（实验开关 {@code enable_compose_parser}）。
 *
 * <p>目标容器：{@code androidx.compose.ui.platform.AndroidComposeView}。
 * 原理：Compose 的 Semantics 语义树，通过反射拿到 SemanticsOwner /
 * RootSemanticsNode，递归遍历转成 {@link SlimNode}。不是绘制树。</p>
 *
 * <p>⚠ 风险：依赖 Compose 内部私有 API，Compose 升级或 R8 混淆后字段/方法名
 * 变化会直接失效；只有加了 Semantics 的节点才能捕获，纯装饰无语义元素抓不到。
 * 所有反射调用都在 try-catch 内，失败只打 WARN，不抛给宿主。</p>
 *
 * <p>隐藏实现说明：SemanticsNode 本身不参与绘制，无法单独改它的 alpha，
 * 因此这里使用「按 bounds 添加遮罩并拦截点击」的方式隐藏单个语义节点
 * （整块 AndroidComposeView 改 alpha 会把整个页面一起变透明，不可接受）。
 * 恢复时移除遮罩。</p>
 */
public final class ComposeParser {

    public static final String TAG = "ComposeParser";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String COMPOSE_VIEW = "androidx.compose.ui.platform.AndroidComposeView";
    private static volatile boolean available = true;

    private ComposeParser() {
    }

    // ------------------------------------------------------------------
    // Hook 安装（AndroidComposeView attach/detach）
    // ------------------------------------------------------------------

    /** Hook AndroidComposeView.onAttachedToWindow（由 ParserManager 调用）。 */
    public static void hookAndroidComposeViewAttached(ClassLoader cl) {
        hookLifecycle(cl, "onAttachedToWindow", true);
    }

    /** Hook AndroidComposeView.onDetachedFromWindow，detach 时清空 COMPOSE 节点。 */
    public static void hookAndroidComposeViewDetached(ClassLoader cl) {
        hookLifecycle(cl, "onDetachedFromWindow", false);
    }

    private static void hookLifecycle(ClassLoader cl, String methodName, boolean attach) {
        try {
            Class<?> composeView = Class.forName(COMPOSE_VIEW, false, cl);
            Method method = composeView.getDeclaredMethod(methodName);
            method.setAccessible(true);
            ParserHooks.hook(method, chain -> {
                Object result = chain.proceed();
                try {
                    Object self = chain.getThisObject();
                    if (self instanceof View) {
                        View view = (View) self;
                        if (attach) {
                            MAIN.postDelayed(() -> traverseComposeView(view, 0), 120L);
                        } else {
                            SlimNodePool.clearBySource("COMPOSE");
                        }
                    }
                } catch (Throwable t) {
                    ParserLog.warn(TAG, "lifecycle", "回调失败 " + t.getClass().getSimpleName());
                }
                return result;
            });
            ParserLog.info(TAG, "hook", "已挂载 AndroidComposeView." + methodName);
        } catch (Throwable t) {
            available = false;
            ParserLog.warn(TAG, "hook", "AndroidComposeView." + methodName
                    + " 不存在或版本不兼容，Compose 解析关闭");
        }
    }

    // ------------------------------------------------------------------
    // 语义树遍历
    // ------------------------------------------------------------------

    /** 在页面上查找所有 AndroidComposeView 并解析（主线程调用）。 */
    public static void traverse(Activity activity) {
        if (!ParserConfig.compose() || !available) return;
        try {
            View decor = activity.getWindow().getDecorView();
            traverseComposeView(decor, 0);
        } catch (Throwable t) {
            ParserLog.warn(TAG, "traverse", "页面遍历失败");
        }
    }

    private static void traverseComposeView(View view, int depth) {
        if (view == null || depth > 24) return;
        try {
            String cls = view.getClass().getName();
            if (cls.equals(COMPOSE_VIEW) || cls.endsWith(".AndroidComposeView")) {
                parseComposeView(view);
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    traverseComposeView(group.getChildAt(i), depth + 1);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void parseComposeView(View composeView) {
        try {
            Object owner = invoke(composeView, "getSemanticsOwner");
            if (owner == null) return;
            Object root = invoke(owner, "getRootSemanticsNode");
            if (root == null) return;
            int[] loc = new int[2];
            composeView.getLocationOnScreen(loc);
            Rect base = new Rect(loc[0], loc[1],
                    loc[0] + composeView.getWidth(), loc[1] + composeView.getHeight());
            String pkg = composeView.getContext() == null ? ""
                    : composeView.getContext().getPackageName();
            List<SlimNode> nodes = recursiveTraverseSemanticsNode(root, base);
            int index = 0;
            for (SlimNode node : nodes) {
                SlimNodePool.addNode("COMPOSE:" + pkg + ":" + index
                        + ":" + node.nodeId + ":" + node.bounds, node);
                index++;
            }
            ParserLog.debug(TAG, "parse", "语义节点 " + nodes.size() + " 个");
        } catch (Throwable t) {
            ParserLog.warn(TAG, "parse", "语义树解析失败 " + t.getClass().getSimpleName());
        }
    }

    /** 递归遍历 SemanticsNode，把语义属性转成 SlimNode。 */
    static List<SlimNode> recursiveTraverseSemanticsNode(Object rawNode, Rect parentBounds) {
        java.util.List<SlimNode> out = new java.util.ArrayList<>();
        try {
            walkSemantics(rawNode, parentBounds, out, 0);
        } catch (Throwable t) {
            ParserLog.warn(TAG, "traverse", "遍历异常 " + t.getClass().getSimpleName());
        }
        return out;
    }

    private static void walkSemantics(Object node, Rect parent, List<SlimNode> out, int depth) {
        if (node == null || depth > 40) return;
        try {
            Object children = invoke(node, "getChildren");
            List<?> childList = children instanceof List ? (List<?>) children : null;

            Object boundsObj = invoke(node, "getBoundsInRoot");
            Rect rect = parent == null ? new Rect() : new Rect(parent);
            if (boundsObj instanceof Rect) {
                Rect r = (Rect) boundsObj;
                if (parent != null) {
                    rect = new Rect(parent.left + r.left, parent.top + r.top,
                            parent.left + r.right, parent.top + r.bottom);
                } else {
                    rect = new Rect(r);
                }
            }
            Object config = invoke(node, "getConfig");
            String text = semanticsText(config);
            Object testTag = semanticsValue(config, "TestTag");
            String id = testTag == null ? "" : testTag.toString();
            String className = semanticsClass(config);
            if (rect.width() > 2 && rect.height() > 2
                    && (!text.isEmpty() || !id.isEmpty())) {
                SlimNode slim = new SlimNode("COMPOSE", id, text, rect,
                        className, node, childList != null && !childList.isEmpty());
                out.add(slim);
            }
            if (childList != null) {
                for (Object child : childList) {
                    walkSemantics(child, parent, out, depth + 1);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------
    // 隐藏 / 恢复
    // ------------------------------------------------------------------

    /**
     * 隐藏语义节点。
     *
     * <p>Compose 是单画布，无法只移除某个语义节点；这里隐藏真正绘制它的
     * AndroidComposeView 整块，做到「真隐藏」而不是叠一层遮挡色块。</p>
     */
    public static void hideSemanticsNode(SlimNode node) {
        if (node == null) return;
        try {
            JSONObject rule = new JSONObject();
            rule.put("id", "compose_" + Math.abs(node.bounds.toString().hashCode()));
            rule.put("a11y", true);
            rule.put("source_type", "COMPOSE");
            rule.put("class_name", node.className == null ? "" : node.className);
            rule.put("bounds", node.bounds.left + "," + node.bounds.top + ","
                    + node.bounds.right + "," + node.bounds.bottom);
            Activity activity = ParserManager.currentActivity();
            if (activity != null) {
                io.am.ace.android.LayoutRuleEngine.hideBySavedRule(activity, rule);
            }
            ParserLog.info(TAG, "hide", "隐藏 Compose 容器 " + node.nodeId + " " + node.bounds);
        } catch (Throwable t) {
            ParserLog.error(TAG, "hide", "隐藏失败", t);
        }
    }

    public static void restoreSemanticsNode(SlimNode node) {
        if (node == null) return;
        try {
            Activity activity = ParserManager.currentActivity();
            if (activity != null) {
                io.am.ace.android.LayoutRuleEngine
                        .restoreByRule("compose_" + Math.abs(node.bounds.toString().hashCode()));
            }
            ParserLog.info(TAG, "restore", "恢复 Compose 容器 " + node.nodeId);
        } catch (Throwable t) {
            ParserLog.error(TAG, "restore", "恢复失败", t);
        }
    }

    // ------------------------------------------------------------------
    // 反射辅助
    // ------------------------------------------------------------------

    private static Object invoke(Object target, String name) {
        if (target == null) return null;
        try {
            Method method = target.getClass().getMethod(name);
            method.setAccessible(true);
            return method.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object semanticsValue(Object config, String keyName) {
        try {
            Class<?> properties = Class.forName("androidx.compose.ui.semantics.SemanticsProperties");
            Object holder = properties.getField("INSTANCE").get(null);
            Method getter = properties.getMethod("get" + keyName);
            Object key = getter.invoke(holder);
            Method getOrNull = config.getClass().getMethod("getOrNull", key.getClass());
            getOrNull.setAccessible(true);
            return getOrNull.invoke(config, key);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String semanticsText(Object config) {
        String text = "";
        Object value = semanticsValue(config, "Text");
        if (value instanceof List) {
            for (Object item : (List<?>) value) {
                if (item == null) continue;
                try {
                    Method getText = item.getClass().getMethod("getText");
                    Object raw = getText.invoke(item);
                    if (raw != null) text = raw.toString();
                } catch (Throwable ignored) {
                    text = item.toString();
                }
                break;
            }
        }
        if (text.isEmpty()) {
            Object desc = semanticsValue(config, "ContentDescription");
            if (desc instanceof List) {
                for (Object item : (List<?>) desc) {
                    if (item != null) {
                        text = item.toString();
                        break;
                    }
                }
            }
        }
        return text == null ? "" : text;
    }

    private static String semanticsClass(Object config) {
        Object role = semanticsValue(config, "Role");
        return role == null ? "Compose" : role.toString();
    }
}
