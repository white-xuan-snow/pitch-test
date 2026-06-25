package com.echovale.dsp.queue;

import be.tarsos.dsp.io.TarsosDSPAudioFormat;
import be.tarsos.dsp.io.TarsosDSPAudioInputStream;
import com.echovale.dsp.audio.PcmConverters;

import java.io.IOException;

/**
 * 把 {@link PcmFrameQueue}（float 帧队列）适配为 TarsosDSP 的字节流。
 *
 * <p>TarsosDSP 的 {@link AudioDispatcher} 通过 {@link TarsosDSPAudioInputStream#read} 读取
 * <b>字节</b>（16-bit 有符号小端 PCM），内部再按 {@link TarsosDSPAudioFormat} 还原为 float。
 * 这里逐帧从队列取出 float[]，用 {@link PcmConverters#floatToPcm16} 预编码为字节缓冲，
 * 按需拷贝给调用方；单次 read 可跨多帧填满请求长度。
 *
 * <p>队列关闭且无待处理帧时 read 返回 -1（EOF），使 {@code dispatcher.run()} 自然结束。
 * 实时流长度未知，{@link #getFrameLength()} 返回 {@link TarsosDSPAudioFormat#NOT_SPECIFIED}。
 */
public class PcmFrameQueueInputStream implements TarsosDSPAudioInputStream {

    /** 统一输出格式：44100Hz / 16-bit / 单声道 / signed / little-endian。 */
    private static final TarsosDSPAudioFormat FORMAT =
            new TarsosDSPAudioFormat(44100, 16, 1, true, false);

    private final PcmFrameQueue queue;

    /** 当前帧预编码后的字节缓冲（每帧 float→PCM16 小端）；null 表示尚无可用帧。 */
    private byte[] currentBytes;
    /** 当前帧已读字节游标。 */
    private int cursor;

    public PcmFrameQueueInputStream(PcmFrameQueue queue) {
        this.queue = queue;
        this.currentBytes = null;
        this.cursor = 0;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int written = 0;
        while (written < length) {
            // 当前帧耗尽（或尚无帧）：取下一帧
            if (currentBytes == null || cursor >= currentBytes.length) {
                float[] frame;
                try {
                    frame = queue.take();
                } catch (InterruptedException e) {
                    // 被中断：恢复中断标志，返回已读字节（或 -1）
                    Thread.currentThread().interrupt();
                    break;
                }
                if (frame == null) {
                    // 队列已关闭且无待处理帧：EOF
                    break;
                }
                currentBytes = new byte[frame.length * 2];
                PcmConverters.floatToPcm16(frame, 0, frame.length, currentBytes);
                cursor = 0;
            }
            // 从当前帧拷贝尽可能多的字节
            int available = currentBytes.length - cursor;
            int toCopy = Math.min(length - written, available);
            System.arraycopy(currentBytes, cursor, buffer, offset + written, toCopy);
            cursor += toCopy;
            written += toCopy;
        }
        // 一字节都没写出（队列关闭且空）→ -1；否则返回实际写出数
        return written == 0 ? -1 : written;
    }

    @Override
    public long skip(long n) throws IOException {
        long skipped = 0;
        byte[] discard = new byte[4096];
        while (skipped < n) {
            int toRead = (int) Math.min(discard.length, n - skipped);
            int r = read(discard, 0, toRead);
            if (r == -1) {
                break;
            }
            skipped += r;
        }
        return skipped;
    }

    @Override
    public void close() throws IOException {
        queue.close();
    }

    @Override
    public TarsosDSPAudioFormat getFormat() {
        return FORMAT;
    }

    @Override
    public long getFrameLength() {
        // 实时流长度未知
        return TarsosDSPAudioFormat.NOT_SPECIFIED;
    }
}
