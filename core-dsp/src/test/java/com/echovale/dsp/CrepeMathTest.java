package com.echovale.dsp;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * CREPE 输出解码的纯 Java 数学逻辑测试（v6 Task 4，TDD）。
 *
 * <p>这些测试不依赖 Android/TFLite，只验证 {@link CrepeMath} 的：
 * <ul>
 *   <li>bin → 频率映射（C2~C7，每八度 60 bin）</li>
 *   <li>抛物线插值偏移（峰值精修）</li>
 *   <li>argmax（最大概率 bin 索引）</li>
 *   <li>完整解码流程（probs[360] → PitchDetection）</li>
 * </ul>
 */
public class CrepeMathTest {

    // ===== binToFrequency：32.70 * 2^(bin/60)，60 bin/八度，C2(32.70Hz)~C7(2093Hz) =====

    @Test
    public void binToFrequency_bin0_returnsC2() {
        // bin 0 → 32.70 Hz（C2）
        assertEquals(32.70, CrepeMath.binToFrequency(0), 0.01);
    }

    @Test
    public void binToFrequency_bin60_returnsC3() {
        // bin 60 → 65.41 Hz（C3，比 C2 高一个八度）
        assertEquals(65.41, CrepeMath.binToFrequency(60), 0.01);
    }

    @Test
    public void binToFrequency_bin240_returnsC6() {
        // bin 240 → 32.70 * 2^(240/60) = 32.70 * 16 = 523.20 Hz
        // （task 非标准标注下 "C6" = 32.70*2^4 = 523.20；标准音乐标注该值为 C5）
        // 注：原 spec 此处误写为 1046.50（那是 bin 300 的值），已按 FINAL DECISION 公式修正
        assertEquals(523.20, CrepeMath.binToFrequency(240), 0.1);
    }

    // ===== parabolicInterp：p = 0.5*(left-right)/(left-2*center+right) =====

    @Test
    public void parabolicInterp_peakAtCenter_returnsZero() {
        // 对称峰：left == right，顶点恰在中心，偏移应为 0
        // 注意：此用例分母为 0（退化为对称抛物线），实现必须安全返回 0
        assertEquals(0.0, CrepeMath.parabolicInterp(0.5, 1.0, 0.5), 0.001);
    }

    @Test
    public void parabolicInterp_peakRightOfCenter_returnsPositive() {
        // 右侧高于左侧 → 真实峰值在中心右侧，偏移 > 0
        double offset = CrepeMath.parabolicInterp(0.3, 1.0, 0.9);
        assertTrue("expected positive offset, got " + offset, offset > 0);
    }

    @Test
    public void parabolicInterp_peakLeftOfCenter_returnsNegative() {
        // 左侧高于右侧 → 真实峰值在中心左侧，偏移 < 0
        double offset = CrepeMath.parabolicInterp(0.9, 1.0, 0.3);
        assertTrue("expected negative offset, got " + offset, offset < 0);
    }

    // ===== argmax =====

    @Test
    public void argmax_simpleCase_returnsMaxIndex() {
        float[] arr = {0.1f, 0.5f, 0.9f, 0.3f};
        assertEquals(2, CrepeMath.argmax(arr));
    }

    // ===== decode：完整解码 probs[360] → PitchDetection =====

    @Test
    public void decodeCrepeOutput_pureToneAtBin60_returnsC3() {
        // 构造一个 360-bin 概率向量，在 bin 60 处放对称峰
        // 对称峰 → 抛物线插值偏移为 0 → finalBin = 60 → 频率 = C3 ≈ 65.41 Hz
        float[] probs = new float[360];
        probs[59] = 0.5f;
        probs[60] = 1.0f;
        probs[61] = 0.5f;
        PitchDetection result = CrepeMath.decode(probs, 0L);
        assertEquals(65.41, result.getFrequency(), 0.1);
    }

    @Test
    public void decodeCrepeOutput_confidenceIsMaxProbClampedToOne() {
        // 最大概率 1.0 → 置信度应为 1.0
        float[] probs = new float[360];
        probs[60] = 1.0f;
        PitchDetection result = CrepeMath.decode(probs, 123L);
        assertEquals(1.0, result.getProbability(), 0.001);
        assertEquals(123L, result.getTimestampMs());
    }
}
