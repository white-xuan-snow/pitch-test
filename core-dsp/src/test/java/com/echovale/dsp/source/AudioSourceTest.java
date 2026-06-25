package com.echovale.dsp.source;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * {@link AudioSource} 契约与 {@link FakeAudioSource} 测试双件的 TDD 测试。
 *
 * <p>FakeAudioSource 是纯 JVM 测试用音频源：起独立线程按序把构造帧推给 sink，
 * stop() 置标志并中断线程以停止推送。供 {@code PitchPipeline} 集成测试复用。
 */
public class AudioSourceTest {

    @Test
    public void framesPushedInOrder() throws Exception {
        float[][] frames = {
                new float[]{1.0f},
                new float[]{2.0f},
                new float[]{3.0f}
        };
        FakeAudioSource src = new FakeAudioSource(SourceKind.FILE, frames);
        List<Float> received = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(3);

        src.start(f -> {
            received.add(f[0]);
            done.countDown();
        });

        assertTrue("3 帧应在 2s 内全部收到", done.await(2, TimeUnit.SECONDS));
        assertEquals("第 1 帧应为 1.0", Float.valueOf(1.0f), received.get(0));
        assertEquals("第 2 帧应为 2.0", Float.valueOf(2.0f), received.get(1));
        assertEquals("第 3 帧应为 3.0", Float.valueOf(3.0f), received.get(2));
    }

    @Test
    public void kindReturnsConstructedValue() {
        FakeAudioSource mic = new FakeAudioSource(SourceKind.MICROPHONE, new float[][]{{0}});
        FakeAudioSource file = new FakeAudioSource(SourceKind.FILE, new float[][]{{0}});
        FakeAudioSource sys = new FakeAudioSource(SourceKind.SYSTEM, new float[][]{{0}});
        assertEquals(SourceKind.MICROPHONE, mic.kind());
        assertEquals(SourceKind.FILE, file.kind());
        assertEquals(SourceKind.SYSTEM, sys.kind());
    }

    @Test
    public void stop_preventsFurtherPush() throws Exception {
        // 10 帧，sink 在首帧后阻塞于 gate，制造可观测的"推送中途"窗口
        float[][] frames = new float[10][];
        for (int i = 0; i < 10; i++) {
            frames[i] = new float[]{i};
        }
        FakeAudioSource src = new FakeAudioSource(SourceKind.FILE, frames);
        List<Integer> received = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch firstFrame = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        src.start(f -> {
            received.add((int) f[0]);
            firstFrame.countDown();
            try {
                release.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        assertTrue("首帧应在 2s 内到达", firstFrame.await(2, TimeUnit.SECONDS));
        int before = received.size();
        src.stop();
        release.countDown();
        Thread.sleep(150);
        assertEquals("stop 后不应再推帧", before, received.size());
        assertTrue("应只收到部分帧（未推完 10）", received.size() < 10);
    }

    @Test
    public void sourceKindHasThreeValues() {
        assertEquals("SourceKind 应含 3 个值", 3, SourceKind.values().length);
    }
}
