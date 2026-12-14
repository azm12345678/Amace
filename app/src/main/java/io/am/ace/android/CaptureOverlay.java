package io.am.ace.android;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.View.OnTouchListener;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Full-screen capture overlay injected into the target app's decor view.
 *
 * <p>Implemented with plain Android views because it must live inside the
 * target process and see that process's real view tree. The Amace control
 * panel remains Rust.</p>
 */
public final class CaptureOverlay {

    private static final int ACCENT = 0xFF07C160;
    private static final int BG = 0xF7FFFFFF;
    private static final int RED = 0xFFFA5151;
    private static final int AMBER = 0xFFD97706;

    private static CaptureRoot current;
    private static Runnable onClose;
    private static float lastBallX = Float.NaN;
    private static float lastBallY = Float.NaN;

    private CaptureOverlay() {
    }

    /** Last position of the editor's floating ball (NaN when never moved). */
    public static float[] lastBallPosition() {
        return new float[]{lastBallX, lastBallY};
    }

    /** True while the layout editor overlay is on screen. */
    public static boolean active() {
        return current != null;
    }

    public static void show(Activity activity, String pkg) {
        show(activity, pkg, Float.NaN, Float.NaN, null);
    }

    public static void show(Activity activity, String pkg, Runnable closeCallback) {
        show(activity, pkg, Float.NaN, Float.NaN, closeCallback);
    }

