package io.am.ace.android.hooks;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/** Small reflection helpers shared by the API 101 hook installers. */
final class HookUtil {

    private HookUtil() {
    }

    static Method method(Class<?> owner, String name, Class<?>... params) throws Throwable {
        Method m = owner.getDeclaredMethod(name, params);
        m.setAccessible(true);
        return m;
    }

    static void hook(XposedModule module, Method method, XposedInterface.Hooker hooker, String tag) {
        try {
            module.hook(method).intercept(hooker);
        } catch (Throwable t) {
            // Silent by design: never print module names to logcat from a target
            // process. The in-app journal (private file) still gets one line.
            io.am.ace.android.HookLog.log(tag, "Hook 失败 · " + t.getClass().getSimpleName());
        }
    }
}
