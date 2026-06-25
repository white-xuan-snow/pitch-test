package com.echovale.dsp.queue;

import com.echovale.dsp.register.PitchEvent;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * {@link ClipBuffer} 的 TDD 测试（决策 D24：存 PitchEvent，30s 滑动窗口）。
 *
 * <p>覆盖窗口内全保留、超窗淘汰最旧、插入顺序保持、空快照、渐进淘汰、清空。
 */
public class ClipBufferTest {

    /** 助手：构造 t 毫秒处的 A4 发声事件。 */
    private static PitchEvent ev(long t) {
        return new PitchEvent(t, 440.0, 69, "A4", 0.0, 0.99, true);
    }

    @Test
    public void appendWithinWindow_allRetained() {
        ClipBuffer buf = new ClipBuffer();
        for (long t = 0; t < 30000; t += 1000) {
            buf.append(ev(t));
        }
        assertEquals(30, buf.snapshot().size());
    }

    @Test
    public void appendBeyondWindow_evictsOldest() {
        ClipBuffer buf = new ClipBuffer();
        buf.append(ev(0));
        buf.append(ev(31000));
        List<PitchEvent> snap = buf.snapshot();
        assertEquals(1, snap.size());
        assertEquals(31000, snap.get(0).getTimeMs());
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
    public void evictionUsesLatestTimestamp_progressive() {
        ClipBuffer buf = new ClipBuffer();
        buf.append(ev(0));
        assertEquals(1, buf.size());
        buf.append(ev(31000));
        assertEquals(1, buf.size());
        assertEquals(31000, buf.snapshot().get(0).getTimeMs());
        buf.append(ev(65000));
        assertEquals(1, buf.size());
        assertEquals(65000, buf.snapshot().get(0).getTimeMs());
    }

    @Test
    public void clear_emptiesBuffer() {
        ClipBuffer buf = new ClipBuffer();
        buf.append(ev(0));
        buf.append(ev(1000));
        buf.clear();
        assertTrue(buf.snapshot().isEmpty());
    }
}
