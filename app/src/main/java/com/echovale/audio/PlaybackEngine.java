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
 *
 * <p>线程安全：所有公共方法（play/pause/stop/seekTo）都会等待前一个播放线程
 * 完全终止后再操作 AudioTrack，避免两个线程同时 write 导致电流声或闪退。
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
    private final Object threadLock = new Object();  // 保护 playThread 的创建/销毁
    private long startPosMs = 0;
    private long durationMs = 0;
    private int eventIndex = 0;
    private final long firstEventTs;
    private volatile Consumer<Boolean> completionCallback;  // 自然播放结束回调

    /** 设置自然播放结束回调（仅 EOF 触发，pause/stop/seek 不触发）。 */
    public void setCompletionCallback(Consumer<Boolean> cb) {
        this.completionCallback = cb;
    }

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
        // 必须先通知旧线程退出，再 join，否则旧线程因 running=true 永不退出，
        // join 超时后两个线程同时操作 AudioTrack → 闪退
        running = false;
        playing = false;
        stopPlayThread();
        startPosMs = Math.max(0, Math.min(fromMs, durationMs));
        try {
            if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) track.pause();
            track.flush();
            track.play();
        } catch (Exception ignored) { }
        eventIndex = findEventIndex(startPosMs);
        playing = true;
        running = true;
        synchronized (threadLock) {
            playThread = new Thread(this::playLoop, "PlaybackEngine");
            playThread.start();
        }
    }

    /** 暂停播放。 */
    public void pause() {
        playing = false;
        stopPlayThread();
        if (track != null) {
            try { track.pause(); } catch (Exception ignored) { }
        }
    }

    /** 停止并释放资源。 */
    public void stop() {
        running = false;
        playing = false;
        stopPlayThread();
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
        // flush() 后 getPlaybackHeadPosition() 不保证归零，可能累计历史值导致越界，
        // 钳制到 [0, durationMs] 防止 UI 播放头越界、波形播放头超出范围。
        long pos = startPosMs + track.getPlaybackHeadPosition() * 1000L / SAMPLE_RATE;
        return Math.max(0, Math.min(pos, durationMs));
    }

    /** 是否正在播放。 */
    public boolean isPlaying() {
        return playing;
    }

    /** 跳到指定位置（0 起始 ms）；若正在播放则从新位置继续。 */
    public void seekTo(long ms) {
        boolean wasPlaying = playing;
        // 停止当前播放线程（等待完全终止）
        playing = false;
        running = false;
        stopPlayThread();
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

    /**
     * 停止当前播放线程并等待其完全终止。
     * 必须在操作 AudioTrack（flush/play/stop/release）之前调用，
     * 否则旧线程可能仍在 track.write() 中阻塞，导致竞争条件。
     */
    private void stopPlayThread() {
        Thread t;
        synchronized (threadLock) {
            t = playThread;
            playThread = null;
        }
        if (t != null) {
            // running 和 playing 已被调用方设为 false，playLoop 的 while 条件不满足会退出
            // 但如果线程正阻塞在 track.write()，interrupt 无法中断阻塞 IO
            // 所以用 join 等待，超时后强制继续（最坏情况下旧线程会在下次 while 检查时退出）
            try {
                t.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (t.isAlive()) {
                Log.w(TAG, "播放线程未在 2s 内终止，可能仍有竞争");
            }
        }
    }

    private void playLoop() {
        if (durationMs <= 0) {
            playing = false;
            return;
        }
        FileInputStream fis = null;
        boolean naturalEnd = false;
        try {
            fis = new FileInputStream(wavFile);

            // 读取并校验 WAV header（前 4 字节应为 "RIFF"）
            byte[] headerMagic = new byte[4];
            if (fis.read(headerMagic) != 4
                    || headerMagic[0] != 'R' || headerMagic[1] != 'I'
                    || headerMagic[2] != 'F' || headerMagic[3] != 'F') {
                Log.e(TAG, "WAV header 校验失败，文件可能损坏");
                playing = false;
                return;
            }
            // 已读 4 字节，继续可靠跳过剩余 header (40B) + 时间偏移字节
            // FileInputStream.skip 不保证全量跳过，必须循环
            long skipBytes = (WAV_HEADER_SIZE - 4)
                    + (startPosMs * SAMPLE_RATE * 2 / 1000);
            // PCM16 帧对齐：每帧 2 字节，字节偏移必须为偶数，否则半帧错位导致电流声
            skipBytes &= ~1L; // 向下对齐到偶数
            // 边界检查：跳过字节数不能超过文件剩余长度
            long fileRemaining = wavFile.length() - 4; // 已读 4 字节 RIFF magic
            if (skipBytes >= fileRemaining) {
                // 定位超出文件范围（接近末尾），视为自然结束，触发 UI 复位
                naturalEnd = true;
                Log.w(TAG, "定位超出文件范围，直接结束: skipBytes=" + skipBytes
                        + " fileRemaining=" + fileRemaining);
            } else {
                skipFully(fis, skipBytes);

                byte[] pcm16Buf = new byte[FRAME_SIZE * 2];
                long currentMs = startPosMs;

                while (running && playing) {
                    int n = fis.read(pcm16Buf);
                    if (n <= 0) { naturalEnd = true; break; } // EOF 自然结束

                    // 播放音频（MODE_STREAM 下 write 阻塞到内部缓冲区有空位，起到节流作用）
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
            }
        } catch (IOException e) {
            Log.e(TAG, "回放失败", e);
        } finally {
            playing = false;
            if (fis != null) {
                try { fis.close(); } catch (Exception ignored) { }
            }
            // 仅自然结束（EOF）触发回调；pause/stop/seek 不会让 naturalEnd = true
            if (naturalEnd && completionCallback != null) {
                Log.i(TAG, "播放自然结束（EOF），触发 completion 回调");
                completionCallback.accept(Boolean.TRUE);
            } else if (naturalEnd) {
                Log.i(TAG, "播放自然结束（EOF），无 completion 回调");
            } else {
                Log.i(TAG, "播放线程退出（非自然结束）");
            }
        }
    }

    /** 可靠跳过指定字节数——FileInputStream.skip 不保证全量跳过，必须循环。 */
    private static void skipFully(FileInputStream fis, long bytes) throws IOException {
        long remaining = bytes;
        while (remaining > 0) {
            long skipped = fis.skip(remaining);
            if (skipped > 0) {
                remaining -= skipped;
            } else {
                // skip 返回 0 表示底层流不支持或已达到 EOF，改用 read 丢弃
                byte[] dummy = new byte[(int) Math.min(remaining, 4096)];
                int read = fis.read(dummy);
                if (read < 0) throw new IOException("skipFully: 意外 EOF");
                remaining -= read;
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
