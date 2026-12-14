package io.am.ace.android.parser;

/**
 * 隐藏行为分发器：上层下达隐藏指令，分发到对应解析引擎的实现。
 *
 * <p>上层的规则/拾取只认识 {@link SlimNode}，不允许直接操作任何渲染框架对象。
 * 每个分支单独 try-catch，某个引擎失效不会影响其他引擎。</p>
 */
public final class SlimHideDispatcher {

    private SlimHideDispatcher() {
    }

    public static void hideNode(SlimNode node) {
        if (node == null) return;
        try {
            switch (node.sourceType) {
                case "VIEW":
                    ViewParser.hideView(node.rawRef);
                    break;
                case "COMPOSE":
                    ComposeParser.hideSemanticsNode(node);
                    break;
                case "WEB":
                    WebParser.hideDomNode(node);
                    break;
                case "FLUTTER":
                    FlutterParser.hideSemanticsNode(node);
                    break;
                case "SURFACE":
                    SurfaceParser.hideWholeContainer(node);
                    break;
                default:
                    break;
            }
        } catch (Throwable t) {
            ParserLog.error("Dispatcher", "hide", "隐藏失败 " + node.sourceType, t);
        }
    }

    public static void restoreNode(SlimNode node) {
        if (node == null) return;
        try {
            switch (node.sourceType) {
                case "VIEW":
                    ViewParser.restoreView(node.rawRef);
                    break;
                case "COMPOSE":
                    ComposeParser.restoreSemanticsNode(node);
                    break;
                case "WEB":
                    WebParser.restoreDomNode(node);
                    break;
                case "FLUTTER":
                    FlutterParser.restoreSemanticsNode(node);
                    break;
                case "SURFACE":
                    SurfaceParser.restoreWholeContainer(node);
                    break;
                default:
                    break;
            }
        } catch (Throwable t) {
            ParserLog.error("Dispatcher", "restore", "恢复失败 " + node.sourceType, t);
        }
    }
}
