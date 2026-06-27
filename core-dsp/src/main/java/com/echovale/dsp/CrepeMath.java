package com.echovale.dsp;

/**
 * CREPE 输出解码的纯 Java 数学工具（v6 Task 4）。
 *
 * <p>不依赖 Android/TFLite，可在普通 JVM 上单元测试。负责把 CREPE tiny 模型
 * 输出的 360-bin 概率分布解码为 {@link PitchDetection}：
 * <ol>
 *   <li>{@link #argmax(float[])}：在 360 个 bin 中找最大概率索引 idx。</li>
 *   <li>{@link #parabolicInterp(double, double, double)}：用 idx-1/idx/idx+1 三点
 *       拟合抛物线，求顶点相对 idx 的亚 bin 偏移 p，得到亚 bin 精度的峰值位置。</li>
 *   <li>{@link #binToFrequency(int)}：把 bin（含小数偏移）映射为频率 Hz。</li>
 * </ol>
 *
 * <h3>频率映射公式</h3>
 * <pre>{@code
 * frequency = 32.70 * 2^(bin / 60.0)
 * }</pre>
 * 60 bin/八度，360 bin 共 6 个八度：bin 0 → 32.70 Hz，bin 360 → ≈2093 Hz。
 * （注：本工程采用非标准标注，32.70 Hz 记作 "C2"，故 "C6" = 523.20 Hz。）
 *
 * <h3>抛物线插值公式</h3>
 * <pre>{@code
 * p = 0.5 * (left - right) / (left - 2*center + right)
 * }</pre>
 * 当分母为 0（对称峰，left == right）时退化为顶点恰在中心，安全返回 0。
 */
public final class CrepeMath {

    /** bin 0 对应的基频（Hz）。 */
    private static final double BASE_FREQUENCY = 32.70;
    /** 每八度的 bin 数。 */
    private static final double BINS_PER_OCTAVE = 60.0;
    /** 抛物线插值分母绝对值小于此阈值视为退化（对称峰），直接返回 0 偏移。 */
    private static final double DENOM_EPSILON = 1e-12;

    private CrepeMath() {}

    /**
     * bin → 频率（Hz）。整数 bin 版本，供外部直接查询与单元测试。
     *
     * @param bin bin 索引（0..359）
     * @return 对应频率 Hz
     */
    public static double binToFrequency(int bin) {
        return binToFrequencyDouble((double) bin);
    }

    /**
     * bin → 频率（Hz）。双精度 bin 版本，支持抛物线插值后的亚 bin 偏移。
     */
    private static double binToFrequencyDouble(double bin) {
        return BASE_FREQUENCY * Math.pow(2.0, bin / BINS_PER_OCTAVE);
    }

    /**
     * 抛物线插值：用相邻三点 (left, center, right) 拟合抛物线，返回顶点相对 center 的偏移。
     *
     * <p>偏移为正 → 真实峰值在 center 右侧；为负 → 在左侧；为 0 → 恰在中心。
     * 当分母 {@code left - 2*center + right} 为 0（对称峰，抛物线退化）时返回 0。
     *
     * @return 亚 bin 偏移量，范围约 [-0.5, +0.5]
     */
    public static double parabolicInterp(double left, double center, double right) {
        double denom = left - 2.0 * center + right;
        if (Math.abs(denom) < DENOM_EPSILON) {
            return 0.0;
        }
        return 0.5 * (left - right) / denom;
    }

    /**
     * 返回数组中最大元素的索引。空数组返回 -1。
     */
    public static int argmax(float[] arr) {
        if (arr == null || arr.length == 0) {
            return -1;
        }
        int best = 0;
        float bestVal = arr[0];
        for (int i = 1; i < arr.length; i++) {
            if (arr[i] > bestVal) {
                bestVal = arr[i];
                best = i;
            }
        }
        return best;
    }

    /**
     * 完整解码 CREPE 输出：360-bin 概率分布 → {@link PitchDetection}。
     *
     * <p>流程：argmax → 抛物线插值精修 → bin 转频率；置信度取最大概率并钳制到 [0,1]。
     * 边界 bin（0 或 359）的越界邻点按 0 处理。
     *
     * @param probs      CREPE 输出概率分布，长度通常为 360
     * @param timestampMs 本次推理对应的时间戳（ms）
     * @return 解码后的音高检测结果；probs 为空时返回 unvoiced
     */
    public static PitchDetection decode(float[] probs, long timestampMs) {
        if (probs == null || probs.length == 0) {
            return PitchDetection.unvoiced(timestampMs);
        }
        int idx = argmax(probs);
        double center = probs[idx];
        double left = (idx > 0) ? probs[idx - 1] : 0.0;
        double right = (idx < probs.length - 1) ? probs[idx + 1] : 0.0;

        double offset = parabolicInterp(left, center, right);
        double finalBin = idx + offset;
        double frequency = binToFrequencyDouble(finalBin);

        double confidence = center;
        if (confidence < 0.0) confidence = 0.0;
        else if (confidence > 1.0) confidence = 1.0;

        return new PitchDetection(frequency, confidence, timestampMs);
    }
}
