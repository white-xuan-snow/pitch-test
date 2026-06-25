package com.echovale.dsp.queue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * {@link PcmFrameQueue} 的 TDD 测试。
 *
 * <p>覆盖顺序取出、超容量丢最旧（D15 背压）、关闭后 take 返 null、关闭后先排空、并发无丢失。
 */
public class PcmFrameQueueTest {

    private static float[] frame(int v) {
        return new float[]{v};
    }

    @Test
    public void offerThenTake_preservesOrder() throws InterruptedException {
        PcmFrameQueue q = new PcmFrameQueue(8);
        q.offer(frame(1));
        q.offer(frame(2));
        q.offer(frame(3));
        assertEquals(1, (int) q.take()[0]);
        assertEquals(2, (int) q.take()[0]);
        assertEquals(3, (int) q.take()[0]);
    }

    @Test
    public void offerBeyondCapacity_dropsOldest() throws InterruptedException {
        PcmFrameQueue q = new PcmFrameQueue(2);
        q.offer(frame(1));
        q.offer(frame(2));
        q.offer(frame(3)); // 满了，丢最旧(1)
        assertEquals(2, (int) q.take()[0]);
        assertEquals(3, (int) q.take()[0]);
    }

    @Test
    public void takeAfterClose_returnsNullPromptly() throws InterruptedException {
        PcmFrameQueue q = new PcmFrameQueue(4);
        q.close();
        long t0 = System.currentTimeMillis();
        float[] f = q.take();
        long dt = System.currentTimeMillis() - t0;
        assertNull("关闭后空队列 take 应返 null", f);
        assertTrue("应在 500ms 内返回，实际 " + dt + "ms", dt < 500);
    }

    @Test
    public void takeAfterCloseWithPending_drainsThenNull() throws InterruptedException {
        PcmFrameQueue q = new PcmFrameQueue(4);
        q.offer(frame(42));
        q.close();
        assertNotNull("应先取出待处理帧", q.take());
        assertNull("排空后应返 null", q.take());
    }

    @Test
    public void concurrent_producerConsumer_noLoss() throws InterruptedException {
        final int n = 200;
        PcmFrameQueue q = new PcmFrameQueue(256); // 容量 >= n，确保不丢
        List<Integer> received = Collections.synchronizedList(new ArrayList<Integer>());

        Thread consumer = new Thread(() -> {
            try {
                float[] f;
                while ((f = q.take()) != null) {
                    received.add((int) f[0]);
                }
            } catch (InterruptedException e) {
                // 中断即退出
            }
        });

        Thread producer = new Thread(() -> {
            for (int i = 0; i < n; i++) {
                q.offer(frame(i));
            }
            q.close();
        });

        consumer.start();
        producer.start();
        producer.join();
        consumer.join(5000);

        assertEquals("应收到全部 " + n + " 帧", n, received.size());
        for (int i = 0; i < n; i++) {
            assertEquals("顺序应一致@" + i, i, (int) received.get(i));
        }
    }
}
