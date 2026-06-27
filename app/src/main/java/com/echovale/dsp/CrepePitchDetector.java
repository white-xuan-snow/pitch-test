package com.echovale.dsp;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.util.Log;

import org.tensorflow.lite.Interpreter;

import java.io.FileInputStream;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Optional;

/**
 * 基于 CREPE tiny 神经网络的音高检测器（v6 Task 4）。
 *
 * <p>实现 {@link PitchDetector} 接口。放在 app 模块（而非 core-dsp），因为 TFLite
 * {@link Interpreter} 依赖 Android 运行时，而 core-dsp 是纯 Java 库。解码算法的
 * 纯数学部分（argmax + 抛物线插值 + bin→频率）抽到 {@link CrepeMath}，已在 core-dsp
 * 用 TDD 单元测试覆盖。
 *
 * <h3>数据流</h3>
 * <pre>
 *   acceptFrame(1024@44.1k)  ──▶  Resampler16k  ──▶  ≈371@16k 累积进环形缓冲
 *                                                       │
 *                                  缓冲 ≥ 1024 时取末 1024 样本
 *                                                       ▼
 *                                  归一化（除以最大绝对值）─▶ Interpreter.run
 *                                                       ▼
 *                                  [1][360] 概率 ──▶ CrepeMath.decode ──▶ poll()
 * </pre>
 * 大约每 3 帧（≈43fps / 3 ≈ 14Hz）触发一次推理。
 *
 * <h3>容错</h3>
 * 模型加载失败时置 {@code fallback = true} 并打日志，不抛异常，调用方可通过
 * {@link #isFallback()} 判断后回退到 YIN 路径（Task 9 装配）。
 *
 * <p>线程安全：设计为单生产者（采集线程调 acceptFrame）+ 单消费者（管线线程调 poll）。
 * {@code latest} 用 volatile 保证可见性。
 */
public class CrepePitchDetector implements PitchDetector {

    private static final String TAG = "CrepePitchDetector";

    /** AssetManager 中的模型路径（相对 assets 根目录）。 */
    private static final String MODEL_PATH = "models/crepe_tiny.tflite";

    /** CREPE tiny 模型输入固定 1024 样本 @ 16kHz。 */
    private static final int MODEL_INPUT_SIZE = 1024;
    /** CREPE tiny 模型输出 360 个频率 bin 的概率分布。 */
    private static final int MODEL_OUTPUT_SIZE = 360;
    /** TFLite 推理线程数。 */
    private static final int NUM_THREADS = 2;

    private final Context context;
    private Interpreter interpreter;
    private volatile boolean fallback = false;

    /** 16kHz PCM 累积缓冲（重采样后写入）。够装约 3 帧 ≈ 1113 样本 + 余量。 */
    private final float[] buffer = new float[MODEL_INPUT_SIZE * 2];
    private int bufferSize = 0;

    /** 最近一次推理结果；poll() 取走后清空（消费语义，避免管线重复发事件）。 */
    private volatile Optional<PitchDetection> latest = Optional.empty();

    public CrepePitchDetector(Context context) {
        this.context = context.getApplicationContext();
        try {
            MappedByteBuffer model = loadModelFile();
            Interpreter.Options options = new Interpreter.Options();
            options.setNumThreads(NUM_THREADS);
            interpreter = new Interpreter(model, options);
            Log.i(TAG, "CREPE 模型加载成功，引擎就绪");
        } catch (Exception e) {
            fallback = true;
            interpreter = null;
            Log.e(TAG, "CREPE 模型加载失败，将回退 YIN 路径: " + e.getMessage(), e);
        }
    }

    /** 是否因加载失败需回退到 YIN。 */
    public boolean isFallback() {
        return fallback;
    }

    /** 用 AssetManager + mmap 加载 tflite 模型为 MappedByteBuffer（TFLite 推荐方式）。 */
    private MappedByteBuffer loadModelFile() throws Exception {
        try (AssetFileDescriptor fd = context.getAssets().openFd(MODEL_PATH);
             FileInputStream fis = new FileInputStream(fd.getFileDescriptor())) {
            return fis.getChannel().map(
                    FileChannel.MapMode.READ_ONLY,
                    fd.getStartOffset(),
                    fd.getDeclaredLength());
        }
    }

    @Override
    public void acceptFrame(float[] samples) {
        if (fallback || interpreter == null) return;
        if (samples == null || samples.length == 0) return;

        // 44.1kHz → 16kHz 线性重采样（core-dsp 提供）
        float[] resampled = Resampler16k.resample(samples);
        appendToBuffer(resampled);
        if (bufferSize < MODEL_INPUT_SIZE) return;

        // 取末 1024 样本作为推理输入，重置缓冲开始下一窗口
        int start = bufferSize - MODEL_INPUT_SIZE;
        float[] input = new float[MODEL_INPUT_SIZE];
        System.arraycopy(buffer, start, input, 0, MODEL_INPUT_SIZE);
        bufferSize = 0;

        normalize(input);

        float[][] inputTensor = new float[][]{input};
        float[][] outputTensor = new float[1][MODEL_OUTPUT_SIZE];
        try {
            interpreter.run(inputTensor, outputTensor);
            long timestampMs = System.currentTimeMillis();
            // 解码（argmax + 抛物线插值 + bin→频率）走已 TDD 的纯 Java 逻辑
            PitchDetection detection = CrepeMath.decode(outputTensor[0], timestampMs);
            latest = Optional.of(detection);
        } catch (Exception e) {
            Log.e(TAG, "CREPE 推理失败: " + e.getMessage(), e);
        }
    }

    /** 把重采样后的样本追加到累积缓冲；缓冲将满时丢弃最旧样本（防御性，正常不触发）。 */
    private void appendToBuffer(float[] resampled) {
        int needed = bufferSize + resampled.length;
        if (needed > buffer.length) {
            int drop = needed - buffer.length;
            System.arraycopy(buffer, drop, buffer, 0, bufferSize - drop);
            bufferSize -= drop;
        }
        System.arraycopy(resampled, 0, buffer, bufferSize, resampled.length);
        bufferSize += resampled.length;
    }

    /** 归一化：除以最大绝对值，避免幅值过大导致推理异常。全零则不动。 */
    private void normalize(float[] x) {
        float maxAbs = 0f;
        for (float v : x) {
            float a = Math.abs(v);
            if (a > maxAbs) maxAbs = a;
        }
        if (maxAbs > 0f) {
            for (int i = 0; i < x.length; i++) x[i] /= maxAbs;
        }
    }

    @Override
    public Optional<PitchDetection> poll() {
        Optional<PitchDetection> result = latest;
        latest = Optional.empty();
        return result;
    }

    @Override
    public void close() {
        if (interpreter != null) {
            try {
                interpreter.close();
            } catch (Exception e) {
                Log.w(TAG, "关闭 Interpreter 时异常: " + e.getMessage(), e);
            }
            interpreter = null;
        }
        bufferSize = 0;
        latest = Optional.empty();
    }
}
