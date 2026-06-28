package com.echovale.dsp;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link CrepeSlidingBuffer} 滑动窗口环形缓冲测试（v7 TDD）。
 *
 * <p>验证 CREPE 推理前的样本累积逻辑：
 * <ul>
 *   <li>未填满容量前 {@link #isFull()} 返回 false，不触发推理</li>
 *   <li>填满后保留最新 capacity 个样本，旧样本被滑出</li>
 *   <li>{@link #snapshot(float[])} 输出按时间顺序的最近 capacity 个样本</li>
 *   <li>多次小批量追加累积正确（对应 acceptFrame 每次只传 hop 新样本）</li>
 * </ul>
 *
 * <p>这些测试不依赖 Android/TFLite，纯 Java 验证环形缓冲语义。
 */
public class CrepeSlidingBufferTest {

    private static final int CAPACITY = 1024;

    @Test
    public void append_belowCapacity_isNotFull() {
        CrepeSlidingBuffer buf = new CrepeSlidingBuffer(CAPACITY);
        buf.append(ramp(0, 100));
        assertFalse("未填满应 not full", buf.isFull());
        assertEquals("size 应等于已追加数", 100, buf.size());
    }

    @Test
    public void append_reachesCapacity_isFull() {
        CrepeSlidingBuffer buf = new CrepeSlidingBuffer(CAPACITY);
        buf.append(ramp(0, CAPACITY));
        assertTrue("恰好填满应 full", buf.isFull());
        assertEquals(CAPACITY, buf.size());
    }

    @Test
    public void append_exceedsCapacity_evictsOldestAndStaysFull() {
        CrepeSlidingBuffer buf = new CrepeSlidingBuffer(CAPACITY);
        buf.append(ramp(0, CAPACITY));
        buf.append(ramp(CAPACITY, 100));  // 追加 100 个新样本
        assertTrue("溢出后仍应 full", buf.isFull());
        assertEquals("size 不超过 capacity", CAPACITY, buf.size());

        // 快照应保留最新 1024 个样本：即 100..1124
        float[] out = new float[CAPACITY];
        buf.snapshot(out);
        assertArrayEquals(ramp(100, CAPACITY), out, 0.0001f);
    }

    @Test
    public void append_multipleSmallChunks_accumulatesCorrectly() {
        // 模拟实际场景：每次 acceptFrame 传 ~186 样本（512@44.1k → 16k 重采样后）
        // 多次小批量追加应累积，填满后 snapshot 给出最新 1024
        CrepeSlidingBuffer buf = new CrepeSlidingBuffer(CAPACITY);
        buf.append(ramp(0, 500));
        buf.append(ramp(500, 500));
        buf.append(ramp(1000, 500));  // 总计 1500，溢出 476
        assertTrue(buf.isFull());
        assertEquals(CAPACITY, buf.size());

        float[] out = new float[CAPACITY];
        buf.snapshot(out);
        // 最新 1024 个应为 476..1500
        assertArrayEquals(ramp(476, CAPACITY), out, 0.0001f);
    }

    @Test
    public void snapshot_returnsLatestInOrder() {
        // 关键：快照必须按时间顺序输出（旧→新），不能因为环形索引而乱序
        CrepeSlidingBuffer buf = new CrepeSlidingBuffer(CAPACITY);
        buf.append(ramp(0, 1100));  // 溢出 76
        float[] out = new float[CAPACITY];
        buf.snapshot(out);
        assertArrayEquals(ramp(76, CAPACITY), out, 0.0001f);
    }

    @Test
    public void append_emptyArray_isNoop() {
        CrepeSlidingBuffer buf = new CrepeSlidingBuffer(CAPACITY);
        buf.append(new float[0]);
        assertFalse(buf.isFull());
        assertEquals(0, buf.size());
    }

    @Test
    public void append_afterFull_continuesToSlide() {
        // 长期运行场景：填满后持续追加，缓冲应持续滑出旧样本
        CrepeSlidingBuffer buf = new CrepeSlidingBuffer(CAPACITY);
        buf.append(ramp(0, CAPACITY));
        buf.append(ramp(CAPACITY, 10));
        buf.append(ramp(CAPACITY + 10, 10));
        buf.append(ramp(CAPACITY + 20, 10));
        assertTrue(buf.isFull());
        assertEquals(CAPACITY, buf.size());

        float[] out = new float[CAPACITY];
        buf.snapshot(out);
        // 最新 1024 个应为 30..1054
        assertArrayEquals(ramp(30, CAPACITY), out, 0.0001f);
    }

    @Test
    public void append_singleSampleOverflow_wrapsCorrectly() {
        // 边界：每次只追加 1 个样本，验证环形索引在多次回绕下仍正确
        CrepeSlidingBuffer buf = new CrepeSlidingBuffer(8);
        for (int i = 0; i < 20; i++) {
            buf.append(new float[]{i});
        }
        assertTrue(buf.isFull());
        assertEquals(8, buf.size());
        float[] out = new float[8];
        buf.snapshot(out);
        // 最新 8 个应为 12..19
        assertArrayEquals(ramp(12, 8), out, 0.0001f);
    }

    // ---- helpers ----

    /** 生成 [start, start+count) 范围的浮点序列，便于用 assertArrayEquals 校验顺序与内容。 */
    private static float[] ramp(int start, int count) {
        float[] a = new float[count];
        for (int i = 0; i < count; i++) {
            a[i] = start + i;
        }
        return a;
    }
}
