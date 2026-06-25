package com.echovale.dsp.queue;

import com.echovale.dsp.register.PitchEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * 内存环形回看缓冲（决策 D24：存 {@link PitchEvent}，30s 滑动窗口）。
 *
 * <p>管线 sink 把每个 PitchEvent 追加到此处；超出 30s 窗口的最旧条目自动淘汰。
 * 所有方法 synchronized，线程安全（采集线程写、UI 线程读快照）。
 *
 * <p>不存 float[] 帧——声区分类 deferred、无片段音频回放，30s 视觉回看仅需 PitchEvent。
 */
public final class ClipBuffer {

    /** 回看窗口：30 秒。 */
    private static final long WINDOW_MS = 30_000L;

    private final ArrayDeque<PitchEvent> entries = new ArrayDeque<>();

    /** 追加一条事件，并淘汰窗口外的旧条目。 */
    public synchronized void append(PitchEvent e) {
        entries.addLast(e);
        long cutoff = e.getTimeMs() - WINDOW_MS;
        while (!entries.isEmpty() && entries.peekFirst().getTimeMs() < cutoff) {
            entries.pollFirst();
        }
    }

    /** 返回当前缓冲的快照（插入顺序），调用方可安全遍历。 */
    public synchronized List<PitchEvent> snapshot() {
        return new ArrayList<>(entries);
    }

    /** 清空缓冲。 */
    public synchronized void clear() {
        entries.clear();
    }

    /** 当前条目数。 */
    public synchronized int size() {
        return entries.size();
    }
}
