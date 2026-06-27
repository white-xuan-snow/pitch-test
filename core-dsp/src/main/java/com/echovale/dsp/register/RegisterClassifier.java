package com.echovale.dsp.register;

import com.echovale.dsp.SpectrumFeatures;

/**
 * 基于频谱特征的声区分类器（v6 Task 6）。
 *
 * <p>实现 {@link VoiceRegisterClassifier}。由于接口仅接收 {@link PitchEvent}（无原始音频），
 * 而声区判别需要频谱特征，故内部维护一个近期音频样本的环形缓冲区：
 * 管线（Task 9/10）在每次 {@link #classify(PitchEvent)} 前调用
 * {@link #acceptAudioFrame(float[])} 喂入最新音频帧；classify 时对环形缓冲区做 FFT
 * 得到幅度谱，再用 {@link SpectrumFeatures} 计算谱平坦度与高频能量比，按规则判别声区。
 *
 * <p>纯 Java 实现（core-dsp 不依赖 Android）：内置 1024 点 radix-2 FFT，无外部依赖，
 * 便于在普通 JVM 上单元测试。环形缓冲区按物理存储顺序直接做 FFT——时域循环移位仅改变
 * 频域相位，幅度谱不变，故无需按写入顺序重排样本。
 *
 * <p>分类规则（严格不等号，按顺序匹配，首条命中即返回）：
 * <pre>
 * 1. midi&gt;=84 且 highRatio&gt;0.6        -&gt; WHISTLE
 * 2. midi 72-83 且 flatness&gt;0.4          -&gt; HEAD
 * 3. midi 60-71 且 0.3&lt;flatness&lt;0.5     -&gt; FALSETTO
 * 4. midi 60-71 且 flatness&lt;0.3          -&gt; STRONG_MIX
 * 5. midi 55-67 且 0.2&lt;flatness&lt;0.4     -&gt; WEAK_MIX
 * 6. midi 48-67 且 flatness&lt;0.3          -&gt; CHEST
 * 7. else                               -&gt; NONE
 * </pre>
 */
public class RegisterClassifier implements VoiceRegisterClassifier {

    private static final int FFT_SIZE = 1024;
    private static final int SAMPLE_RATE = 44100;
    private static final double HIGH_FREQ_CUTOFF_HZ = 4000.0;

    private final float[] ringBuffer;
    private int writePos;

    /** 无参构造（spec 修正：原 SubTask 6.2 的 Context 参数在纯 Java core-dsp 中不可用，故去除）。 */
    public RegisterClassifier() {
        this.ringBuffer = new float[FFT_SIZE];
        this.writePos = 0;
    }

    /**
     * 喂入一帧音频样本，更新内部环形缓冲区。可多次调用以累积足够样本；
     * 缓冲区满后旧样本按环形被覆盖。
     *
     * @param samples 单声道浮点样本，长度任意（典型为管线帧长）
     */
    @Override
    public void acceptAudioFrame(float[] samples) {
        if (samples == null || samples.length == 0) return;
        for (float s : samples) {
            ringBuffer[writePos] = s;
            writePos = (writePos + 1) % FFT_SIZE;
        }
    }

    @Override
    public Register classify(PitchEvent event) {
        if (!event.isVoiced()) return Register.NONE;
        int midi = event.getMidi();
        if (midi < 48 || midi > 108) return Register.NONE;

        float[] mag = computeMagnitudeSpectrum();
        double flatness = SpectrumFeatures.spectralFlatness(mag);
        double highRatio = SpectrumFeatures.highFreqRatio(mag, SAMPLE_RATE, HIGH_FREQ_CUTOFF_HZ);

        if (midi >= 84 && highRatio > 0.6) return Register.WHISTLE;
        if (midi >= 72 && midi <= 83 && flatness > 0.4) return Register.HEAD;
        if (midi >= 60 && midi <= 71 && flatness > 0.3 && flatness < 0.5) return Register.FALSETTO;
        if (midi >= 60 && midi <= 71 && flatness < 0.3) return Register.STRONG_MIX;
        if (midi >= 55 && midi <= 67 && flatness > 0.2 && flatness < 0.4) return Register.WEAK_MIX;
        if (midi >= 48 && midi <= 67 && flatness < 0.3) return Register.CHEST;
        return Register.NONE;
    }

    /**
     * 对环形缓冲区做 FFT，返回单边幅度谱（长度 {@link #FFT_SIZE}/2）。
     *
     * <p>声明为 protected 以便测试子类覆盖、注入合成频谱做确定性规则验证——
     * 真实音频难以精确命中指定平坦度值，故规则测试绕过 FFT；FFT 本身由专门的端到端测试覆盖。
     */
    protected float[] computeMagnitudeSpectrum() {
        int n = FFT_SIZE;
        double[] re = new double[n];
        double[] im = new double[n];
        for (int i = 0; i < n; i++) re[i] = ringBuffer[i];
        fft(re, im);
        float[] mag = new float[n / 2];
        for (int i = 0; i < n / 2; i++) {
            mag[i] = (float) Math.sqrt(re[i] * re[i] + im[i] * im[i]);
        }
        return mag;
    }

    /**
     * 原地 radix-2 Cooley-Tukey FFT（n 必须为 2 的幂）。
     * 输入：re 为实部（im 初始应为 0）；输出：re/im 为频域实/虚部（前向变换，无归一化）。
     */
    private static void fft(double[] re, double[] im) {
        int n = re.length;
        // 位反转置换（bit-reversal permutation）
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) {
                j ^= bit;
            }
            j ^= bit;
            if (i < j) {
                double tr = re[i]; re[i] = re[j]; re[j] = tr;
                double ti = im[i]; im[i] = im[j]; im[j] = ti;
            }
        }
        // 蝶形运算（Cooley-Tukey，自底向上）
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2.0 * Math.PI / len;
            double wr = Math.cos(ang);
            double wi = Math.sin(ang);
            int half = len >> 1;
            for (int i = 0; i < n; i += len) {
                double cr = 1.0;
                double ci = 0.0;
                for (int k = 0; k < half; k++) {
                    double ur = re[i + k + half];
                    double ui = im[i + k + half];
                    // z = (cr + i*ci) * (ur + i*ui)
                    double zr = ur * cr - ui * ci;
                    double zi = ur * ci + ui * cr;
                    re[i + k + half] = re[i + k] - zr;
                    im[i + k + half] = im[i + k] - zi;
                    re[i + k] += zr;
                    im[i + k] += zi;
                    // 旋转因子累乘: (cr,ci) *= (wr,wi)
                    double ncr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = ncr;
                }
            }
        }
    }
}
