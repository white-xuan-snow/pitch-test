package com.echovale.dsp.queue;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 有界 PCM 帧队列（决策 D15 丢最旧背压 / D22 容量）。
 *
 * <p>生产者（音频源）与消费者（TarsosDSP dispatcher）解耦：满时丢弃最旧帧以保证实时性、
 * 避免阻塞采集线程。{@link #take()} 阻塞至有帧或被关闭；关闭后排空已有帧后返回 null，
 * 使消费方流读到 EOF 自然结束。
 */
public class PcmFrameQueue {

    private final ArrayBlockingQueue<float[]> queue;
    private volatile boolean closed = false;

    public PcmFrameQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity 必须为正: " + capacity);
        }
        this.queue = new ArrayBlockingQueue<>(capacity);
    }

    /**
     * 非阻塞入队；满时丢弃最旧帧再入队（D15 背压）。
     * 适用于实时录制：保证采集线程不阻塞，宁可丢旧也要保持实时性。
     *
     * @return 入队成功返回 true（含丢最旧后入队）
     */
    public boolean offer(float[] frame) {
        if (frame == null) {
            return false;
        }
        if (!queue.offer(frame)) {
            queue.poll();      // 丢最旧
            queue.offer(frame); // 再次尝试（容量>=1 必成功）
        }
        return true;
    }

    /**
     * 阻塞入队；满时等待消费者取走再入队，不丢帧。
     * 适用于文件离线解码：必须全量处理，不允许丢帧。
     *
     * <p>队列关闭后返回 false，使生产方（解码线程）能及时退出。
     * 用 50ms 超时轮询，保证 close() 能被及时响应。
     *
     * @return 入队成功返回 true；队列已关闭返回 false
     */
    public boolean offerBlocking(float[] frame) {
        if (frame == null) {
            return false;
        }
        while (!closed) {
            try {
                if (queue.offer(frame, 50, TimeUnit.MILLISECONDS)) {
                    return true;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    /**
     * 阻塞取出下一帧。关闭后排空已有帧后返回 null。
     *
     * @return 下一帧，或 null（已关闭且无待处理帧）
     */
    public float[] take() throws InterruptedException {
        while (true) {
            if (closed && queue.isEmpty()) {
                return null;
            }
            float[] f = queue.poll(50, TimeUnit.MILLISECONDS);
            if (f != null) {
                return f;
            }
            // 超时：循环复查 closed 状态
        }
    }

    /** 关闭队列：不再阻塞 take，已入队帧仍可被排空。 */
    public void close() {
        closed = true;
    }

    public boolean isClosed() {
        return closed;
    }

    /** 当前待处理帧数（诊断/测试用）。 */
    public int size() {
        return queue.size();
    }
}
