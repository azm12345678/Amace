package io.am.ace.android.hooks;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.am.ace.android.AmaceLog;
import io.am.ace.android.AppContext;
import io.am.ace.android.CaptureOverlay;
import io.am.ace.android.ConfigBridge;
import io.am.ace.android.InjectionReporter;
import io.am.ace.android.LayoutControl;
import io.am.ace.android.LayoutRuleEngine;

/**
 * The only hooks installed eagerly: Activity.onResume (apply saved rules,
 * mount the floating control, report heartbeat / install lazy parser hooks),
 * Activity.onPause (detach editor + control) and Dialog.show / Dialog.dismiss
 * (re-parent the floating ball / capture layer onto the dialog window so a
 * dialog can never cover it).
 */
final class LayoutRuleHook {

    private static volatile boolean foregroundInit = false;

    private LayoutRuleHook() {
    }

    static void install(XposedModule module, ClassLoader cl, String pkg, String process) {
        try {
            HookUtil.hook(module,
                    HookUtil.method(Activity.class, "onResume"),
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            Object self = chain.getThisObject();
                            if (self instanceof Activity) {
                                Activity activity = (Activity) self;
                                try {
                                    beforeResume(activity, module, cl, pkg, process);
                                } catch (Throwable ignored) {
                                }
                            }
                            return chain.proceed();
                        }
                    }, "Layout");

            HookUtil.hook(module,
                    HookUtil.method(Activity.class, "onPause"),
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            Object result = chain.proceed();
                            try {
                                CaptureOverlay.detach();
                                LayoutControl.onActivityPaused();
                            } catch (Throwable ignored) {
                            }
                            return result;
                        }
                    }, "Layout");

            // 弹窗窗口在 Activity 窗口之上：弹窗显示时把悬浮球/查看器搬到弹窗窗口。
            HookUtil.hook(module,
                    HookUtil.method(Dialog.class, "show"),
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            Object result = chain.proceed();
                            try {
                                Object self = chain.getThisObject();
                                if (self instanceof Dialog) {
                                    LayoutRuleEngine.onDialogShown((Dialog) self);
                                }
                            } catch (Throwable ignored) {
                            }
                            return result;
                        }
                    }, "Dialog");

            HookUtil.hook(module,
                    HookUtil.method(Dialog.class, "dismiss"),
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            Object self = chain.getThisObject();
                            Object result = chain.proceed();
                            try {
                                if (self instanceof Dialog) {
                                    LayoutRuleEngine.onDialogDismissed((Dialog) self);
                                }
                            } catch (Throwable ignored) {
                            }
                            return result;
                        }
                    }, "Dialog");
        } catch (Throwable ignored) {
        }
    }

    /**
     * Runs before {@code super.onResume()}: the content view already exists but
     * the first frame has not been drawn yet, so hiding rules take effect
     * before anything is shown (no View.onAttachedToWindow hook required).
     */
    private static void beforeResume(Activity activity, XposedModule module,
                                     ClassLoader cl, String pkg, String process) {
        try {
            Application app = activity.getApplication();
            AppContext.set(app);
            ConfigBridge.remember(activity);
        } catch (Throwable ignored) {
        }
        if (!foregroundInit) {
            foregroundInit = true;
            try {
                InjectionReporter.report(applicationOf(activity));
            } catch (Throwable ignored) {
            }
            // Lazy: parser hooks are only registered once a foreground activity
            // exists and the corresponding config switch is on.
            try {
                io.am.ace.android.parser.ParserManager.install(module, cl, pkg, process);
            } catch (Throwable ignored) {
            }
        }
        try {
            AmaceLog.updateContext(activity.getPackageName(), activity.getClass().getName());
            LayoutRuleEngine.onActivityResumed(activity);
        } catch (Throwable ignored) {
        }
    }

    private static Application applicationOf(Activity activity) {
        try {
            return activity.getApplication();
        } catch (Throwable t) {
            return null;
        }
    }
}
