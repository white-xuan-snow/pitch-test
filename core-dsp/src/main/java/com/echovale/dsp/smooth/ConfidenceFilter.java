package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;

/**
 * 置信度门限过滤器（v6 Task 8）。
 *
 * <p>把概率低于 {@code threshold} 的 voiced 检测转为 unvoiced，过滤掉低置信度的误检。
 * 实现 {@link PitchSmoother}，可插入平滑链（决策 D3 概率门限一环，无 hold 策略版本）。
 *
 * <p>处理逻辑：
 * <ul>
 *   <li>未发声输入：原样透传（{@link PitchDetection#isVoiced()} 为 false）。</li>
 *   <li>有声且 {@code probability >= threshold}：原样透传，保留同一对象（高置信度）。</li>
 *   <li>有声且 {@code probability < threshold}：转为未发声，保留原始时间戳
 *       （{@link PitchDetection#unvoiced(long)}），供下游平滑器对齐帧序。</li>
 * </ul>
 *
 * <p>无内部状态，{@link #reset()} 为空操作；遵循 {@link PitchSmoother} 单线程使用约定。
 */
public class ConfidenceFilter implements PitchSmoother {

    private final double threshold;

    /** 指定置信度门限构造。低于该概率的 voiced 检测会被过滤为 unvoiced。 */
    public ConfidenceFilter(double threshold) {
        this.threshold = threshold;
    }

    /** 默认构造：门限 0.4（与 PitchPipeline 默认一致）。 */
    public ConfidenceFilter() {
        this(0.4);
    }

    @Override
    public PitchDetection process(PitchDetection input) {
        // 有声但置信度不足 → 转为未发声，保留时间戳供下游对齐
        if (input.isVoiced() && input.getProbability() < threshold) {
            return PitchDetection.unvoiced(input.getTimestampMs());
        }
        return input;
    }

    @Override
    public void reset() {
        // 无内部状态，无需重置
    }
}
