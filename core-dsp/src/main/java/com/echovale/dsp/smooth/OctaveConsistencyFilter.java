package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;

/**
 * 八度一致性滤波器（决策 D3a / D19：保守 ±3% 八度纠偏）。
 *
 * <p>YIN 检测器常产生 2× 或 0.5× 的八度误差。本滤波器维护一个 EWMA 跟踪的参考频率 ref，
 * 当输入频率与 ref 的比值落在 [1.94,2.06]（高八度误差）或 [0.47,0.53]（低八度误差）时，
 * 把频率拉回原八度（f/2 或 f*2）；其余透传。
 *
 * <p>容差 ±3%（D19）较保守，避免压制真声→假声等真实八度跃迁。未发声时重置 ref，
 * 断流后下一 voiced 帧作首帧处理。链路位置（D3）：Median → Octave → OneEuro。
 */
public class OctaveConsistencyFilter implements PitchSmoother {

    /** EWMA 权重：新输出占 0.2，旧参考占 0.8。 */
    private static final double ALPHA = 0.2;
    /** 高八度误差比值带 [1.94, 2.06]（±3%）。 */
    private static final double OCTAVE_UP_LO = 1.94;
    private static final double OCTAVE_UP_HI = 2.06;
    /** 低八度误差比值带 [0.47, 0.53]（±3%）。 */
    private static final double OCTAVE_DOWN_LO = 0.47;
    private static final double OCTAVE_DOWN_HI = 0.53;

    private boolean hasRef = false;
    private double ref = 0.0;

    @Override
    public PitchDetection process(PitchDetection input) {
        long ts = input.getTimestampMs();
        // 未发声：透传并重置（断流后下一 voiced 作首帧处理，避免残留 ref 误 snap）
        if (!input.isVoiced()) {
            hasRef = false;
            ref = 0.0;
            return PitchDetection.unvoiced(ts);
        }
        double freq = input.getFrequency();
        // 首帧 voiced：无 ref 可比，透传并建立基准
        if (!hasRef) {
            ref = freq;
            hasRef = true;
            return new PitchDetection(freq, input.getProbability(), ts);
        }
        double ratio = freq / ref;
        double out;
        if (ratio >= OCTAVE_UP_LO && ratio <= OCTAVE_UP_HI) {
            // 高八度误差：拉回原八度
            out = freq / 2.0;
        } else if (ratio >= OCTAVE_DOWN_LO && ratio <= OCTAVE_DOWN_HI) {
            // 低八度误差：拉回原八度
            out = freq * 2.0;
        } else {
            // 非八度误差：透传
            out = freq;
        }
        // EWMA 更新参考
        ref = ALPHA * out + (1.0 - ALPHA) * ref;
        return new PitchDetection(out, input.getProbability(), ts);
    }

    @Override
    public void reset() {
        hasRef = false;
        ref = 0.0;
    }
}
