package com.echovale.dsp.note;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link PitchToNoteConverter} 的纯逻辑测试（TDD，跑在普通 JVM，无需设备）。
 *
 * <p>科学音名约定：C4 = 中央 do = MIDI 60 ≈ 261.626Hz；A4 = 440Hz = MIDI 69。
 */
public class PitchToNoteConverterTest {

    private final PitchToNoteConverter converter = new PitchToNoteConverter();

    @Test
    public void middleC_261hz_mapsToC4_midi60_nearZeroCents() {
        Note note = converter.convert(261.626);

        assertTrue("261Hz 应判为发声", note.isVoiced());
        assertEquals(60, note.getMidi());
        assertEquals("C4", note.getName());
        assertEquals(0.0, note.getCents(), 1.0);
    }

    @Test
    public void a4_440hz_mapsToA4_midi69_zeroCents() {
        Note note = converter.convert(440.0);

        assertTrue(note.isVoiced());
        assertEquals(69, note.getMidi());
        assertEquals("A4", note.getName());
        assertEquals(0.0, note.getCents(), 0.5);
    }

    @Test
    public void a5_880hz_mapsToA5_midi81_zeroCents() {
        Note note = converter.convert(880.0);

        assertEquals(81, note.getMidi());
        assertEquals("A5", note.getName());
        assertEquals(0.0, note.getCents(), 0.5);
    }

    @Test
    public void c0_16hz_mapsToC0_midi12() {
        Note note = converter.convert(16.35);

        assertEquals(12, note.getMidi());
        assertEquals("C0", note.getName());
        assertEquals(0.0, note.getCents(), 2.0);
    }

    @Test
    public void sharpA4_446hz_hasPositiveCentsAround23() {
        Note note = converter.convert(446.0);

        assertEquals(69, note.getMidi());
        assertEquals("A4", note.getName());
        assertEquals(23.5, note.getCents(), 1.0);
    }

    @Test
    public void nonPositiveFrequency_isUnvoiced() {
        assertFalse("f=0 应判为未发声", converter.convert(0.0).isVoiced());
        assertFalse("f<0 应判为未发声", converter.convert(-1.0).isVoiced());
    }
}
