package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * {@link ConfidenceFilter} 的 TDD 测试（普通 JVM，无需设备）。
 *
 * <p>覆盖：未发声透传、高置信 voiced 透传、低置信 voiced 转 unvoiced、
 * 边界（恰好等于/略低于门限）、默认构造器门限=0.4、reset 不抛异常、时间戳保留。
 */
public class ConfidenceFilterTest {

    private static PitchDetection d(double freq, double prob, long t) {
        return new PitchDetection(freq, prob, t);
    }

    /** 1. 未发声输入应原样透传。 */
    @Test
    public void process_unvoicedInput_passesThrough() {
        ConfidenceFilter filter = new ConfidenceFilter(0.4);
        PitchDetection input = PitchDetection.unvoiced(123L);
        PitchDetection out = filter.process(input);
        assertFalse("未发声输入应保持未发声", out.isVoiced());
        assertSame("未发声输入应原样返回（同一对象）", input, out);
    }

    /** 2. 高置信 voiced（prob=0.8，门限=0.4）应原样透传。 */
    @Test
    public void process_confidentVoiced_passesThrough() {
        ConfidenceFilter filter = new ConfidenceFilter(0.4);
        PitchDetection input = d(440.0, 0.8, 50L);
        PitchDetection out = filter.process(input);
        assertTrue("高置信 voiced 应保持发声", out.isVoiced());
        assertSame("高置信 voiced 应原样返回（同一对象）", input, out);
        assertEquals(440.0, out.getFrequency(), 0.0);
    }

    /** 3. 低置信 voiced（prob=0.3，门限=0.4）应转为未发声，频率=0。 */
    @Test
    public void process_lowConfidenceVoiced_convertedToUnvoiced() {
        ConfidenceFilter filter = new ConfidenceFilter(0.4);
        PitchDetection input = d(440.0, 0.3, 77L);
        PitchDetection out = filter.process(input);
        assertFalse("低置信 voiced 应转为未发声", out.isVoiced());
        assertEquals("频率应为 0", 0.0, out.getFrequency(), 0.0);
    }

    /** 4. 恰好等于门限（prob=0.4，门限=0.4）应透传（>= 比较）。 */
    @Test
    public void process_exactlyAtThreshold_passesThrough() {
        ConfidenceFilter filter = new ConfidenceFilter(0.4);
        PitchDetection input = d(440.0, 0.4, 99L);
        PitchDetection out = filter.process(input);
        assertTrue("恰好等于门限应保持发声（>= 比较）", out.isVoiced());
        assertSame("恰好等于门限应原样返回", input, out);
    }

    /** 5. 略低于门限（prob=0.39，门限=0.4）应转为未发声。 */
    @Test
    public void process_justBelowThreshold_convertedToUnvoiced() {
        ConfidenceFilter filter = new ConfidenceFilter(0.4);
        PitchDetection input = d(440.0, 0.39, 88L);
        PitchDetection out = filter.process(input);
        assertFalse("略低于门限应转为未发声", out.isVoiced());
        assertEquals("频率应为 0", 0.0, out.getFrequency(), 0.0);
    }

    /** 6. 默认构造器应使用门限 0.4：prob=0.4 透传，prob=0.39 转未发声。 */
    @Test
    public void defaultConstructor_usesThreshold04() {
        ConfidenceFilter filter = new ConfidenceFilter();
        // 边界上侧：0.4 应透传
        PitchDetection atBoundary = filter.process(d(440.0, 0.4, 1L));
        assertTrue("默认门限下 prob=0.4 应保持发声", atBoundary.isVoiced());
        // 边界下侧：0.39 应转未发声
        PitchDetection justBelow = filter.process(d(440.0, 0.39, 2L));
        assertFalse("默认门限下 prob=0.39 应转为未发声", justBelow.isVoiced());
    }

    /** 7. reset() 不应抛异常（接口要求，无内部状态）。 */
    @Test
    public void reset_doesNotCrash() {
        ConfidenceFilter filter = new ConfidenceFilter(0.4);
        filter.process(d(440.0, 0.3, 0L));
        filter.reset(); // 不应抛异常
        // reset 后仍能正常处理
        PitchDetection out = filter.process(d(440.0, 0.8, 10L));
        assertTrue("reset 后应能正常处理高置信 voiced", out.isVoiced());
    }

    /** 8. 被过滤为 unvoiced 的输出应保留原始时间戳。 */
    @Test
    public void process_preservesTimestamp() {
        ConfidenceFilter filter = new ConfidenceFilter(0.4);
        long ts = 12345L;
        PitchDetection out = filter.process(d(440.0, 0.2, ts));
        assertFalse("应转为未发声", out.isVoiced());
        assertEquals("时间戳应保留", ts, out.getTimestampMs());
    }
}
