package io.am.ace.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 捕获面板（运行在目标 App 进程）通过显式广播请求一份最新的无障碍语义快照。
 *
 * <p>以前无障碍服务在每个 content-change 事件里都会 dump + root 拷贝一次，
 * 在目标 App 里滑动/输入时每秒触发多次 su，导致系统与注入进程明显卡顿。
 * 现在只在捕获面板真的需要节点时（打开/刷新候选）才按需生成一次快照。</p>
 */
public final class A11ySnapshotReceiver extends BroadcastReceiver {

    public static final String ACTION = "io.am.ace.android.A11Y_SNAPSHOT";
    public static final String EXTRA_PACKAGE = "pkg";

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (intent == null || !ACTION.equals(intent.getAction())) return;
            String pkg = intent.getStringExtra(EXTRA_PACKAGE);
            if (pkg == null || pkg.isEmpty()) return;
            if (!AmaceAccessibilityService.connected()) return;
            A11yTree.dumpToFile();
            A11yTree.publishTo(pkg);
        } catch (Throwable t) {
            AmaceLog.warn("A11y", "快照请求失败 · " + t.getClass().getSimpleName());
        }
    }
}
