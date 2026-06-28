package com.echovale.dsp.register;

/**
 * 声区枚举（决策 D9）。首版只出音高，声区分类做成可插拔接口先搁置，
 * 默认 {@link NoOpClassifier} 返回 {@link #NONE}。
 * <p>v6 扩展为 7 类：新增 {@link #HEAD}（头声）与 {@link #WHISTLE}（哨声）。
 * <p>v7 颜色改为暖→冷渐变（按音高从低到高）：CHEST 暖红 → WHISTLE 冷蓝，
 * 相邻声区颜色差异小，配合 {@link RegisterColorUtils} 混合可平滑过渡。
 * <p>颜色用 RGB 整数（ARGB 0xAARRGGBB）存储，core-dsp 模块不依赖 app 资源系统；
 * UI 层可直接用 {@link #getColor()}，或引用 colors.xml 中对应的 register_xxx 资源。
 */
public enum Register {
    /** 未分类 / 未知（中性灰，不参与暖冷渐变） */
    NONE("无", 0xFFB0BEC5),
    /** 真声（胸声）- 暖红 */
    CHEST("真声", 0xFFE57373),
    /** 弱混声 - 浅红 */
    WEAK_MIX("弱混", 0xFFEF9A9A),
    /** 强混声 - 橙 */
    STRONG_MIX("强混", 0xFFFFCC80),
    /** 假声 - 黄绿（暖冷过渡中间色） */
    FALSETTO("假声", 0xFFC5E1A5),
    /** 头声 - 青绿 */
    HEAD("头声", 0xFF80CBC4),
    /** 哨声 - 蓝 */
    WHISTLE("哨声", 0xFF64B5F6);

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
