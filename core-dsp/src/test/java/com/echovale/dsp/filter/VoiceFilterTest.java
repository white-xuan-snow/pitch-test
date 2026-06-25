package com.echovale.dsp.filter;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * {@link VoiceFilter} 的 TDD 测试（二阶 Butterworth 带通 80-1000Hz）。
 *
 * <p>验证低频衰减、高频衰减、中频透传、跨帧连续性。
 */
public class VoiceFilterTest {

    private static final int SAMPLE_RATE = 44100;

    /** 生成指定频率的正弦波。 */
    private static float[] sine(int n, double freq, int sampleRate) {
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            out[i] = (float) Math.sin(2 * Math.PI * freq * i / sampleRate);
        }
        return out;
    }

    /** 计算信号能量（均方值）。 */
    private static double energy(float[] s) {
        double sum = 0;
        for (float v : s) {
            sum += v * v;
        }
        return sum / s.length;
    }

    @Test
    public void lowFrequency_attenuated() {
        // 30Hz 低频应被显著衰减（低于 80Hz 低截）
        VoiceFilter filter = new VoiceFilter(80, 1000, SAMPLE_RATE);
        float[] in = sine(2048, 30, SAMPLE_RATE);
        float[] out = new float[2048];
        filter.process(in, out);
        // 过渡带后输出能量应远小于输入（至少 -6dB）
        assertTrue("30Hz 应被衰减，输出能量 " + energy(out),
                energy(out) < energy(in) * 0.25);
    }

    @Test
    public void highFrequency_attenuated() {
        // 5000Hz 高频应被显著衰减（高于 1000Hz 高截）
        VoiceFilter filter = new VoiceFilter(80, 1000, SAMPLE_RATE);
        float[] in = sine(2048, 5000, SAMPLE_RATE);
        float[] out = new float[2048];
        filter.process(in, out);
        assertTrue("5000Hz 应被衰减，输出能量 " + energy(out),
                energy(out) < energy(in) * 0.25);
    }

    @Test
    public void voiceBand_passesThrough() {
        // 440Hz（A4 人声范围）应基本透传
        VoiceFilter filter = new VoiceFilter(80, 1000, SAMPLE_RATE);
        float[] in = sine(2048, 440, SAMPLE_RATE);
        float[] out = new float[2048];
        filter.process(in, out);
        // 带通中心附近衰减应很小（输出能量 >= 输入的 50%）
        assertTrue("440Hz 应透传，输出能量 " + energy(out),
                energy(out) > energy(in) * 0.5);
    }

    @Test
    public void crossFrame_continuity() {
        // 分两帧处理连续信号，第二帧开头不应有突变
        VoiceFilter filter = new VoiceFilter(80, 1000, SAMPLE_RATE);
        float[] in1 = sine(1024, 440, SAMPLE_RATE);
        float[] in2 = sine(1024, 440, SAMPLE_RATE + 1024 / SAMPLE_RATE); // 注意频率相位
        // 修正：第二帧应延续第一帧的相位
        for (int i = 0; i < 1024; i++) {
            in2[i] = (float) Math.sin(2 * Math.PI * 440 * (i + 1024) / SAMPLE_RATE);
        }
        float[] out1 = new float[1024];
        float[] out2 = new float[1024];
        filter.process(in1, out1);
        filter.process(in2, out2);
        // 第二帧开头与第一帧末尾的差值应平滑（无突变跳变）
        float end1 = out1[1023];
        float start2 = out2[0];
        float jump = Math.abs(start2 - end1);
        // 跳变应小于 0.3（440Hz 正弦波相邻样本差通常 < 0.15）
        assertTrue("跨帧应有连续性，跳变 " + jump, jump < 0.3f);
    }
}
