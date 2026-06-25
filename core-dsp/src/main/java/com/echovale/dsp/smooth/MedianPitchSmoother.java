package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;

import java.util.Arrays;

/**
 * 概率门限 + 中值滤波平滑器（决策 D3 的第一、二环）。
 *
 * <p>处理逻辑：
 * <ol>
 *   <li>概率门限：若 {@code probability < threshold}，输出未发声。</li>
 *   <li>中值滤波：否则把当前频率写入环形窗口，输出最近 {@code windowSize} 帧的中值，
 *       从而剔除偶发离群点（如 YIN 的八度误差）。</li>
 * </ol>
 */
public class MedianPitchSmoother implements PitchSmoother {

    private final double probabilityThreshold;
    private final int windowSize;
    private final double[] window;
    private int size = 0;
    private int nextIdx = 0;

    public MedianPitchSmoother(double probabilityThreshold, int windowSize) {
        if (windowSize < 1) {
            throw new IllegalArgumentException("windowSize must be >= 1");
        }
        this.probabilityThreshold = probabilityThreshold;
        this.windowSize = windowSize;
        this.window = new double[windowSize];
    }

    @Override
    public PitchDetection process(PitchDetection input) {
        long ts = input.getTimestampMs();
        // 概率门限：未发声或概率不足 → 判为未发声段（决策 D3 第一环）
        if (!input.isVoiced() || input.getProbability() < probabilityThreshold) {
            return PitchDetection.unvoiced(ts);
        }
        // 中值滤波：频率写入环形窗口，输出最近 windowSize 帧的中值（决策 D3 第二环）
        window[nextIdx] = input.getFrequency();
        nextIdx = (nextIdx + 1) % windowSize;
        if (size < windowSize) {
            size++;
        }
        return new PitchDetection(medianOfFilled(), input.getProbability(), ts);
    }

    /**
     * 对环形窗口中已填充部分取中值：奇数取正中，偶数取中间两数均值。
     * 中值不依赖顺序，缓冲满时全部 windowSize 个槽均有效，直接拷贝 0..size-1 即可。
     */
    private double medianOfFilled() {
        double[] copy = new double[size];
        for (int i = 0; i < size; i++) {
            copy[i] = window[i];
        }
        Arrays.sort(copy);
        int mid = size / 2;
        if (size % 2 == 1) {
            return copy[mid];
        }
        return (copy[mid - 1] + copy[mid]) / 2.0;
    }

    @Override
    public void reset() {
        size = 0;
        nextIdx = 0;
        Arrays.fill(window, 0.0);
    }
}
