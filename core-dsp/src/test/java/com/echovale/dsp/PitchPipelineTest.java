package com.echovale.dsp;

import be.tarsos.dsp.AudioDispatcher;
import be.tarsos.dsp.pitch.PitchDetectionHandler;
import be.tarsos.dsp.pitch.PitchDetectionResult;
import be.tarsos.dsp.pitch.PitchProcessor;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertTrue;

/**
 * 纯 JVM 集成测试：验证 TarsosDSP YIN 音高检测可在无设备环境下工作。
 *
 * <p>构造 1 秒 440Hz 正弦波 → AudioDispatcher + PitchProcessor(YIN) → 断言多数帧检测到 ≈440Hz。
 * 这证明 Stage 2 的管线接线（AudioDispatcher + YIN）无需真机即可验证。
 */
public class PitchPipelineTest {

    private static final float SAMPLE_RATE = 44100f;
    private static final int BUFFER_SIZE = 2048;
    private static final int OVERLAP = 1024;

    @Test
    public void sineWave440_detectsApproximately440() {
        // 1 秒 440Hz 正弦，振幅 0.5
        int durationSamples = (int) SAMPLE_RATE;
        float[] sine = new float[durationSamples];
        for (int i = 0; i < durationSamples; i++) {
            sine[i] = 0.5f * (float) Math.sin(2.0 * Math.PI * 440.0 * i / SAMPLE_RATE);
        }

        FloatArrayAudioInputStream stream = new FloatArrayAudioInputStream(sine, SAMPLE_RATE);
        AudioDispatcher dispatcher = new AudioDispatcher(stream, BUFFER_SIZE, OVERLAP);

        List<Float> pitches = new ArrayList<>();
        PitchDetectionHandler handler = (result, event) -> {
            if (result.isPitched()) {
                pitches.add(result.getPitch());
            }
        };
        dispatcher.addAudioProcessor(new PitchProcessor(
                PitchProcessor.PitchEstimationAlgorithm.YIN, SAMPLE_RATE, BUFFER_SIZE, handler));

        // dispatcher.run() 阻塞直至流耗尽；1s 数据处理极快
        dispatcher.run();

        assertTrue("应检测到至少一个音高帧", !pitches.isEmpty());

        long withinTolerance = pitches.stream()
                .filter(f -> f >= 438.0f && f <= 442.0f)
                .count();
        double ratio = (double) withinTolerance / pitches.size();
        assertTrue(
                "超过 50% 的帧应检测到 440±2Hz，实际 "
                        + withinTolerance + "/" + pitches.size(),
                ratio > 0.5);
    }
}
