package io.am.ace.android.parser;

import android.app.Activity;
import android.graphics.Rect;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.List;

/**
 * 解析器 4：Surface 自研渲染容器（实验开关 {@code enable_surface_parser}）。
 *
 * <p>目标容器：android.view.SurfaceView、android.view.TextureView、
 * 自定义 Surface 渲染视图（视频播放器、游戏、地图、相机预览等）。</p>
 *
 * <p>这类容器是画布绘制，不存在任何子控件节点树，没有子元数据，
 * 无法细分内部元素；本解析器只做识别标记，产出单一 {@link SlimNode}，
 * isContainer=false、children 为空，仅支持整块隐藏。</p>
 */
public final class SurfaceParser {

    public static final String TAG = "SurfaceParser";

    private SurfaceParser() {
    }

    public static void traverse(Activity activity) {
        if (!ParserConfig.surface() || activity == null) return;
        try {
            List<View> containers = new ArrayList<>();
            scan(activity.getWindow().getDecorView(), containers, 0);
            int index = 0;
            for (View view : containers) {
                SlimNode node = detectSurfaceContainer(view);
                if (node == null) continue;
                SlimNodePool.addNode("SURFACE:" + activity.getPackageName()
                        + ":" + index, node);
                index++;
            }
            ParserLog.debug(TAG, "traverse", "Surface 容器 " + index + " 个");
        } catch (Throwable t) {
            ParserLog.warn(TAG, "traverse", "Surface 遍历失败");
        }
    }

    private static void scan(View view, List<View> out, int depth) {
        if (view == null || depth > 24) return;
        try {
            if (view instanceof SurfaceView || view instanceof TextureView) {
                out.add(view);
                return;
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    scan(group.getChildAt(i), out, depth + 1);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 识别 SurfaceView / TextureView，产出单条节点（不产出子节点）。 */
    public static SlimNode detectSurfaceContainer(View view) {
        if (view == null || !(view instanceof SurfaceView || view instanceof TextureView)) {
            return null;
        }
        try {
            String cls = view.getClass().getName();
            // Flutter 容器归 FlutterParser 管，避免重复。
            if (cls.startsWith("io.flutter.")) return null;
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            Rect rect = new Rect(loc[0], loc[1],
                    loc[0] + view.getWidth(), loc[1] + view.getHeight());
            if (rect.width() < 8 || rect.height() < 8) return null;
            return new SlimNode("SURFACE", "", "", rect, cls, view, false);
        } catch (Throwable t) {
            ParserLog.warn(TAG, "detect", "识别失败");
            return null;
        }
    }

    public static void hideWholeContainer(SlimNode node) {
        hideWholeContainer(node != null && node.rawRef instanceof android.view.View
                ? (android.view.View) node.rawRef : null);
    }

    public static void hideWholeContainer(View view) {
        try {
            if (view != null) {
                view.setVisibility(View.GONE);
                ParserLog.info(TAG, "hide", "隐藏 " + view.getClass().getSimpleName() + "（整块）");
            }
        } catch (Throwable t) {
            ParserLog.error(TAG, "hide", "隐藏失败", t);
        }
    }

    public static void restoreWholeContainer(SlimNode node) {
        restoreWholeContainer(node != null && node.rawRef instanceof android.view.View
                ? (android.view.View) node.rawRef : null);
    }

    public static void restoreWholeContainer(View view) {
        try {
            if (view != null) {
                view.setVisibility(View.VISIBLE);
                ParserLog.info(TAG, "restore", "恢复 " + view.getClass().getSimpleName());
            }
        } catch (Throwable t) {
            ParserLog.error(TAG, "restore", "恢复失败", t);
        }
    }

    public static void clear() {
        SlimNodePool.clearBySource("SURFACE");
    }
}
