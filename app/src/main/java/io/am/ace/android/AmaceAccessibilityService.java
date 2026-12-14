package io.am.ace.android;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Minimal accessibility service used only for <em>reading</em> the layout.
 *
 * <p>Jetpack Compose and other self-drawn UI expose their widgets exclusively
 * through the accessibility tree. A process cannot enumerate that tree for
 * itself (View.createAccessibilityNodeInfo() returns no children), but an
 * enabled AccessibilityService can, for any window. The capture overlay asks
 * this service for the active window's root node and turns the virtual nodes
 * into selectable boxes.</p>
 */
public final class AmaceAccessibilityService extends AccessibilityService {

    private static volatile AmaceAccessibilityService instance;

    public static AmaceAccessibilityService get() {
        return instance;
    }

    public static boolean connected() {
        return instance != null;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        AmaceLog.info("A11y", "无障碍服务已连接");
        A11yTree.dumpToFile();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 不再在每次内容变化时 dump + root 拷贝：滑一次列表会触发多次，
        // 每秒多次 su 会让系统和注入进程明显卡顿。
        // 快照改为捕获面板按需请求（见 A11ySnapshotReceiver）。
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        instance = null;
        AmaceLog.warn("A11y", "无障碍服务已断开");
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    /** Root node of the focused window, or null when it cannot be queried. */
    public AccessibilityNodeInfo root() {
        try {
            return getRootInActiveWindow();
        } catch (Throwable t) {
            return null;
        }
    }
}
