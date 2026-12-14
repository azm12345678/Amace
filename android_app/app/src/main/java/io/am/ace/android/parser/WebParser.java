package io.am.ace.android.parser;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * 解析器 2：WebView DOM（实验开关 {@code enable_web_parser}）。
 *
 * <p>目标容器：android.webkit.WebView 及 TBS/X5 等衍生内核。原理：页面加载完成后
 * 注入 JS 递归遍历 DOM，输出元素 id/tag/innerText/boundingRect 与子元素，
 * JSON 回调到 Java 层转成 {@link SlimNode}。</p>
 *
 * <p>⚠ 风险：受 Web 安全策略、跨域、JS 阻断、隔离渲染进程限制，部分页面注入会失败；
 * 动态 AJAX 内容需要延时轮询（已限流，不做高频轮询）；隐藏通过注入
 * {@code element.style.display='none'} 实现，页面跳转后失效。</p>
 */
public final class WebParser {

    public static final String TAG = "WebParser";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** 抓取脚本：递归遍历，输出 {uid,id,tag,text,bounds,children}。 */
    private static final String COLLECT_JS = "(function(){"
            + "var uid=0;var out=[];var seen={};"
            + "function walk(el,depth){"
            + " if(!el||depth>24)return null;"
            + " var r;try{r=el.getBoundingClientRect()}catch(e){return null}"
            + " if(!r||r.width<2||r.height<2)return null;"
            + " var node={uid:(uid++),id:(el.id||''),tag:(el.tagName||''),"
            + " text:((el.innerText||el.value||'').substring(0,120)),"
            + " bounds:[Math.round(r.left),Math.round(r.top),Math.round(r.right),Math.round(r.bottom)],"
            + " children:[]};"
            + " try{el.setAttribute('data-amace-uid',node.uid)}catch(e){}"
            + " var kids=el.children;"
            + " for(var i=0;kids&&i<kids.length;i++){var c=walk(kids[i],depth+1);if(c)node.children.push(c)}"
            + " return node}"
            + " var body=document.body;"
            + " if(!body)return '[]';"
            + " try{var root=walk(body,0);return JSON.stringify(root?[root]:[])}"
            + " catch(e){return '[]'}})()";

    private static final java.util.Map<Integer, WeakReference<WebView>> WEBVIEWS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private WebParser() {
    }

    // ------------------------------------------------------------------
    // Hook：WebView.loadUrl / loadDataWithBaseURL / evaluateJavascript + onPageFinished
    // ------------------------------------------------------------------

    public static void hookWebViewLoad() {
        try {
            Class<?> webView = Class.forName("android.webkit.WebView");
            hookMethod(webView, "loadUrl", String.class);
            hookMethod(webView, "loadDataWithBaseURL",
                    String.class, String.class, String.class,
                    String.class, String.class);
            hookMethod(webView, "evaluateJavascript", String.class,
                    android.webkit.ValueCallback.class);
        } catch (Throwable t) {
            ParserLog.warn(TAG, "hook", "WebView Hook 失败，Web 解析关闭");
            return;
        }
        // 页面加载完成后再抓取（WebViewClient.onPageFinished 覆盖所有实例）。
        try {
            Class<?> client = Class.forName("android.webkit.WebViewClient");
            Method finished = client.getDeclaredMethod("onPageFinished",
                    WebView.class, String.class);
            ParserHooks.hook(finished, chain -> {
                Object result = chain.proceed();
                try {
                    Object[] args = chain.getArgs().toArray();
                    if (args.length >= 1 && args[0] instanceof WebView) {
                        WebView view = (WebView) args[0];
                        WEBVIEWS.put(System.identityHashCode(view),
                                new WeakReference<>(view));
                        MAIN.postDelayed(() -> waitPageReadyAndInjectJs(view), 600L);
                    }
                } catch (Throwable t) {
                    ParserLog.warn(TAG, "pageFinished", "回调失败");
                }
                return result;
            });
            ParserLog.info(TAG, "hook", "已挂载 onPageFinished");
        } catch (Throwable t) {
            ParserLog.warn(TAG, "hook", "onPageFinished Hook 失败");
        }
    }

