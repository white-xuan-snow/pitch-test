package com.echovale.dsp.note;

/**
 * 音名值对象：承载一次音高判定的结果。
 *
 * <p>字段说明（供初中级同学理解）：
 * <ul>
 *   <li>{@code midi}：MIDI 音高编号，整数。A4(440Hz)=69，C4(中央do)=60。</li>
 *   <li>{@code name}：科学音名，如 "C4"、"A#5"。字母+八度数字。</li>
 *   <li>{@code cents}：相对最近标准音的偏移，单位“音分”，范围约 ±50。
 *       0 表示完全准；+50 表示偏高半个 key，-50 表示偏低半个 key。</li>
 *   <li>{@code frequency}：输入的基频(Hz)。</li>
 *   <li>{@code voiced}：是否为“有声”——频率有效且被判定为真实音高时为 true。</li>
 * </ul>
 *
 * <p>不可变值对象，线程安全。
 */
public final class Note {

    private final int midi;
    private final String name;
    private final double cents;
    private final double frequency;
    private final boolean voiced;

    public Note(int midi, String name, double cents, double frequency, boolean voiced) {
        this.midi = midi;
        this.name = name;
        this.cents = cents;
        this.frequency = frequency;
        this.voiced = voiced;
    }

    /** 未发声/噪声的占位实例。 */
    public static Note unvoiced() {
        return new Note(0, "", 0.0, 0.0, false);
    }

    public int getMidi() {
        return midi;
    }

    public String getName() {
        return name;
    }

    public double getCents() {
        return cents;
    }

    public double getFrequency() {
        return frequency;
    }

    public boolean isVoiced() {
        return voiced;
    }

    @Override
    public String toString() {
        return voiced
                ? String.format("Note{%s midi=%d cents=%.1f f=%.2fHz}", name, midi, cents, frequency)
                : "Note{unvoiced}";
    }
}
