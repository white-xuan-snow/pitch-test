package com.echovale.dsp.register;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * {@link ConfidenceAlpha} 契约测试（v7.3 smoothstep 软插值）。
 *
 * <p>验证置信度到透明度的平滑映射（降低对比度使曲线更平滑）：
 * <pre>
 * t = clamp((prob - 0.15) / 0.70, 0, 1)
 * alpha = t * t * (3 - 2t)   (smoothstep S 曲线)
 *   prob ≤ 0.15 → 0        (完全透明)
 *   prob = 0.50 → 0.5      (半透明，smoothstep 中点与线性一致)
 *   prob ≥ 0.85 → 1        (不透明)
 * </pre>
 *
 * <p>smoothstep 在 t=0.25/0.75 处的值：0.15625 / 0.84375（与线性 0.25/0.75 不同，
 * 体现 S 曲线在边缘更柔和、中段更陡峭的特性）。
 */
public class ConfidenceAlphaTest {

    private static final float DELTA = 1e-5f;

    @Test
    public void lowConfidence_belowThreshold_returnsZero() {
        assertEquals(0f, ConfidenceAlpha.toAlpha(0.1f), DELTA);
        assertEquals(0f, ConfidenceAlpha.toAlpha(0.14f), DELTA);
    }

    @Test
    public void threshold_returnsZero() {
        // LOW_THRESHOLD 边界：等于 0.15 时仍返回 0
        assertEquals(0f, ConfidenceAlpha.toAlpha(0.15f), DELTA);
    }

    @Test
    public void midRange_returnsHalf() {
        // t=0.5 → smoothstep(0.5)=0.25*2=0.5（与线性一致）
        assertEquals(0.5f, ConfidenceAlpha.toAlpha(0.5f), DELTA);
    }

    @Test
    public void highConfidence_atUpperBound_returnsOne() {
        // HIGH_THRESHOLD 边界：等于 0.85 时返回 1
        assertEquals(1f, ConfidenceAlpha.toAlpha(0.85f), DELTA);
    }

    @Test
    public void highConfidence_aboveUpperBound_returnsOne() {
        assertEquals(1f, ConfidenceAlpha.toAlpha(0.9f), DELTA);
        assertEquals(1f, ConfidenceAlpha.toAlpha(1.0f), DELTA);
    }

    @Test
    public void negativeProb_returnsZero() {
        assertEquals(0f, ConfidenceAlpha.toAlpha(-0.1f), DELTA);
    }

    @Test
    public void midRange_quarter_returnsSmoothstep() {
        // prob=0.325 → t=(0.325-0.15)/0.70=0.25 → smoothstep=0.25^2*(3-0.5)=0.15625
        assertEquals(0.15625f, ConfidenceAlpha.toAlpha(0.325f), DELTA);
    }

    @Test
    public void midRange_threeQuarters_returnsSmoothstep() {
        // prob=0.675 → t=(0.675-0.15)/0.70=0.75 → smoothstep=0.75^2*(3-1.5)=0.84375
        assertEquals(0.84375f, ConfidenceAlpha.toAlpha(0.675f), DELTA);
    }
}
