package io.am.ace.android;

import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;
import io.am.ace.android.hooks.Hooks;

/**
 * Modern libxposed API 102 entry point.
 *
 * <p>The module is registered through
 * {@code META-INF/xposed/java_init.list}, not the legacy
 * {@code assets/xposed_init} file. API 102 modules are only injected into
 * processes that are explicitly in the module's scope; there is no zygote or
 * system_server injection and therefore no phone reboot is required after
 * enabling the module. A target app just needs to be restarted once.</p>
 */
public final class AmaceModule extends XposedModule {

    private static final String TAG = "Amace";
    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
    private static volatile String processName = "";

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        processName = param.getProcessName();
        // Deliberately silent: no framework/logcat banner from inside target apps.
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        String pkg = param.getPackageName();
        if (pkg == null) return;
        // 目标识别不再比较包名：按特征类 / Application 类名 / 签名指纹判定；
        // 包名只用于取 Context 与读写该应用自己的文件。
        android.content.pm.ApplicationInfo info = param.getApplicationInfo();
        if (TargetDetector.isSelf(info)) return;
        if (!TargetDetector.isTarget(info, param.getClassLoader())) {
            AmaceLog.debug("Core", "非目标进程（特征类/类名/签名均不匹配），跳过 Hook");
            return;
        }
        if (!INSTALLED.compareAndSet(false, true)) return;

        AmaceLog.updateContext(pkg, "");
        try {
            Hooks.install(this, param.getClassLoader(), pkg, processName);
            AmaceLog.debug("Core", "hooks installed");
        } catch (Throwable ignored) {
        }
    }
}
