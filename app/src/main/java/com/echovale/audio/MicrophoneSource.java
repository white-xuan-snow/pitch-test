package com.echovale.audio;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Log;

import com.echovale.dsp.audio.PcmConverters;
import com.echovale.dsp.source.AudioSource;
import com.echovale.dsp.source.SourceKind;

import java.util.function.Consumer;

/**
 * 麦克风实时音频源（决策 D2 麦克风源 / D13 编码降级）。
 *
 * <p>用 {@link AudioRecord} 从 MIC 采集 44100Hz 单声道 PCM_FLOAT，每次读 1024 样本
 * 推给 sink。如果设备不支持 PCM_FLOAT，自动降级到 PCM_16BIT + {@link PcmConverters}。
 *
 * <p>麦克风采集必须在 {@link com.echovale.service.CaptureService} 前台服务中进行（Android 14 C1/C2）。
 */
public class MicrophoneSource implements AudioSource {

    private static final String TAG = "MicrophoneSource";
    private static final int SAMPLE_RATE = 44100;
    private static final int CHANNEL = AudioFormat.CHANNEL_IN_MONO;
    private static final int FRAME_SIZE = 1024;

    private volatile boolean running = false;
    private Thread recordThread;
    private AudioRecord record;

    @Override
    public void start(Consumer<float[]> sink) {
        running = true;
        recordThread = new Thread(() -> recordLoop(sink), "MicSource");
        recordThread.start();
    }

    @Override
    public void stop() {
        running = false;
        if (recordThread != null) {
            recordThread.interrupt();
        }
        AudioRecord r = record;
        if (r != null) {
            try { r.stop(); } catch (Exception ignored) { }
        }
    }

    @Override
    public SourceKind kind() {
        return SourceKind.MICROPHONE;
    }

    private void recordLoop(Consumer<float[]> sink) {
        // 首选 PCM_FLOAT，不支持则降级到 PCM_16BIT（D13）
        int encoding = AudioFormat.ENCODING_PCM_FLOAT;
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, encoding);
        if (minBuf <= 0) {
            Log.w(TAG, "PCM_FLOAT 不支持，降级到 PCM_16BIT");
            encoding = AudioFormat.ENCODING_PCM_16BIT;
            minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, encoding);
        }
        if (minBuf <= 0) {
            Log.e(TAG, "getMinBufferSize 失败，无法采集");
            return;
        }

        try {
            record = new AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(CHANNEL)
                            .setEncoding(encoding)
                            .build())
                    .setBufferSizeInBytes(Math.max(minBuf,
                            FRAME_SIZE * (encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2)))
                    .build();

            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord 初始化失败");
                return;
            }

            record.startRecording();
            Log.i(TAG, "开始采集: " + (encoding == AudioFormat.ENCODING_PCM_FLOAT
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

    /** PCM_FLOAT 采集循环。 */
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

    /** PCM_16BIT 采集循环（降级路径 D13）。 */
    private void recordPcm16(Consumer<float[]> sink) {
        short[] pcm = new short[FRAME_SIZE];
        byte[] pcmBytes = new byte[FRAME_SIZE * 2];
        while (running) {
            int n = record.read(pcm, 0, FRAME_SIZE);
            if (n > 0) {
                // short[] → byte[] (little-endian)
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
