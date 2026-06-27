package com.echovale.dsp.register;

/**
 * 声区枚举（决策 D9）。首版只出音高，声区分类做成可插拔接口先搁置，
 * 默认 {@link NoOpClassifier} 返回 {@link #NONE}。
 * <p>v6 扩展为 7 类：新增 {@link #HEAD}（头声）与 {@link #WHISTLE}（哨声）。
 * <p>颜色用 RGB 整数（ARGB 0xAARRGGBB）存储，core-dsp 模块不依赖 app 资源系统；
 * UI 层可直接用 {@link #getColor()}，或引用 colors.xml 中对应的 register_xxx 资源。
 */
public enum Register {
    /** 未分类 / 未知 */
    NONE("无", 0xFF4DD0E1),
    /** 真声（胸声） */
    CHEST("真声", 0xFFE57373),
    /** 弱混声 */
    WEAK_MIX("弱混", 0xFFBA68C8),
    /** 强混声 */
    STRONG_MIX("强混", 0xFFFF8A65),
    /** 假声 */
    FALSETTO("假声", 0xFF5C9CE6),
    /** 头声 */
    HEAD("头声", 0xFF26C6DA),
    /** 哨声 */
    WHISTLE("哨声", 0xFFF06292);

    private final String displayName;
    private final int color;

    Register(String displayName, int color) {
        this.displayName = displayName;
        this.color = color;
    }

    /** 中文显示名（如 "真声"）。 */
    public String getDisplayName() { return displayName; }

    /** ARGB 颜色值（如 0xFFE57373）。 */
    public int getColor() { return color; }
}
