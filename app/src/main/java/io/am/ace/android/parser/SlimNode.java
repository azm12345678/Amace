package io.am.ace.android.parser;

import android.graphics.Rect;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一节点模型：所有渲染框架解析结果都转为此结构。
 *
 * <p>上层（拾取、规则、隐藏、设置页）只识别这个类，不直接接触任何渲染框架的
 * 内部对象；{@link #rawRef} 交给对应解析器处理。</p>
 */
public final class SlimNode {

    /** 来源：VIEW / COMPOSE / WEB / FLUTTER / SURFACE。 */
    public final String sourceType;
    /** 节点标识：Compose testTag / web uid / view id。 */
    public final String nodeId;
    /** 语义文本、innerText、contentDescription。 */
    public final String text;
    /** 屏幕坐标范围，拾取核心依据。 */
    public final Rect bounds;
    /** 类型描述：类名 / 标签名。 */
    public final String className;
    /** 原始句柄，交给对应引擎做隐藏，上层不要直接操作。 */
    public final Object rawRef;
    public final boolean isContainer;
    public final List<SlimNode> children = new ArrayList<>();

    public SlimNode(String sourceType, String nodeId, String text, Rect bounds,
                    String className, Object rawRef, boolean isContainer) {
        this.sourceType = sourceType;
        this.nodeId = nodeId;
        this.text = text;
        this.bounds = bounds == null ? new Rect() : new Rect(bounds);
        this.className = className == null ? "" : className;
        this.rawRef = rawRef;
        this.isContainer = isContainer;
    }

    /** 节点是否包含屏幕坐标点（用于拾取命中判断）。 */
    public boolean contains(float x, float y) {
        return bounds.contains((int) x, (int) y);
    }

    public long area() {
        return (long) bounds.width() * bounds.height();
    }

    @Override
    public String toString() {
        return sourceType + "[" + className + " id=" + nodeId
                + " text=" + (text == null ? "" : text) + " " + bounds + "]";
    }
}