    /** @param ballX/ballY where the floating ball should start (NaN = default) */
    public static void show(Activity activity, String pkg, float ballX, float ballY,
                            Runnable closeCallback) {
        if (activity == null || activity.isFinishing()) return;
        if (current != null) return;
        onClose = closeCallback;
        try {
            ViewGroup decor = LayoutRuleEngine.topWindow(activity);
            if (decor == null) decor = (ViewGroup) activity.getWindow().getDecorView();
            CaptureRoot root = new CaptureRoot(activity, pkg, ballX, ballY);
            decor.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            root.setElevation(24 * root.getResources().getDisplayMetrics().density);
            current = root;
            root.postRefresh();
        } catch (Throwable t) {
            current = null;
            Toast.makeText(activity, "无法打开布局捕获: " + t.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    public static void dismiss() {
        CaptureRoot root = current;
        current = null;
        if (root != null) {
            try {
                root.finish();
            } catch (Throwable ignored) {
            }
        }
        Runnable callback = onClose;
        onClose = null;
        if (callback != null) {
            try {
                callback.run();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Remove the overlay but keep capture mode armed for the next Activity. */
    public static void detach() {
        CaptureRoot root = current;
        current = null;
        if (root != null) {
            try {
                root.removeFromParent();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 弹窗出现/关闭时把整层捕获界面搬到顶层窗口，保证悬浮球在弹窗之上。 */
    public static void moveTo(ViewGroup parent) {
        CaptureRoot root = current;
        if (root == null || parent == null) return;
        try {
            if (root.getParent() == parent) return;
            ViewParent old = root.getParent();
            if (old instanceof ViewGroup) ((ViewGroup) old).removeView(root);
            parent.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            root.setElevation(24 * root.getResources().getDisplayMetrics().density);
            root.bringToFront();
            root.requestLayout();
            root.postRefresh();
        } catch (Throwable ignored) {
        }
    }

    /** Latest accessibility tree snapshot received from the Amace process. */
    private static volatile String remoteTreeJson;

    private static final class CaptureRoot extends FrameLayout {
        private final Activity activity;
        private final String pkg;
        private final CaptureView captureView;
        private final TextView hint;
        private final android.widget.ImageView ball;
        private final LinearLayout closeChip;
        private final ScrollView panelScroll;
        private final LinearLayout panel;
        private Candidate selected;
        private final TextView undo;
        private String lastRuleId;
        private io.am.ace.android.parser.SlimNode lastSlimNode;
        private final List<Candidate> scope = new ArrayList<>();
        private int scopeIndex = -1;
        private boolean treeMode = true;
        private float ballDownRawX;
        private float ballDownRawY;
        private float ballStartX;
        private float ballStartY;
        private boolean ballMoved;
        private long lastTreeRequest;

        /** 让 Amace 进程按需生成一次语义快照（显式广播，不需要 root）。 */
        private void requestTree() {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - lastTreeRequest < 800) return;
            lastTreeRequest = now;
            try {
                android.content.Intent intent = new android.content.Intent(
                        A11ySnapshotReceiver.ACTION);
                intent.setClassName(ConfigProvider.PACKAGE,
                        ConfigProvider.PACKAGE + ".A11ySnapshotReceiver");
                intent.putExtra(A11ySnapshotReceiver.EXTRA_PACKAGE, pkg);
                activity.sendBroadcast(intent);
            } catch (Throwable ignored) {
            }
        }

        CaptureRoot(Activity activity, String pkg, float startX, float startY) {
            super(activity);
            this.activity = activity;
            this.pkg = pkg;
            setBackgroundColor(Color.TRANSPARENT);
            captureView = new CaptureView(activity);
            addView(captureView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            hint = new TextView(activity);
            hint.setText("点按页面控件查看布局");
            hint.setTextColor(0xFFC9D2DA);
            hint.setTextSize(10f);
            hint.setPadding(dp(10), dp(6), dp(10), dp(6));
            GradientDrawable hintBg = new GradientDrawable();
            hintBg.setColor(0xCC000000);
            hintBg.setCornerRadius(dp(18));
            hintBg.setStroke(dp(1), 0x33FFFFFF);
            hint.setBackground(hintBg);
            FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            hintLp.topMargin = dp(54);
            addView(hint, hintLp);

            undo = new TextView(activity);
            undo.setText("撤销");
            undo.setTextColor(0xFFFFFFFF);
            undo.setTextSize(9);
            undo.setTypeface(Typeface.DEFAULT_BOLD);
            undo.setGravity(Gravity.CENTER);
            GradientDrawable undoBg = new GradientDrawable();
            undoBg.setColor(ACCENT);
            undoBg.setCornerRadius(dp(11));
            undo.setBackground(undoBg);
            undo.setPadding(dp(12), dp(4), dp(12), dp(4));
            undo.setVisibility(View.GONE);
            FrameLayout.LayoutParams undoLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            undoLp.topMargin = dp(88);
            addView(undo, undoLp);
            undo.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    String id = lastRuleId;
                    lastRuleId = null;
                    undo.setVisibility(View.GONE);
                    boolean ok = id != null && !id.isEmpty()
                            && RuleStore.deleteRule(activity, id);
                    if (lastSlimNode != null) {
                        try {
                            io.am.ace.android.parser.SlimHideDispatcher
                                    .restoreNode(lastSlimNode);
                        } catch (Throwable ignored) {
                        }
                        lastSlimNode = null;
                    }
                    hint.setText(ok ? "已撤销 · 重新打开页面即可恢复"
                            : "撤销失败（规则不存在）");
                    hint.setTextColor(ok ? ACCENT : RED);
                }
            });

            // Compact liquid-glass panel, bottom anchored, scrollable.
            panel = new LinearLayout(activity);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(10), dp(8), dp(10), dp(10));
            panel.setBackground(glassBackground());
            panel.setClipToOutline(true);
            panelScroll = new ScrollView(activity);
            panelScroll.addView(panel, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            panelScroll.setBackground(glassBackground());
            panelScroll.setClipToOutline(true);
            panelScroll.setElevation(dp(10));
            panelScroll.setVisibility(View.GONE);
            FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            panelLp.leftMargin = dp(8);
            panelLp.rightMargin = dp(8);
            panelLp.bottomMargin = dp(10);
            addView(panelScroll, panelLp);

            // Single-item menu: 布局关闭.
            closeChip = new LinearLayout(activity);
            closeChip.setPadding(dp(3), dp(3), dp(3), dp(3));
            GradientDrawable chipBg = new GradientDrawable();
            chipBg.setColor(0xCC000000);
            chipBg.setCornerRadius(dp(18));
            chipBg.setStroke(dp(1), 0x33FFFFFF);
            closeChip.setBackground(chipBg);
            closeChip.setVisibility(View.GONE);
            TextView close = makeChip("布局关闭", 0xFFFFFFFF);
            close.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    dismiss();
                }
            });
            closeChip.addView(close, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)));
            // 隐藏悬浮球：和「布局关闭」同一个菜单（点开悬浮球后出现）。
            TextView hideBallChip = makeChip("隐藏悬浮球", 0xFFFFFFFF);
            hideBallChip.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    LayoutControl.hideBall(activity);
                    dismiss();
                }
            });
            LinearLayout.LayoutParams hideBallLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(28));
            hideBallLp.leftMargin = dp(2);
            closeChip.addView(hideBallChip, hideBallLp);
            FrameLayout.LayoutParams chipLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START);
            addView(closeChip, chipLp);

            ball = new android.widget.ImageView(activity);
            ball.setImageBitmap(AppIcon.foreground(dp(16)));
            ball.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            GradientDrawable ballBg = new GradientDrawable();
            ballBg.setShape(GradientDrawable.OVAL);
            ballBg.setColor(0xF7FFFFFF);
            ballBg.setStroke(Math.round(1.5f * getResources().getDisplayMetrics().density), 0x22000000);
            ball.setBackground(ballBg);
            ball.setElevation(dp(10));
            FrameLayout.LayoutParams ballLp = new FrameLayout.LayoutParams(
                    dp(34), dp(34), Gravity.TOP | Gravity.START);
            addView(ball, ballLp);
            if (Float.isNaN(startX) || Float.isNaN(startY)) {
                ball.setX(Math.max(dp(16),
                        getResources().getDisplayMetrics().widthPixels - dp(120)));
                ball.setY(Math.max(dp(120),
                        getResources().getDisplayMetrics().heightPixels * 55 / 100));
            } else {
                ball.setX(startX);
                ball.setY(startY);
            }

            if (android.os.Build.VERSION.SDK_INT >= 29) {
                ball.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            ball.setSystemGestureExclusionRects(
                                    java.util.Collections.singletonList(new Rect(
                                            0, 0,
                                            Math.max(1, ball.getWidth()),
                                            Math.max(1, ball.getHeight()))));
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
            ball.setOnTouchListener(new OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            ballDownRawX = event.getRawX();
                            ballDownRawY = event.getRawY();
                            ballStartX = ball.getX();
                            ballStartY = ball.getY();
                            ballMoved = false;
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            float dx = event.getRawX() - ballDownRawX;
                            float dy = event.getRawY() - ballDownRawY;
                            if (Math.abs(dx) > dp(4) || Math.abs(dy) > dp(4)) {
                                ballMoved = true;
                                closeChip.setVisibility(View.GONE);
                            }
                            ball.setX(clampX(ballStartX + dx));
                            ball.setY(clampY(ballStartY + dy));
                            if (panelScroll.getVisibility() == View.VISIBLE) {
                                // 查看器跟随悬浮球拖动（取消正在进行的弹出动画）。
                                try {
                                    panelScroll.animate().cancel();
                                    panelScroll.setAlpha(1f);
                                    panelScroll.setScaleX(1f);
                                    panelScroll.setScaleY(1f);
                                    layoutPanelNearBall();
                                } catch (Throwable ignored) {
                                }
                            }
                            return true;
                        case MotionEvent.ACTION_UP:
                            if (!ballMoved) toggleCloseChip();
                            return true;
                        default:
                            return true;
                    }
                }
            });

            captureView.setOnSelectListener(new CaptureView.OnSelectListener() {
                @Override
                public void onSelect(Candidate candidate) {
                    if (candidate == null) {
                        // Refresh cycles clear the selection; never close panels here.
                        selected = null;
                        return;
                    }
                    selected = candidate;
                    captureView.selected = candidate;
                    captureView.invalidate();
                    undo.setVisibility(View.GONE);
                    try {
                        // 移除候选列表页：点按控件直接进入「布局查看器」。
                        scope.clear();
                        scopeIndex = -1;
                        showInspector();
                    } catch (Throwable t) {
                        Toast.makeText(activity, "布局面板错误: " + t,
                                Toast.LENGTH_LONG).show();
                    }
                }
            });
        }

        // ---------------- glass helpers ----------------
        private GradientDrawable glassBackground() {
            GradientDrawable bg = new GradientDrawable();
            // 黑色底 + 保持约 50% 透明度（半透明黑），透出下方页面。
            bg.setColor(0x80000000);
            bg.setCornerRadius(dp(30));
            bg.setStroke(dp(1), 0x33FFFFFF);
            return bg;
        }

        private TextView makeChip(String text, int color) {
            TextView v = new TextView(activity);
            v.setText(text);
            v.setTextColor(color);
            v.setTextSize(10);
            v.setGravity(Gravity.CENTER);
            v.setTypeface(Typeface.DEFAULT_BOLD);
            v.setPadding(dp(10), 0, dp(10), 0);
            return v;
        }

        private TextView label(String text, int color, float size, boolean bold) {
            TextView v = new TextView(activity);
            v.setText(text);
            v.setTextColor(color);
            v.setTextSize(size);
            if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
            v.setPadding(0, dp(1), 0, dp(1));
            return v;
        }

        private View divider() {
            View v = new View(activity);
            v.setBackgroundColor(0x1F07C160);
            v.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
            return v;
        }

        private LinearLayout actionRow() {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            return row;
        }

        private TextView actionButton(String text, int color, boolean filled) {
            final TextView b = new TextView(activity);
            b.setText(text);
            b.setTextColor(filled ? 0xFFFFFFFF : 0xFF1B1F23);
            b.setTextSize(9.5f);
            b.setGravity(Gravity.CENTER);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            final GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(13));
            if (filled) {
                bg.setColor(ACCENT);
            } else {
                bg.setColor(0xFFF1F4F6);
                bg.setStroke(dp(1), 0x14000000);
            }
            b.setBackground(bg);
            b.setOnTouchListener(new OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        b.setAlpha(.55f);
                    } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                            || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                        b.setAlpha(1f);
                    }
                    return false;
                }
            });
            return b;
        }

        private LinearLayout.LayoutParams weightParams(int marginDp) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, dp(30), 1f);
            lp.setMargins(dp(marginDp), 0, dp(marginDp), 0);
            return lp;
        }

        // ---------------- candidate list ----------------
        private void showCandidateList(Candidate at) {
            closeChip.setVisibility(View.GONE);
            scope.clear();
            scopeIndex = -1;
            float tx = captureView.lastTapX();
            float ty = captureView.lastTapY();
            if (Float.isNaN(tx) || Float.isNaN(ty)) {
                tx = at == null ? getWidth() / 2f : at.rect.centerX();
                ty = at == null ? getHeight() / 2f : at.rect.centerY();
            }
            for (Candidate c : captureView.activeCandidatesForList()) {
                if (c.rect.contains((int) tx, (int) ty)) {
                    scope.add(c);
                }
            }
            if (scope.isEmpty() && at != null) scope.add(at);
            // Give every child of the hit container its own row so a
            // monolithic bar (search box etc.) can be drilled into.
            if (at != null) {
                Rect outer = at.rect;
                for (Candidate c : captureView.activeCandidatesForList()) {
                    if (scope.contains(c)) continue;
                    if (c.rect.width() >= outer.width()
                            && c.rect.height() >= outer.height()) continue;
                    if (outer.contains(c.rect)) scope.add(c);
                }
            }
            // Small area first, like the reference list.
            java.util.Collections.sort(scope, new java.util.Comparator<Candidate>() {
                @Override
                public int compare(Candidate a, Candidate b) {
                    long aa = (long) a.rect.width() * a.rect.height();
                    long bb = (long) b.rect.width() * b.rect.height();
                    return aa == bb ? 0 : (aa < bb ? -1 : 1);
                }
            });
            // Only keep one entry per distinct widget (class + id + size), so
            // repeated list items don't flood the list with identical rows.
            java.util.LinkedHashMap<String, Candidate> unique = new java.util.LinkedHashMap<>();
            for (Candidate c : scope) {
                String key = simpleClass(c) + "|" + resourceId(c) + "|"
                        + c.rect.width() + "x" + c.rect.height();
                if (!unique.containsKey(key)) unique.put(key, c);
            }
            scope.clear();
            scope.addAll(unique.values());
            if (scope.size() > 16) {
                scope.subList(16, scope.size()).clear();
            }
            panel.removeAllViews();
            addDragBar();
            panel.addView(label(scope.size() + " 个控件可选", 0xFFFFFFFF, 12, true));
            panel.addView(label("同一布局只显示一次 · 按面积排序", 0xFFA7B2BC, 9f, false));
            panel.addView(spacer(dp(4)));
            for (int i = 0; i < scope.size(); i++) {
                final int index = i;
                Candidate c = scope.get(i);
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setBackground(rowBackground(false));
                row.setPadding(dp(7), dp(4), dp(7), dp(4));
                TextView num = label(String.valueOf(i + 1), ACCENT, 10, true);
                num.setMinWidth(dp(16));
                row.addView(num);
                LinearLayout text = new LinearLayout(activity);
                text.setOrientation(LinearLayout.VERTICAL);
                row.addView(text, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                text.addView(label(candidateLabel(c), 0xFFFFFFFF, 10, false));
                String id = resourceId(c);
                String subtitle = simpleClass(c);
                if (!id.isEmpty()) subtitle = subtitle + " · " + id;
                text.addView(label(shorten(subtitle, 48), 0xFFA7B2BC, 8.5f, false));
                row.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        scopeIndex = index;
                        selected = scope.get(index);
                        captureView.selected = selected;
                        captureView.invalidate();
                        showInspector();
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, dp(1), 0, dp(1));
                panel.addView(row, lp);
            }
            LinearLayout actions = actionRow();
            TextView close = actionButton("布局关闭", ACCENT, true);
            close.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    dismiss();
                }
            });
            actions.addView(close, weightParams(0));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.setMargins(0, dp(6), 0, 0);
            panel.addView(actions, alp);
            showPanel(26);
        }

        private GradientDrawable rowBackground(boolean active) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(active ? 0x2E07C160 : 0x12000000);
            bg.setCornerRadius(dp(8));
            return bg;
        }

        private View spacer(int px) {
            View v = new View(activity);
            v.setLayoutParams(new LinearLayout.LayoutParams(1, px));
            return v;
        }

        // ---------------- inspector ----------------
        private void showInspector() {
            closeChip.setVisibility(View.GONE);
            Candidate c = selected;
            if (c == null) return;
            panel.removeAllViews();

            LinearLayout header = new LinearLayout(activity);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.addView(label("布局查看器", 0xFFFFFFFF, 11.5f, true),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView close = makeChip("✕", 0xFFFFFFFF);
            close.setPadding(dp(8), 0, dp(8), 0);
            close.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    closePanels();
                    hint.setText("点按页面控件查看布局");
                }
            });
            header.addView(close, new LinearLayout.LayoutParams(dp(24), dp(22)));
            panel.addView(header);
            panel.addView(label(activity.getClass().getName(), 0xFFC9D2DA, 8f, false));
            panel.addView(spacer(dp(3)));

            panel.addView(label(simpleClass(c), ACCENT, 11, true));
            String id = resourceId(c);
            panel.addView(label((id.isEmpty() ? "" : id + "  ") + boundsText(c),
                    0xFFA7B2BC, 8f, false));
            panel.addView(spacer(dp(4)));

            // 上一个 / 下一个：按屏幕从上到下、从左到右的顺序切换相邻布局。
            java.util.List<Candidate> cyc = cycleList();
            int selIdx = indexOfCandidate(cyc, selected);
            int total = cyc.size();
            LinearLayout pager = actionRow();
            TextView prev = actionButton("‹ 上一个", ACCENT, false);
            prev.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    stepSelection(-1);
                }
            });
            TextView next = actionButton("下一个 ›", ACCENT, false);
            next.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    stepSelection(1);
                }
            });
            TextView pageInfo = label((selIdx + 1) + " / " + total,
                    0xFFA7B2BC, 8.5f, false);
            pageInfo.setGravity(Gravity.CENTER);
            pager.addView(prev, weightParams(0));
            pager.addView(pageInfo, new LinearLayout.LayoutParams(dp(52), dp(30)));
            pager.addView(next, weightParams(0));
            panel.addView(pager);
            panel.addView(spacer(dp(5)));

            addTreeLines(c);
            panel.addView(spacer(dp(5)));

            LinearLayout actions = actionRow();
            TextView hide = actionButton("布局隐藏", ACCENT, true);
            hide.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    save("hide");
                }
            });
            TextView remove = actionButton("布局移除", ACCENT, false);
            remove.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    save("remove");
                }
            });
            TextView hideBallBtn = actionButton("隐藏悬浮球", ACCENT, false);
            hideBallBtn.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    LayoutControl.hideBall(activity);
                    CaptureOverlay.dismiss();
                }
            });
            actions.addView(hide, weightParams(0));
            actions.addView(remove, weightParams(1));
            actions.addView(hideBallBtn, weightParams(1));
            panel.addView(actions);
            panel.addView(spacer(dp(5)));
            addCallStack(c);
            panel.addView(spacer(dp(5)));
            addViewInfo(c);
            // 第二个页面（布局查看器）居中显示。
            showPanel(40, true);
        }

        /** 当前页面所有可查看控件：按视觉位置（上→下、左→右）排序，便于“相邻布局”切换。 */
        private java.util.List<Candidate> cycleList() {
            java.util.List<Candidate> list = new ArrayList<>(captureView.activeCandidates());
            java.util.Collections.sort(list, new java.util.Comparator<Candidate>() {
                @Override
                public int compare(Candidate a, Candidate b) {
                    int ta = a.rect.top / 60;
                    int tb = b.rect.top / 60;
                    if (ta != tb) return Integer.compare(ta, tb);
                    int la = a.rect.left;
                    int lb = b.rect.left;
                    if (la != lb) return Integer.compare(la, lb);
                    long aa = (long) a.rect.width() * a.rect.height();
                    long ab = (long) b.rect.width() * b.rect.height();
                    return Long.compare(aa, ab);
                }
            });
            return list;
        }

        private int indexOfCandidate(java.util.List<Candidate> list, Candidate cur) {
            if (cur == null) return 0;
            for (int i = 0; i < list.size(); i++) {
                Candidate x = list.get(i);
                if (x == cur) return i;
            }
            for (int i = 0; i < list.size(); i++) {
                Candidate x = list.get(i);
                if (x.rect.equals(cur.rect)) return i;
            }
            int best = 0;
            long bestArea = Long.MAX_VALUE;
            for (int i = 0; i < list.size(); i++) {
                Candidate x = list.get(i);
                if (x.rect.contains(cur.rect)) {
                    long area = (long) x.rect.width() * x.rect.height();
                    if (area < bestArea) {
                        bestArea = area;
                        best = i;
                    }
                }
            }
            return best;
        }

        private void stepSelection(int delta) {
            java.util.List<Candidate> list = cycleList();
            if (list.isEmpty()) return;
            int idx = indexOfCandidate(list, selected);
            int n = (idx + delta + list.size()) % list.size();
            Candidate nextC = list.get(n);
            selected = nextC;
            captureView.selected = nextC;
            captureView.invalidate();
            scopeIndex = -1;
            popNext = false;
            showInspector();
        }

        private String bars(int depth) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < depth; i++) sb.append("│  ");
            return sb.toString();
        }

        /** Linux-style structure tree (tree(1) connectors), tap a row to inspect it. */
        private void addTreeLines(Candidate c) {
            if (c.a11y) {
                panel.addView(label("结构（无障碍树）", 0xFFA7B2BC, 8f, true));
                panel.addView(label("· " + simpleClass(c), 0xFFFFFFFF, 8.5f, false));
                return;
            }
            panel.addView(label("结构", 0xFFA7B2BC, 8f, true));
            panel.addView(label(simpleClass(activity.getWindow().getDecorView()),
                    0xFFA7B2BC, 8.5f, false));
            java.util.List<View> chain = new ArrayList<>();
            ViewParent parent = c.view.getParent();
            while (parent instanceof View && chain.size() < 3) {
                chain.add(0, (View) parent);
                parent = ((View) parent).getParent();
            }
            for (int i = 0; i < chain.size(); i++) {
                boolean last = i == chain.size() - 1;
                addTreeRow(bars(i) + (last ? "└─ " : "├─ "), chain.get(i));
            }
            addTreeRow(bars(chain.size()) + "└─ ", c.view);
            if (c.view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) c.view;
                int count = Math.min(group.getChildCount(), 5);
                for (int i = 0; i < count; i++) {
                    boolean last = i == count - 1;
                    addTreeRow(bars(chain.size()) + "   " + (last ? "└─ " : "├─ "),
                            group.getChildAt(i));
                }
            }
        }

        private void addTreeRow(String prefix, final View target) {
            boolean active = target == (selected == null ? null : selected.view);
            TextView row = new TextView(activity);
            row.setText(prefix + simpleClass(target));
            row.setTypeface(Typeface.MONOSPACE, active ? Typeface.BOLD : Typeface.NORMAL);
            row.setTextSize(8.5f);
            row.setTextColor(active ? ACCENT : 0xFFFFFFFF);
            row.setPadding(0, dp(1), dp(4), dp(1));
            row.setBackgroundColor(active ? 0x1F07C160 : 0x00000000);
            row.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    Candidate found = captureView.candidateFor(target);
                    if (found != null) {
                        selected = found;
                        captureView.selected = found;
                        captureView.invalidate();
                        scopeIndex = scope.indexOf(found);
                        showInspector();
                    }
                }
            });
            panel.addView(row);
        }

        /** The current page's view call stack, shown just above the actions. */
        private LinearLayout glassBox() {
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(7), dp(5), dp(7), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x66000000);
            bg.setCornerRadius(dp(14));
            bg.setStroke(dp(1), 0x1FFFFFFF);
            box.setBackground(bg);
            return box;
        }

        /** 调用堆栈: the view chain from the Activity down to the picked control. */
        private void addCallStack(Candidate c) {
            LinearLayout box = glassBox();
            box.addView(label("调用堆栈", 0xFFC9D2DA, 8.5f, true));
            box.addView(label("at " + activity.getClass().getName(),
                    0xFFA7B2BC, 7.5f, false));
            if (!c.a11y) {
                java.util.List<View> chain = new ArrayList<>();
                View node = c.view;
                while (node != null) {
                    chain.add(0, node);
                    node = node.getParent() instanceof View ? (View) node.getParent() : null;
                }
                int from = Math.max(0, chain.size() - 6);
                for (int i = from; i < chain.size(); i++) {
                    View v = chain.get(i);
                    boolean current = i == chain.size() - 1;
                    String id = "";
                    try {
                        if (v.getId() != View.NO_ID) {
                            String name = activity.getResources().getResourceName(v.getId());
                            if (name != null && name.contains("/")) {
                                id = " #" + name.substring(name.indexOf('/') + 1);
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    TextView row = new TextView(activity);
                    row.setText("    at " + v.getClass().getName() + id);
                    row.setTypeface(Typeface.MONOSPACE, current ? Typeface.BOLD : Typeface.NORMAL);
                    row.setTextSize(7.5f);
                    row.setTextColor(current ? ACCENT : 0xFFC9D2DA);
                    row.setPadding(0, dp(1), 0, dp(1));
                    box.addView(row);
                }
            }
            panel.addView(box);
        }

        /** View 查看: class / size / id / listener / padding / margin … */
        private void addViewInfo(Candidate c) {
            LinearLayout box = glassBox();
            box.addView(label("View 查看", 0xFFC9D2DA, 8.5f, true));
            float density = getResources().getDisplayMetrics().density;
            if (c.a11y) {
                box.addView(infoRow("class", simpleClass(c)));
                String text = c.remote != null ? c.remote.optString("text", "") : "";
                String desc = c.remote != null ? c.remote.optString("desc", "") : "";
                if (!text.isEmpty()) box.addView(infoRow("text", shorten(text, 60)));
                if (!desc.isEmpty()) box.addView(infoRow("desc", shorten(desc, 60)));
                String id = resourceId(c);
                if (!id.isEmpty()) box.addView(infoRow("id", id));
                box.addView(infoRow("width", c.rect.width() + "px"));
                box.addView(infoRow("height", c.rect.height() + "px"));
                panel.addView(box);
                return;
            }
            View v = c.view;
            String id = resourceId(c);
            box.addView(infoRow("class", v.getClass().getName()));
            box.addView(infoRow("width", v.getWidth() + "px  ("
                    + Math.round(v.getWidth() / density) + "dp)"));
            box.addView(infoRow("height", v.getHeight() + "px  ("
                    + Math.round(v.getHeight() / density) + "dp)"));
            if (!id.isEmpty()) box.addView(infoRow("id", id));
            box.addView(infoRow("padding", v.getPaddingLeft() + " / "
                    + v.getPaddingTop() + " / " + v.getPaddingRight() + " / "
                    + v.getPaddingBottom()));
            if (v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mp =
                        (ViewGroup.MarginLayoutParams) v.getLayoutParams();
                box.addView(infoRow("margin", mp.leftMargin + " / " + mp.topMargin
                        + " / " + mp.rightMargin + " / " + mp.bottomMargin));
            }
            box.addView(infoRow("clickable", v.isClickable()
                    + " · focusable " + v.isFocusable()));
            box.addView(infoRow("visible", v.getVisibility() == View.VISIBLE
                    ? "VISIBLE" : "GONE/INVISIBLE"));
            if (v instanceof TextView) {
                CharSequence text = ((TextView) v).getText();
                if (text != null && text.length() > 0) {
                    box.addView(infoRow("text", shorten(text.toString(), 60)));
                }
            }
            panel.addView(box);
        }

        private View infoRow(String key, String value) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(1), 0, dp(1));
            row.addView(label(key, 0xFFA7B2BC, 7.5f, false),
                    new LinearLayout.LayoutParams(dp(34),
                            ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(label(value == null ? "" : value, 0xFFDCE3EA, 7.5f, false),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return row;
        }

        private View propertyLine(String key, String value) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(dp(3), dp(1), dp(3), dp(1));
            row.addView(label(key, 0xFFA7B2BC, 8.5f, false),
                    new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(label(value == null ? "" : value, 0xFFFFFFFF, 8.5f, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return row;
        }

        /** Compose nodes only have labels: show the text first, class second. */
        private String candidateLabel(Candidate c) {
            if (c.slim != null) {
                String text = c.slim.text == null ? "" : c.slim.text;
                if (!text.isEmpty()) return shorten(text, 42);
                return simpleClass(c);
            }
            if (c.remote != null) {
                String text = c.remote.optString("text", "");
                if (text.isEmpty()) text = c.remote.optString("desc", "");
                if (!text.isEmpty()) return shorten(text, 42);
            }
            return simpleClass(c);
        }

        private String simpleClass(Candidate c) {
            if (c.slim != null) {
                String cls = c.slim.className == null ? "" : c.slim.className;
                int dot = cls.lastIndexOf('.');
                return dot > 0 ? cls.substring(dot + 1) : (cls.isEmpty() ? "节点" : cls);
            }
            if (c.remote != null) {
                String cls = c.remote.optString("cls", "");
                if (!cls.isEmpty()) {
                    return cls.substring(cls.lastIndexOf('.') + 1);
                }
                return "Compose";
            }
            if (c.a11y) {
                if (c.node == null) return "a11y";
                return c.node.getClassName() == null ? "Compose"
                        : c.node.getClassName().toString();
            }
            return simpleClass(c.view);
        }

        private String simpleClass(View v) {
            String name = v.getClass().getName();
            int dot = name.lastIndexOf('.');
            if (dot >= 0) name = name.substring(dot + 1);
            int dollar = name.lastIndexOf('$');
            if (dollar >= 0) name = name.substring(dollar + 1);
            return name;
        }

        private String simpleActivity() {
            return activity.getClass().getName();
        }

        private String resourceId(Candidate c) {
            if (c.slim != null) return c.slim.nodeId == null ? "" : c.slim.nodeId;
            if (c.remote != null) return c.remote.optString("id", "");
            if (c.a11y || c.view == null) return "";
            try {
                if (c.view.getId() == View.NO_ID) return "";
                String name = activity.getResources().getResourceName(c.view.getId());
                return name == null ? "" : name;
            } catch (Throwable t) {
                return "";
            }
        }

        private String boundsText(Candidate c) {
            if (c == null || c.rect == null) return "";
            return c.rect.width() + "×" + c.rect.height()
                    + "  (" + c.rect.left + "," + c.rect.top + ")";
        }

        private int panelX = 0;
        private int panelY = 0;
        private int panelW = 0;
        private int panelH = 0;
        private boolean popNext = true;
        private int panelHeightPercent = 40;

        private void showPanel(int maxHeightPercent) {
            showPanel(maxHeightPercent, false);
        }

        private float ballCenterX() {
            return ball.getX() + (ball.getWidth() > 0 ? ball.getWidth() / 2f : dp(17));
        }

        private float ballCenterY() {
            return ball.getY() + (ball.getHeight() > 0 ? ball.getHeight() / 2f : dp(17));
        }

        /**
         * 查看器锚定在悬浮球旁边（球上方或下方空间够的一侧），水平跟随球并夹在屏幕内。
         * 球被拖动时实时调用它，实现“查看器跟着悬浮球走”。
         */
        private void layoutPanelNearBall() {
            int screenW = getResources().getDisplayMetrics().widthPixels;
            int screenH = getResources().getDisplayMetrics().heightPixels;
            int w = panelW > 0 ? panelW : Math.min(screenW - dp(72), dp(268));
            int h = panelH > 0 ? panelH : screenH * panelHeightPercent / 100;
            float bcx = ballCenterX();
            float bcy = ballCenterY();
            int gap = dp(22);
            int margin = dp(10);
            int y;
            if (bcy - gap - h >= margin) {
                y = (int) (bcy - gap - h);
            } else if (bcy + gap + h <= screenH - margin) {
                y = (int) (bcy + gap);
            } else {
                y = Math.max(margin, Math.min(screenH - h - margin, (int) (bcy - h / 2f)));
            }
            int x = (int) (bcx - w / 2f);
            x = Math.max(margin, Math.min(screenW - w - margin, x));
            panelX = x;
            panelY = y;
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    w, h, Gravity.TOP | Gravity.START);
            lp.leftMargin = x;
            lp.topMargin = y;
            panelScroll.setLayoutParams(lp);
            panelScroll.setTranslationX(0f);
            panelScroll.setTranslationY(0f);
        }

        /** centered=true 时使用锚定在球旁的查看器（跟随球移动）。 */
        private void showPanel(int maxHeightPercent, boolean centered) {
            panelScroll.setVisibility(View.VISIBLE);
            int screenW = getResources().getDisplayMetrics().widthPixels;
            int screenH = getResources().getDisplayMetrics().heightPixels;
            int max = screenH * maxHeightPercent / 100;
            if (centered) {
                // 更小更圆润的查看器（约 50% 透明黑底），锚定在悬浮球旁。
                int w = Math.min(screenW - dp(72), dp(268));
                panelW = w;
                panelH = max;
                panelHeightPercent = maxHeightPercent;
                layoutPanelNearBall();
                panelScroll.setPivotX(panelW / 2f);
                panelScroll.setPivotY(panelH / 2f);
                if (popNext) {
                    float dx = ballCenterX() - (panelX + panelW / 2f);
                    float dy = ballCenterY() - (panelY + panelH / 2f);
                    panelScroll.setScaleX(0.14f);
                    panelScroll.setScaleY(0.14f);
                    panelScroll.setAlpha(0f);
                    panelScroll.setTranslationX(dx);
                    panelScroll.setTranslationY(dy);
                    panelScroll.animate()
                            .translationX(0f).translationY(0f)
                            .scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(300L)
                            .setInterpolator(new android.view.animation.OvershootInterpolator(0.85f))
                            .start();
                } else {
                    panelScroll.animate().cancel();
                    panelScroll.setScaleX(1f);
                    panelScroll.setScaleY(1f);
                    panelScroll.setAlpha(1f);
                    panelScroll.setTranslationX(0f);
                    panelScroll.setTranslationY(0f);
                }
                popNext = true;
            } else {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, max,
                        Gravity.TOP | Gravity.START);
                lp.leftMargin = dp(8);
                lp.rightMargin = dp(8);
                panelScroll.setLayoutParams(lp);
                if (panelScroll.getX() == 0 && panelScroll.getY() == 0) {
                    panelScroll.setX(dp(8));
                    panelScroll.setY(getHeight() - max - dp(10));
                }
            }
            panelScroll.bringToFront();
            // 悬浮球保持在最上层：查看器打开时仍可拖动球，查看器跟随球移动。
            try {
                ball.bringToFront();
            } catch (Throwable ignored) {
            }
            panelScroll.post(new Runnable() {
                @Override
                public void run() {
                    panelScroll.scrollTo(0, 0);
                }
            });
        }

        /** Small grip row at the top of every panel; drag it to move the panel. */
        private void addDragBar() {
            TextView grip = new TextView(activity);
            grip.setText("⠿ 拖动面板");
            grip.setTextColor(0xFFA7B2BC);
            grip.setTextSize(8);
            grip.setGravity(Gravity.CENTER);
            grip.setPadding(0, dp(2), 0, dp(2));
            grip.setOnTouchListener(new OnTouchListener() {
                private float downRawX;
                private float downRawY;
                private float startAbsX;
                private float startAbsY;
                private float baseX;
                private float baseY;

                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downRawX = event.getRawX();
                            downRawY = event.getRawY();
                            baseX = panelScroll.getLeft();
                            baseY = panelScroll.getTop();
                            startAbsX = baseX + panelScroll.getX();
                            startAbsY = baseY + panelScroll.getY();
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            float nx = startAbsX + event.getRawX() - downRawX;
                            float ny = startAbsY + event.getRawY() - downRawY;
                            float maxX = getWidth() - panelScroll.getWidth() - dp(4);
                            float maxY = getHeight() - panelScroll.getHeight() - dp(4);
                            float cx = Math.max(dp(4), Math.min(maxX, nx));
                            float cy = Math.max(dp(4), Math.min(maxY, ny));
                            panelScroll.setX(cx - baseX);
                            panelScroll.setY(cy - baseY);
                            return true;
                        default:
                            return true;
                    }
                }
            });
            panel.addView(grip);
        }

        private void closePanels() {
            panelScroll.setVisibility(View.GONE);
            panel.removeAllViews();
            selected = null;
            captureView.selected = null;
            captureView.invalidate();
        }

        private void toggleCloseChip() {
            if (closeChip.getVisibility() == View.VISIBLE) {
                closeChip.setVisibility(View.GONE);
                return;
            }
            closeChip.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int w = closeChip.getMeasuredWidth();
            int h = closeChip.getMeasuredHeight();
            float x = ball.getX() - w - dp(6);
            if (x < dp(6)) x = ball.getX() + dp(34) + dp(6);
            float y = ball.getY() + dp(17) - h / 2f;
            closeChip.setX(Math.max(dp(6), Math.min(getWidth() - w - dp(6), x)));
            closeChip.setY(clampY(y));
            closeChip.setVisibility(View.VISIBLE);
        }

        private float clampX(float x) {
            float max = getWidth() - dp(34) - dp(12);
            return Math.max(dp(8), Math.min(max, x));
        }

        private float clampY(float y) {
            float min = dp(56);
            float max = getHeight() - dp(34) - dp(8);
            if (max < min) max = min;
            return Math.max(min, Math.min(max, y));
        }

        void postRefresh() {
            post(new Runnable() {
                @Override
                public void run() {
                    requestTree();
                    // 快照由 Amace 进程异步生成，稍后再读一次才能真正拿到节点。
                    postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            captureView.refreshCandidates();
                            captureView.invalidate();
                        }
                    }, 320L);
                    captureView.refreshCandidates();
                    int a11y = captureView.countAccessibilityNodes();
                    AmaceLog.log(AmaceLog.INFO, "Capture", null, null, null,
                            "view candidates=" + captureView.candidates.size()
                                    + " a11y nodes=" + a11y, null);
                    int count = captureView.activeCandidates().size();
                    hint.setText(count > 0
                            ? "点按页面控件查看布局 · " + count + " 个控件"
                            : "未识别到控件 · Compose/WebView 页面请开启无障碍");
                }
            });
            for (int i = 1; i <= 8; i++) {
                postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        bringToFront();
                        requestTree();
                        captureView.refreshCandidates();
                        captureView.invalidate();
                    }
                }, 700L * i);
            }
        }

        private View firstConcreteChild(View view, int depth) {
            if (depth > 3 || !(view instanceof ViewGroup)) return null;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.getWidth() > 0 && child.getHeight() > 0
                        && child.getVisibility() == View.VISIBLE) {
                    return child;
                }
                View deeper = firstConcreteChild(child, depth + 1);
                if (deeper != null) return deeper;
            }
            return null;
        }

        private String firstDescendantId(View view, int depth) {
            if (view == null || depth > 5) return "";
            if (view.getId() != View.NO_ID) {
                try {
                    String name = activity.getResources().getResourceName(view.getId());
                    if (name != null && name.contains(":")) {
                        return name;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    String found = firstDescendantId(group.getChildAt(i), depth + 1);
                    if (!found.isEmpty()) return found;
                }
            }
            return "";
        }

        private String firstDescendantText(View view, int depth) {
            if (view == null || depth > 6) return "";
            if (view instanceof TextView) {
                CharSequence value = ((TextView) view).getText();
                if (value != null && value.length() > 0) return value.toString();
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    String found = firstDescendantText(group.getChildAt(i), depth + 1);
                    if (!found.isEmpty()) return found;
                }
            }
            return "";
        }

        private String firstDescendantDesc(View view, int depth) {
            if (view == null || depth > 6) return "";
            CharSequence value = view.getContentDescription();
            if (value != null && value.length() > 0) return value.toString();
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    String found = firstDescendantDesc(group.getChildAt(i), depth + 1);
                    if (!found.isEmpty()) return found;
                }
            }
            return "";
        }

        private void save(String mode) {
            if (selected == null) return;
            if (selected.slim != null) {
                saveSlim(selected.slim, mode);
                return;
            }
            if (selected.a11y) {
                saveA11y(mode);
                return;
            }
            View view = selected.view;
            try {
                JSONObject rule = new JSONObject();
                rule.put("id", UUID.randomUUID().toString());
                rule.put("pkg", pkg);
                rule.put("activity", activity.getClass().getName());
                String id = "";
                try {
                    id = activity.getResources().getResourceName(view.getId());
                } catch (Throwable ignored) {
                }
                if (id == null) id = "";
                if (id.isEmpty()) {
                    id = firstDescendantId(view, 0);
                }
                rule.put("view_id", id);
                rule.put("class_name", view.getClass().getName());
                CharSequence text = view instanceof TextView ? ((TextView) view).getText() : null;
                String textValue = text == null ? "" : text.toString();
                if (textValue.isEmpty()) textValue = firstDescendantText(view, 0);
                rule.put("text", shorten(textValue, 120));
                CharSequence desc = view.getContentDescription();
                String descValue = desc == null ? "" : desc.toString();
                if (descValue.isEmpty()) descValue = firstDescendantDesc(view, 0);
                rule.put("desc", shorten(descValue, 80));
                rule.put("path", CaptureView.pathOf(activity.getWindow().getDecorView(), view));
                String path = rule.optString("path", "");
                if (path.isEmpty() || "0".equals(path)) {
                    // The picked node was the page root; use its first concrete
                    // child instead of refusing to save.
                    View concrete = firstConcreteChild(view, 0);
                    if (concrete == null || concrete == view) {
                        Toast.makeText(activity, "请选择更具体的控件，不能隐藏整页",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    view = concrete;
                    rule.put("view_id", firstDescendantId(view, 0));
                    rule.put("class_name", view.getClass().getName());
                    CharSequence t2 = view instanceof TextView
                            ? ((TextView) view).getText() : null;
                    rule.put("text", shorten(t2 == null ? "" : t2.toString(), 120));
                    rule.put("path", CaptureView.pathOf(
                            activity.getWindow().getDecorView(), view));
                }
                rule.put("mode", mode);
                rule.put("enabled", true);
                rule.put("created", System.currentTimeMillis());
                // 详情页需要：调用堆栈 / View 信息 / 布局 XML / DEX
                try {
                    org.json.JSONObject extras =
                            io.am.ace.android.parser.RuleExtras.build(activity, view);
                    rule.put("call_stack", extras.optString("call_stack", ""));
                    rule.put("view_info", extras.optString("view_info", ""));
                    rule.put("layout_xml", extras.optString("layout_xml", ""));
                    rule.put("dex_info", extras.optString("dex_info", ""));
                    rule.put("dex_map", extras.optString("dex_map", ""));
                    rule.put("apk", extras.optString("apk", ""));
                    rule.put("manifest", extras.optString("manifest", ""));
                    rule.put("intent", extras.optString("intent", ""));
                } catch (Throwable ignored) {
                }

                if (!RuleStore.saveRule(activity, rule)) {
                    String err = RuleStore.lastError();
                    HookLog.log("Capture", "规则保存失败: " + err);
                    Toast.makeText(activity, "保存失败: " + (err.isEmpty() ? "未知错误" : err),
                            Toast.LENGTH_LONG).show();
                    hint.setText("保存失败: " + (err.isEmpty() ? "未知错误" : err));
                    hint.setTextColor(RED);
                    return;
                }
                AmaceLog.log(AmaceLog.INFO, "Rule",
                        view.getClass().getName(),
                        rule.optString("view_id", ""),
                        rule.optString("id", ""),
                        "规则保存 · " + mode, null);
                lastRuleId = rule.optString("id", "");
                LayoutRuleEngine.logRuleHit(activity, rule,
                        rule.optString("class_name", ""),
                        rule.optString("view_id", ""));
                undo.setVisibility(View.VISIBLE);
                if ("remove".equals(mode)) {
                    ViewParent parent = view.getParent();
                    if (parent instanceof ViewGroup) {
                        ((ViewGroup) parent).removeView(view);
                    } else {
                        view.setVisibility(View.GONE);
                    }
                } else {
                    view.setVisibility(View.GONE);
                }
                Toast.makeText(activity,
                        "remove".equals(mode) ? "已保存并移除" : "已保存并隐藏",
                        Toast.LENGTH_SHORT).show();
                selected = null;
                captureView.selected = null;
                closePanels();
                hint.setText("已保存 · 继续点按页面控件");
                hint.setTextColor(ACCENT);
                captureView.refreshCandidates();
                captureView.invalidate();
            } catch (Throwable t) {
                Toast.makeText(activity, "保存失败: " + t.getMessage(),
                        Toast.LENGTH_SHORT).show();
            }
        }

        /** 实验解析器节点：规则带 source_type，隐藏交给对应解析器。 */
        private void saveSlim(io.am.ace.android.parser.SlimNode node, String mode) {
            try {
                JSONObject rule = new JSONObject();
                String id = UUID.randomUUID().toString();
                rule.put("id", id);
                rule.put("pkg", pkg);
                rule.put("activity", activity.getClass().getName());
                rule.put("view_id", node.nodeId == null ? "" : node.nodeId);
                rule.put("class_name", node.className == null ? "" : node.className);
                rule.put("text", shorten(node.text == null ? "" : node.text, 120));
                rule.put("desc", "");
                rule.put("path", "");
                rule.put("a11y", true);
                rule.put("source_type", node.sourceType);
                rule.put("bounds", node.bounds.left + "," + node.bounds.top + ","
                        + node.bounds.right + "," + node.bounds.bottom);
                boolean night = (activity.getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                        == android.content.res.Configuration.UI_MODE_NIGHT_YES;
                rule.put("color", night ? 0xFF17181A : 0xFFFFFFFF);
                rule.put("mode", mode);
                rule.put("enabled", true);
                rule.put("created", System.currentTimeMillis());
                try {
                    org.json.JSONObject extras =
                            io.am.ace.android.parser.RuleExtras.fromNode(
                                    activity, node.className == null ? "" : node.className,
                                    node.text == null ? "" : node.text,
                                    node.bounds.left, node.bounds.top,
                                    node.bounds.right, node.bounds.bottom);
                    rule.put("call_stack", extras.optString("call_stack", ""));
                    rule.put("view_info", extras.optString("view_info", ""));
                    rule.put("layout_xml", "");
                    rule.put("dex_info", "");
                    rule.put("dex_map", "");
                    rule.put("apk", extras.optString("apk", ""));
                    rule.put("manifest", extras.optString("manifest", ""));
                    rule.put("intent", extras.optString("intent", ""));
                } catch (Throwable ignored) {
                }
                if (!RuleStore.saveRule(activity, rule)) {
                    hint.setText("保存失败 · " + RuleStore.lastError());
                    hint.setTextColor(RED);
                    return;
                }
                io.am.ace.android.parser.SlimHideDispatcher.hideNode(node);
                LayoutRuleEngine.logRuleHit(activity, rule,
                        rule.optString("class_name", ""),
                        rule.optString("view_id", ""));
                lastRuleId = id;
                lastSlimNode = node;
                undo.setVisibility(View.VISIBLE);
                closePanels();
                hint.setText("已隐藏 · " + node.sourceType + " 节点");
                hint.setTextColor(ACCENT);
            } catch (Throwable t) {
                hint.setText("保存失败 · " + t.getMessage());
                hint.setTextColor(RED);
            }
        }

        private void saveA11y(String mode) {
            try {
                JSONObject remote = selected.remote;
                android.view.accessibility.AccessibilityNodeInfo node = selected.node;
                JSONObject rule = new JSONObject();
                rule.put("id", UUID.randomUUID().toString());
                rule.put("pkg", pkg);
                rule.put("activity", activity.getClass().getName());
                rule.put("view_id", remote == null ? "" : remote.optString("id", ""));
                rule.put("class_name", remote != null
                        ? remote.optString("cls", "")
                        : (node == null || node.getClassName() == null
                        ? "" : node.getClassName().toString()));
                rule.put("text", remote != null
                        ? shorten(remote.optString("text", ""), 120)
                        : (node == null || node.getText() == null
                        ? "" : shorten(node.getText().toString(), 120)));
                rule.put("desc", remote != null
                        ? shorten(remote.optString("desc", ""), 80)
                        : (node == null || node.getContentDescription() == null
                        ? "" : shorten(node.getContentDescription().toString(), 80)));
                rule.put("path", "");
                rule.put("a11y", true);
                rule.put("bounds", selected.rect.left + "," + selected.rect.top + ","
                        + selected.rect.right + "," + selected.rect.bottom);
                boolean night = (activity.getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                        == android.content.res.Configuration.UI_MODE_NIGHT_YES;
                rule.put("color", night ? 0xFF17181A : 0xFFFFFFFF);
                rule.put("mode", mode);
                rule.put("enabled", true);
                rule.put("created", System.currentTimeMillis());
                try {
                    org.json.JSONObject extras = io.am.ace.android.parser.RuleExtras.fromNode(
                            activity, rule.optString("class_name", ""),
                            rule.optString("text", ""),
                            selected.rect.left, selected.rect.top,
                            selected.rect.right, selected.rect.bottom);
                    rule.put("call_stack", extras.optString("call_stack", ""));
                    rule.put("view_info", extras.optString("view_info", ""));
                    rule.put("layout_xml", "");
                    rule.put("dex_info", "");
                    rule.put("dex_map", "");
                    rule.put("apk", extras.optString("apk", ""));
                    rule.put("manifest", extras.optString("manifest", ""));
                    rule.put("intent", extras.optString("intent", ""));
                } catch (Throwable ignored) {
                }

                if (!RuleStore.saveRule(activity, rule)) {
                    String err = RuleStore.lastError();
                    Toast.makeText(activity, "保存失败: " + (err.isEmpty() ? "未知错误" : err),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                LayoutRuleEngine.hideBySavedRule(activity, rule);
                LayoutRuleEngine.logRuleHit(activity, rule,
                        rule.optString("class_name", ""),
                        rule.optString("view_id", ""));
                lastRuleId = rule.optString("id", "");
                undo.setVisibility(View.VISIBLE);
                Toast.makeText(activity, "已保存并隐藏",
                        Toast.LENGTH_SHORT).show();
                selected = null;
                captureView.selected = null;
                closePanels();
                hint.setText("已保存 · 继续点按页面控件");
                hint.setTextColor(ACCENT);
                captureView.refreshCandidates();
                captureView.invalidate();
            } catch (Throwable t) {
                Toast.makeText(activity, "保存失败: " + t.getMessage(),
                        Toast.LENGTH_SHORT).show();
            }
        }

        void finish() {
            try {
                RuleStore.setCapture(activity, pkg, false);
            } catch (Throwable ignored) {
            }
            lastBallX = ball.getX();
            lastBallY = ball.getY();
            removeFromParent();
            current = null;
        }

        private void removeFromParent() {
            try {
                ViewParent parent = getParent();
                if (parent instanceof ViewGroup) {
                    ((ViewGroup) parent).removeView(this);
                }
            } catch (Throwable ignored) {
            }
        }

        private Button makeButton(String text, int color, boolean filled) {
            Button b = new Button(activity);
            b.setText(text);
            b.setTextSize(9);
            b.setTextColor(filled ? 0xFFFFFFFF : 0xFF1B1F23);
            b.setAllCaps(false);
            b.setTypeface(Typeface.DEFAULT_BOLD, filled ? Typeface.BOLD : Typeface.NORMAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(7));
            if (filled) {
                bg.setColor(ACCENT);
            } else {
                bg.setColor(0xFFF1F4F6);
                bg.setStroke(dp(1), 0x14000000);
            }
            b.setBackground(bg);
            b.setMinHeight(0);
            b.setMinWidth(0);
            b.setPadding(dp(4), 0, dp(4), 0);
            return b;
        }

        private LinearLayout.LayoutParams menuParams() {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(28));
            lp.setMargins(0, dp(1), 0, dp(1));
            return lp;
        }

        private int dp(int value) {
            return Math.round(value * getResources().getDisplayMetrics().density);
        }
    }

    private static final class Candidate {
        final View view;
        final android.view.accessibility.AccessibilityNodeInfo node;
        final Rect rect;
        final int depth;
        final boolean a11y;
        /** Non-null for nodes copied from the accessibility service process. */
        final JSONObject remote;
        /** Non-null when the candidate comes from an experimental parser pool. */
        final io.am.ace.android.parser.SlimNode slim;

        Candidate(io.am.ace.android.parser.SlimNode slim) {
            this.view = null;
            this.node = null;
            this.rect = slim.bounds == null ? new Rect() : new Rect(slim.bounds);
            this.depth = 0;
            this.a11y = true;
            this.remote = null;
            this.slim = slim;
        }

        Candidate(JSONObject remote, Rect rect, int depth) {
            this.view = null;
            this.node = null;
            this.rect = rect;
            this.depth = depth;
            this.a11y = true;
            this.remote = remote;
            this.slim = null;
        }

        Candidate(View view, Rect rect, int depth) {
            this.view = view;
            this.node = null;
            this.rect = rect;
            this.depth = depth;
            this.a11y = false;
            this.remote = null;
            this.slim = null;
        }

        Candidate(android.view.accessibility.AccessibilityNodeInfo node, Rect rect, int depth) {
            this.view = null;
            this.node = node;
            this.rect = rect;
            this.depth = depth;
            this.a11y = true;
            this.remote = null;
            this.slim = null;
        }
    }

    private static final class CaptureView extends View {
        private final Activity activity;
        private final List<Candidate> candidates = new ArrayList<>();
        private final List<Candidate> a11yCandidates = new ArrayList<>();
        private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint boxShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint selectedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private OnSelectListener listener;
        private Candidate selected;
        private float downX;
        private float downY;
        private float tapX = Float.NaN;
        private float tapY = Float.NaN;

        float lastTapX() {
            return tapX;
        }

        float lastTapY() {
            return tapY;
        }

        interface OnSelectListener {
            void onSelect(Candidate candidate);
        }

        CaptureView(Activity activity) {
            super(activity);
            this.activity = activity;
            setBackgroundColor(Color.TRANSPARENT);
            boxPaint.setStyle(Paint.Style.STROKE);
            boxPaint.setStrokeWidth(dp(1.1f));
            boxPaint.setColor(0xE612C56A);
            boxShadowPaint.setStyle(Paint.Style.STROKE);
            boxShadowPaint.setStrokeWidth(dp(2.4f));
            boxShadowPaint.setColor(0x40FFFFFF);
            selectedPaint.setStyle(Paint.Style.STROKE);
            selectedPaint.setStrokeWidth(dp(2f));
            selectedPaint.setColor(ACCENT);
            textPaint.setColor(0xFFFFFFFF);
            textPaint.setTextSize(dp(9.5f));
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        }

        void setOnSelectListener(OnSelectListener listener) {
            this.listener = listener;
        }

        java.util.List<Candidate> activeCandidatesForList() {
            return activeCandidates();
        }

        void refreshCandidates() {
            // Build into temporary lists and swap at the end: drawing used to
            // see a half-cleared list and fall back to the coarse accessibility
            // nodes, which is why the boxes looked less detailed than expected.
            java.util.List<Candidate> viewList = new ArrayList<>();
            java.util.List<Candidate> a11yList = new ArrayList<>();
            View decor = activity.getWindow().getDecorView();
            collect(decor, 0, viewList);
            collectAccessibility(decor, a11yList);
            collectParserNodes(a11yList);
            Candidate keep = selected;
            Rect keepRect = keep == null ? null : new Rect(keep.rect);
            synchronized (this) {
                candidates.clear();
                candidates.addAll(viewList);
                a11yCandidates.clear();
                a11yCandidates.addAll(a11yList);
            }
            // 刷新候选时保留已选中的框：选中高亮要一直亮着，不能每 700ms 被清掉。
            selected = keepRect == null ? null : findByRect(keepRect);
            if (selected == null && listener != null) listener.onSelect(null);
        }

        /** 按矩形找回刷新后的同一候选（布局对象会重建）。 */
        private Candidate findByRect(Rect want) {
            if (want == null) return null;
            Candidate best = null;
            long bestDelta = Long.MAX_VALUE;
            for (Candidate c : activeCandidates()) {
                long delta = Math.abs(c.rect.left - want.left)
                        + Math.abs(c.rect.top - want.top)
                        + Math.abs(c.rect.width() - want.width())
                        + Math.abs(c.rect.height() - want.height());
                if (delta < bestDelta) {
                    bestDelta = delta;
                    best = c;
                }
            }
            // 允许 8px 内的布局抖动，超出则认为原控件已消失。
            return bestDelta <= 8 ? best : null;
        }

        private List<Candidate> activeCandidates() {
            // Merge real View boxes with accessibility nodes whose bounds are
            // not already covered by a View: self-drawn pages (Compose, custom
            // canvases) then still get fine grained selectable boxes.
            java.util.List<Candidate> merged = new ArrayList<>(candidates);
            for (Candidate a : a11yCandidates) {
                boolean duplicate = false;
                for (Candidate v : candidates) {
                    if (Math.abs(v.rect.left - a.rect.left) < 3
                            && Math.abs(v.rect.top - a.rect.top) < 3
                            && Math.abs(v.rect.width() - a.rect.width()) < 3
                            && Math.abs(v.rect.height() - a.rect.height()) < 3) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) merged.add(a);
            }
            return merged;
        }

        /**
         * The accessibility service lives in the Amace process, so it writes a
         * JSON snapshot of the focused window; this overlay (running inside the
         * target app) reads it with root.
         */
        private String queryRemoteTree() {
            try {
                java.io.File file = new java.io.File(activity.getFilesDir(),
                        A11yTree.SHARED_FILE);
                if (!file.exists() || file.length() < 10) {
                    return null;
                }
                byte[] bytes = new byte[(int) file.length()];
                java.io.FileInputStream in = new java.io.FileInputStream(file);
                int read = 0;
                while (read < bytes.length) {
                    int chunk = in.read(bytes, read, bytes.length - read);
                    if (chunk <= 0) break;
                    read += chunk;
                }
                in.close();
                String json = new String(bytes, 0, read, "UTF-8").trim();
                return json.startsWith("[") ? json : null;
            } catch (Throwable t) {
                return null;
            }
        }

        private boolean collectRemoteTree(java.util.List<Candidate> out) {
            String json = queryRemoteTree();
            if (json == null || json.length() < 3 || "[]".equals(json.trim())) {
                return false;
            }
            try {
                org.json.JSONArray arr = new org.json.JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null) continue;
                    Rect r = new Rect(item.optInt("l"), item.optInt("t"),
                            item.optInt("r"), item.optInt("b"));
                    if (r.width() <= 2 || r.height() <= 2) continue;
                    out.add(new Candidate(item, r, 0));
                }
            } catch (Throwable ignored) {
            }
            return !out.isEmpty();
        }

        /** 实验解析器产出的节点（Compose / Web / Flutter / Surface 来源）。 */
        private void collectParserNodes(java.util.List<Candidate> out) {
            try {
                for (io.am.ace.android.parser.SlimNode node
                        : io.am.ace.android.parser.SlimNodePool.getAllNodes()) {
                    if ("VIEW".equals(node.sourceType)) continue;
                    if (node.bounds == null
                            || node.bounds.width() <= 2 || node.bounds.height() <= 2) {
                        continue;
                    }
                    out.add(new Candidate(node));
                }
            } catch (Throwable ignored) {
            }
        }

        private void collectAccessibility(View decor, java.util.List<Candidate> out) {
            if (collectRemoteTree(out)) {
                return;
            }
            // An enabled accessibility service can read the full tree of any
            // window, including Compose virtual nodes. Without it we fall back
            // to provider traversal (which returns no children in-process).
            AmaceAccessibilityService service = AmaceAccessibilityService.get();
            if (service != null) {
                try {
                    android.view.accessibility.AccessibilityNodeInfo root = service.root();
                    if (root != null) {
                        CharSequence rootPkg = root.getPackageName();
                        if (rootPkg == null
                                || activity.getPackageName().contentEquals(rootPkg)) {
                            int[] counter = {0};
                            collectServiceNode(root, 0, out, counter);
                            if (!out.isEmpty()) return;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            collectViewAccessibility(decor, 0, out);
        }

        private void collectServiceNode(
                android.view.accessibility.AccessibilityNodeInfo node, int depth,
                java.util.List<Candidate> out, int[] counter) {
            if (node == null || depth > 40 || counter[0] > 1200) return;
            counter[0]++;
            try {
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                long screenArea = (long) getWidth() * getHeight();
                long area = (long) r.width() * r.height();
                boolean hasLabel = !TextUtils.isEmpty(node.getText())
                        || !TextUtils.isEmpty(node.getContentDescription());
                if (r.width() > 4 && r.height() > 4 && area > 0
                        && area < screenArea * 85 / 100 && hasLabel) {
                    out.add(new Candidate(node, r, depth));
                }
                for (int i = 0; i < node.getChildCount(); i++) {
                    collectServiceNode(node.getChild(i), depth + 1, out, counter);
                }
            } catch (Throwable ignored) {
            }
        }

        /**
         * Compose (and other virtual-view frameworks) expose their widgets as
         * accessibility nodes through an AccessibilityNodeProvider, not as real
         * child Views. Walk those providers so a Compose search bar can be split
         * into its icon / text / container nodes.
         */
        private void collectViewAccessibility(View view, int depth,
                                              java.util.List<Candidate> out) {
            if (view == null || depth > 24) return;
            if (view.getVisibility() != View.VISIBLE) return;
            android.view.accessibility.AccessibilityNodeProvider provider = null;
            try {
                provider = view.getAccessibilityNodeProvider();
            } catch (Throwable ignored) {
            }
            if (provider != null) {
                try {
                    android.view.accessibility.AccessibilityNodeInfo host =
                            provider.createAccessibilityNodeInfo(
                                    android.view.accessibility.AccessibilityNodeProvider
                                            .HOST_VIEW_ID);
                    collectVirtualNode(host, depth, out, 0);
                } catch (Throwable ignored) {
                }
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    collectViewAccessibility(group.getChildAt(i), depth + 1, out);
                }
            }
        }

        private void collectVirtualNode(android.view.accessibility.AccessibilityNodeInfo node,
                                        int depth, java.util.List<Candidate> out,
                                        int virtualDepth) {
            if (node == null || virtualDepth > 24) return;
            try {
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                long screenArea = (long) getWidth() * getHeight();
                long area = (long) r.width() * r.height();
                boolean hasLabel = !TextUtils.isEmpty(node.getText())
                        || !TextUtils.isEmpty(node.getContentDescription());
                if (r.width() > 4 && r.height() > 4 && area > 0
                        && area < screenArea * 80 / 100 && hasLabel) {
                    out.add(new Candidate(node, r, depth));
                }
                for (int i = 0; i < node.getChildCount(); i++) {
                    collectVirtualNode(node.getChild(i), depth, out, virtualDepth + 1);
                }
            } catch (Throwable ignored) {
            }
        }

        private void collectA11yNode(android.view.accessibility.AccessibilityNodeInfo node,
                                      int depth, java.util.List<Candidate> out) {
            if (node == null || depth > 12) return;
            try {
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                long screenArea = (long) getWidth() * getHeight();
                long area = (long) r.width() * r.height();
                boolean hasLabel = !TextUtils.isEmpty(node.getText())
                        || !TextUtils.isEmpty(node.getContentDescription());
                if (r.width() > 4 && r.height() > 4 && area > 0
                        && area < screenArea * 80 / 100 && hasLabel) {
                    out.add(new Candidate(node, r, depth));
                }
                for (int i = 0; i < node.getChildCount(); i++) {
                    collectA11yNode(node.getChild(i), depth + 1, out);
                }
            } catch (Throwable ignored) {
            }
        }

        int countAccessibilityNodes() {
            try {
                android.view.accessibility.AccessibilityNodeInfo root =
                        activity.getWindow().getDecorView().createAccessibilityNodeInfo();
                return countNodes(root, 0);
            } catch (Throwable t) {
                return -1;
            }
        }

        private int countNodes(android.view.accessibility.AccessibilityNodeInfo node, int depth) {
            if (node == null || depth > 8) return 0;
            int count = 1;
            for (int i = 0; i < node.getChildCount(); i++) {
                count += countNodes(node.getChild(i), depth + 1);
            }
            return count;
        }

        private void collect(View view, int depth, java.util.List<Candidate> out) {
            if (view == null || view.getVisibility() != View.VISIBLE) return;
            if (view.getWidth() <= 0 || view.getHeight() <= 0) return;
            if (view == CaptureOverlay.current || io.am.ace.android.LayoutControl.isControlView(view)) {
                return;
            }
            View decor = activity.getWindow().getDecorView();
            if (view != decor) {
                int[] loc = new int[2];
                view.getLocationInWindow(loc);
                if (loc[1] + view.getHeight() >= 0 && loc[1] <= getHeight()) {
                    Rect r = new Rect(loc[0], loc[1], loc[0] + view.getWidth(),
                            loc[1] + view.getHeight());
                    if (r.width() > 2 && r.height() > 2) {
                        out.add(new Candidate(view, r, depth));
                    }
                }
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    collect(group.getChildAt(i), depth + 1, out);
                }
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            for (Candidate c : activeCandidates()) {
                if (c == selected) continue;
                // 极细亮绿线 + 淡白外沿：细而不糊，明暗页面都看得清。
                canvas.drawRect(c.rect, boxShadowPaint);
                canvas.drawRect(c.rect, boxPaint);
            }
            if (selected != null) {
                drawSelected(canvas, selected);
            }
        }

        /** 选中框常亮：外发光 + 半透明填充 + 粗描边 + 角标。 */
        private void drawSelected(Canvas canvas, Candidate c) {
            Rect r = c.rect;
            Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
            glow.setStyle(Paint.Style.STROKE);
            glow.setColor(0x3807C160);
            glow.setStrokeWidth(dp(7));
            canvas.drawRect(r, glow);

            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0x1807C160);
            canvas.drawRect(r, fill);

            // 细黑底边 + 2dp 绿描边：干净、清晰，不遮页面。
            Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
            edge.setStyle(Paint.Style.STROKE);
            edge.setColor(0x59000000);
            edge.setStrokeWidth(dp(3.4f));
            canvas.drawRect(r, edge);

            Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setColor(0xFF07C160);
            stroke.setStrokeWidth(dp(2f));
            canvas.drawRect(r, stroke);

            // 四角细白线，点到为止。
            float len = Math.min(dp(11), Math.min(r.width(), r.height()) / 2.6f);
            if (len > dp(4)) {
                Paint corner = new Paint(Paint.ANTI_ALIAS_FLAG);
                corner.setStyle(Paint.Style.STROKE);
                corner.setColor(0xFFFFFFFF);
                corner.setStrokeWidth(dp(2.4f));
                canvas.drawLine(r.left, r.top, r.left + len, r.top, corner);
                canvas.drawLine(r.left, r.top, r.left, r.top + len, corner);
                canvas.drawLine(r.right, r.top, r.right - len, r.top, corner);
                canvas.drawLine(r.right, r.top, r.right, r.top + len, corner);
                canvas.drawLine(r.left, r.bottom, r.left + len, r.bottom, corner);
                canvas.drawLine(r.left, r.bottom, r.left, r.bottom - len, corner);
                canvas.drawLine(r.right, r.bottom, r.right - len, r.bottom, corner);
                canvas.drawLine(r.right, r.bottom, r.right, r.bottom - len, corner);
            }

            String label;
            if (c.slim != null) {
                String cls = c.slim.className == null ? "" : c.slim.className;
                int dot = cls.lastIndexOf('.');
                String shortName = dot > 0 ? cls.substring(dot + 1) : cls;
                label = c.slim.text == null || c.slim.text.isEmpty()
                        ? (shortName.isEmpty() ? "节点" : shortName) : c.slim.text;
            } else if (c.remote != null) {
                String text = c.remote.optString("text", "");
                if (text.isEmpty()) text = c.remote.optString("desc", "");
                if (text.isEmpty()) {
                    String cls = c.remote.optString("cls", "");
                    int dot = cls.lastIndexOf('.');
                    text = dot > 0 ? cls.substring(dot + 1) : cls;
                }
                label = text;
            } else if (c.a11y) {
                label = c.node == null || c.node.getClassName() == null
                        ? "a11y" : c.node.getClassName().toString();
            } else {
                label = c.view.getClass().getSimpleName();
            }
            String shown = shorten(label, 36);
            float tw = textPaint.measureText(shown);
            float x = r.left + dp(4);
            float y = Math.max(dp(15), r.top - dp(6));
            if (x + tw + dp(8) > getWidth()) x = Math.max(dp(4), getWidth() - tw - dp(8));
            // 绿色小圆角标签 + 白字：简洁不抢页面。
            Paint tagBg = new Paint(Paint.ANTI_ALIAS_FLAG);
            tagBg.setColor(0xF007C160);
            canvas.drawRoundRect(new android.graphics.RectF(
                    x - dp(4), y - textPaint.getTextSize() - dp(4),
                    x + tw + dp(4), y + dp(4)), dp(7), dp(7), tagBg);
            canvas.drawText(shown, x, y, textPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (Math.abs(event.getX() - downX) < dp(6)
                            && Math.abs(event.getY() - downY) < dp(6)) {
                        selectAt(event.getX(), event.getY());
                        performClick();
                    }
                    return true;
                default:
                    return true;
            }
        }

        private void selectAt(float x, float y) {
            tapX = x;
            tapY = y;
            Candidate best = null;
            long screenArea = (long) getWidth() * getHeight();
            for (Candidate c : activeCandidates()) {
                if (!c.rect.contains((int) x, (int) y)) continue;
                long area = (long) c.rect.width() * c.rect.height();
                if (area > screenArea * 80 / 100) continue;
                if (best == null || area < (long) best.rect.width() * best.rect.height()) {
                    best = c;
                }
            }
            // Prefer the nearest clickable ancestor (a settings row, list item,
            // card...). Hiding a row's label alone rarely removes the clutter.
            if (best != null && !best.a11y) {
                Candidate clickable = null;
                ViewParent parent = best.view.getParent();
                while (parent instanceof View) {
                    View pv = (View) parent;
                    Candidate pc = candidateFor(pv);
                    long area = pc == null ? Long.MAX_VALUE
                            : (long) pc.rect.width() * pc.rect.height();
                    long bestArea = (long) best.rect.width() * best.rect.height();
                    // Only walk one or two levels up: jumping to a full-screen
                    // clickable container hides the control the user tapped.
                    if (pc != null && area <= Math.max(bestArea * 8, bestArea + 1)
                            && area <= screenArea * 45 / 100
                            && pv.isClickable() && pv.getVisibility() == View.VISIBLE) {
                        clickable = pc;
                    }
                    parent = pv.getParent();
                }
                if (clickable != null) best = clickable;
            } else if (best != null && best.a11y) {
                android.view.accessibility.AccessibilityNodeInfo p =
                        best.node == null ? null : best.node.getParent();
                while (p != null) {
                    Rect pr = new Rect();
                    p.getBoundsInScreen(pr);
                    long area = (long) pr.width() * pr.height();
                    if (p.isClickable() && area > 0 && area <= screenArea * 70 / 100) {
                        best = new Candidate(p, pr, best.depth);
                    }
                    p = p.getParent();
                }
            }
            if (best == null) {
                // 兜底：点在视频/大容器上（候选被面积阈值过滤）或 Compose/WebView
                // 未开无障碍时没有候选框，直接按坐标做命中测试，取最深的可见 View，
                // 保证「点按页面」总能打开布局查看器，而不是毫无反应。
                best = hitTestAt(x, y);
            }
            if (best == null) {
                if (listener != null) listener.onSelect(null);
                try {
                    Toast.makeText(activity, "这里没有可查看的控件，换个位置点按",
                            Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
                invalidate();
                return;
            }
            selected = best;
            if (listener != null) listener.onSelect(best);
            invalidate();
        }

        /** 没有候选框时的兜底：按屏幕坐标找最深的可见 View。 */
        private Candidate hitTestAt(float x, float y) {
            try {
                View hit = deepestAt(activity.getWindow().getDecorView(), x, y);
                if (hit == null) return null;
                Rect r = new Rect();
                if (!hit.getGlobalVisibleRect(r)) return null;
                if (r.width() <= 0 || r.height() <= 0) return null;
                return new Candidate(hit, r, 0);
            } catch (Throwable t) {
                return null;
            }
        }

        private View deepestAt(View view, float x, float y) {
            if (view == null || view.getVisibility() != View.VISIBLE) return null;
            Rect r = new Rect();
            if (!view.getGlobalVisibleRect(r) || !r.contains((int) x, (int) y)) {
                return null;
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = group.getChildCount() - 1; i >= 0; i--) {
                    View deeper = deepestAt(group.getChildAt(i), x, y);
                    if (deeper != null) return deeper;
                }
            }
            return view;
        }

        private Candidate candidateFor(View view) {
            for (Candidate c : candidates) {
                if (c.view == view) return c;
            }
            return null;
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        static String pathOf(View root, View target) {
            java.util.ArrayDeque<Integer> indexes = new java.util.ArrayDeque<>();
            View current = target;
            while (current != null && current != root) {
                ViewParent parent = current.getParent();
                if (!(parent instanceof ViewGroup)) return "";
                ViewGroup group = (ViewGroup) parent;
                indexes.addFirst(group.indexOfChild(current));
                current = group;
            }
            StringBuilder sb = new StringBuilder();
            for (Integer index : indexes) {
                if (sb.length() > 0) sb.append('/');
                sb.append(index);
            }
            return sb.toString();
        }

        private float dp(float value) {
            return value * getResources().getDisplayMetrics().density;
        }

        private int dp(int value) {
            return Math.round(value * getResources().getDisplayMetrics().density);
        }
    }

    private static String shorten(String value, int max) {
        if (value == null) return "";
        if (value.length() <= max) return value;
        return value.substring(0, max - 1) + "…";
    }
}
