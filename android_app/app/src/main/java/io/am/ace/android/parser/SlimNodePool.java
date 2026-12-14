package io.am.ace.android.parser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 节点全局池：存放所有解析器产出的 {@link SlimNode}，自动去重、过期清理。
 *
 * <p>所有方法线程安全：解析在低优先级后台线程执行，拾取在主线程读取。</p>
 */
public final class SlimNodePool {

    private static final Map<String, SlimNode> NODE_MAP = new ConcurrentHashMap<>();

    private SlimNodePool() {
    }

    public static void addNode(String uniqueKey, SlimNode node) {
        if (uniqueKey == null || node == null) return;
        NODE_MAP.put(uniqueKey, node);
    }

    public static void removeNode(String uniqueKey) {
        if (uniqueKey != null) NODE_MAP.remove(uniqueKey);
    }

    public static void clearBySource(String sourceType) {
        if (sourceType == null) return;
        for (Map.Entry<String, SlimNode> entry : NODE_MAP.entrySet()) {
            if (sourceType.equals(entry.getValue().sourceType)) {
                NODE_MAP.remove(entry.getKey());
            }
        }
    }

    public static List<SlimNode> getAllNodes() {
        return new ArrayList<>(NODE_MAP.values());
    }

    public static int size() {
        return NODE_MAP.size();
    }

    /** 页面销毁、窗口分离时清空全部。 */
    public static void clearAll() {
        NODE_MAP.clear();
    }

    /** 按来源统计，便于日志与调试面板。 */
    public static String summary() {
        int view = 0, compose = 0, web = 0, flutter = 0, surface = 0;
        for (SlimNode node : NODE_MAP.values()) {
            switch (node.sourceType) {
                case "VIEW": view++; break;
                case "COMPOSE": compose++; break;
                case "WEB": web++; break;
                case "FLUTTER": flutter++; break;
                case "SURFACE": surface++; break;
                default: break;
            }
        }
        return "view=" + view + " compose=" + compose + " web=" + web
                + " flutter=" + flutter + " surface=" + surface;
    }
}
