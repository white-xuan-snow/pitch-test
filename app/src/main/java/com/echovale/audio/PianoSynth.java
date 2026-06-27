package com.echovale.audio;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.util.Log;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * 钢琴音色播放器：用 SoundPool 加载 88 个真实钢琴采样 MP3（A0-C8）。
 *
 * <p>音色来源：base.apk 提取的真实钢琴采样（降号命名 Db/Eb/Gb/Ab/Bb）。
 * SoundPool 原生支持多音并发、低延迟播放，无需手动合成。
 */
public class PianoSynth {

    private static final String TAG = "PianoSynth";
    private static final int MAX_STREAMS = 8;
    private static final int MIDI_LO = 21;  // A0
    private static final int MIDI_HI = 108; // C8

    // 降号命名表（与 assets/piano 文件名一致）
    private static final String[] NAMES = {
            "C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B"
    };

    private final SoundPool soundPool;
    private final Map<Integer, Integer> midiToSoundId = new HashMap<>();

    public PianoSynth(Context context) {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        soundPool = new SoundPool.Builder()
                .setMaxStreams(MAX_STREAMS)
                .setAudioAttributes(attrs)
                .build();

        // 预加载全部 88 键（load 本身非阻塞，解码在后台异步进行）
        for (int midi = MIDI_LO; midi <= MIDI_HI; midi++) {
            String fileName = midiToFileName(midi);
            try {
                AssetFileDescriptor afd = context.getAssets().openFd("piano/" + fileName);
                int soundId = soundPool.load(afd, 1);
                midiToSoundId.put(midi, soundId);
                afd.close();
            } catch (IOException e) {
                Log.w(TAG, "加载钢琴采样失败: " + fileName, e);
            }
        }
        Log.i(TAG, "钢琴采样加载完成: " + midiToSoundId.size() + "/88 键");
    }

    /** 播放指定 MIDI 音符号的钢琴音色（线程安全）。 */
    public void play(int midi) {
        Integer soundId = midiToSoundId.get(midi);
        if (soundId == null) {
            Log.w(TAG, "未加载该音号采样: midi=" + midi);
            return;
        }
        soundPool.play(soundId, 1f, 1f, 1, 0, 1f);
    }

    /** 释放 SoundPool 资源。 */
    public void release() {
        soundPool.release();
        midiToSoundId.clear();
    }

    /** MIDI 音符号 → assets 文件名（降号命名）。 */
    private static String midiToFileName(int midi) {
        int octave = midi / 12 - 1;  // MIDI 21→A0, MIDI 24→C1, MIDI 108→C8
        return NAMES[midi % 12] + octave + ".mp3";
    }
}
