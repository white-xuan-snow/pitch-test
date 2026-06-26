package com.echovale.audio;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.util.Log;

import com.echovale.dsp.audio.PcmConverters;
import com.echovale.dsp.register.PitchEvent;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/**
 * 回放引擎：读取缓存的 WAV 文件，同步播放音频 + 推送音高事件。
 *
 * <p>播放模式下使用：从指定时间点开始读 WAV PCM16 → AudioTrack 播放（出声），
 * 同时按时间戳推送对应的 PitchEvent 给 UI（画曲线）。
 * AudioTrack.write 阻塞把回放节流到实时速度，保证音画同步。
 */
public class PlaybackEngine {

    private static final String TAG = "PlaybackEngine";
    private static final int SAMPLE_RATE = 44100;
    private static final int FRAME_SIZE = 1024;
    private static final int WAV_HEADER_SIZE = 44;

    private final File wavFile;
    private final List<PitchEvent> events;
    private final Consumer<PitchEvent> pitchSink;
    private final AudioTrack track;

    private volatile boolean playing = false;
    private volatile boolean running = false;
    private Thread playThread;
    private long startPosMs = 0;
    private long durationMs = 0;
    private int eventIndex = 0;
    private final long firstEventTs;

    /**
     * 构造回放引擎。
     *
     * @param wavFile   缓存的 WAV 文件
     * @param events    完整会话的 PitchEvent 列表（按时间排序）
     * @param pitchSink 音高事件消费者（UI 回调）
     */
    public PlaybackEngine(File wavFile, List<PitchEvent> events,
                          Consumer<PitchEvent> pitchSink) {
        this.wavFile = wavFile;
        this.events = events;
        this.pitchSink = pitchSink;
        this.track = createAudioTrack();
        this.durationMs = calculateDuration();
        this.firstEventTs = (events != null && !events.isEmpty())
                ? events.get(0).getTimeMs() : 0L;
    }

    /** 从指定时间点开始播放。 */
    public void play(long fromMs) {
        if (track == null) return;
        startPosMs = Math.max(0, Math.min(fromMs, durationMs));
        try {
            if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) track.pause();
            track.flush();
            track.play();
        } catch (Exception ignored) { }
        eventIndex = findEventIndex(startPosMs);
        playing = true;
        running = true;
        playThread = new Thread(this::playLoop, "PlaybackEngine");
        playThread.start();
    }

    /** 暂停播放。 */
    public void pause() {
        playing = false;
        if (track != null) {
            try { track.pause(); } catch (Exception ignored) { }
        }
    }

    /** 停止并释放资源。 */
    public void stop() {
        running = false;
        playing = false;
        if (playThread != null) {
            playThread.interrupt();
        }
        if (track != null) {
            try { track.stop(); } catch (Exception ignored) { }
            try { track.release(); } catch (Exception ignored) { }
        }
    }

    /** 获取总时长（毫秒）。 */
    public long getDurationMs() {
        return durationMs;
    }

    /** 获取当前播放位置（毫秒，0 起始）。 */
    public long getPositionMs() {
        if (track == null) return 0;
        return startPosMs + track.getPlaybackHeadPosition() * 1000L / SAMPLE_RATE;
    }

    /** 是否正在播放。 */
    public boolean isPlaying() {
        return playing;
    }

    /** 跳到指定位置（0 起始 ms）；若正在播放则从新位置继续。 */
    public void seekTo(long ms) {
        boolean wasPlaying = playing;
        running = false;
        if (playThread != null) playThread.interrupt();
        if (track != null) {
            try { track.pause(); track.flush(); } catch (Exception ignored) { }
        }
        startPosMs = Math.max(0, Math.min(ms, durationMs));
        eventIndex = findEventIndex(startPosMs);
        if (wasPlaying) {
            play(startPosMs);
        }
    }

    // ---- 内部实现 ----

    private void playLoop() {
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(wavFile);
            // 跳到 startPosMs 对应的字节位置
            long skipBytes = WAV_HEADER_SIZE
                    + (startPosMs * SAMPLE_RATE * 2 / 1000);
            fis.skip(skipBytes);

            byte[] pcm16Buf = new byte[FRAME_SIZE * 2];
            long currentMs = startPosMs;

            while (running && playing) {
                int n = fis.read(pcm16Buf);
                if (n <= 0) break; // EOF

                // 播放音频
                track.write(pcm16Buf, 0, n);

                // 计算当前时间戳（flush 后 head 从 0 起涨）
                currentMs = startPosMs
                        + track.getPlaybackHeadPosition() * 1000L / SAMPLE_RATE;

                // 推送对应时间段的 PitchEvent（时间戳归零比较）
                while (eventIndex < events.size()
                        && events.get(eventIndex).getTimeMs() - firstEventTs <= currentMs) {
                    PitchEvent ev = events.get(eventIndex);
                    if (ev.getTimeMs() - firstEventTs >= startPosMs) {
                        pitchSink.accept(ev);
                    }
                    eventIndex++;
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "回放失败", e);
        } finally {
            if (fis != null) {
                try { fis.close(); } catch (Exception ignored) { }
            }
        }
    }

    /** 找到第一个归零后时间戳 >= fromMs 的事件索引。 */
    private int findEventIndex(long fromMs) {
        for (int i = 0; i < events.size(); i++) {
            if (events.get(i).getTimeMs() - firstEventTs >= fromMs) {
                return i;
            }
        }
        return events.size();
    }

    /** 根据 WAV 文件大小计算时长。 */
    private long calculateDuration() {
        if (wavFile == null || !wavFile.exists()) return 0;
        long dataBytes = wavFile.length() - WAV_HEADER_SIZE;
        if (dataBytes <= 0) return 0;
        return dataBytes * 1000L / (SAMPLE_RATE * 2); // mono 16-bit
    }

    private AudioTrack createAudioTrack() {
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            AudioFormat fmt = new AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build();
            int minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            return new AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(Math.max(minBuf, FRAME_SIZE * 4))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
        } catch (Exception e) {
            Log.e(TAG, "创建 AudioTrack 失败", e);
            return null;
        }
    }
}
