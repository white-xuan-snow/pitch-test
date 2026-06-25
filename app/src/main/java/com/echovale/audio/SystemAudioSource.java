package com.echovale.audio;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.util.Log;

import com.echovale.dsp.audio.PcmConverters;
import com.echovale.dsp.source.AudioSource;
import com.echovale.dsp.source.SourceKind;

import java.util.function.Consumer;

/**
 * 系统音频内录源（决策 D2 系统源 / D13 编码降级 / D16 实例即弃）。
 *
 * <p>用 {@link AudioPlaybackCaptureConfiguration} 从 {@link MediaProjection} 捕获系统播放的音频。
 * 采集 USAGE_MEDIA / USAGE_GAME / USAGE_UNKNOWN 三类播放（C5 可采 usage 约束）。
 *
 * <p>严格时序：getMediaProjection 必须在前台服务之后调用（C5），
 * MediaProjection 实例单次使用、不缓存（C3），Callback 必须在操作前注册（C4）。
 * 这些时序由 {@link com.echovale.service.CaptureService} 保证，本类只负责采集。
 */
public class SystemAudioSource implements AudioSource {

    private static final String TAG = "SystemAudioSource";
    private static final int SAMPLE_RATE = 44100;
    private static final int CHANNEL = AudioFormat.CHANNEL_IN_MONO;
    private static final int FRAME_SIZE = 1024;

    private final MediaProjection mediaProjection;
    private volatile boolean running = false;
    private Thread captureThread;
    private AudioRecord record;

    public SystemAudioSource(MediaProjection mediaProjection) {
        this.mediaProjection = mediaProjection;
    }

    @Override
    public void start(Consumer<float[]> sink) {
        running = true;
        captureThread = new Thread(() -> captureLoop(sink), "SysAudio");
        captureThread.start();
    }

    @Override
    public void stop() {
        running = false;
        if (captureThread != null) {
            captureThread.interrupt();
        }
        AudioRecord r = record;
        if (r != null) {
            try { r.stop(); } catch (Exception ignored) { }
        }
    }

    @Override
    public SourceKind kind() {
        return SourceKind.SYSTEM;
    }

    private void captureLoop(Consumer<float[]> sink) {
        // 构建采集配置：只采 MEDIA/GAME/UNKNOWN（C5 可采 usage）
        AudioPlaybackCaptureConfiguration config =
                new AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build();

        // 首选 PCM_FLOAT，不支持则降级 PCM_16BIT（D13）
        int encoding = AudioFormat.ENCODING_PCM_FLOAT;
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, encoding);
        if (minBuf <= 0) {
            Log.w(TAG, "PCM_FLOAT 不支持，降级到 PCM_16BIT");
            encoding = AudioFormat.ENCODING_PCM_16BIT;
            minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, encoding);
        }
        if (minBuf <= 0) {
            Log.e(TAG, "getMinBufferSize 失败");
            return;
        }

        try {
            AudioFormat fmt = new AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(CHANNEL)
                    .setEncoding(encoding)
                    .build();
            record = new AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(Math.max(minBuf,
                            FRAME_SIZE * (encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2)))
                    .setAudioPlaybackCaptureConfig(config)
                    .build();

            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord 初始化失败（目标 App 可能不允许采集）");
                return;
            }

            record.startRecording();
            Log.i(TAG, "开始系统音频采集: " + (encoding == AudioFormat.ENCODING_PCM_FLOAT
                    ? "PCM_FLOAT" : "PCM_16BIT"));

            if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                recordPcmFloat(sink);
            } else {
                recordPcm16(sink);
            }
        } catch (Exception e) {
            Log.e(TAG, "采集异常", e);
        } finally {
            if (record != null) {
                try { record.stop(); } catch (Exception ignored) { }
                try { record.release(); } catch (Exception ignored) { }
                record = null;
            }
        }
    }

    private void recordPcmFloat(Consumer<float[]> sink) {
        float[] frame = new float[FRAME_SIZE];
        while (running) {
            int n = record.read(frame, 0, FRAME_SIZE, AudioRecord.READ_BLOCKING);
            if (n > 0) {
                float[] copy = new float[n];
                System.arraycopy(frame, 0, copy, 0, n);
                sink.accept(copy);
            }
        }
    }

    private void recordPcm16(Consumer<float[]> sink) {
        short[] pcm = new short[FRAME_SIZE];
        byte[] pcmBytes = new byte[FRAME_SIZE * 2];
        while (running) {
            int n = record.read(pcm, 0, FRAME_SIZE);
            if (n > 0) {
                for (int i = 0; i < n; i++) {
                    pcmBytes[i * 2] = (byte) (pcm[i] & 0xFF);
                    pcmBytes[i * 2 + 1] = (byte) (pcm[i] >> 8);
                }
                float[] out = new float[n];
                PcmConverters.pcm16ToFloat(pcmBytes, 0, n, 1, out);
                sink.accept(out);
            }
        }
    }
}
