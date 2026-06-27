package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link OctaveConsistencyFilter} 的 TDD 测试（决策 D19：保守 ±3% 八度纠偏）。
 *
 * <p>YIN 常产生 2× / 0.5× 的八度误差。本滤波器把相对参考 ref 比值落在
 * [1.94,2.06]（高八度误差）或 [0.47,0.53]（低八度误差）的频率拉回原八度，
 * 其余透传；ref 用 EWMA(α=0.2) 跟踪。未发声时重置，避免残留 ref 误 snap。
 */
public class OctaveConsistencyFilterTest {

    private final OctaveConsistencyFilter filter = new OctaveConsistencyFilter();

    private static PitchDetection d(double freq, double prob, long t) {
        return new PitchDetection(freq, prob, t);
    }

    /** 稳态 440 后突入 880（比值 2.0 ∈ [1.94,2.06]）→ 拉回 440。 */
    @Test
    public void doubleFrequency_snappedDown() {
        // 先稳态 440 ≥5 帧，让 ref 收敛到 440
        for (int i = 0; i < 5; i++) {
            filter.process(d(440.0, 0.95, i * 10L));
        }
        PitchDetection out = filter.process(d(880.0, 0.95, 50L));
        assertTrue("880 应被纠偏为发声", out.isVoiced());
        assertEquals("比值≈2.0 应拉回 440", 440.0, out.getFrequency(), 1.0);
    }

    /** 稳态 440 后突入 220（比值 0.5 ∈ [0.47,0.53]）→ 拉回 440。 */
    @Test
    public void halfFrequency_snappedUp() {
        for (int i = 0; i < 5; i++) {
            filter.process(d(440.0, 0.95, i * 10L));
        }
        PitchDetection out = filter.process(d(220.0, 0.95, 50L));
        assertTrue("220 应被纠偏为发声", out.isVoiced());
        assertEquals("比值≈0.5 应拉回 440", 440.0, out.getFrequency(), 1.0);
    }

    /** 渐变 440→494（比值≈1.12 不落带）→ 透传不被误 snap。 */
    @Test
    public void gradualChange_passesThrough() {
        for (int i = 0; i < 5; i++) {
            filter.process(d(440.0, 0.95, i * 10L));
        }
        PitchDetection out = filter.process(d(494.0, 0.95, 50L));
        assertEquals("比值≈1.12 应透传 ≈494", 494.0, out.getFrequency(), 1.0);
    }

    /** 未发声透传并重置：之后首帧 voiced 作首帧处理，无 ref 不 snap。 */
    @Test
    public void unvoicedResets_thenFirstVoicedPassesThrough() {
        filter.process(d(440.0, 0.95, 0L));   // 建 ref=440
        assertFalse("unvoiced 应透传未发声",
                filter.process(PitchDetection.unvoiced(10L)).isVoiced());
        // 重置后首帧 880 无 ref 可比，应透传 880（不 snap）
        PitchDetection out = filter.process(d(880.0, 0.95, 20L));
        assertEquals("重置后首帧应透传 880", 880.0, out.getFrequency(), 1.0);
    }

    /** reset() 清状态：跟踪 880 后 reset，首帧 440 透传无残留。 */
    @Test
    public void reset_clearsState() {
        filter.process(d(880.0, 0.95, 0L));   // ref=880
        filter.reset();
        PitchDetection out = filter.process(d(440.0, 0.95, 10L));
        assertEquals("reset 后首帧应透传 440", 440.0, out.getFrequency(), 1.0);
    }

    /** 加权投票：输入 220,440,220,220,220 → 440 帧被投票矫正到 220。 */
    @Test
    public void weightedVote_correctsOctaveUp() {
        filter.process(d(220.0, 0.95, 0L));
        filter.process(d(440.0, 0.95, 10L));
        filter.process(d(220.0, 0.95, 20L));
        filter.process(d(220.0, 0.95, 30L));
        PitchDetection out = filter.process(d(220.0, 0.95, 40L));
        assertTrue("加权投票应保持发声", out.isVoiced());
        assertEquals("所有帧应矫正到 220 附近", 220.0, out.getFrequency(), 2.0);
    }

    /** 加权投票：输入 440,220,440,440,440 → 220 帧被投票矫正到 440。 */
    @Test
    public void weightedVote_correctsOctaveDown() {
        filter.process(d(440.0, 0.95, 0L));
        filter.process(d(220.0, 0.95, 10L));
        filter.process(d(440.0, 0.95, 20L));
        filter.process(d(440.0, 0.95, 30L));
        PitchDetection out = filter.process(d(440.0, 0.95, 40L));
        assertTrue("加权投票应保持发声", out.isVoiced());
        assertEquals("所有帧应矫正到 440 附近", 440.0, out.getFrequency(), 2.0);
    }

    /** 加权投票：全部 440 → 不应产生误矫正。 */
    @Test
    public void weightedVote_doesNotOvercorrect() {
        for (int i = 0; i < 5; i++) {
            PitchDetection out = filter.process(d(440.0, 0.95, i * 10L));
            assertTrue("应保持发声", out.isVoiced());
            assertEquals("全 440 不应被矫正", 440.0, out.getFrequency(), 1.0);
        }
    }
}
