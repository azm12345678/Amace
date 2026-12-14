package io.am.ace.android.parser;

import io.am.ace.android.AmaceLog;

/**
 * 解析器日志：统一前缀 [ComposeParser] / [WebParser] / [FlutterParser] /
 * [SurfaceParser]，沿用模块的结构化日志（毫秒时间戳、级别、线程、包名、
 * 操作、异常栈），TRACE/DEBUG 默认关闭。
 */
public final class ParserLog {

    private ParserLog() {
    }

    public static void trace(String tag, String op, String msg) {
        AmaceLog.trace(tag, op + " · " + msg);
    }

    public static void debug(String tag, String op, String msg) {
        AmaceLog.debug(tag, op + " · " + msg);
    }

    public static void info(String tag, String op, String msg) {
        AmaceLog.info(tag, op + " · " + msg);
    }

    public static void warn(String tag, String op, String msg) {
        AmaceLog.warn(tag, op + " · " + msg);
    }

    public static void error(String tag, String op, String msg, Throwable t) {
        AmaceLog.error(tag, op + " · " + msg, t);
    }

    /** 解析器整体失效（缺少内部 API、版本不匹配等）。 */
    public static void fatal(String tag, String op, String msg, Throwable t) {
        AmaceLog.fatal(tag, op + " · " + msg, t);
    }
}
