package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;

/**
 * 音高平滑器接口（决策 D3 平滑流水线的一环：概率门限 → 中值 → One-Euro）。
 *
 * <p>有状态：逐帧处理，内部维护窗口或滤波器状态。实现需保证单线程使用。
 */
public interface PitchSmoother {

    /** 处理一帧原始检测，返回平滑后的检测。 */
    PitchDetection process(PitchDetection input);

    /** 清空内部状态（如重新开始采集、长时间静音后）。 */
    void reset();
}
