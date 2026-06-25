package com.echovale.dsp;

/**
 * 一次原始音高检测的结果（来自 YIN 等检测器）。
 *
 * <ul>
 *   <li>{@code frequency}：基频(Hz)；{@code <=0} 表示未发声/噪声。</li>
 *   <li>{@code probability}：检测置信度 0..1（YIN 的概率/明确度）。</li>
 *   <li>{@code timestampMs}：时间戳(ms)，供平滑器计算帧间时间差。</li>
 * </ul>
 *
 * <p>不可变值对象。
 */
public final class PitchDetection {

    private final double frequency;
    private final double probability;
    private final long timestampMs;

    public PitchDetection(double frequency, double probability, long timestampMs) {
        this.frequency = frequency;
        this.probability = probability;
        this.timestampMs = timestampMs;
    }

    /** 未发声的占位实例（频率 0、概率 0）。 */
    public static PitchDetection unvoiced(long timestampMs) {
        return new PitchDetection(0.0, 0.0, timestampMs);
    }

    /** 是否为有声：频率大于 0。 */
    public boolean isVoiced() {
        return frequency > 0.0;
    }

    public double getFrequency() {
        return frequency;
    }

    public double getProbability() {
        return probability;
    }

    public long getTimestampMs() {
        return timestampMs;
    }
}
