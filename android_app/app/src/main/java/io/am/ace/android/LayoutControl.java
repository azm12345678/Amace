package io.am.ace.android;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Rect;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

/**
 * Small floating Amace button shown inside scoped apps.
 *
 * <p>It is deliberately NOT a system overlay: it lives inside the target app's
 * decor view, so it cannot desync from the app or leave a ghost bubble.</p>
 *
 * <ul>
 *   <li>drag — move it anywhere inside the app window</li>
 *   <li>tap — open the layout editor (布局隐藏 / 布局移除 / 布局关闭)</li>
 *   <li>long press — toggle the layout purifier on/off</li>
 * </ul>
 */
public final class LayoutControl {

    private static final int ACCENT = 0xFF07C160;
    private static final int BG = 0xF7FFFFFF;
    private static final String BALL_FILE = "amace_ball.json";
    private static final int BUTTON_DP = 34;
    private static final int ICON_DP = 16;
    private static final String POS_PREFS = "amace_float";
    private static final String KEY_X = "x";
    private static final String KEY_Y = "y";

    private static View current;
    private static Activity currentActivity;
    private static String currentPkg;
    private static android.os.FileObserver ballObserver;
    private static Activity observerActivity;

    private LayoutControl() {
    }

    public static void showIfNeeded(Activity activity, String pkg) {
        if (activity == null || activity.isFinishing()) return;
        if (CaptureOverlay.active()) return;
        if (!ballAllowed(activity)) {
            detach();
            return;
        }
        if (current != null && currentActivity == activity) return;
        detach();

        try {
            FrameLayout button = new FrameLayout(activity);
            button.setElevation(dp(activity, 10));

            ImageView icon = new ImageView(activity);
            icon.setImageBitmap(AppIcon.foreground(dp(activity, ICON_DP)));
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            button.addView(icon, new FrameLayout.LayoutParams(
                    dp(activity, ICON_DP), dp(activity, ICON_DP), Gravity.CENTER));

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(BG);
            bg.setStroke(dp(activity, 1.5f), 0x22000000);
            button.setBackground(bg);

            final float[] downRaw = new float[2];
            final float[] startPos = new float[2];
            final boolean[] moved = {false};
            final long[] downTime = {0};

            button.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downRaw[0] = event.getRawX();
                            downRaw[1] = event.getRawY();
                            startPos[0] = v.getX();
                            startPos[1] = v.getY();
                            moved[0] = false;
                            downTime[0] = System.currentTimeMillis();
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            float dx = event.getRawX() - downRaw[0];
                            float dy = event.getRawY() - downRaw[1];
                            if (Math.abs(dx) > dp(activity, 4)
                                    || Math.abs(dy) > dp(activity, 4)) {
                                moved[0] = true;
                            }
                            v.setX(clampX(activity, v, startPos[0] + dx));
                            v.setY(clampY(activity, v, startPos[1] + dy));
                            return true;
                        case MotionEvent.ACTION_UP:
                            if (moved[0]) {
                                savePosition(activity, v.getX(), v.getY());
                            } else {
                                long held = System.currentTimeMillis() - downTime[0];
                                if (held >= ViewConfiguration.getLongPressTimeout()) {
                                    togglePurifier(activity);
                                } else {
                                    openEditor(activity, pkg);
                                }
                            }
                            return true;
                        default:
                            return true;
                    }
                }
            });

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    dp(activity, BUTTON_DP), dp(activity, BUTTON_DP),
                    Gravity.TOP | Gravity.START);
            ViewGroup decor = LayoutRuleEngine.topWindow(activity);
            if (decor == null) decor = (ViewGroup) activity.getWindow().getDecorView();
            decor.addView(button, lp);
            // Keep clear of the right-edge system back-gesture zone.
            button.setX(clampX(activity, button,
                    activity.getResources().getDisplayMetrics().widthPixels
                            - dp(activity, BUTTON_DP) - dp(activity, 20)));
            button.setY(clampY(activity, button, Math.max(dp(activity, 96),
                    activity.getResources().getDisplayMetrics().heightPixels * 52 / 100)));
            try {
                SharedPreferences sp = activity.getSharedPreferences(POS_PREFS, Context.MODE_PRIVATE);
                float savedX = sp.getFloat(KEY_X, Float.NaN);
                float savedY = sp.getFloat(KEY_Y, Float.NaN);
                if (!Float.isNaN(savedX) && !Float.isNaN(savedY)) {
                    button.setX(clampX(activity, button, savedX));
                    button.setY(clampY(activity, button, savedY));
                }
            } catch (Throwable ignored) {
            }

            excludeGestures(button);
            current = button;
            currentActivity = activity;
            currentPkg = pkg;
            // Apps often add transparent touch layers above the decor after
            // navigation; keep bringing our button back to the front so taps
            // keep working.
            button.post(new Runnable() {
                @Override
                public void run() {
                    View v = current;
                    if (v != null && v.isAttachedToWindow()) {
                        v.bringToFront();
                        v.postDelayed(this, 1200L);
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 弹窗出现/关闭时把悬浮球搬到顶层窗口，保证球在弹窗之上。 */
    static void moveTo(ViewGroup parent) {
        View v = current;
        if (v == null || parent == null || currentActivity == null) return;
        try {
            if (v.getParent() == parent) return;
            float x = v.getX();
            float y = v.getY();
            android.view.ViewParent old = v.getParent();
            if (old instanceof ViewGroup) ((ViewGroup) old).removeView(v);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    dp(currentActivity, BUTTON_DP), dp(currentActivity, BUTTON_DP),
                    Gravity.TOP | Gravity.START);
            parent.addView(v, lp);
            v.setX(clampX(currentActivity, v, x));
            v.setY(clampY(currentActivity, v, y));
            v.bringToFront();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Open the layout editor. The floating button itself stays mounted (the
     * editor's own ball sits on top of it), so it is still there after closing.
     */
    private static void openEditor(final Activity activity, final String pkg) {
        final View button = current;
        final float startX = button != null ? button.getX() : Float.NaN;
        final float startY = button != null ? button.getY() : Float.NaN;
        if (button != null) button.setVisibility(View.INVISIBLE);
        CaptureOverlay.show(activity, pkg, startX, startY, new Runnable() {
            @Override
            public void run() {
                if (button != null && button.isAttachedToWindow()) {
                    // Keep the button where the user dragged the editor ball.
                    float[] pos = CaptureOverlay.lastBallPosition();
                    if (pos.length == 2 && !Float.isNaN(pos[0]) && !Float.isNaN(pos[1])) {
                        button.setX(clampX(activity, button, pos[0]));
                        button.setY(clampY(activity, button, pos[1]));
                        savePosition(activity, button.getX(), button.getY());
                    }
                    button.setVisibility(View.VISIBLE);
                } else {
                    // Activity was recreated while editing: re-create the button.
                    detach();
                    showIfNeeded(activity, pkg);
                }
            }
        });
    }

    private static void savePosition(Context context, float x, float y) {
        try {
            SharedPreferences sp = context.getSharedPreferences(POS_PREFS, Context.MODE_PRIVATE);
            sp.edit().putFloat(KEY_X, x).putFloat(KEY_Y, y).apply();
        } catch (Throwable ignored) {
        }
    }

    private static void togglePurifier(Activity activity) {
        try {
            boolean next = !LayoutRuleEngine.isRulesEnabled();
            LayoutRuleEngine.setRulesEnabled(activity, next);
            Toast.makeText(activity,
                    next ? "布局精简已开启" : "布局精简已关闭（悬浮图标保留）",
                    Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    /** Keep the system back-gesture area from stealing drags near the edge. */
    private static void excludeGestures(final View view) {
        if (Build.VERSION.SDK_INT < 29) return;
        view.post(new Runnable() {
            @Override
            public void run() {
                try {
                    view.setSystemGestureExclusionRects(java.util.Collections.singletonList(
                            new Rect(0, 0, Math.max(1, view.getWidth()),
                                    Math.max(1, view.getHeight()))));
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static float clampX(Activity activity, View v, float x) {
        int width = activity.getResources().getDisplayMetrics().widthPixels;
        float max = width - v.getWidth() - dp(activity, 6);
        return Math.max(dp(activity, 6), Math.min(max, x));
    }

    private static float clampY(Activity activity, View v, float y) {
        int height = activity.getResources().getDisplayMetrics().heightPixels;
        float max = height - v.getHeight() - dp(activity, 24);
        return Math.max(dp(activity, 64), Math.min(max, y));
    }

    /** 悬浮球显隐：读取目标 App 自己的 files/amace_ball.json（缺省显示）。 */
    private static boolean ballAllowed(Activity activity) {
        try {
            java.io.File file = new java.io.File(activity.getFilesDir(), BALL_FILE);
            if (!file.exists() || file.length() == 0) return true;
            String text = new String(java.nio.file.Files.readAllBytes(file.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            if (!text.startsWith("{")) return true;
            return new org.json.JSONObject(text).optBoolean("show", true);
        } catch (Throwable t) {
            return true;
        }
    }

    /** 在目标 App 内隐藏悬浮球（写入自己的 files，无需 Root）。 */
    public static void hideBall(Activity activity) {
        try {
            java.io.File file = new java.io.File(activity.getFilesDir(), BALL_FILE);
            java.io.FileOutputStream out = new java.io.FileOutputStream(file);
            out.write("{\"show\":false}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.close();
        } catch (Throwable ignored) {
        }
        detach();
        // 通知 Amace 主程序：在通知栏显示「显示悬浮球」开关。
        try {
            android.content.Intent intent = new android.content.Intent(
                    BallNotifier.ACTION_BALL_STATE);
            intent.setClassName(ConfigProvider.PACKAGE,
                    ConfigProvider.PACKAGE + ".BallStateReceiver");
            intent.putExtra("show", false);
            activity.sendBroadcast(intent);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 观察目标 App 的 files/amace_ball.json：通知栏「显示悬浮球」写回 show=true 后，
     * 即使当前 Activity 没有重新 onResume（下拉状态栏不会暂停页面），悬浮球也会立即恢复。
     */
    public static void watchBallFile(final Activity activity) {
        if (activity == null) return;
        if (ballObserver != null && observerActivity == activity) return;
        stopBallObserver();
        try {
            final java.io.File dir = activity.getFilesDir();
            ballObserver = new android.os.FileObserver(dir.getAbsolutePath(),
                    android.os.FileObserver.CLOSE_WRITE
                            | android.os.FileObserver.MOVED_TO
                            | android.os.FileObserver.CREATE
                            | android.os.FileObserver.DELETE
                            | android.os.FileObserver.ATTRIB) {
                @Override
                public void onEvent(int event, String path) {
                    if (path != null && !BALL_FILE.equals(path)) return;
                    final Activity a = observerActivity;
                    if (a == null) return;
                    a.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                if (a.isFinishing()) return;
                                if (ballAllowed(a)) {
                                    if (current == null || currentActivity != a) {
                                        currentActivity = a;
                                        currentPkg = a.getPackageName();
                                        showIfNeeded(a, currentPkg);
                                    }
                                } else if (current != null) {
                                    detach();
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            };
            ballObserver.startWatching();
            observerActivity = activity;
        } catch (Throwable ignored) {
            ballObserver = null;
            observerActivity = null;
        }
    }

    static void stopBallObserver() {
        try {
            if (ballObserver != null) ballObserver.stopWatching();
        } catch (Throwable ignored) {
        }
        ballObserver = null;
        observerActivity = null;
    }

    /** Activity 暂停：移除悬浮球并停止观察（下次 onResume 会重新注册）。 */
    public static void onActivityPaused() {
        stopBallObserver();
        detach();
    }

    /** 供采集器跳过悬浮球自身，不再依赖可被扫描的 View tag。 */
    public static boolean isControlView(View v) {
        return v != null && v == current;
    }

    public static void detach() {
        View view = current;
        current = null;
        currentActivity = null;
        currentPkg = null;
        if (view != null) {
            try {
                ViewGroup parent = (ViewGroup) view.getParent();
                if (parent != null) parent.removeView(view);
            } catch (Throwable ignored) {
            }
        }
    }

    private static int dp(Activity activity, float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
