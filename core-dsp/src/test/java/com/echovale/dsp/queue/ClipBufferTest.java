package com.echovale.dsp.queue;

import com.echovale.dsp.register.PitchEvent;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * {@link ClipBuffer} 的 TDD 测试（v2：完整会话保留，无窗口淘汰）。
 *
 * <p>覆盖全保留、插入顺序、空快照、时间范围查询、首末时间戳、清空。
 */
public class ClipBufferTest {

    /** 助手：构造 t 毫秒处的 A4 发声事件。 */
    private static PitchEvent ev(long t) {
        return new PitchEvent(t, 440.0, 69, "A4", 0.0, 0.99, true);
    }

    @Test
    public void appendMultiple_allRetained() {
        ClipBuffer buf = new ClipBuffer();
        for (long t = 0; t < 60000; t += 1000) {
            buf.append(ev(t));
        }
        // v2: 不再淘汰，60 条全部保留
        assertEquals(60, buf.snapshot().size());
    }

    @Test
    public void snapshot_preservesInsertionOrder() {
        ClipBuffer buf = new ClipBuffer();
        buf.append(ev(0));
        buf.append(ev(1000));
        buf.append(ev(2000));
        List<PitchEvent> snap = buf.snapshot();
        assertEquals(3, snap.size());
        assertEquals(0, snap.get(0).getTimeMs());
        assertEquals(1000, snap.get(1).getTimeMs());
        assertEquals(2000, snap.get(2).getTimeMs());
    }

    @Test
    public void snapshot_empty_returnsEmpty() {
        ClipBuffer buf = new ClipBuffer();
        assertTrue(buf.snapshot().isEmpty());
    }

    @Test
    public void getEventsInRange_returnsOnlyMatchingEvents() {
        ClipBuffer buf = new ClipBuffer();
        buf.append(ev(0));
        buf.append(ev(1000));
        buf.append(ev(2000));
        buf.append(ev(3000));
        buf.append(ev(4000));
        // 查询 [1000, 4000) → 应返回 t=1000, 2000, 3000
        List<PitchEvent> result = buf.getEventsInRange(1000, 4000);
        assertEquals(3, result.size());
        assertEquals(1000, result.get(0).getTimeMs());
        assertEquals(2000, result.get(1).getTimeMs());
        assertEquals(3000, result.get(2).getTimeMs());
    }

    @Test
    public void getEventsInRange_emptyRange_returnsEmpty() {
        ClipBuffer buf = new ClipBuffer();
        buf.append(ev(0));
        buf.append(ev(1000));
        List<PitchEvent> result = buf.getEventsInRange(5000, 10000);
        assertTrue(result.isEmpty());
    }

    @Test
    public void firstAndLastTimeMs_returnCorrectValues() {
        ClipBuffer buf = new ClipBuffer();
        assertEquals(-1, buf.getFirstTimeMs());
        assertEquals(-1, buf.getLastTimeMs());
        buf.append(ev(1000));
        buf.append(ev(2000));
        buf.append(ev(5000));
        assertEquals(1000, buf.getFirstTimeMs());
        assertEquals(5000, buf.getLastTimeMs());
    }

    @Test
    public void clear_emptiesBuffer() {
        ClipBuffer buf = new ClipBuffer();
        buf.append(ev(0));
        buf.append(ev(1000));
        buf.clear();
        assertTrue(buf.snapshot().isEmpty());
        assertEquals(-1, buf.getFirstTimeMs());
    }
}
