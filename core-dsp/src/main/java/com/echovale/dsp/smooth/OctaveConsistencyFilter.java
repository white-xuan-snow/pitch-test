package com.echovale.dsp.smooth;

import com.echovale.dsp.PitchDetection;

/**
 * 八度一致性滤波器（决策 D3a / D19：保守 ±3% 八度纠偏，窗口扩展到 ±24 semitones）。
 *
 * <p>YIN 检测器常产生 2× 或 0.5×（甚至 4× 或 0.25×）的八度误差。本滤波器维护一个 EWMA
 * 跟踪的参考频率 ref，当输入频率与 ref 的比值落在八度误差带时直接纠正。
 *
 * <p>同时引入加权投票机制：维护最近 N 帧的 MIDI 窗口，对每帧计算其 MIDI 值与窗口内相邻帧
 * 的差值——若差值 ±12 或 ±24 则相邻帧投票将其矫正到该八度，概率高的帧权重更大，
 * 最终选择票数最多的八度作为输出。
 *
 * <p>容差 ±3%（D19）较保守。未发声时重置 ref 和投票窗口，
 * 断流后下一 voiced 帧作首帧处理。链路位置（D3）：Median → Octave → OneEuro。
 */
public class OctaveConsistencyFilter implements PitchSmoother {

    /** EWMA 权重：新输出占 0.2，旧参考占 0.8。 */
    private static final double ALPHA = 0.2;
    /** 高八度误差比值带 ±12 semitones [1.94, 2.06]（±3%）。 */
    private static final double OCTAVE_UP_LO = 1.94;
    private static final double OCTAVE_UP_HI = 2.06;
    /** 低八度误差比值带 ±12 semitones [0.47, 0.53]（±3%）。 */
    private static final double OCTAVE_DOWN_LO = 0.47;
    private static final double OCTAVE_DOWN_HI = 0.53;
    /** 高八度误差比值带 ±24 semitones [3.88, 4.12]（±3%）。 */
    private static final double OCTAVE_2UP_LO = 3.88;
    private static final double OCTAVE_2UP_HI = 4.12;
    /** 低八度误差比值带 ±24 semitones [0.235, 0.265]（±3%）。 */
    private static final double OCTAVE_2DOWN_LO = 0.235;
    private static final double OCTAVE_2DOWN_HI = 0.265;

    /** 加权投票窗口大小（N 帧）。 */
    private static final int VOTE_WINDOW_SIZE = 5;

    private boolean hasRef = false;
    private double ref = 0.0;

    // 加权投票窗口：MIDI 值和对应的概率
    private final double[] midiWindow = new double[VOTE_WINDOW_SIZE];
    private final double[] probWindow = new double[VOTE_WINDOW_SIZE];
    private int voteSize = 0;
    private int voteNextIdx = 0;

    @Override
    public PitchDetection process(PitchDetection input) {
        long ts = input.getTimestampMs();
        // 未发声：透传并重置（断流后下一 voiced 作首帧处理，避免残留 ref 误 snap）
        if (!input.isVoiced()) {
            hasRef = false;
            ref = 0.0;
            resetVoteWindow();
            return PitchDetection.unvoiced(ts);
        }
        double freq = input.getFrequency();
        double prob = input.getProbability();
        // 首帧 voiced：无 ref 可比，透传并建立基准
        if (!hasRef) {
            ref = freq;
            hasRef = true;
            addToVoteWindow(freqToMidi(freq), prob);
            return new PitchDetection(freq, prob, ts);
        }
        double ratio = freq / ref;
        double out;
        if (ratio >= OCTAVE_UP_LO && ratio <= OCTAVE_UP_HI) {
            out = freq / 2.0;
        } else if (ratio >= OCTAVE_DOWN_LO && ratio <= OCTAVE_DOWN_HI) {
            out = freq * 2.0;
        } else if (ratio >= OCTAVE_2UP_LO && ratio <= OCTAVE_2UP_HI) {
            out = freq / 4.0;
        } else if (ratio >= OCTAVE_2DOWN_LO && ratio <= OCTAVE_2DOWN_HI) {
            out = freq * 4.0;
        } else {
            out = freq;
        }
        // 加权投票纠偏：与窗口内相邻帧比较，矫正八度偏差
        double midi = freqToMidi(out);
        double correctedMidi = weightedVote(midi, prob);
        if (Math.abs(correctedMidi - midi) > 0.01) {
            out = midiToFreq(correctedMidi);
        }
        // EWMA 更新参考，加入投票窗口
        ref = ALPHA * out + (1.0 - ALPHA) * ref;
        addToVoteWindow(freqToMidi(out), prob);
        return new PitchDetection(out, prob, ts);
    }

    /** 频率转 MIDI（A4=440Hz→69）。 */
    private static double freqToMidi(double freq) {
        return 69.0 + 12.0 * Math.log(freq / 440.0) / Math.log(2.0);
    }

    /** MIDI 转频率。 */
    private static double midiToFreq(double midi) {
        return 440.0 * Math.pow(2.0, (midi - 69.0) / 12.0);
    }

    /**
     * 加权投票：比较当前帧 MIDI 与窗口内各帧的差值。
     * 若差值为 ±12 或 ±24（八度关系），则该窗口帧投票将其矫正。
     * 票数以概率加权，选择票数最高的矫正量。
     */
    private double weightedVote(double currentMidi, double currentProb) {
        if (voteSize == 0) {
            return currentMidi;
        }
        double voteSame = currentProb;     // 保持不动
        double voteUp12 = 0.0;             // 上移 12 semitones
        double voteDown12 = 0.0;           // 下移 12 semitones
        double voteUp24 = 0.0;             // 上移 24 semitones
        double voteDown24 = 0.0;           // 下移 24 semitones

        for (int i = 0; i < voteSize; i++) {
            double diff = currentMidi - midiWindow[i];
            double weight = probWindow[i];
            if (Math.abs(diff - 12.0) < 0.5) {
                voteDown12 += weight;
            } else if (Math.abs(diff + 12.0) < 0.5) {
                voteUp12 += weight;
            } else if (Math.abs(diff - 24.0) < 0.5) {
                voteDown24 += weight;
            } else if (Math.abs(diff + 24.0) < 0.5) {
                voteUp24 += weight;
            } else {
                voteSame += weight;
            }
        }

        // 选择票数最高的矫正方向
        double maxVote = voteSame;
        double correction = 0.0;
        if (voteUp12 > maxVote)  { maxVote = voteUp12;  correction = 12.0;  }
        if (voteDown12 > maxVote) { maxVote = voteDown12; correction = -12.0; }
        if (voteUp24 > maxVote)  { maxVote = voteUp24;  correction = 24.0;  }
        if (voteDown24 > maxVote) { maxVote = voteDown24; correction = -24.0; }

        return currentMidi + correction;
    }

    /** 将帧加入投票窗口（环形缓冲）。 */
    private void addToVoteWindow(double midi, double prob) {
        midiWindow[voteNextIdx] = midi;
        probWindow[voteNextIdx] = prob;
        voteNextIdx = (voteNextIdx + 1) % VOTE_WINDOW_SIZE;
        if (voteSize < VOTE_WINDOW_SIZE) {
            voteSize++;
        }
    }

    /** 重置投票窗口。 */
    private void resetVoteWindow() {
        voteSize = 0;
        voteNextIdx = 0;
    }

    @Override
    public void reset() {
        hasRef = false;
        ref = 0.0;
        resetVoteWindow();
    }
}
