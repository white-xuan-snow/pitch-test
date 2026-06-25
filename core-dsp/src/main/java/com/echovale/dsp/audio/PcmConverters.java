package com.echovale.dsp.audio;

/**
 * 16-bit 有符号小端 PCM 与 float[-1,1] 互转工具（决策 D1 统一格式 / D13 PCM_16BIT 降级）。
 *
 * <p>解码：{@code short / 32768.0}；编码：{@code round(f * 32768)} 后钳位到 [-32768, 32767]，
 * 保证与解码对称——{@code -1.0 ↔ -32768}、{@code +1.0 → 32767(钳位)}。多声道按均值降混为单声道。
 */
public final class PcmConverters {

    private PcmConverters() {
    }

    /**
     * 16-bit 有符号小端 PCM → 单声道 float。
     *
     * @param pcmLe   字节 PCM（小端）
     * @param off      起始字节偏移
     * @param frames   帧数
     * @param channels 声道数（多声道求均值降混）
     * @param outMono  输出缓冲，长度需 &gt;= frames
     */
    public static void pcm16ToFloat(byte[] pcmLe, int off, int frames, int channels, float[] outMono) {
        for (int i = 0; i < frames; i++) {
            double sum = 0.0;
            for (int c = 0; c < channels; c++) {
                int idx = off + (i * channels + c) * 2;
                short s = (short) ((pcmLe[idx + 1] << 8) | (pcmLe[idx] & 0xFF));
                sum += s / 32768.0;
            }
            outMono[i] = (float) (sum / channels);
        }
    }

    /**
     * float[-1,1] → 16-bit 有符号小端 PCM 字节（越界钳位）。
     *
     * @param samples 输入 float
     * @param offset  起始偏移
     * @param frames  样本数
     * @param outLe   输出字节缓冲，长度需 &gt;= frames*2
     */
    public static void floatToPcm16(float[] samples, int offset, int frames, byte[] outLe) {
        for (int i = 0; i < frames; i++) {
            float f = samples[offset + i];
            int s = Math.round(f * 32768f);
            if (s > 32767) {
                s = 32767;
            }
            if (s < -32768) {
                s = -32768;
            }
            int o = i * 2;
            outLe[o] = (byte) (s & 0xFF);
            outLe[o + 1] = (byte) ((s >> 8) & 0xFF);
        }
    }
}
