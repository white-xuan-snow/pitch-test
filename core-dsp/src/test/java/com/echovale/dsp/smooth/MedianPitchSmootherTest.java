package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link MedianPitchSmoother} 的 TDD 测试（普通 JVM，无需设备）。
 */
public class MedianPitchSmootherTest {

    private final MedianPitchSmoother smoother = new MedianPitchSmoother(0.9, 5);

    private static PitchDetection d(double freq, double prob, long t) {
        return new PitchDetection(freq, prob, t);
    }

    @Test
    public void lowProbability_outputIsUnvoiced() {
        assertFalse("概率低于门限应判为未发声",
                smoother.process(d(440.0, 0.5, 0L)).isVoiced());
    }

    @Test
    public void highProbability_staysVoiced() {
        assertTrue("概率高于门限应保持发声",
                smoother.process(d(440.0, 0.95, 0L)).isVoiced());
    }

    @Test
    public void outlierFrequency_replacedByMedian() {
        // 喂入 440,440,440,880(离群),... → 880 那帧的输出应被中值拉回 440
        smoother.process(d(440.0, 0.95, 0));
        smoother.process(d(440.0, 0.95, 10));
        smoother.process(d(440.0, 0.95, 20));
        PitchDetection atOutlier = smoother.process(d(880.0, 0.95, 30));

        assertEquals(440.0, atOutlier.getFrequency(), 1.0);
    }

    @Test
    public void constantFrequency_staysStable() {
        for (int i = 0; i < 10; i++) {
            PitchDetection out = smoother.process(d(440.0, 0.95, i * 10L));
            assertEquals(440.0, out.getFrequency(), 1.0);
        }
    }

    /** hold 策略：单帧低概率时保持前一帧频率，不立即判 unvoiced。 */
    @Test
    public void singleLowProb_holdsPreviousFrame() {
        // 先输入一帧高概率 voiced 建立基准
        PitchDetection first = smoother.process(d(440.0, 0.95, 0L));
        assertTrue("第一帧应为发声", first.isVoiced());
        assertEquals(440.0, first.getFrequency(), 1.0);

        // 一帧低概率（prob=0.5 < 0.9），应 hold 前一帧的 440Hz
        PitchDetection held = smoother.process(d(300.0, 0.5, 10L));
        assertTrue("hold 策略应保持发声", held.isVoiced());
        assertEquals("应保持前一帧频率 440", 440.0, held.getFrequency(), 1.0);
    }

    /** hold 策略：连续 windowSize 帧低概率后才输出 unvoiced。 */
    @Test
    public void consecutiveLowProb_eventuallyDropped() {
        // 先建立 voiced 基准
        smoother.process(d(440.0, 0.95, 0L));

        // 连续 4 帧低概率 → 都应 hold 前一帧的 440
        for (int i = 1; i <= 4; i++) {
            PitchDetection held = smoother.process(d(300.0, 0.5, i * 10L));
            assertTrue("前 " + i + " 帧低概率应保持发声", held.isVoiced());
            assertEquals("前 " + i + " 帧低概率应保持 440", 440.0, held.getFrequency(), 1.0);
        }

        // 第 5 帧低概率（连续计数达到 windowSize）→ 输出 unvoiced
        PitchDetection dropped = smoother.process(d(300.0, 0.5, 50L));
        assertFalse("连续 5 帧低概率应输出 unvoiced", dropped.isVoiced());
    }
}
