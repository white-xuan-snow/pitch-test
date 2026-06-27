package com.echovale.dsp.register;

/**
 * 声区分类器接口（决策 D9：可插拔契约）。
 *
 * <p>输入一个 {@link PitchEvent}，输出 {@link Register}。
 * 首版用 {@link NoOpClassifier}（恒返回 NONE）占位；
 * 后续可替换为基于频率/能量/频谱特征的真声/弱混/强混/假声判别器，无需改动管线。
 */
public interface VoiceRegisterClassifier {

    /**
     * 对单个音高事件进行声区分类。
     *
     * @param event 已平滑的音高事件
     * @return 分类结果，未分类时返回 {@link Register#NONE}
     */
    Register classify(PitchEvent event);

    /**
     * 接收音频帧供频谱分析（v6 新增）。
     * 默认实现为空操作，向后兼容 NoOpClassifier 等不消耗音频的分类器。
     * 实现类如 RegisterClassifier 重写此方法以维护内部环形缓冲。
     */
    default void acceptAudioFrame(float[] samples) {}
}
