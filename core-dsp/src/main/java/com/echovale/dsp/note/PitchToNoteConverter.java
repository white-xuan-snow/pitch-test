package com.echovale.dsp.note;

/**
 * 频率 → 音名 转换器（YIN 基频 → 科学音名 + cents）。
 *
 * <p>核心公式：
 * <pre>
 *   midi     = 69 + 12 * log2(f / 440)        // A4=440Hz 对应 midi 69
 *   f_nearest = 440 * 2^((midi - 69) / 12)    // 最近标准音的频率
 *   cents    = 1200 * log2(f / f_nearest)     // 偏移，范围 ±50
 *   音名     = NAMES[midi % 12] + (midi / 12 - 1)
 * </pre>
 *
 * <p>设计：只吃频率，不关心概率——概率门限由 {@code PitchSmoother} 负责（决策 D3）。
 * 频率 {@code <= 0} 或 NaN 时返回 {@link Note#unvoiced()}。
 */
public class PitchToNoteConverter {

    private static final String[] NAMES = {
            "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    };
    private static final double A4_FREQ = 440.0;
    private static final int A4_MIDI = 69;
    private static final double LN2 = Math.log(2.0);

    /**
     * 把基频转换为音名结果。
     *
     * @param frequency 基频(Hz)，&lt;=0 或 NaN 视为未发声
     * @return {@link Note}，未发声时 {@link Note#isVoiced()} 为 false
     */
    public Note convert(double frequency) {
        // f<=0 或 NaN：未发声
        if (!(frequency > 0)) {
            return Note.unvoiced();
        }
        // midi = 69 + 12·log2(f/440)
        double midiDouble = A4_MIDI + 12.0 * Math.log(frequency / A4_FREQ) / LN2;
        int midi = (int) Math.round(midiDouble);
        // 防御负 midi 导致取模为负
        int nameIndex = ((midi % 12) + 12) % 12;
        int octave = midi / 12 - 1;
        String name = NAMES[nameIndex] + octave;
        // cents = 1200·log2(f / f_nearest)，范围 ±50
        double nearest = A4_FREQ * Math.pow(2.0, (midi - A4_MIDI) / 12.0);
        double cents = 1200.0 * Math.log(frequency / nearest) / LN2;
        return new Note(midi, name, cents, frequency, true);
    }
}
