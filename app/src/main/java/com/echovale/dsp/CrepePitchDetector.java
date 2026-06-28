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
 * <h3>数据流（v7 滑动窗口）</h3>
 * <pre>
 *   acceptFrame(hop@44.1k)  ──▶  Resampler16k  ──▶  ≈hop*16/44.1@16k 追加进环形缓冲
 *                                                       │
 *                                  缓冲满 1024 后，每次追加都取最新 1024 样本
 *                                                       ▼
 *                                  归一化（z-score）─▶ Interpreter.run
 *                                                       ▼
 *                                  [1][360] 概率 ──▶ CrepeMath.decode ──▶ poll()
 * </pre>
 * v7 改为滑动窗口：每次 acceptFrame（hop=512@44.1k，≈11.6ms）触发一次推理，
 * 相比 v6 的累积 2 帧才推理（≈46ms），细节提升 4 倍。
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

    /** 16kHz 滑动窗口环形缓冲（容量=MODEL_INPUT_SIZE=1024）。v7 改为滑动窗口推理。 */
    private final CrepeSlidingBuffer slidingBuffer = new CrepeSlidingBuffer(MODEL_INPUT_SIZE);
    /** 复用的推理输入数组（避免每帧分配）。 */
    private final float[] inputFrame = new float[MODEL_INPUT_SIZE];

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
        // 滑动窗口：追加新样本，旧样本自动滑出
        slidingBuffer.append(resampled);
        // 初始填充期（缓冲未满）跳过推理，避免短样本垃圾结果
        if (!slidingBuffer.isFull()) {
            return;
        }

        // 取最新 1024 样本作为推理输入（复用 inputFrame 避免分配）
        slidingBuffer.snapshot(inputFrame);
        normalize(inputFrame);

        float[][] inputTensor = new float[][]{inputFrame};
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

    /**
     * 归一化：CREPE 官方标准预处理 mean=0, std=1。
     *
     * <p>原实现用 max-abs 缩放到 [-1,1]，既不居中（mean≠0）也不标准化（std≠1），
     * 导致模型输入分布与训练时严重偏移，输出概率退化（实测 prob=0.0139）。
     * 改为标准 z-score 归一化后，CREPE tiny 对清晰人声典型 prob=0.5-0.99。
     *
     * <p>全零/接近静音时 std≈0，仅减均值（保持零输出），模型自然输出低 prob。
     */
    private void normalize(float[] x) {
        float sum = 0f;
        for (float v : x) sum += v;
        float mean = sum / x.length;
        float variance = 0f;
        for (float v : x) {
            float d = v - mean;
            variance += d * d;
        }
        float std = (float) Math.sqrt(variance / x.length);
        if (std > 1e-6f) {
            for (int i = 0; i < x.length; i++) x[i] = (x[i] - mean) / std;
        } else {
            for (int i = 0; i < x.length; i++) x[i] = x[i] - mean;
        }
    }

    /**
     * 返回最近一次推理结果，<b>不清空</b>（peek 语义）。
     *
     * <p>v7 滑动窗口模式下 acceptFrame 每次都触发推理（11.6ms/次），poll() 同样频率
     * 返回最新结果。peek 语义保证平滑链看到连续 voiced 帧，避免 MinDurationFilter 误判。
     * 当音频变静音时，CREPE 输出 unvoiced/低 prob，latest 自然更新为 unvoiced。
     */
    @Override
    public Optional<PitchDetection> poll() {
        return latest;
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
        // interpreter 已置 null，acceptFrame 会直接 return；滑动缓冲状态无关紧要。
        // 若实例被复用（不推荐），新的音频流会通过 append 自然滑出旧样本。
        latest = Optional.empty();
    }
}
