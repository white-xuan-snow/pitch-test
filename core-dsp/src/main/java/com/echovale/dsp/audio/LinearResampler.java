package com.echovale.dsp.audio;

/**
 * 线性插值重采样器（决策 D1 统一 44100Hz；用于 FileDecodeSource / MicrophoneSource 降采样到 44100）。
 *
 * <p>状态化：跨 buffer 保留末样本 {@code prevSample} 与分数读位置 {@code nextOutPos}，保证拼接处连续。
 * {@code ratio = srcRate / dstRate}；每个输出样本在输入流中前进 {@code ratio} 个样本，
 * 并在 {@code floor(p)} 与 {@code floor(p)+1} 之间线性插值。左边界（base == inOffset-1）用 prevSample，
 * 右边界（需下一 buffer 首样本时）则延迟到下次调用，从而做到分块处理与一次性处理结果一致。
 */
public class LinearResampler {

    private final double ratio;
    private double nextOutPos;   // 下一个输出样本对应的输入流位置（全局，输入样本单位）
    private long inOffset;        // 当前 buffer 起始的全局输入索引
    private float prevSample;     // 上一 buffer 的最后一个样本（左边界插值用）

    public LinearResampler(double srcRate, double dstRate) {
        if (dstRate <= 0.0) {
            throw new IllegalArgumentException("dstRate 必须为正: " + dstRate);
        }
        this.ratio = srcRate / dstRate;
        this.nextOutPos = 0.0;
        this.inOffset = 0L;
        this.prevSample = 0.0f;
    }

    /**
     * 把 in[0..inLen) 重采样写入 out，返回写出样本数。
     *
     * <p>产出条件：s0 可用（base ∈ [inOffset-1, inOffset+inLen-1]）且
     * s1 可用（frac==0 不需 s1，否则需 base+1 <= inOffset+inLen-1）。
     *
     * @param outMax out 缓冲最多可写样本数
     * @return 实际写出样本数
     */
    public int process(float[] in, int inLen, float[] out, int outMax) {
        int produced = 0;
        long lastIdx = inOffset + inLen - 1; // 当前 buffer 最后一个全局索引
        while (produced < outMax) {
            double p = nextOutPos;
            long base = (long) Math.floor(p);
            double frac = p - base;
            // s0 可用：base 必须在 [inOffset-1, lastIdx]
            if (base < inOffset - 1 || base > lastIdx) {
                break;
            }
            // s1 可用：frac==0 不需要 s1，否则需 base+1 <= lastIdx
            boolean needNext = frac > 0.0;
            if (needNext && base + 1 > lastIdx) {
                break;
            }
            float s0 = (base == inOffset - 1) ? prevSample : in[(int) (base - inOffset)];
            float s1;
            if (needNext) {
                s1 = in[(int) (base - inOffset + 1)];
            } else {
                s1 = s0; // frac==0 时未使用
            }
            out[produced++] = s0 + (float) frac * (s1 - s0);
            nextOutPos += ratio;
        }
        // 更新跨 buffer 状态
        if (inLen > 0) {
            prevSample = in[inLen - 1];
            inOffset += inLen;
        }
        return produced;
    }

    /** 清空状态，回到初始。 */
    public void reset() {
        nextOutPos = 0.0;
        inOffset = 0L;
        prevSample = 0.0f;
    }
}
