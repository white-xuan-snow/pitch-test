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
}
