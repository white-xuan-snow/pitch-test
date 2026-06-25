package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;

/**
 * One-Euro 自适应低通滤波器（决策 D3 第三环）。
 *
 * <p>核心思想：信号变化快时提高截止频率（减少延迟、快速跟踪），
 * 信号变化慢时降低截止频率（强力平滑去抖）。参数 {@code mincutoff} 控制静止时平滑强度，
 * {@code beta} 控制对速度的敏感度。适合实时音高：既不滞后又能去抖。
 */
public class OneEuroPitchSmoother implements PitchSmoother {

    private final double mincutoff;
    private final double beta;
    private final double dcutoff = 1.0;

    private boolean hasPrev = false;
    private double prevFreq = 0.0;
    private double prevDx = 0.0;
    private double prevT = 0.0;

    public OneEuroPitchSmoother(double mincutoff, double beta) {
        this.mincutoff = mincutoff;
        this.beta = beta;
    }

    @Override
    public PitchDetection process(PitchDetection input) {
        long ts = input.getTimestampMs();
        // 未发声：透传并清除状态（断流后重新初始化，避免残留拖累）
        if (!input.isVoiced()) {
            hasPrev = false;
            return PitchDetection.unvoiced(ts);
        }
        double freq = input.getFrequency();
        double t = ts / 1000.0;
        // 首帧：直接透传并记录基准
        if (!hasPrev) {
            prevFreq = freq;
            prevDx = 0.0;
            prevT = t;
            hasPrev = true;
            return new PitchDetection(freq, input.getProbability(), ts);
        }
        double dt = Math.max(t - prevT, 1e-5);
        double dx = (freq - prevFreq) / dt;
        // 速度低通：得到平滑后的变化率
        double dAlpha = smoothingFactor(dcutoff, dt);
        double edx = dAlpha * dx + (1.0 - dAlpha) * prevDx;
        // 自适应截止：变化快 → cutoff 高 → 少平滑（快速跟踪）；变化慢 → cutoff 低 → 强平滑（去抖）
        double cutoff = mincutoff + beta * Math.abs(edx);
        double alpha = smoothingFactor(cutoff, dt);
        double filteredFreq = alpha * freq + (1.0 - alpha) * prevFreq;
        prevFreq = filteredFreq;
        prevDx = edx;
        prevT = t;
        return new PitchDetection(filteredFreq, input.getProbability(), ts);
    }

    /**
     * 1€ 平滑因子：alpha = 2π·cutoff·dt / (2π·cutoff·dt + 1)。
     * cutoff 或 dt 越大，alpha 越接近 1（越少平滑、越透明）。
     */
    private double smoothingFactor(double cutoff, double dt) {
        double r = 2.0 * Math.PI * cutoff * dt;
        return r / (r + 1.0);
    }

    @Override
    public void reset() {
        hasPrev = false;
        prevFreq = 0.0;
        prevDx = 0.0;
        prevT = 0.0;
    }
}
