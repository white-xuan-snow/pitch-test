package com.echovale.dsp.register;

/**
 * 置信度到透明度映射（v7.3）：smoothstep 软插值，降低对比度使曲线更平滑。
 *
 * <p>映射公式：{@code t = clamp((prob - LOW) / RANGE, 0, 1); alpha = t * t * (3 - 2t)}
 * <ul>
 *   <li>prob ≤ 0.15 → 0     (完全透明)</li>
 *   <li>prob = 0.50 → 0.5   (半透明，smoothstep 中点与线性一致)</li>
 *   <li>prob ≥ 0.85 → 1     (不透明)</li>
 * </ul>
 *
 * <p>相比 v7 线性映射（0.3–0.7），过渡范围更宽（0.15–0.85）+ smoothstep S 曲线，
 * 低置信度区间缓慢渐入、高置信度区间缓慢饱和，整体对比度降低。
 */
public final class ConfidenceAlpha {

    /** 透明度起始阈值（低于此值完全透明）。 */
    public static final float LOW_THRESHOLD = 0.15f;
    /** 透明度饱和阈值（高于此值完全不透明）。 */
    public static final float HIGH_THRESHOLD = 0.85f;
    private static final float RANGE = HIGH_THRESHOLD - LOW_THRESHOLD;

    private ConfidenceAlpha() {}

    /**
     * 置信度转透明度（smoothstep 软插值）。
     *
     * @param prob CREPE 置信度 [0,1]
     * @return alpha [0,1]
     */
    public static float toAlpha(float prob) {
        if (prob <= LOW_THRESHOLD) return 0f;
        if (prob >= HIGH_THRESHOLD) return 1f;
        float t = (prob - LOW_THRESHOLD) / RANGE;
        return t * t * (3f - 2f * t);
    }
}
