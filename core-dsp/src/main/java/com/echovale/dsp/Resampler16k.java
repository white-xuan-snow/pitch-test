package com.echovale.dsp;

/**
 * CREPE 专用 44100Hz → 16000Hz 线性插值重采样器（v6 Task 3）。
 *
 * <p>无状态静态工具：CREPE tiny 模型输入要求 16kHz PCM，而 app 采集/解码统一为 44100Hz，
 * 故在送入推理前需先把每帧 1024@44.1k 重采样为 ≈371@16k。
 *
 * <p>线性插值：对第 i 个输出样本，计算对应输入索引 srcIdx = i * 44100 / 16000，
 * 在 floor(srcIdx) 与 floor(srcIdx)+1 之间线性插值；末样本越界时直接取最后一个输入样本。
 */
public final class Resampler16k {
    private static final double SRC_RATE = 44100.0;
    private static final double DST_RATE = 16000.0;
    private static final double RATIO = DST_RATE / SRC_RATE;

    private Resampler16k() {}

    public static float[] resample(float[] input44100) {
        if (input44100 == null || input44100.length == 0) return new float[0];
        int outLen = (int) (input44100.length * RATIO);
        float[] output = new float[outLen];
        for (int i = 0; i < outLen; i++) {
            double srcIdx = i / RATIO;  // = i * SRC_RATE / DST_RATE
            int idx0 = (int) srcIdx;
            double frac = srcIdx - idx0;
            if (idx0 + 1 < input44100.length) {
                output[i] = (float) (input44100[idx0] * (1.0 - frac) + input44100[idx0 + 1] * frac);
            } else {
                output[i] = input44100[idx0];
            }
        }
        return output;
    }
}
