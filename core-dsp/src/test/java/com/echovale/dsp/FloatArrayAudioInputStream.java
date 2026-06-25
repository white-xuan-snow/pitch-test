package com.echovale.dsp;

import be.tarsos.dsp.io.TarsosDSPAudioFormat;
import be.tarsos.dsp.io.TarsosDSPAudioInputStream;

import java.io.IOException;

/**
 * 测试用：将内存 float[] 单声道采样包装为 {@link TarsosDSPAudioInputStream}。
 *
 * <p>TarsosDSP 的流接口读取的是 <b>字节</b>（非 float），内部按
 * {@link TarsosDSPAudioFormat} 的 sampleSizeInBits / 大小端还原为 float。
 * 这里把 float[-1,1] 编码为 16-bit 有符号小端 PCM 字节流。
 */
class FloatArrayAudioInputStream implements TarsosDSPAudioInputStream {

    private final byte[] data;
    private int position = 0;
    private final TarsosDSPAudioFormat format;
    private final long frameLength;

    FloatArrayAudioInputStream(float[] samples, float sampleRate) {
        // float[-1,1] → 16-bit signed little-endian
        data = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; i++) {
            double clamped = Math.max(-1.0, Math.min(1.0, samples[i]));
            short s = (short) (clamped * 32767.0);
            data[2 * i] = (byte) (s & 0xFF);
            data[2 * i + 1] = (byte) ((s >> 8) & 0xFF);
        }
        // 44100Hz, 16-bit, 单声道, signed=true(PCM_SIGNED), bigEndian=false(little-endian)
        // 注意：参数顺序同 javax.sound.sampled.AudioFormat —— 第4参 signed，第5参 bigEndian
        format = new TarsosDSPAudioFormat(sampleRate, 16, 1, true, false);
        frameLength = samples.length;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int remaining = data.length - position;
        if (remaining <= 0) {
            return -1;
        }
        int toRead = Math.min(length, remaining);
        System.arraycopy(data, position, buffer, offset, toRead);
        position += toRead;
        return toRead;
    }

    @Override
    public long skip(long bytes) throws IOException {
        long toSkip = Math.min(bytes, data.length - position);
        position += (int) toSkip;
        return toSkip;
    }

    @Override
    public void close() throws IOException {
        // 无资源需释放
    }

    @Override
    public TarsosDSPAudioFormat getFormat() {
        return format;
    }

    @Override
    public long getFrameLength() {
        return frameLength;
    }
}
