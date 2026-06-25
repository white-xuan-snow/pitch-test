package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link OneEuroPitchSmoother} 的 TDD 测试（普通 JVM，无需设备）。
 * 验证 1€ 滤波器的核心行为：恒定稳定、阶跃快速跟踪、未发声透传、reset 清状态。
 */
public class OneEuroPitchSmootherTest {

    private final OneEuroPitchSmoother smoother = new OneEuroPitchSmoother(1.0, 0.05);

    private static PitchDetection d(double freq, double prob, long t) {
        return new PitchDetection(freq, prob, t);
    }

    @Test
    public void constantInput_outputStable() {
        // 恒定 440Hz：每帧输出都应贴近 440（±1Hz）
        for (int i = 0; i < 20; i++) {
            PitchDetection out = smoother.process(d(440.0, 0.95, i * 10L));
            assertTrue("恒定输入应保持发声", out.isVoiced());
            assertEquals(440.0, out.getFrequency(), 1.0);
        }
    }

    @Test
    public void stepInput_convergesToNewValue() {
        // 先稳定在 440，再阶跃到 880
        for (int i = 0; i < 30; i++) {
            smoother.process(d(440.0, 0.95, i * 10L));
        }
        // 阶跃首帧：大 dx → 高 cutoff → 快速响应，应明显向 880 靠拢
        double firstAfterStep = smoother.process(d(880.0, 0.95, 300L)).getFrequency();
        assertTrue("阶跃应触发快速响应 (>600Hz)", firstAfterStep > 600.0);
        // 持续 880 后应收敛
        double last = 0.0;
        for (int i = 1; i <= 20; i++) {
            last = smoother.process(d(880.0, 0.95, (30 + i) * 10L)).getFrequency();
        }
        assertEquals(880.0, last, 5.0);
    }

    @Test
    public void unvoicedInput_passesThrough() {
        PitchDetection out = smoother.process(PitchDetection.unvoiced(0L));
        assertFalse("未发声输入应透传为未发声", out.isVoiced());
    }

    @Test
    public void reset_clearsState() {
        // 先让滤波器跟踪 880，再 reset，首帧 440 应无 880 残留
        smoother.process(d(880.0, 0.95, 0L));
        smoother.process(d(880.0, 0.95, 10L));
        smoother.reset();
        PitchDetection out = smoother.process(d(440.0, 0.95, 20L));
        assertTrue(out.isVoiced());
        assertEquals("reset 后首帧应无残留", 440.0, out.getFrequency(), 1.0);
    }
}
