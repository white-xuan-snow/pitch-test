package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;

/**
 * 最短持续时间过滤器（v6 Task 7）。
 *
 * <p>连续 voiced 帧数 &lt; {@code minFrames} 的段视为噪声丢弃（输出 unvoiced 占位）。
 * 达到 {@code minFrames} 后开始正常输出 voiced。
 *
 * <p>策略（尾部发射 / tail-emission）：由于 {@link PitchSmoother#process} 是一进一出接口，
 * 无法对已发出的帧做追溯纠正，故采用延迟确认——每段 voiced 的前 {@code minFrames-1} 帧
 * 输出 unvoiced 占位，从第 {@code minFrames} 帧起开始透传 voiced。这样短段（&lt; minFrames）
 * 自然全部输出为 unvoiced，长段仅损失约 {@code (minFrames-1) × 23ms} 的起音延迟。
 *
 * <p>帧间隔 ≈ 23ms（1024/44100），默认 {@code minFrames=3} ≈ 70ms，可滤除 &le; 50ms 的瞬态噪声。
 * 实现 {@link PitchSmoother}，可插入平滑链。
 */
public class MinDurationFilter implements PitchSmoother {

    private final int minFrames;
    private int consecutiveVoiced = 0;

    /**
     * @param minFrames 最短持续帧数阈值，&lt; 1 视为非法。
     */
    public MinDurationFilter(int minFrames) {
        if (minFrames < 1) {
            throw new IllegalArgumentException("minFrames must be >= 1");
        }
        this.minFrames = minFrames;
    }

    /** 默认 minFrames=3（≈ 70ms @ 23ms/帧）。 */
    public MinDurationFilter() {
        this(3);
    }

    @Override
    public PitchDetection process(PitchDetection input) {
        long ts = input.getTimestampMs();
        if (input.isVoiced()) {
            consecutiveVoiced++;
            if (consecutiveVoiced >= minFrames) {
                // 段已确认：透传 voiced
                return input;
            }
            // 未达 minFrames：输出 unvoiced 占位（短段在此被丢弃）
            return PitchDetection.unvoiced(ts);
        }
        // 未发声：透传并重置连续计数（段结束）
        consecutiveVoiced = 0;
        return input;
    }

    @Override
    public void reset() {
        consecutiveVoiced = 0;
    }
}
