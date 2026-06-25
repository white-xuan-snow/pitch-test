package com.echovale.dsp.audio;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * {@link LinearResampler} 的 TDD 测试。
 *
 * <p>覆盖恒等、下采样长度比与频率保持、上采样翻倍平滑、跨 buffer 连续性。
 */
public class LinearResamplerTest {

    private static float[] sine(int n, double freqHz, double rate) {
        float[] s = new float[n];
        for (int i = 0; i < n; i++) {
            s[i] = (float) Math.sin(2 * Math.PI * freqHz * i / rate);
        }
        return s;
    }

    private static float[] ramp(int n) {
        float[] s = new float[n];
        for (int i = 0; i < n; i++) {
            s[i] = i;
        }
        return s;
    }

    @Test
    public void identityRatio_passesThroughUnchanged() {
        float[] in = sine(1000, 440.0, 44100.0);
        LinearResampler r = new LinearResampler(44100.0, 44100.0);
        float[] out = new float[1100];
        int n = r.process(in, in.length, out, out.length);
        assertEquals("恒等应长度相等", in.length, n);
        for (int i = 0; i < n; i++) {
            assertEquals("样本应逐点相等@" + i, in[i], out[i], 1e-6);
        }
    }

    @Test
    public void downsample_48kTo44k_lengthRatio() {
        float[] in = sine(4800, 440.0, 48000.0);
        LinearResampler r = new LinearResampler(48000.0, 44100.0);
        float[] out = new float[6000];
        int n = r.process(in, in.length, out, out.length);
        assertTrue("48k→44.1k 长度比 ≈4410，实际 " + n, n >= 4409 && n <= 4411);
    }

    @Test
    public void downsample_48kTo44k_preservesFrequency() {
        float[] in = sine(48000, 440.0, 48000.0); // 1s @ 48k
        LinearResampler r = new LinearResampler(48000.0, 44100.0);
        float[] out = new float[50000];
        int n = r.process(in, in.length, out, out.length);
        int crossings = 0;
        for (int i = 0; i + 1 < n; i++) {
            if ((out[i] >= 0 && out[i + 1] < 0) || (out[i] < 0 && out[i + 1] >= 0)) {
                crossings++;
            }
        }
        assertTrue("440Hz 应≈880 过零点，实际 " + crossings, crossings >= 860 && crossings <= 900);
    }

    @Test
    public void downsample_96kTo44k_lengthRatio() {
        float[] in = sine(9600, 440.0, 96000.0);
        LinearResampler r = new LinearResampler(96000.0, 44100.0);
        float[] out = new float[12000];
        int n = r.process(in, in.length, out, out.length);
        assertTrue("96k→44.1k 长度比 ≈4410，实际 " + n, n >= 4409 && n <= 4411);
    }

    @Test
    public void upsample_22k05To44k1_rampMonotonicAndDoubled() {
        float[] in = ramp(1000);
        LinearResampler r = new LinearResampler(22050.0, 44100.0);
        float[] out = new float[2200];
        int n = r.process(in, in.length, out, out.length);
        assertTrue("上采样应≈翻倍(≈2000)，实际 " + n, n >= 1998 && n <= 2001);
        for (int i = 1; i < n; i++) {
            assertTrue("上采样应单调递增@" + i, out[i] >= out[i - 1] - 1e-6);
        }
    }

    @Test
    public void crossBufferContinuity_matchesSingleCall() {
        float[] in = sine(2000, 440.0, 48000.0);
        // 单次处理
        LinearResampler whole = new LinearResampler(48000.0, 44100.0);
        float[] outWhole = new float[3000];
        int nWhole = whole.process(in, in.length, outWhole, outWhole.length);

        // 分两半处理（模拟跨 buffer）
        int m = 1000;
        float[] in1 = java.util.Arrays.copyOf(in, m);
        float[] in2 = java.util.Arrays.copyOfRange(in, m, in.length);
        LinearResampler split = new LinearResampler(48000.0, 44100.0);
        float[] out1 = new float[3000];
        float[] out2 = new float[3000];
        int n1 = split.process(in1, in1.length, out1, out1.length);
        int n2 = split.process(in2, in2.length, out2, out2.length);

        assertEquals("分两半总长应等于单次", nWhole, n1 + n2);
        double maxDiff = 0.0;
        for (int i = 0; i < n1; i++) {
            maxDiff = Math.max(maxDiff, Math.abs(out1[i] - outWhole[i]));
        }
        for (int i = 0; i < n2; i++) {
            maxDiff = Math.max(maxDiff, Math.abs(out2[i] - outWhole[n1 + i]));
        }
        assertTrue("跨 buffer 应与单次一致，最大差 " + maxDiff, maxDiff < 1e-5);
    }
}
