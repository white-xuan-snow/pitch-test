package com.echovale.dsp.register;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * {@link NoOpClassifier} 契约测试：验证可插拔接口的最小契约——默认返回 NONE。
 */
public class NoOpClassifierTest {

    private final NoOpClassifier classifier = new NoOpClassifier();

    @Test
    public void voicedEvent_classifiedAsNone() {
        PitchEvent event = new PitchEvent(0L, 440.0, 69, "A4", 0.0, 0.95, true);
        assertEquals("NoOp 应对发声事件返回 NONE", Register.NONE, classifier.classify(event));
    }

    @Test
    public void unvoicedEvent_classifiedAsNone() {
        PitchEvent event = PitchEvent.unvoiced(100L);
        assertEquals("NoOp 应对未发声事件返回 NONE", Register.NONE, classifier.classify(event));
    }
}
