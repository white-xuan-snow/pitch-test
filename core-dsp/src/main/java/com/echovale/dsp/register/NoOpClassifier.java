package com.echovale.dsp.register;

/**
 * 空操作声区分类器：恒返回 {@link Register#NONE}（决策 D9，首版搁置声区）。
 * 作为管线默认实现，后续可替换为真实分类器。
 */
public class NoOpClassifier implements VoiceRegisterClassifier {

    @Override
    public Register classify(PitchEvent event) {
        return Register.NONE;
    }
}
