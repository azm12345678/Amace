package io.am.ace.android.parser;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/** 实验解析器共用的 Hook 注册器（保持与主模块相同的 libxposed API 102 写法）。 */
public final class ParserHooks {

    private static volatile XposedModule module;
    private static volatile ClassLoader classLoader;

    private ParserHooks() {
    }

    public static void install(XposedModule xposedModule, ClassLoader cl) {
        module = xposedModule;
        classLoader = cl;
    }

    public static ClassLoader classLoader() {
        return classLoader;
    }

    /** 注册一个 Hook，失败只打 WARN，绝不抛出。 */
    public static void hook(Method method, XposedInterface.Hooker hooker) {
        XposedModule target = module;
        if (target == null || method == null) return;
        try {
            method.setAccessible(true);
            target.hook(method).intercept(hooker);
        } catch (Throwable t) {
            ParserLog.warn("Hooks", "hook", "Hook 失败 " + method.getName());
        }
    }
}
