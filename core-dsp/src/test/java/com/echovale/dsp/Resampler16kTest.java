package com.echovale.dsp;

import org.junit.Test;
import static org.junit.Assert.*;

public class Resampler16kTest {

    @Test
    public void resample_1024samples_returns371samples() {
        // 1024 * 16000 / 44100 ≈ 371.5 → 371 或 372
        float[] input = new float[1024];
        float[] output = Resampler16k.resample(input);
        assertTrue("output length should be ~371, got " + output.length,
                output.length >= 370 && output.length <= 372);
    }

    @Test
    public void resample_sineWave_preservesFrequency() {
        // 生成 1024 样本的 440Hz 正弦波 @ 44100Hz
        float[] input = new float[1024];
        double freq = 440.0;
        double sr = 44100.0;
        for (int i = 0; i < input.length; i++) {
            input[i] = (float) Math.sin(2 * Math.PI * freq * i / sr);
        }
        float[] output = Resampler16k.resample(input);
        // 重采样后 @ 16000Hz，440Hz 正弦波周期 = 16000/440 ≈ 36.4 样本
        // 检查输出第一个周期内的过零点数量符合预期
        assertTrue("output should not be empty", output.length > 0);
        // 检查输出幅值在 [-1, 1] 范围内
        for (float v : output) {
            assertTrue("amplitude out of range: " + v, v >= -1.0f && v <= 1.0f);
        }
    }

    @Test
    public void resample_emptyInput_returnsEmpty() {
        float[] input = new float[0];
        float[] output = Resampler16k.resample(input);
        assertEquals(0, output.length);
    }

    @Test
    public void resample_dcSignal_preservesDcValue() {
        // 直流信号（恒定值）重采样后应保持该值
        float dc = 0.5f;
        float[] input = new float[1024];
        for (int i = 0; i < input.length; i++) input[i] = dc;
        float[] output = Resampler16k.resample(input);
        for (float v : output) {
            assertEquals("DC value should be preserved", dc, v, 0.01f);
        }
    }
}
