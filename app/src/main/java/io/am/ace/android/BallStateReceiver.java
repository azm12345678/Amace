package io.am.ace.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 目标 App 内隐藏/恢复悬浮球时（{@link LayoutControl}）发来的状态广播。
 * 隐藏 → 发通知栏「显示悬浮球」开关；恢复 → 撤掉通知。
 */
public final class BallStateReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            boolean show = intent == null || intent.getBooleanExtra("show", true);
            BallNotifier.setHidden(context, !show);
        } catch (Throwable ignored) {
        }
    }
}
