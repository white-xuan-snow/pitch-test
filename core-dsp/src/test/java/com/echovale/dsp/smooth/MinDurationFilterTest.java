package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link MinDurationFilter} 的 TDD 测试（v6 Task 7：最短持续时间过滤）。
 *
 * <p>策略（尾部发射 / tail-emission）：连续 voiced 帧未达 {@code minFrames} 时
 * 输出 unvoiced 占位；达到 {@code minFrames} 后开始正常输出 voiced。
 * 因此每段 voiced 的前 {@code minFrames-1} 帧被丢弃（输出 unvoiced），
 * 后续帧保留。帧间隔 ≈ 23ms（1024/44100），3 帧 ≈ 70ms。
 */
public class MinDurationFilterTest {

    private final MinDurationFilter filter = new MinDurationFilter(3);

    private static PitchDetection d(double freq, double prob, long t) {
        return new PitchDetection(freq, prob, t);
    }

    /** 短段（2 帧 voiced < minFrames=3）应被丢弃：全部输出 unvoiced。 */
    @Test
    public void shortSegmentBelowMin_allDroppedAsUnvoiced() {
        PitchDetection f1 = filter.process(d(440.0, 0.95, 0L));
        PitchDetection f2 = filter.process(d(440.0, 0.95, 23L));
        PitchDetection end = filter.process(PitchDetection.unvoiced(46L));

        assertFalse("第 1 帧未达 minFrames 应为 unvoiced 占位", f1.isVoiced());
        assertFalse("第 2 帧未达 minFrames 应为 unvoiced 占位", f2.isVoiced());
        assertFalse("段结束 unvoiced 应透传", end.isVoiced());
    }

    /** 长段（5 帧 voiced >= minFrames=3）：前 2 帧占位 unvoiced，第 3 帧起 voiced。 */
    @Test
    public void longSegmentReachesMin_emitsVoicedFromMinFrame() {
        PitchDetection f1 = filter.process(d(440.0, 0.95, 0L));
        PitchDetection f2 = filter.process(d(440.0, 0.95, 23L));
        PitchDetection f3 = filter.process(d(440.0, 0.95, 46L));
        PitchDetection f4 = filter.process(d(440.0, 0.95, 69L));
        PitchDetection f5 = filter.process(d(440.0, 0.95, 92L));
        PitchDetection end = filter.process(PitchDetection.unvoiced(115L));

        assertFalse("第 1 帧 < minFrames 应为 unvoiced 占位", f1.isVoiced());
        assertFalse("第 2 帧 < minFrames 应为 unvoiced 占位", f2.isVoiced());
        assertTrue("第 3 帧达到 minFrames 应为 voiced", f3.isVoiced());
        assertEquals("第 3 帧频率应透传 440", 440.0, f3.getFrequency(), 1.0);
        assertTrue("第 4 帧应保持 voiced", f4.isVoiced());
        assertEquals("第 4 帧频率应透传 440", 440.0, f4.getFrequency(), 1.0);
        assertTrue("第 5 帧应保持 voiced", f5.isVoiced());
        assertFalse("段结束 unvoiced 应透传", end.isVoiced());
    }

    /** 边界：恰好 minFrames=3 帧 → 第 3 帧 voiced（段被确认）。 */
    @Test
    public void exactlyMinFrames_thirdFrameVoiced() {
        PitchDetection f1 = filter.process(d(440.0, 0.95, 0L));
        PitchDetection f2 = filter.process(d(440.0, 0.95, 23L));
        PitchDetection f3 = filter.process(d(440.0, 0.95, 46L));

        assertFalse("第 1 帧未确认应 unvoiced", f1.isVoiced());
        assertFalse("第 2 帧未确认应 unvoiced", f2.isVoiced());
        assertTrue("第 3 帧恰好达到 minFrames 应 voiced", f3.isVoiced());
    }