    private static void hookMethod(Class<?> owner, String name, Class<?>... params) {
        try {
            Method method = owner.getDeclaredMethod(name, params);
            ParserHooks.hook(method, chain -> {
                Object result = chain.proceed();
                try {
                    Object[] args = chain.getArgs().toArray();
                    if (args.length > 0 && args[0] instanceof WebView) {
                        WebView view = (WebView) args[0];
                        if (view == chain.getThisObject()) {
                            WEBVIEWS.put(System.identityHashCode(view),
                                    new WeakReference<>(view));
                        }
                    } else if (chain.getThisObject() instanceof WebView) {
                        WebView view = (WebView) chain.getThisObject();
                        WEBVIEWS.put(System.identityHashCode(view),
                                new WeakReference<>(view));
                    }
                } catch (Throwable ignored) {
                }
                return result;
            });
        } catch (Throwable t) {
            ParserLog.warn(TAG, "hook", name + " Hook 失败");
        }
    }

    // ------------------------------------------------------------------
    // DOM 抓取
    // ------------------------------------------------------------------

    /** 页面就绪后注入 DOM 抓取脚本（主线程，失败只打 WARN）。 */
    public static void waitPageReadyAndInjectJs(WebView webView) {
        if (!ParserConfig.web() || webView == null) return;
        MAIN.post(() -> {
            try {
                webView.evaluateJavascript(COLLECT_JS, value -> {
                    try {
                        String json = unquote(value);
                        List<SlimNode> nodes = parseDomJsonToNodes(json, webView);
                        int i = 0;
                        for (SlimNode node : nodes) {
                            SlimNodePool.addNode("WEB:"
                                    + System.identityHashCode(webView) + ":" + i, node);
                            i++;
                        }
                        ParserLog.debug(TAG, "inject", "DOM 节点 " + nodes.size() + " 个");
                    } catch (Throwable t) {
                        ParserLog.warn(TAG, "inject", "回调解析失败");
                    }
                });
            } catch (Throwable t) {
                ParserLog.warn(TAG, "inject", "JS 注入失败（页面可能被安全策略保护）");
            }
        });
    }

