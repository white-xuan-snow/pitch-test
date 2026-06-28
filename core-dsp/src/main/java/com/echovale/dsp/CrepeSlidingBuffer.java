package com.echovale.dsp;

/**
 * CREPE 滑动窗口环形缓冲（v7 TDD）。
 *
 * <p>用于 {@link CrepePitchDetector} 的滑动窗口推理：每次 {@code acceptFrame} 只传入
 * 新样本（hop 大小，如 512@44.1k 重采样后约 186@16k），缓冲累积到固定容量（1024@16k）
 * 后，每次追加都触发一次推理——取最新 1024 样本送入 TFLite 模型。
 *
 * <h3>语义</h3>
 * <ul>
 *   <li>未填满前 {@link #isFull()} 返回 false，调用方应跳过推理（短样本会出垃圾结果）</li>
 *   <li>填满后保留最新 {@code capacity} 个样本，旧样本被滑出</li>
 *   <li>{@link #snapshot(float[])} 按时间顺序（旧→新）输出最近 {@code capacity} 个样本</li>
 * </ul>
 *
 * <h3>线程安全</h3>
 * <p>非线程安全。设计为单生产者（采集线程调 acceptFrame → append）单消费者（管线线程
 * 调 poll），append 与 snapshot 不会并发。{@link CrepePitchDetector} 用 volatile
 * latest 保证推理结果的可见性，缓冲本身无需同步。
 *
 * <h3>实现</h3>
 * <p>环形数组 + 写指针 + 计数。追加超过容量时只保留末尾 {@code capacity} 个，避免
 * 不必要的拷贝。{@link #snapshot} 通过两次 {@code System.arraycopy} 处理回绕。
 */
public class CrepeSlidingBuffer {

    private final float[] buf;
    private final int capacity;
    /** 写指针：下一个写入位置，范围 [0, capacity)。 */
    private int head;
    /** 当前已累积的样本数，范围 [0, capacity]。 */
    private int count;

    public CrepeSlidingBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be > 0, got " + capacity);
        }
        this.capacity = capacity;
        this.buf = new float[capacity];
        this.head = 0;
        this.count = 0;
    }

    /**
     * 追加新样本。若追加后超过容量，自动丢弃最旧的样本。
     * 追加空数组是无操作。
     */
    public void append(float[] samples) {
        if (samples == null || samples.length == 0) return;

        // 若单次追加就超过容量，只保留末尾 capacity 个
        int toWrite = samples.length;
        int srcStart = 0;
        if (toWrite >= capacity) {
            srcStart = toWrite - capacity;
            toWrite = capacity;
            // 直接覆盖整个缓冲，重置为满状态：head=0, count=capacity
            System.arraycopy(samples, srcStart, buf, 0, capacity);
            head = 0;
            count = capacity;
            return;
        }

        // 常规追加：分两段写入（可能回绕）
        // 先丢弃将被覆盖的旧样本（通过 count 上限自然处理）
        int firstPart = Math.min(toWrite, capacity - head);
        System.arraycopy(samples, 0, buf, head, firstPart);
        int secondPart = toWrite - firstPart;
        if (secondPart > 0) {
            System.arraycopy(samples, firstPart, buf, 0, secondPart);
        }
        head = (head + toWrite) % capacity;
        count = Math.min(count + toWrite, capacity);
    }

    /** 缓冲是否已填满（达到容量）。 */
    public boolean isFull() {
        return count >= capacity;
    }

    /** 当前已累积的样本数（0 ~ capacity）。 */
    public int size() {
        return count;
    }

    /**
     * 把最近 {@code capacity} 个样本按时间顺序（旧→新）复制到 out。
     * 调用前应先检查 {@link #isFull()}；out.length 必须等于 capacity。
     */
    public void snapshot(float[] out) {
        if (out == null || out.length != capacity) {
            throw new IllegalArgumentException(
                "out.length must equal capacity " + capacity + ", got "
                    + (out == null ? "null" : out.length));
        }
        if (count == 0) return;

        // 若未填满，只复制已有部分（理论上调用方应先 isFull() 判断）
        int toCopy = Math.min(count, capacity);
        // 快照逻辑：head 指向下一个写入位置，即最新样本的下一个位置
        // 第一个样本（最旧）的位置 = (head - count + capacity) % capacity
        int start = (head - count + capacity) % capacity;
        int firstPart = Math.min(toCopy, capacity - start);
        System.arraycopy(buf, start, out, 0, firstPart);
        int secondPart = toCopy - firstPart;
        if (secondPart > 0) {
            System.arraycopy(buf, 0, out, firstPart, secondPart);
        }
    }
}
