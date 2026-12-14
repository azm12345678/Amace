package io.am.ace.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 通知栏「显示悬浮球」按钮：把 show_ball 写回配置并同步到所有作用域 App，
 * 然后撤掉通知。
 */
public final class BallActionReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (intent != null && BallNotifier.ACTION_SHOW_BALL.equals(intent.getAction())) {
                Bridge.applyBallSetting(context, true);
                BallNotifier.cancel(context);
            }
        } catch (Throwable ignored) {
        }
    }
}
