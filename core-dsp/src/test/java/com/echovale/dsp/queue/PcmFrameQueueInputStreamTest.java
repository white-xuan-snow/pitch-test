package com.echovale.dsp.queue;

import com.echovale.dsp.audio.PcmConverters;
import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link PcmFrameQueueInputStream} 的 TDD 测试。
 *
 * <p>把 {@link PcmFrameQueue}（float 帧）适配为 TarsosDSP 字节流：每帧 float 经
 * {@link PcmConverters#floatToPcm16} 编码为小端字节；耗尽取下一帧；队列关闭且无帧返 -1。
 */
public class PcmFrameQueueInputStreamTest {

    private static float[] frame(int n, float v) {
        float[] f = new float[n];
        java.util.Arrays.fill(f, v);
        return f;
    }

    @Test
    public void readNFrames_totalBytesCorrect() throws IOException {
        PcmFrameQueue q = new PcmFrameQueue(8);
        q.offer(frame(1024, 0.0f));
        q.offer(frame(1024, 0.0f));
        q.offer(frame(1024, 0.0f));
        q.close();
        PcmFrameQueueInputStream s = new PcmFrameQueueInputStream(q);
        byte[] buf = new byte[4096];
        int total = 0;
        int r;
        while ((r = s.read(buf, 0, buf.length)) > 0) {
            total += r;
        }
        assertEquals("3 帧×1024 float×2 字节 = 6144", 3 * 1024 * 2, total);
    }

    @Test
    public void readDecodesBackToOriginalFloats() throws IOException {
        PcmFrameQueue q = new PcmFrameQueue(4);
        float[] orig = {0.5f, -0.25f, 0.0f, 0.75f};
        q.offer(orig);
        q.close();
        PcmFrameQueueInputStream s = new PcmFrameQueueInputStream(q);
        byte[] bytes = new byte[orig.length * 2];
        int n = s.read(bytes, 0, bytes.length);
        assertEquals("应读完所有字节", bytes.length, n);
        float[] restored = new float[orig.length];
        PcmConverters.pcm16ToFloat(bytes, 0, orig.length, 1, restored);
        for (int i = 0; i < orig.length; i++) {
            assertEquals("解码还原应近似@" + i, orig[i], restored[i], 1e-4);
        }
    }

    @Test
    public void readEmptyQueue_blocksUntilOffer() throws Exception {
        PcmFrameQueue q = new PcmFrameQueue(4);
        PcmFrameQueueInputStream s = new PcmFrameQueueInputStream(q);
        final AtomicReference<Integer> result = new AtomicReference<>();
        final CountDownLatch started = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            started.countDown();
            try {
                byte[] buf = new byte[2048];
                result.set(s.read(buf, 0, buf.length));
            } catch (IOException e) {
                result.set(-999);
            }
        });
        t.start();
        started.await();
        Thread.sleep(200); // 应仍阻塞
        assertTrue("空队列 read 应阻塞", t.isAlive());
        q.offer(frame(1024, 0.3f)); // 1024 float = 2048 字节
        t.join(500);
        assertFalse("offer 后应在 500ms 内完成", t.isAlive());
        assertNotNull(result.get());
        assertTrue("应读到 2048 字节，实际 " + result.get(), result.get() != null && result.get() == 2048);
    }

    @Test
    public void readAfterQueueClosed_returnsMinusOne() throws IOException {
        PcmFrameQueue q = new PcmFrameQueue(4);
        q.close();
        PcmFrameQueueInputStream s = new PcmFrameQueueInputStream(q);
        byte[] buf = new byte[100];
        int r = s.read(buf, 0, buf.length);
        assertEquals("无待处理帧且已关闭应返 -1", -1, r);
    }

    @Test
    public void getFormat_returns44100Mono16SignedLittleEndian() {
        PcmFrameQueue q = new PcmFrameQueue(4);
        PcmFrameQueueInputStream s = new PcmFrameQueueInputStream(q);
        be.tarsos.dsp.io.TarsosDSPAudioFormat f = s.getFormat();
        assertEquals(44100.0f, f.getSampleRate(), 0.01f);
        assertEquals(16, f.getSampleSizeInBits());
        assertEquals(1, f.getChannels());
        assertFalse("应为小端", f.isBigEndian());
    }

    private static void assertNotNull(Object o) {
        assertTrue("不应为 null", o != null);
    }
}
