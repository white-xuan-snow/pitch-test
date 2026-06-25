package com.echovale.dsp.pipeline;

import com.echovale.dsp.register.NoOpClassifier;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.smooth.MedianPitchSmoother;
import com.echovale.dsp.smooth.OctaveConsistencyFilter;
import com.echovale.dsp.smooth.OneEuroPitchSmoother;
import com.echovale.dsp.source.FakeAudioSource;
import com.echovale.dsp.source.SourceKind;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.junit.Assert.assertTrue;

/**
 * {@link PitchPipeline} 端到端集成测试：源→队列→YIN→平滑链→事件。
 *
 * <p>用 {@link FakeAudioSource} 推送 1s 440Hz 正弦，验证管线输出 A4 事件、
 * dispatcher 线程在 stop 后能自然终止。时钟用确定性递增（D23）。
 */
public class PitchPipelineIntegrationTest {

    @Test
    public void sine440_detectsA4EndToEnd() throws Exception {
        // 1s 440Hz 正弦，振幅 0.5，切 1024-float 帧（≈44 帧）
        float[] sine = new float[44100];
        for (int i = 0; i < sine.length; i++) {
            sine[i] = 0.5f * (float) Math.sin(2.0 * Math.PI * 440.0 * i / 44100.0);
        }
        float[][] frames = split(sine, 1024);

        // 确定性时钟：每次检测 +23ms（≈1024/44100*1000），供 OneEuro 计算 dt
        AtomicLong ts = new AtomicLong();
        LongSupplier clock = () -> ts.getAndAdd(23);

        List<PitchEvent> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch voicedLatch = new CountDownLatch(20);
        FakeAudioSource source = new FakeAudioSource(SourceKind.FILE, frames);

        PitchPipeline pipe = new PitchPipeline(
                source,
                Arrays.asList(
                        new MedianPitchSmoother(0.9, 5),
                        new OctaveConsistencyFilter(),
                        new OneEuroPitchSmoother(1.0, 0.05)),
                new NoOpClassifier(),
                e -> {
                    events.add(e);
                    if (e.isVoiced()) {
                        voicedLatch.countDown();
                    }
                },
                clock);

        pipe.start();
        assertTrue("5s 内应收 ≥20 voiced 帧", voicedLatch.await(5, TimeUnit.SECONDS));
        pipe.stop();
        assertTrue("stop 后 2s 内 dispatcher 线程应终止", pipe.awaitTermination(2000));

        long voiced = events.stream().filter(PitchEvent::isVoiced).count();
        assertTrue("voiced 占比应 >50%，实际 " + voiced + "/" + events.size(),
                voiced * 2 > events.size());
        boolean a4 = events.stream().anyMatch(e -> e.isVoiced()
                && "A4".equals(e.getNoteName())
                && e.getFrequency() >= 438 && e.getFrequency() <= 442);
        assertTrue("应检测到 A4 440±2Hz", a4);
    }

    /** 把连续采样按帧大小切片，末帧不足则末帧短。 */
    private static float[][] split(float[] data, int frameSize) {
        int count = (data.length + frameSize - 1) / frameSize;
        float[][] frames = new float[count][];
        for (int i = 0; i < count; i++) {
            int start = i * frameSize;
            int end = Math.min(start + frameSize, data.length);
            frames[i] = Arrays.copyOfRange(data, start, end);
        }
        return frames;
    }
}
