package com.echovale.dsp.filter;

/**
 * 人声带通滤波器：二阶 Butterworth 带通（默认 80-1000Hz）。
 *
 * <p>串联一个高通（低截）和一个低通（高截）实现带通。
 * 内部维护两个二阶 Biquad 滤波器的状态，跨帧连续。
 *
 * <p>用于在 YIN 音高检测之前过滤乐器伴奏、低频鼓点和高频泛音，
 * 提升人声音高检测的稳定性。
 *
 * <p>纯 Java，不依赖 Android，可 TDD。
 */
public final class VoiceFilter {

    private final BiquadFilter highPass;  // 低截：去除 80Hz 以下
    private final BiquadFilter lowPass;   // 高截：去除 1000Hz 以上

    /**
     * 构造带通滤波器。
     *
     * @param lowCutHz  低截频率（Hz），低于此频率被衰减
     * @param highCutHz 高截频率（Hz），高于此频率被衰减
     * @param sampleRate 采样率（Hz）
     */
    public VoiceFilter(double lowCutHz, double highCutHz, int sampleRate) {
        this.highPass = BiquadFilter.highPass(lowCutHz, sampleRate);
        this.lowPass = BiquadFilter.lowPass(highCutHz, sampleRate);
    }

    /** 逐帧过滤：in → 高通 → 低通 → out。支持 in==out 原地操作。 */
    public void process(float[] in, float[] out) {
        // 先高通再低通（串联）
        highPass.process(in, out);
        lowPass.processInPlace(out);
    }

    // ---- Biquad 二阶滤波器实现 ----

    /**
     * 二阶 Biquad 滤波器（Direct Form I）。
     * 跨帧维护状态，保证连续性。
     */
    private static final class BiquadFilter {

        private double b0, b1, b2, a1, a2;
        private double x1, x2, y1, y2; // 状态

        private BiquadFilter() {}

        /** 高通滤波器（Butterworth 二阶）。 */
        static BiquadFilter highPass(double cutoffHz, int sampleRate) {
            BiquadFilter f = new BiquadFilter();
            double w0 = 2 * Math.PI * cutoffHz / sampleRate;
            double cosW = Math.cos(w0);
            double sinW = Math.sin(w0);
            double alpha = sinW / Math.sqrt(2); // Butterworth Q=0.707

            double a0 = 1 + alpha;
            f.b0 = (1 + cosW) / 2 / a0;
            f.b1 = -(1 + cosW) / a0;
            f.b2 = (1 + cosW) / 2 / a0;
            f.a1 = -2 * cosW / a0;
            f.a2 = (1 - alpha) / a0;
            return f;
        }

        /** 低通滤波器（Butterworth 二阶）。 */
        static BiquadFilter lowPass(double cutoffHz, int sampleRate) {
            BiquadFilter f = new BiquadFilter();
            double w0 = 2 * Math.PI * cutoffHz / sampleRate;
            double cosW = Math.cos(w0);
            double sinW = Math.sin(w0);
            double alpha = sinW / Math.sqrt(2);

            double a0 = 1 + alpha;
            f.b0 = (1 - cosW) / 2 / a0;
            f.b1 = (1 - cosW) / a0;
            f.b2 = (1 - cosW) / 2 / a0;
            f.a1 = -2 * cosW / a0;
            f.a2 = (1 - alpha) / a0;
            return f;
        }

        /** 处理一帧：in → out。 */
        void process(float[] in, float[] out) {
            for (int i = 0; i < in.length; i++) {
                double x = in[i];
                double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
                x2 = x1;
                x1 = x;
                y2 = y1;
                y1 = y;
                out[i] = (float) y;
            }
        }

        /** 原地处理（in==out）。 */
        void processInPlace(float[] buf) {
            for (int i = 0; i < buf.length; i++) {
                double x = buf[i];
                double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
                x2 = x1;
                x1 = x;
                y2 = y1;
                y1 = y;
                buf[i] = (float) y;
            }
        }
    }
}
