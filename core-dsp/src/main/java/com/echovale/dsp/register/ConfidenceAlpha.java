package com.echovale.dsp.register;

/**
 * 置信度到透明度映射（v7）：增强对比度，低置信度完全透明。
 *
 * <p>映射公式：{@code alpha = clamp((prob - 0.3) / 0.4, 0, 1)}
 * <ul>
 *   <li>prob < 0.3  → 0   (完全透明，不显示)</li>
 *   <li>prob = 0.5  → 0.5 (半透明)</li>
 *   <li>prob >= 0.7 → 1   (不透明)</li>
 * </ul>
 */
public final class ConfidenceAlpha {

    /** 透明度起始阈值（低于此值完全透明）。 */
    public static final float LOW_THRESHOLD = 0.3f;
    /** 透明度饱和阈值（高于此值完全不透明）。 */
    public static final float HIGH_THRESHOLD = 0.7f;
    private static final float RANGE = HIGH_THRESHOLD - LOW_THRESHOLD;

    private ConfidenceAlpha() {}

    /**
     * 置信度转透明度。
     *
     * @param prob CREPE 置信度 [0,1]
     * @return alpha [0,1]
     */
    public static float toAlpha(float prob) {
        if (prob <= LOW_THRESHOLD) return 0f;
        if (prob >= HIGH_THRESHOLD) return 1f;
        return (prob - LOW_THRESHOLD) / RANGE;
    }
}
