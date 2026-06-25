package com.echovale.dsp.register;

/**
 * 声区枚举（决策 D9）。首版只出音高，声区分类做成可插拔接口先搁置，
 * 默认 {@link NoOpClassifier} 返回 {@link #NONE}。
 */
public enum Register {
    /** 未分类 / 未知 */
    NONE,
    /** 真声（胸声） */
    CHEST,
    /** 弱混声 */
    WEAK_MIX,
    /** 强混声 */
    STRONG_MIX,
    /** 假声 */
    FALSETTO
}