    /** 解析 DOM JSON（evaluateJavascript 返回的是被转义的字符串）。 */
    public static List<SlimNode> parseDomJsonToNodes(String jsonStr, WebView webView) {
        List<SlimNode> out = new ArrayList<>();
        if (jsonStr == null || jsonStr.isEmpty()) return out;
        try {
            JSONArray array = new JSONArray(jsonStr);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item != null) collectDomNode(item, webView, out, 0);
            }
        } catch (Throwable t) {
            ParserLog.warn(TAG, "parse", "DOM JSON 解析失败");
        }
        return out;
    }

    private static void collectDomNode(JSONObject item, WebView webView,
                                       List<SlimNode> out, int depth) {
        if (item == null || depth > 24) return;
        try {
            JSONArray b = item.optJSONArray("bounds");
            if (b == null || b.length() != 4) return;
            int[] loc = new int[2];
            webView.getLocationOnScreen(loc);
            Rect rect = new Rect(loc[0] + b.optInt(0), loc[1] + b.optInt(1),
                    loc[0] + b.optInt(2), loc[1] + b.optInt(3));
            JSONArray kids = item.optJSONArray("children");
            SlimNode node = new SlimNode("WEB",
                    item.optString("uid", ""),
                    item.optString("text", ""),
                    rect,
                    item.optString("tag", ""),
                    new Object[]{webView, item.optString("uid", "")},
                    kids != null && kids.length() > 0);
            out.add(node);
            if (kids != null) {
                for (int i = 0; i < kids.length(); i++) {
                    collectDomNode(kids.optJSONObject(i), webView, out, depth + 1);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------
    // 隐藏 / 恢复
    // ------------------------------------------------------------------

    public static void hideDomNode(SlimNode node) {
        applyDisplay(node, "none");
    }

    public static void restoreDomNode(SlimNode node) {
        applyDisplay(node, "");
    }

    private static void applyDisplay(SlimNode node, String value) {
        if (node == null || !(node.rawRef instanceof Object[])) return;
        Object[] ref = (Object[]) node.rawRef;
        if (ref.length < 2 || !(ref[0] instanceof WebView)) return;
        WebView webView = (WebView) ref[0];
        String uid = String.valueOf(ref[1]);
        String js = "try{(function(){var el=document.querySelector("
                + "'[data-amace-uid=\"" + uid + "\"]');"
                + "if(el){el.style.display='" + value + "';}})()}catch(e){}";
        MAIN.post(() -> {
            try {
                webView.evaluateJavascript(js, null);
                ParserLog.info(TAG, value.isEmpty() ? "restore" : "hide",
                        "DOM uid=" + uid);
            } catch (Throwable t) {
                ParserLog.warn(TAG, "display", "JS 执行失败");
            }
        });
    }

    /** 按已保存规则的 id/文本在页面里隐藏对应 DOM 元素。 */
    public static boolean hideByRule(android.app.Activity activity, org.json.JSONObject rule) {
        try {
            WebView webView = null;
            java.util.List<View> views = new java.util.ArrayList<>();
            collectViews(activity.getWindow().getDecorView(), views, 0);
            for (View view : views) {
                if (view instanceof WebView) {
                    webView = (WebView) view;
                    break;
                }
            }
            if (webView == null) return false;
            String uid = rule.optString("view_id", "");
            String text = rule.optString("text", "");
            String js = "try{(function(){"
                    + "var uid=" + org.json.JSONObject.quote(uid) + ";"
                    + "var text=" + org.json.JSONObject.quote(text) + ";"
                    + "var target=null;"
                    + "if(uid){var els=document.querySelectorAll('[data-amace-uid]');"
                    + "for(var i=0;i<els.length;i++){"
                    + "if(els[i].getAttribute('data-amace-uid')===uid){target=els[i];break;}}}"
                    + "if(!target&&text){var all=document.querySelectorAll('*');"
                    + "for(var i=0;i<all.length;i++){var t=(all[i].innerText||'').trim();"
                    + "if(t&&t.indexOf(text)===0){target=all[i];break;}}}"
                    + "if(target){target.style.display='none';}"
                    + "})()}catch(e){}";
            final WebView target = webView;
            MAIN.post(() -> {
                try {
                    target.evaluateJavascript(js, null);
                    ParserLog.info(TAG, "hideByRule", "DOM 隐藏 uid=" + uid);
                } catch (Throwable ignored) {
                }
            });
            return true;
        } catch (Throwable t) {
            ParserLog.warn(TAG, "hideByRule", "失败 " + t.getClass().getSimpleName());
            return false;
        }
    }

    private static void collectViews(View view, java.util.List<View> out, int depth) {
        if (view == null || depth > 24) return;
        try {
            out.add(view);
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    collectViews(group.getChildAt(i), out, depth + 1);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String unquote(String value) {
        if (value == null) return "";
        String trimmed = value.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1)
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\")
                    .replace("\\n", "\n");
        }
        return trimmed;
    }

    /** 页面 / Activity 切换时清理 WEB 节点。 */
    public static void clear() {
        SlimNodePool.clearBySource("WEB");
        WEBVIEWS.clear();
    }

    /** 当前页面里的 WebView（调试日志用）。 */
    public static int webViewCount() {
        return WEBVIEWS.size();
    }

    /** 便于 ParserManager 在 Activity 层级里主动发现 WebView。 */
    public static void scanActivity(Activity activity) {
        if (!ParserConfig.web() || activity == null) return;
        try {
            scan(activity.getWindow().getDecorView(), 0);
        } catch (Throwable ignored) {
        }
    }

    private static void scan(View view, int depth) {
        if (view == null || depth > 24) return;
        try {
            if (view instanceof WebView) {
                waitPageReadyAndInjectJs((WebView) view);
                return;
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    scan(group.getChildAt(i), depth + 1);
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
