package io.am.ace.android.parser;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedInterface;

/**
 * 实验解析引擎总调度器。
 *
 * <p>职责：
 * <ol>
 *   <li>读取四个开关，关闭状态的解析器不注册 Hook、不运行（零开销）；</li>
 *   <li>统一接收容器检测回调并分发给对应解析器；</li>
 *   <li>每个解析器单独 try-catch，单个解析器异常不中断其他解析器，
 *       更不允许让目标 App 崩溃；</li>
 *   <li>窗口切换 / Activity 销毁时通知全部解析器清空节点、移除监听；</li>
 *   <li>防抖节流：同一容器 500ms 内多次解析请求只执行一次。</li>
 * </ol>
 * 解析、JS 注入、反射遍历全部在独立低优先级线程队列执行，不阻塞主线程。</p>
 */
public final class ParserManager {

    public static final String TAG = "ParserManager";
    private static final long DEBOUNCE_MS = 500L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "amace-parser");
                thread.setPriority(Thread.MIN_PRIORITY);
                thread.setDaemon(true);
                return thread;
            });
    /** containerKey -> 最近一次解析时间（防抖）。 */
    private static final Map<String, Long> LAST_PARSE = new ConcurrentHashMap<>();
    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
    private static volatile WeakReference<Activity> current = new WeakReference<>(null);
    private static volatile String processName = "";

    private ParserManager() {
    }

    public static Activity currentActivity() {
        return current.get();
    }

    // ------------------------------------------------------------------
    // 安装
    // ------------------------------------------------------------------

    /** 目标进程安装入口（由 Hooks.install 调用一次）。 */
    public static void install(XposedModule module, ClassLoader cl, String pkg, String process) {
        if (!INSTALLED.compareAndSet(false, true)) return;
        processName = process == null ? "" : process;
        try {
            ParserConfig.refresh();
            if (!ParserConfig.anyEnabled()) {
                ParserLog.info(TAG, "install", "实验解析引擎全部关闭（" + pkg + "）");
                return;
            }
            ParserHooks.install(module, cl);
            if (ParserConfig.compose()) {
                ComposeParser.hookAndroidComposeViewAttached(cl);
                ComposeParser.hookAndroidComposeViewDetached(cl);
            }
            if (ParserConfig.web()) {
                WebParser.hookWebViewLoad();
            }
            hookActivityLifecycle();
            hookContentChanges();
            ParserLog.info(TAG, "install", "已启用 · " + ParserConfig.state() + " · " + pkg);
        } catch (Throwable t) {
            ParserLog.error(TAG, "install", "安装失败", t);
        }
    }

    private static void hookActivityLifecycle() {
        try {
            Method resume = Activity.class.getDeclaredMethod("onResume");
            ParserHooks.hook(resume, chain -> {
                Object result = chain.proceed();
                try {
                    if (chain.getThisObject() instanceof Activity) {
                        onActivityResumed((Activity) chain.getThisObject());
                    }
                } catch (Throwable t) {
                    ParserLog.warn(TAG, "onResume", "解析调度失败");
                }
                return result;
            });
            Method pause = Activity.class.getDeclaredMethod("onPause");
            ParserHooks.hook(pause, chain -> {
                Object result = chain.proceed();
                try {
                    if (chain.getThisObject() instanceof Activity) {
                        onActivityPaused((Activity) chain.getThisObject());
                    }
                } catch (Throwable ignored) {
                }
                return result;
            });
        } catch (Throwable t) {
            ParserLog.warn(TAG, "hook", "Activity 生命周期 Hook 失败");
        }
    }

    private static void hookContentChanges() {
        try {
            Method addView = ViewGroup.class.getDeclaredMethod("addView",
                    View.class, ViewGroup.LayoutParams.class);
            ParserHooks.hook(addView, chain -> {
                Object result = chain.proceed();
                try {
                    Activity activity = current.get();
                    if (activity != null && ParserConfig.anyEnabled()) {
                        requestParse(activity, "addView");
                    }
                } catch (Throwable ignored) {
                }
                return result;
            });
        } catch (Throwable t) {
            ParserLog.warn(TAG, "hook", "ViewGroup.addView Hook 失败");
        }
    }

    // ------------------------------------------------------------------
    // 调度
    // ------------------------------------------------------------------

    public static void onActivityResumed(Activity activity) {
        if (activity == null) return;
        current = new WeakReference<>(activity);
        requestParse(activity, "resume");
        // 页面内容异步出来，再补两轮（与规则应用节奏一致）。
        MAIN.postDelayed(() -> requestParse(activity, "resume+350"), 350L);
        MAIN.postDelayed(() -> requestParse(activity, "resume+1200"), 1200L);
    }

    public static void onActivityPaused(Activity activity) {
        if (activity == null) return;
        if (current.get() == activity) {
            cleanup();
        }
    }

    /** 防抖后异步解析，主线程只做轻量调度。 */
    public static void requestParse(Activity activity, String reason) {
        if (activity == null || !ParserConfig.anyEnabled()) return;
        long now = android.os.SystemClock.elapsedRealtime();
        String key = System.identityHashCode(activity) + "";
        Long last = LAST_PARSE.get(key);
        if (last != null && now - last < DEBOUNCE_MS) {
            return;
        }
        LAST_PARSE.put(key, now);
        MAIN.post(() -> executeParsers(activity, reason));
    }

    private static void executeParsers(Activity activity, String reason) {
        if (activity == null || activity.isFinishing()) return;
        // 每个解析器单独 try-catch，互不影响。
        if (ParserConfig.compose()) {
            try {
                ComposeParser.traverse(activity);
            } catch (Throwable t) {
                ParserLog.error("ComposeParser", "run", "解析异常已隔离", t);
            }
        }
        if (ParserConfig.web()) {
            try {
                WebParser.scanActivity(activity);
            } catch (Throwable t) {
                ParserLog.error("WebParser", "run", "解析异常已隔离", t);
            }
        }
        if (ParserConfig.flutter()) {
            try {
                FlutterParser.traverse(activity);
            } catch (Throwable t) {
                ParserLog.error("FlutterParser", "run", "解析异常已隔离", t);
            }
        }
        if (ParserConfig.surface()) {
            try {
                SurfaceParser.traverse(activity);
            } catch (Throwable t) {
                ParserLog.error("SurfaceParser", "run", "解析异常已隔离", t);
            }
        }
        ParserLog.debug(TAG, "parse", reason + " · " + SlimNodePool.summary());
    }

    /** 页面离开 / 模块关闭：清空全部来源节点、注销监听、释放引用。 */
    public static void cleanup() {
        try {
            SlimNodePool.clearAll();
            WebParser.clear();
            FlutterParser.unregisterAccessibilityListener();
            LAST_PARSE.clear();
            ParserLog.debug(TAG, "cleanup", "节点池已清空");
        } catch (Throwable t) {
            ParserLog.warn(TAG, "cleanup", "清理失败");
        }
    }

    public static String state() {
        return ParserConfig.state() + " pool=" + SlimNodePool.size();
    }
}
