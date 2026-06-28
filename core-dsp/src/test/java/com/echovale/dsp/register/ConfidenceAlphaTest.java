package com.echovale.dsp.register;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * {@link ConfidenceAlpha} 契约测试（TDD：先红后绿）。
 *
 * <p>验证置信度到透明度的增强对比度映射：
 * <pre>
 * alpha = clamp((prob - 0.3) / 0.4, 0, 1)
 *   prob < 0.3  → 0   (完全透明)
 *   prob = 0.5  → 0.5 (半透明)
 *   prob >= 0.7 → 1   (不透明)
 * </pre>
 */
public class ConfidenceAlphaTest {

    private static final float DELTA = 1e-5f;

    @Test
    public void lowConfidence_belowThreshold_returnsZero() {
        assertEquals(0f, ConfidenceAlpha.toAlpha(0.2f), DELTA);
        assertEquals(0f, ConfidenceAlpha.toAlpha(0.29f), DELTA);
    }

    @Test
    public void threshold_returnsZero() {
        assertEquals(0f, ConfidenceAlpha.toAlpha(0.3f), DELTA);
    }

    @Test
    public void midRange_returnsLinear() {
        assertEquals(0.5f, ConfidenceAlpha.toAlpha(0.5f), DELTA);
    }

    @Test
    public void highConfidence_atUpperBound_returnsOne() {
        assertEquals(1f, ConfidenceAlpha.toAlpha(0.7f), DELTA);
    }

    @Test
    public void highConfidence_aboveUpperBound_returnsOne() {
        assertEquals(1f, ConfidenceAlpha.toAlpha(0.8f), DELTA);
        assertEquals(1f, ConfidenceAlpha.toAlpha(1.0f), DELTA);
    }

    @Test
    public void negativeProb_returnsZero() {
        assertEquals(0f, ConfidenceAlpha.toAlpha(-0.1f), DELTA);
    }

    @Test
    public void midRange_quarter_returnsQuarter() {
        // prob=0.4 → (0.4-0.3)/0.4 = 0.25
        assertEquals(0.25f, ConfidenceAlpha.toAlpha(0.4f), DELTA);
    }

    @Test
    public void midRange_threeQuarters_returnsThreeQuarters() {
        // prob=0.6 → (0.6-0.3)/0.4 = 0.75
        assertEquals(0.75f, ConfidenceAlpha.toAlpha(0.6f), DELTA);
    }
}
