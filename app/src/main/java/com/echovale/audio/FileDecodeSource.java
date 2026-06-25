package com.echovale.audio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.util.Log;

import com.echovale.dsp.audio.LinearResampler;
import com.echovale.dsp.audio.PcmConverters;
import com.echovale.dsp.source.AudioSource;
import com.echovale.dsp.source.SourceKind;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.Consumer;

/**
 * 文件解码音频源（决策 D2 文件源 / D7 出声 / D21 默认静音）。
 *
 * <p>用 {@link MediaExtractor} + {@link MediaCodec} 同步流式解码音频文件，
 * 输出 PCM（16BIT 或 FLOAT）→ {@link PcmConverters} 转 float → {@link LinearResampler}
 * 统一到 44100Hz → 攒满 1024 样本一帧推给 sink。
 *
 * <p>同时把 PCM16 写入 {@link AudioTrack} 播放（默认静音 volume=0），
 * AudioTrack.write 的阻塞把解码节流到实时速度——保证卷帘"跟着音乐走"实时滚动。
 * 可通过 {@link #setVolume(float)} 随时开启声音。
 */
public class FileDecodeSource implements AudioSource {

    private static final String TAG = "FileDecodeSource";
    private static final int DECODE_TIMEOUT_US = 10_000;  // dequeueInput/OutputBuffer 等待上限
    private static final int FRAME_SIZE = 1024;            // 每帧样本数，攒满才推给 sink
    private static final int TARGET_RATE = 44100;           // D1 统一采样率

    private final Context context;
    private final Uri uri;
    private volatile boolean running = false;
    private Thread decodeThread;
    private volatile AudioTrack track;   // volatile：stop() 在 UI 线程读，decode 线程写
    private Consumer<String> onError;

    public FileDecodeSource(Context context, Uri uri) {
        this.context = context.getApplicationContext();
        this.uri = uri;
    }

    /** 设置错误回调（可选）。 */
    public void setOnError(Consumer<String> onError) {
        this.onError = onError;
    }

    /** 设置播放音量（0=静音，1=满音量），决策 D21。 */
    public void setVolume(float vol) {
        AudioTrack t = track;
        if (t != null) {
            t.setVolume(vol);
        }
    }

    @Override
    public void start(Consumer<float[]> sink) {
        running = true;
        decodeThread = new Thread(() -> decodeLoop(sink), "FileDecode");
        decodeThread.start();
    }

    @Override
    public void stop() {
        running = false;
        if (decodeThread != null) {
            decodeThread.interrupt();
        }
        // 停止 AudioTrack 播放以解除 write() 阻塞
        AudioTrack t = track;
        if (t != null) {
            try { t.stop(); } catch (IllegalStateException ignored) { }
        }
    }

    @Override
    public SourceKind kind() {
        return SourceKind.FILE;
    }

    // ---- 核心解码循环 ----