    /** 边界：少于 minFrames（2 帧）→ 全部保持 unvoiced。 */
    @Test
    public void belowMinFrames_allStayUnvoiced() {
        PitchDetection f1 = filter.process(d(440.0, 0.95, 0L));
        PitchDetection f2 = filter.process(d(440.0, 0.95, 23L));

        assertFalse("2 帧 < minFrames=3，第 1 帧应 unvoiced", f1.isVoiced());
        assertFalse("2 帧 < minFrames=3，第 2 帧应 unvoiced", f2.isVoiced());
    }

    /** 未发声输入直接透传。 */
    @Test
    public void unvoicedInput_passesThrough() {
        PitchDetection out = filter.process(PitchDetection.unvoiced(0L));
        assertFalse("unvoiced 输入应透传为未发声", out.isVoiced());
        assertEquals(0L, out.getTimestampMs());
    }

    /** reset() 清状态：reset 后新段重新计数，前 minFrames-1 帧再次占位。 */
    @Test
    public void reset_clearsState() {
        // 先让计数器累加到已确认状态（连续 5 帧 voiced）
        for (int i = 0; i < 5; i++) {
            filter.process(d(440.0, 0.95, i * 23L));
        }
        filter.reset();
        // reset 后首帧 voiced 应重新走占位逻辑（unvoiced），而非沿袭之前的 confirmed 状态
        PitchDetection firstAfterReset = filter.process(d(440.0, 0.95, 200L));
        assertFalse("reset 后首帧应重新占位为 unvoiced", firstAfterReset.isVoiced());
    }

    /** reset 后段间隔离：短段仍被丢弃，长段仍能从第 minFrames 帧起 voiced。 */
    @Test
    public void reset_thenNewSegment_behavesAsFresh() {
        // 第一段：3 帧 voiced 后 reset
        filter.process(d(440.0, 0.95, 0L));
        filter.process(d(440.0, 0.95, 23L));
        filter.process(d(440.0, 0.95, 46L));
        filter.reset();

        // 新段：2 帧 voiced + unvoiced → 应被丢弃
        PitchDetection f1 = filter.process(d(440.0, 0.95, 100L));
        PitchDetection f2 = filter.process(d(440.0, 0.95, 123L));
        PitchDetection end = filter.process(PitchDetection.unvoiced(146L));
        assertFalse("reset 后短段第 1 帧应 unvoiced", f1.isVoiced());
        assertFalse("reset 后短段第 2 帧应 unvoiced", f2.isVoiced());
        assertFalse("段结束应透传 unvoiced", end.isVoiced());
    }

    /** 默认构造器应使用 minFrames=3：2 帧 voiced 全 unvoiced，第 3 帧 voiced。 */
    @Test
    public void defaultConstructor_usesMinFramesThree() {
        MinDurationFilter def = new MinDurationFilter();
        PitchDetection f1 = def.process(d(440.0, 0.95, 0L));
        PitchDetection f2 = def.process(d(440.0, 0.95, 23L));
        PitchDetection f3 = def.process(d(440.0, 0.95, 46L));

        assertFalse("默认 minFrames=3，第 1 帧应 unvoiced", f1.isVoiced());
        assertFalse("默认 minFrames=3，第 2 帧应 unvoiced", f2.isVoiced());
        assertTrue("默认 minFrames=3，第 3 帧应 voiced", f3.isVoiced());
    }

    /** 非法 minFrames 应抛 IllegalArgumentException。 */
    @Test(expected = IllegalArgumentException.class)
    public void invalidMinFrames_throws() {
        new MinDurationFilter(0);
    }

    /** 自定义 minFrames=1：第 1 帧 voiced 即确认，无需占位。 */
    @Test
    public void minFramesOne_firstFrameVoiced() {
        MinDurationFilter lenient = new MinDurationFilter(1);
        PitchDetection f1 = lenient.process(d(440.0, 0.95, 0L));
        assertTrue("minFrames=1，首帧即应 voiced", f1.isVoiced());
        assertEquals(440.0, f1.getFrequency(), 1.0);
    }
}
