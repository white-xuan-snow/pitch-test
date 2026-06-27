package com.echovale.dsp.register;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * {@link RegisterClassifier} 契约测试（TDD：先红后绿）。
 *
 * <p>分类规则的判定逻辑通过注入合成频谱（绕过真实 FFT）做确定性验证；
 * 另含一个端到端测试，喂入整周期正弦音频验证真实 FFT 路径产出单峰低平坦度频谱。
 *
 * <p>规则顺序（spec 给定，严格不等号）：
 * <pre>
 * 1. midi>=84 且 highRatio>0.6        -> WHISTLE
 * 2. midi 72-83 且 flatness>0.4       -> HEAD
 * 3. midi 60-71 且 0.3<flatness<0.5   -> FALSETTO
 * 4. midi 60-71 且 flatness<0.3       -> STRONG_MIX
 * 5. midi 55-67 且 0.2<flatness<0.4   -> WEAK_MIX
 * 6. midi 48-67 且 flatness<0.3       -> CHEST
 * 7. else                             -> NONE
 * </pre>
 */
public class RegisterClassifierTest {

    private static final int MAG_LEN = 512; // = fftSize/2 = 1024/2

    // ---- 合成频谱（长度 512，确定性，无随机）----

    /** 纯音频谱：单频点 1.0，其余 1e-4；平坦度 ≈ 0.05。 */
    private static float[] pureToneSpectrum() {
        float[] mag = new float[MAG_LEN];
        for (int i = 0; i < MAG_LEN; i++) mag[i] = 1e-4f;
        mag[50] = 1.0f;
        return mag;
    }

    /** 弱噪声频谱：峰值 1.0 + 底噪 0.001；平坦度 ≈ 0.34。 */
    private static float[] weakNoisySpectrum() {
        float[] mag = new float[MAG_LEN];
        for (int i = 0; i < MAG_LEN; i++) mag[i] = 0.001f;
        mag[50] = 1.0f;
        return mag;
    }

    /** 中噪声频谱：峰值 1.0 + 底噪 0.0015；平坦度 ≈ 0.44。 */
    private static float[] midNoisySpectrum() {
        float[] mag = new float[MAG_LEN];
        for (int i = 0; i < MAG_LEN; i++) mag[i] = 0.0015f;
        mag[50] = 1.0f;
        return mag;
    }

    /** 高噪声频谱：峰值 1.0 + 底噪 0.002；平坦度 ≈ 0.51。 */
    private static float[] highNoisySpectrum() {
        float[] mag = new float[MAG_LEN];
        for (int i = 0; i < MAG_LEN; i++) mag[i] = 0.002f;
        mag[50] = 1.0f;
        return mag;
    }

    /** 高频重型频谱：bin 256..511 = 1.0，其余 0.001；高频比 ≈ 1.0。 */
    private static float[] highFreqSpectrum() {
        float[] mag = new float[MAG_LEN];
        for (int i = 0; i < MAG_LEN; i++) {
            mag[i] = (i >= MAG_LEN / 2) ? 1.0f : 0.001f;
        }
        return mag;
    }

    /**
     * 桩分类器：绕过真实 FFT，直接返回合成频谱，用于确定性验证分类规则。
     * 必要的测试替身——真实音频难以精确命中指定平坦度值（如 0.34/0.44）。
     */
    private static final class StubClassifier extends RegisterClassifier {
        private final float[] mag;

        StubClassifier(float[] mag) {
            super();
            this.mag = mag;
        }

        @Override
        protected float[] computeMagnitudeSpectrum() {
            return mag;
        }
    }

    /** 构造一个发声事件，频率按 MIDI 换算（分类只看 midi + 频谱）。 */
    private static PitchEvent voicedAt(int midi) {
        double freq = 440.0 * Math.pow(2.0, (midi - 69) / 12.0);
        return new PitchEvent(0L, freq, midi, "N" + midi, 0.0, 0.95, true);
    }

    // ---- 分类规则测试 ----

    @Test
    public void classify_unvoiced_returnsNone() {
        RegisterClassifier c = new StubClassifier(pureToneSpectrum());
        assertEquals(Register.NONE, c.classify(PitchEvent.unvoiced(0L)));
    }

