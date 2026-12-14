package io.am.ace.android.parser;

import io.am.ace.android.Config;
import io.am.ace.android.ConfigBridge;

/**
 * 四个实验解析引擎的开关（默认全部关闭）。
 *
 * <p>关闭状态的解析器完全不注册 Hook、不运行，避免任何额外开销与风险。
 * 开关保存在模块配置 JSON 中，键名：
 * enable_compose_parser / enable_web_parser /
 * enable_flutter_parser / enable_surface_parser。</p>
 */
public final class ParserConfig {

    private static volatile boolean compose;
    private static volatile boolean web;
    private static volatile boolean flutter;
    private static volatile boolean surface;

    private ParserConfig() {
    }

    /** 从模块配置刷新（目标进程内由 ConfigBridge 提供解析结果）。 */
    public static void refresh() {
        Config config = ConfigBridge.get();
        if (config == null) {
            config = Config.defaults();
        }
        compose = config.enableComposeParser;
        web = config.enableWebParser;
        flutter = config.enableFlutterParser;
        surface = config.enableSurfaceParser;
    }

    public static boolean compose() {
        return compose;
    }

    public static boolean web() {
        return web;
    }

    public static boolean flutter() {
        return flutter;
    }

    public static boolean surface() {
        return surface;
    }

    public static boolean anyEnabled() {
        return compose || web || flutter || surface;
    }

    public static String state() {
        return "compose=" + compose + " web=" + web
                + " flutter=" + flutter + " surface=" + surface;
    }
}
