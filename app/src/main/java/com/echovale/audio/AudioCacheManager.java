package com.echovale.audio;

import android.content.Context;
import android.util.Log;

import com.echovale.dsp.audio.PcmConverters;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 音频落盘缓存管理器：把 PCM float 帧写入 WAV 文件。
 *
 * <p>三种音频源（麦克风/文件/系统）采集时调用 writeFrames 追加写入，
 * 录制结束后调用 finishCache 补全 WAV header，供 PlaybackEngine 回放。
 *
 * <p>WAV 格式：44100Hz / mono / PCM_16BIT。
 * 先写 PCM body（跳过 44 字节 header），finishCache 时回填 header。
 */
public class AudioCacheManager {

    private static final String TAG = "AudioCacheManager";
    private static final int SAMPLE_RATE = 44100;
    private static final int CHANNELS = 1;
    private static final int BITS_PER_SAMPLE = 16;
    private static final int HEADER_SIZE = 44;

    private final File cacheDir;
    private File currentFile;
    private FileOutputStream fos;
    private long totalPcmBytes = 0;
    private volatile boolean caching = false;

    public AudioCacheManager(Context context) {
        this.cacheDir = context.getCacheDir();
    }

    /** 开始新的缓存会话，创建临时 WAV 文件。 */
    public void beginCache(String prefix) {
        stopCache();
        try {
            currentFile = File.createTempFile(prefix + "_", ".wav", cacheDir);
            fos = new FileOutputStream(currentFile);
            // 预留 44 字节 header 空间
            byte[] header = new byte[HEADER_SIZE];
            fos.write(header);
            totalPcmBytes = 0;
            caching = true;
            Log.i(TAG, "开始缓存: " + currentFile.getAbsolutePath());
        } catch (IOException e) {
            Log.e(TAG, "创建缓存文件失败", e);
            caching = false;
        }
    }

    /** 以追加模式打开已有 WAV 文件（定位后继续录制）。已有 PCM 字节数 = 文件长度 - 44 header。 */
    public void resumeCache(File existingFile) {
        stopCache();
        this.currentFile = existingFile;
        try {
            long existingPcmBytes = existingFile.length() - HEADER_SIZE;
            this.totalPcmBytes = Math.max(0, existingPcmBytes);
            fos = new FileOutputStream(existingFile, true);
            caching = true;
            Log.i(TAG, "追加缓存: " + existingFile.getAbsolutePath()
                    + " (已有 " + totalPcmBytes + " PCM 字节)");
        } catch (IOException e) {
            Log.e(TAG, "追加模式打开缓存文件失败", e);
            caching = false;
        }
    }

    /** 追加写入 PCM float 帧（自动转 PCM16）。 */
    public void writeFrames(float[] pcm) {
        if (!caching || fos == null) return;
        try {
            byte[] pcm16 = new byte[pcm.length * 2];
            PcmConverters.floatToPcm16(pcm, 0, pcm.length, pcm16);
            fos.write(pcm16);
            totalPcmBytes += pcm16.length;
        } catch (IOException e) {
            Log.e(TAG, "写入 PCM 失败", e);
        }
    }

    /** 完成缓存：补全 WAV header，关闭文件。返回可回放的 WAV 文件。 */
    public File finishCache() {
        if (!caching || fos == null) return null;
        caching = false;
        try {
            fos.flush();
            fos.close();
            // 回填 WAV header
            writeWavHeader(currentFile, totalPcmBytes);
            Log.i(TAG, "缓存完成: " + currentFile.getAbsolutePath()
                    + " (" + totalPcmBytes / 1024 + "KB)");
            return currentFile;
        } catch (IOException e) {
            Log.e(TAG, "完成缓存失败", e);
            return null;
        } finally {
            fos = null;
        }
    }

    /** 停止缓存但保留文件（未完成录制时调用）。 */
    public void stopCache() {
        caching = false;
        if (fos != null) {
            try { fos.close(); } catch (Exception ignored) { }
            fos = null;
        }
    }

    /** 删除当前缓存文件。 */
    public void clear() {
        stopCache();
        if (currentFile != null && currentFile.exists()) {
            currentFile.delete();
            currentFile = null;
        }
        totalPcmBytes = 0;
    }

    /** 获取当前缓存文件（可能未完成 header 补全）。 */
    public File getCurrentFile() {
        return currentFile;
    }

    /** 是否正在缓存。 */
    public boolean isCaching() {
        return caching;
    }

    /** 获取已缓存的时长（毫秒）。 */
    public long getDurationMs() {
        if (totalPcmBytes == 0) return 0;
        return totalPcmBytes * 1000L / (SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8);
    }

    // ---- WAV header 写入 ----

    /** 回填标准 WAV header（44 字节）。 */
    private void writeWavHeader(File file, long dataBytes) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            ByteBuffer bb = ByteBuffer.allocate(HEADER_SIZE);
            bb.order(ByteOrder.LITTLE_ENDIAN);

            long totalSize = HEADER_SIZE + dataBytes - 8;
            int byteRate = SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8;
            int blockAlign = CHANNELS * BITS_PER_SAMPLE / 8;

            // RIFF chunk descriptor
            bb.put("RIFF".getBytes());
            bb.putInt((int) totalSize);
            bb.put("WAVE".getBytes());

            // fmt sub-chunk
            bb.put("fmt ".getBytes());
            bb.putInt(16);              // PCM fmt chunk size
            bb.putShort((short) 1);     // PCM format
            bb.putShort((short) CHANNELS);
            bb.putInt(SAMPLE_RATE);
            bb.putInt(byteRate);
            bb.putShort((short) blockAlign);
            bb.putShort((short) BITS_PER_SAMPLE);

            // data sub-chunk
            bb.put("data".getBytes());
            bb.putInt((int) dataBytes);

            raf.seek(0);
            raf.write(bb.array());
        }
    }
}
