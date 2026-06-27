package com.echovale.dsp;

import org.junit.Test;
import static org.junit.Assert.*;

public class SpectrumFeaturesTest {

    @Test
    public void spectralFlatness_pureTone_lowValue() {
        // 纯音：能量集中在单一频点，谱平坦度接近 0
        float[] mag = new float[512];
        mag[50] = 1.0f;  // 单一频点
        double flatness = SpectrumFeatures.spectralFlatness(mag);
        assertTrue("pure tone flatness should be low, got " + flatness,
                flatness < 0.1);
    }

    @Test
    public void spectralFlatness_whiteNoise_highValue() {
        // 白噪声：能量均匀分布，谱平坦度接近 1
        float[] mag = new float[512];
        for (int i = 0; i < mag.length; i++) {
            mag[i] = 1.0f;  // 均匀分布
        }
        double flatness = SpectrumFeatures.spectralFlatness(mag);
        assertTrue("white noise flatness should be high, got " + flatness,
                flatness > 0.9);
    }

    @Test
    public void spectralFlatness_emptyInput_returnsZero() {
        float[] mag = new float[0];
        double flatness = SpectrumFeatures.spectralFlatness(mag);
        assertEquals(0.0, flatness, 0.001);
    }

    @Test
    public void highFreqRatio_lowCutoff_includesMostEnergy() {
        // 截止频率低，大部分能量在高频区
        float[] mag = new float[512];
        for (int i = 0; i < 512; i++) mag[i] = 1.0f;
        // cutoff = 1000Hz, sampleRate = 44100, fftSize = 1024
        // bin = 1000 * 1024 / 44100 ≈ 23
        // 高频能量比 = (512-23)/512 ≈ 0.955
        double ratio = SpectrumFeatures.highFreqRatio(mag, 44100, 1000.0);
        assertTrue("high freq ratio should be ~0.95, got " + ratio,
                ratio > 0.9 && ratio < 1.0);
    }

    @Test
    public void highFreqRatio_allLowFreq_returnsZero() {
        // 所有能量在低频
        float[] mag = new float[512];
        mag[0] = 1.0f;  // 只有 DC
        mag[1] = 1.0f;  // 只有最低频
        double ratio = SpectrumFeatures.highFreqRatio(mag, 44100, 1000.0);
        assertTrue("all low freq ratio should be ~0, got " + ratio,
                ratio < 0.1);
    }
}
