package io.am.ace.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 悬浮球隐藏后，在通知栏放一个「显示悬浮球」的开关。
 *
 * <p>目标 App 内点「隐藏悬浮球」后会向本进程发广播（{@link BallStateReceiver}），
 * 这里负责发出常驻通知；通知上的「显示悬浮球」按钮走 {@link BallActionReceiver}，
 * 把 show=true 写回作用域内所有目标 App 并取消通知。</p>
 */
public final class BallNotifier {

    public static final String CHANNEL_ID = "amace_ball";
    public static final int NOTIFICATION_ID = 1001;
    public static final String ACTION_SHOW_BALL = "io.am.ace.android.ACTION_SHOW_BALL";
    public static final String ACTION_BALL_STATE = "io.am.ace.android.BALL_STATE";

    private BallNotifier() {
    }

    private static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID, "悬浮球", NotificationManager.IMPORTANCE_DEFAULT);
                channel.setDescription("隐藏悬浮球后的恢复入口");
                channel.setShowBadge(false);
                channel.enableVibration(false);
                channel.enableLights(false);
                channel.setSound(null, null);
                nm.createNotificationChannel(channel);
            }
        } catch (Throwable ignored) {
        }
    }

    private static PendingIntent actionIntent(Context context, String action) {
        Intent intent = new Intent(context, BallActionReceiver.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, 11, intent, flags);
    }

    private static PendingIntent openAppIntent(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(context, 12, intent, flags);
    }

    /** 悬浮球已隐藏：发常驻通知，带「显示悬浮球」按钮。 */
    public static void showHidden(Context context) {
        try {
            ensureChannel(context);
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(context, CHANNEL_ID)
                    : new Notification.Builder(context);
            Notification.Action action = new Notification.Action.Builder(
                    null, "显示悬浮球", actionIntent(context, ACTION_SHOW_BALL)).build();
            builder.setSmallIcon(R.drawable.ic_notification_ball)
                    .setContentTitle("Amace 悬浮球已隐藏")
                    .setContentText("点「显示悬浮球」在目标应用中恢复悬浮球")
                    .setContentIntent(openAppIntent(context))
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .setShowWhen(false)
                    .addAction(action);
            if (Build.VERSION.SDK_INT >= 21) builder.setColor(0xFF07C160);
            nm.notify(NOTIFICATION_ID, builder.build());
        } catch (Throwable ignored) {
        }
    }

    /** 悬浮球已恢复显示：撤掉通知。 */
    public static void cancel(Context context) {
        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFICATION_ID);
        } catch (Throwable ignored) {
        }
    }

    public static void setHidden(Context context, boolean hidden) {
        if (hidden) showHidden(context);
        else cancel(context);
    }
}
