package com.echovale.dsp;

public final class SpectrumFeatures {
    private SpectrumFeatures() {}

    /**
     * 谱平坦度（Spectral Flatness）：几何均值 / 算术均值。
     * 纯音 → 接近 0；白噪声 → 接近 1。
     * 输入：FFT 幅度谱（mag[i] >= 0）
     */
    public static double spectralFlatness(float[] mag) {
        if (mag == null || mag.length == 0) return 0.0;
        double sumLog = 0.0;
        double sumLinear = 0.0;
        int count = 0;
        for (float m : mag) {
            double v = Math.max(m, 1e-10);  // 避免 log(0)
            sumLog += Math.log(v);
            sumLinear += m;
            count++;
        }
        if (count == 0 || sumLinear == 0) return 0.0;
        double geometricMean = Math.exp(sumLog / count);
        double arithmeticMean = sumLinear / count;
        return geometricMean / arithmeticMean;
    }

    /**
     * 高频能量比：cutoffHz 以上频段的能量占总能量的比例。
     * mag 是 FFT 幅度谱（长度 = fftSize/2），sampleRate 是原始采样率。
     * bin 频率 = binIndex * sampleRate / fftSize，fftSize = mag.length * 2
     */
    public static double highFreqRatio(float[] mag, int sampleRate, double cutoffHz) {
        if (mag == null || mag.length == 0) return 0.0;
        int fftSize = mag.length * 2;
        int cutoffBin = (int) Math.ceil(cutoffHz * fftSize / sampleRate);
        if (cutoffBin >= mag.length) return 0.0;
        double highEnergy = 0.0;
        double totalEnergy = 0.0;
        for (int i = 0; i < mag.length; i++) {
            double energy = mag[i] * mag[i];
            totalEnergy += energy;
            if (i >= cutoffBin) highEnergy += energy;
        }
        if (totalEnergy == 0) return 0.0;
        return highEnergy / totalEnergy;
    }
}
