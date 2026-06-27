package com.echovale.dsp.queue;

import com.echovale.dsp.register.PitchEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * 内存会话缓冲（决策 D24 v2：存完整会话 {@link PitchEvent}，无窗口淘汰）。
 *
 * <p>v1 有 30s 滑动窗口淘汰；v2 去掉淘汰，保留完整会话的所有 PitchEvent，
 * 供回放模式按时间范围查询。
 * 所有方法 synchronized，线程安全（采集线程写、UI 线程读快照）。
 */
public final class ClipBuffer {

    private final ArrayDeque<PitchEvent> entries = new ArrayDeque<>();

    /** 追加一条事件（v2 不再淘汰旧条目）。 */
    public synchronized void append(PitchEvent e) {
        entries.addLast(e);
    }

    /** 返回当前缓冲的完整快照（插入顺序），调用方可安全遍历。 */
    public synchronized List<PitchEvent> snapshot() {
        return new ArrayList<>(entries);
    }

    /** 返回指定时间范围内的事件（含 fromMs，不含 toMs）。 */
    public synchronized List<PitchEvent> getEventsInRange(long fromMs, long toMs) {
        List<PitchEvent> result = new ArrayList<>();
        for (PitchEvent e : entries) {
            long t = e.getTimeMs();
            if (t >= fromMs && t < toMs) {
                result.add(e);
            }
        }
        return result;
    }

    /** 删除所有时间戳大于 timeMs 的事件（定位截断用）。 */
    public synchronized void truncateAfter(long timeMs) {
        entries.removeIf(e -> e.getTimeMs() > timeMs);
    }

    /** 清空缓冲。 */
    public synchronized void clear() {
        entries.clear();
    }

    /** 当前条目数。 */
    public synchronized int size() {
        return entries.size();
    }

    /** 最早事件的时间戳（ms），空缓冲返回 -1。 */
    public synchronized long getFirstTimeMs() {
        PitchEvent first = entries.peekFirst();
        return first != null ? first.getTimeMs() : -1;
    }

    /** 最新事件的时间戳（ms），空缓冲返回 -1。 */
    public synchronized long getLastTimeMs() {
        PitchEvent last = entries.peekLast();
        return last != null ? last.getTimeMs() : -1;
    }
}