    @Test
    public void classify_midiTooLow_returnsNone() {
        RegisterClassifier c = new StubClassifier(pureToneSpectrum());
        assertEquals(Register.NONE, c.classify(voicedAt(40)));
    }

    @Test
    public void classify_midiTooHigh_returnsNone() {
        RegisterClassifier c = new StubClassifier(pureToneSpectrum());
        assertEquals(Register.NONE, c.classify(voicedAt(110)));
    }

    @Test
    public void classify_lowMidiLowFlatness_returnsChest() {
        // midi 55 + 纯音（平坦度≈0.05）：规则5需 flatness>0.2 不满足；规则6 <0.3 -> CHEST
        RegisterClassifier c = new StubClassifier(pureToneSpectrum());
        assertEquals(Register.CHEST, c.classify(voicedAt(55)));
    }

    @Test
    public void classify_midMidiMidFlatness_returnsWeakMix() {
        // 注：spec 示例写 midi 60，但按规则顺序 midi 60 处 WEAK_MIX 仅在 flatness 恰为 0.3 时命中
        //     （规则3需>0.3、规则4需<0.3，把 WEAK_MIX 挤到一个点），不可靠。
        //     为确定性改用 midi 58（仍在 55-67 中音段，且避开 60-71 的 STRONG_MIX 优先），
        //     平坦度≈0.34 -> 规则5 (0.2<0.34<0.4) -> WEAK_MIX。
        RegisterClassifier c = new StubClassifier(weakNoisySpectrum());
        assertEquals(Register.WEAK_MIX, c.classify(voicedAt(58)));
    }

    @Test
    public void classify_midMidiVeryLowFlatness_returnsStrongMix() {
        // midi 65 + 纯音（平坦度≈0.05）-> 规则4 (60-71, <0.3) -> STRONG_MIX
        RegisterClassifier c = new StubClassifier(pureToneSpectrum());
        assertEquals(Register.STRONG_MIX, c.classify(voicedAt(65)));
    }

    @Test
    public void classify_midMidiHighFlatness_returnsFalsetto() {
        // midi 68 + 中噪声（平坦度≈0.44）-> 规则3 (60-71, 0.3<0.44<0.5) -> FALSETTO
        RegisterClassifier c = new StubClassifier(midNoisySpectrum());
        assertEquals(Register.FALSETTO, c.classify(voicedAt(68)));
    }

    @Test
    public void classify_highMidiHighFlatness_returnsHead() {
        // midi 78 + 高噪声（平坦度≈0.51）-> 规则2 (72-83, >0.4) -> HEAD
        RegisterClassifier c = new StubClassifier(highNoisySpectrum());
        assertEquals(Register.HEAD, c.classify(voicedAt(78)));
    }

    @Test
    public void classify_veryHighMidiHighHighRatio_returnsWhistle() {
        // midi 90 + 高频重型频谱（高频比≈1.0）-> 规则1 (>=84, highRatio>0.6) -> WHISTLE
        RegisterClassifier c = new StubClassifier(highFreqSpectrum());
        assertEquals(Register.WHISTLE, c.classify(voicedAt(90)));
    }

    // ---- 真实 FFT 路径测试 ----

    @Test
    public void computeMagnitudeSpectrum_integerCycleSine_peaksAtCorrectBin() {
        // 喂入整周期正弦（10 周期 / 1024 样本），无窗 FFT 应在 bin=10 出现单峰。
        // 直接验证生产 FFT 代码正确性（不经过 classify）。
        RegisterClassifier c = new RegisterClassifier();
        int fftSize = 1024;
        int cycles = 10;
        float[] sine = new float[fftSize];
        for (int i = 0; i < fftSize; i++) {
            sine[i] = (float) Math.sin(2.0 * Math.PI * cycles * i / fftSize);
        }
        c.acceptAudioFrame(sine);

        float[] mag = c.computeMagnitudeSpectrum();
        int peakBin = 0;
        for (int i = 1; i < mag.length; i++) {
            if (mag[i] > mag[peakBin]) peakBin = i;
        }
        assertEquals("整周期正弦峰值应在 bin=cycles", cycles, peakBin);
        assertTrue("峰值幅度应显著（≈N/2=512），实际 " + mag[peakBin],
                mag[peakBin] > 100.0);
    }
}