    private void decodeLoop(Consumer<float[]> sink) {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(context, uri, null);

            int trackIdx = selectAudioTrack(extractor);
            if (trackIdx < 0) {
                fail("未找到音频轨道");
                return;
            }
            extractor.selectTrack(trackIdx);
            MediaFormat inFmt = extractor.getTrackFormat(trackIdx);
            String mime = inFmt.getString(MediaFormat.KEY_MIME);

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(inFmt, null, null, 0);
            codec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean sawInputEos = false;
            boolean sawOutputEos = false;

            // 输出格式信息（INFO_OUTPUT_FORMAT_CHANGED 后确定）
            int sampleRate = TARGET_RATE;
            int channels = 1;
            int pcmEnc = AudioFormat.ENCODING_PCM_16BIT;
            LinearResampler resampler = null;

            // 1024 样本累积缓冲
            float[] accum = new float[FRAME_SIZE];
            int accumPos = 0;

            while (running && !sawOutputEos) {
                // ---- 喂输入 ----
                if (!sawInputEos) {
                    int inIdx = codec.dequeueInputBuffer(DECODE_TIMEOUT_US);
                    if (inIdx >= 0) {
                        ByteBuffer ib = codec.getInputBuffer(inIdx);
                        int n = extractor.readSampleData(ib, 0);
                        if (n < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            sawInputEos = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, n,
                                    extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }

                // ---- 取输出 ----
                int outIdx = codec.dequeueOutputBuffer(info, DECODE_TIMEOUT_US);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat f = codec.getOutputFormat();
                    sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        pcmEnc = f.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    }
                    resampler = new LinearResampler(sampleRate, TARGET_RATE);
                    ensureAudioTrack();
                    Log.i(TAG, "输出格式: " + sampleRate + "Hz " + channels + "ch enc=" + pcmEnc);
                } else if (outIdx >= 0) {
                    if (resampler != null && info.size > 0) {
                        ByteBuffer ob = codec.getOutputBuffer(outIdx);
                        // 解码 → 单声道 float[]
                        float[] inFloat = decodeToMonoFloat(ob, info.offset, info.size,
                                channels, pcmEnc);
                        // 重采样到 44100
                        int outMax = (int) Math.ceil(
                                (double) inFloat.length * TARGET_RATE / sampleRate) + 8;
                        float[] resampled = new float[outMax];
                        int resCount = resampler.process(inFloat, inFloat.length,
                                resampled, outMax);
                        // 累积 1024 样本帧 → sink
                        for (int i = 0; i < resCount && running; i++) {
                            accum[accumPos++] = resampled[i];
                            if (accumPos >= FRAME_SIZE) {
                                float[] frame = new float[FRAME_SIZE];
                                System.arraycopy(accum, 0, frame, 0, FRAME_SIZE);
                                sink.accept(frame);
                                accumPos = 0;
                            }
                        }
                        // 出声（D21：默认静音，write 阻塞节流到实时）
                        if (running && resCount > 0 && track != null) {
                            byte[] pcmOut = new byte[resCount * 2];
                            PcmConverters.floatToPcm16(resampled, 0, resCount, pcmOut);
                            track.write(pcmOut, 0, pcmOut.length);
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        sawOutputEos = true;
                    }
                }
            }
        } catch (IOException | IllegalStateException e) {
            Log.e(TAG, "解码失败", e);
            fail("解码失败: " + e.getMessage());
        } finally {
            releaseCodecQuietly(codec);
            releaseExtractorQuietly(extractor);
            releaseTrackQuietly();
        }
    }

    // ---- 辅助方法 ----

    /** 把 MediaCodec 输出 ByteBuffer 解码为单声道 float[]（多声道均值降混）。 */
    private float[] decodeToMonoFloat(ByteBuffer ob, int offset, int numBytes,
            int channels, int pcmEnc) {
        if (pcmEnc == AudioFormat.ENCODING_PCM_FLOAT) {
            int bytesPerFrame = 4 * channels;
            int numFrames = numBytes / bytesPerFrame;
            float[] mono = new float[numFrames];
            ob.position(offset);
            ob.order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < numFrames; i++) {
                double sum = 0.0;
                for (int c = 0; c < channels; c++) {
                    sum += ob.getFloat();
                }
                mono[i] = (float) (sum / channels);
            }
            return mono;
        } else {
            // PCM_16BIT（默认，大多数解码器输出）
            int bytesPerFrame = 2 * channels;
            int numFrames = numBytes / bytesPerFrame;
            byte[] pcm = new byte[numBytes];
            ob.position(offset);
            ob.get(pcm);
            float[] mono = new float[numFrames];
            PcmConverters.pcm16ToFloat(pcm, 0, numFrames, channels, mono);
            return mono;
        }
    }

    /** 选第一条 audio/* 轨道。 */
    private int selectAudioTrack(MediaExtractor ex) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            String m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (m != null && m.startsWith("audio/")) {
                return i;
            }
        }
        return -1;
    }

    /** 创建 AudioTrack（44100/mono/PCM_16BIT，默认静音）。 */
    private void ensureAudioTrack() {
        if (track != null) return;
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            AudioFormat fmt = new AudioFormat.Builder()
                    .setSampleRate(TARGET_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build();
            int minBuf = AudioTrack.getMinBufferSize(TARGET_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(Math.max(minBuf, 4096))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track.setVolume(0f);  // D21: 默认静音
            track.play();
        } catch (Exception e) {
            Log.w(TAG, "AudioTrack 创建失败，将不播放声音", e);
            track = null;
        }
    }

    private void fail(String msg) {
        Log.e(TAG, msg);
        if (onError != null) {
            onError.accept(msg);
        }
    }

    private void releaseCodecQuietly(MediaCodec codec) {
        if (codec != null) {
            try { codec.stop(); } catch (Exception ignored) { }
            try { codec.release(); } catch (Exception ignored) { }
        }
    }

    private void releaseExtractorQuietly(MediaExtractor ex) {
        if (ex != null) {
            try { ex.release(); } catch (Exception ignored) { }
        }
    }

    private void releaseTrackQuietly() {
        AudioTrack t = track;
        if (t != null) {
            try { t.stop(); } catch (Exception ignored) { }
            try { t.release(); } catch (Exception ignored) { }
            track = null;
        }
    }
}
