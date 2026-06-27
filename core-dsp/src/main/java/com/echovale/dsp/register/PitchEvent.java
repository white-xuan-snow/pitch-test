package com.echovale.dsp.register;

/**
 * 音高事件：管线最终输出，合并频率、音名、偏差、概率与时间戳。
 * 不可变值对象。供 {@link VoiceRegisterClassifier} 分类与 UI 渲染使用。
 */
public final class PitchEvent {

    private final long timeMs;
    private final double frequency;   // Hz；<=0 表示未发声
    private final int midi;           // MIDI 音符号
    private final String noteName;    // 科学音名，如 "A4"
    private final double cents;       // 相对最近音名的偏差，±50
    private final double probability; // 0..1
    private final boolean voiced;
    private final Register register;   // 声区分类，默认 NONE（v6 新增）

    public PitchEvent(long timeMs, double frequency, int midi, String noteName,
                      double cents, double probability, boolean voiced) {
        this(timeMs, frequency, midi, noteName, cents, probability, voiced, Register.NONE);
    }

    /** 全参构造（v6 新增 register 参数）。 */
    public PitchEvent(long timeMs, double frequency, int midi, String noteName,
                      double cents, double probability, boolean voiced, Register register) {
        this.timeMs = timeMs;
        this.frequency = frequency;
        this.midi = midi;
        this.noteName = noteName;
        this.cents = cents;
        this.probability = probability;
        this.voiced = voiced;
        this.register = register;
    }

    /** 构造未发声事件：频率 0、midi 0、音名空、概率 0。 */
    public static PitchEvent unvoiced(long timeMs) {
        return new PitchEvent(timeMs, 0.0, 0, "", 0.0, 0.0, false);
    }

    public long getTimeMs() { return timeMs; }
    public double getFrequency() { return frequency; }
    public int getMidi() { return midi; }
    public String getNoteName() { return noteName; }
    public double getCents() { return cents; }
    public double getProbability() { return probability; }
    public boolean isVoiced() { return voiced; }
    public Register getRegister() { return register; }

    @Override
    public String toString() {
        if (!voiced) {
            return "PitchEvent{unvoiced @" + timeMs + "ms register=" + register + "}";
        }
        return "PitchEvent{" + noteName + " " + String.format("%.1f", frequency)
                + "Hz cents=" + String.format("%.1f", cents) + " @" + timeMs + "ms"
                + " register=" + register + "}";
    }
}
