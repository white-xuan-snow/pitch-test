package com.echovale.dsp.pipeline;

import be.tarsos.dsp.AudioDispatcher;
import be.tarsos.dsp.AudioEvent;
import be.tarsos.dsp.AudioProcessor;
import be.tarsos.dsp.pitch.PitchDetectionHandler;
import be.tarsos.dsp.pitch.PitchProcessor;
import be.tarsos.dsp.pitch.Yin;
import com.echovale.dsp.PitchDetection;
import com.echovale.dsp.PitchDetector;
import com.echovale.dsp.note.Note;
import com.echovale.dsp.note.PitchToNoteConverter;
import com.echovale.dsp.queue.PcmFrameQueue;
import com.echovale.dsp.queue.PcmFrameQueueInputStream;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.register.Register;
import com.echovale.dsp.register.VoiceRegisterClassifier;
import com.echovale.dsp.smooth.PitchSmoother;
import com.echovale.dsp.source.AudioSource;
import com.echovale.dsp.source.SourceKind;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 音高管线：把音频源接线到 YIN 检测 + 平滑链 + 音名转换，输出 {@link PitchEvent}。
 *
 * <p>数据流：{@link AudioSource} → {@link PcmFrameQueue}(64) → {@link PcmFrameQueueInputStream}
 * → {@link AudioDispatcher}(YIN, 2048/1024) → 平滑链 {@code Median→Octave→OneEuro}
 * → {@link PitchToNoteConverter} → {@link PitchEvent} → sink。
 *
 * <p>决策 D23：时间戳通过注入的 {@link LongSupplier clock} 获取（app 传
 * {@code SystemClock.elapsedRealtime()::getAsLong}，测试传确定性递增时钟），
 * 使本类可在纯 JVM 测试且不引用任何 Android 类。
 *
 * <p>线程模型：{@link #start()} 起两个线程——源线程推帧入队，dispatcher 线程读流出帧并检测。
 * {@link #stop()} 停源 + 关队列（使 read 返 -1，dispatcher 自然退出）+ 有界等待线程终止。
 */
public class PitchPipeline {

    private static final int QUEUE_CAPACITY = 64;   // D22
    private static final float SAMPLE_RATE = 44100f;
    private static final int BUFFER_SIZE = 2048;
    /** v7：overlap 1536 → hop=512（≈11.6ms），配合 CrepeSlidingBuffer 滑动窗口推理。 */
    private static final int OVERLAP = 1536;
    /** v7：每次只传 hop 个新样本给 CREPE，由其内部滑动窗口累积推理。 */
    private static final int CREPE_HOP = BUFFER_SIZE - OVERLAP;

    private final AudioSource source;
    private final List<PitchSmoother> chain;
    private final VoiceRegisterClassifier classifier;
    private final Consumer<PitchEvent> sink;
    private final LongSupplier clock;
    private final PitchDetector detector;   // nullable（v6 Task 9）：非 null 走自定义检测器，null 走 YIN
    private final PitchToNoteConverter converter = new PitchToNoteConverter();

    private PcmFrameQueue queue;
    private AudioDispatcher dispatcher;
    private Thread dispatcherThread;

    /**
     * 主构造：显式时钟（app 与测试都用它，D23）。
     *
     * @param source     音频源（麦克风/文件/系统）
     * @param chain      平滑链（如 Median→Octave→OneEuro）
     * @param classifier 声区分类器（首版用 NoOpClassifier）
     * @param sink       事件消费者（UI 回调）
     * @param clock      单调时钟（ms），用于 PitchDetection 时间戳
     */
    public PitchPipeline(AudioSource source,
                         List<PitchSmoother> chain,
                         VoiceRegisterClassifier classifier,
                         Consumer<PitchEvent> sink,
                         LongSupplier clock) {
        this(source, chain, classifier, sink, clock, null);
    }

    /**
     * v6 Task 9 双引擎构造：在主构造基础上注入可插拔 {@link PitchDetector}。
     *
     * <p>{@code detector != null} 时走自定义检测器路径（如 CREPE）：自定义 AudioProcessor
     * 调用 {@code detector.acceptFrame} + {@code poll}；{@code detector == null} 时走原 YIN 路径。
     * 由于本类在 core-dsp 纯 Java 模块，不能直接引用 app 模块的 CrepePitchDetector，
     * 通过此接口由 app 注入。
     *
     * @param detector 可选音高检测器；null 表示使用 YIN 回退
     */
    public PitchPipeline(AudioSource source,
                         List<PitchSmoother> chain,
                         VoiceRegisterClassifier classifier,
                         Consumer<PitchEvent> sink,
                         LongSupplier clock,
                         PitchDetector detector) {
        this.source = source;
        this.chain = chain;
        this.classifier = classifier;
        this.sink = sink;
        this.clock = clock;
        this.detector = detector;
    }

    /** varargs 便捷重载（仍要求显式时钟，避免隐藏 wall-clock 依赖）。 */
    public PitchPipeline(AudioSource source,
                         VoiceRegisterClassifier classifier,
                         Consumer<PitchEvent> sink,
                         LongSupplier clock,
                         PitchSmoother... chain) {
        this(source, Arrays.asList(chain), classifier, sink, clock);
    }

    /** 启动管线：起源线程推送帧，起 dispatcher 线程检测 + 平滑 + 输出。
     *  v6 Task 9：{@code detector != null} 走自定义检测器路径（如 CREPE），否则走 YIN。 */
    public void start() {
        queue = new PcmFrameQueue(QUEUE_CAPACITY);
        // 文件离线解码必须全量处理，用阻塞入队（不丢帧）；
        // 实时录制用丢最旧策略（保证采集线程不阻塞）。
        final boolean realtime = source.kind() != SourceKind.FILE;
        source.start(frame -> {
            if (realtime) {
                queue.offer(frame);
            } else {
                queue.offerBlocking(frame);
            }
        });

        PcmFrameQueueInputStream stream = new PcmFrameQueueInputStream(queue);
        dispatcher = new AudioDispatcher(stream, BUFFER_SIZE, OVERLAP);

        if (detector != null) {
            // 自定义检测器路径（如 CREPE）：自定义 AudioProcessor 调用
            // detector.acceptFrame + poll，再过平滑链与声区分类。
            // v7：只传末尾 hop 个新样本给 CREPE，由其内部滑动窗口累积到 1024 后推理。
            //     classifier 仍接收完整 buffer 做 FFT（频率分辨率需要更长窗口）。
            dispatcher.addAudioProcessor(new AudioProcessor() {
                @Override
                public boolean process(AudioEvent audioEvent) {
                    float[] buffer = audioEvent.getFloatBuffer();
                    // 只提取末尾 hop 个新样本传给 CREPE（滑动窗口模式）
                    float[] newSamples = new float[CREPE_HOP];
                    System.arraycopy(buffer, BUFFER_SIZE - CREPE_HOP, newSamples, 0, CREPE_HOP);
                    detector.acceptFrame(newSamples);
                    long ts = clock.getAsLong();
                    Optional<PitchDetection> result = detector.poll();
                    PitchDetection det = result.orElse(PitchDetection.unvoiced(ts));
                    for (PitchSmoother s : chain) {
                        det = s.process(det);
                    }
                    PitchEvent pe = det.isVoiced()
                            ? toEvent(ts, det)
                            : PitchEvent.unvoiced(ts);
                    classifier.acceptAudioFrame(buffer);
                    pe = withRegister(pe, classifier.classify(pe));
                    sink.accept(pe);
                    return true;
                }

                @Override
                public void processingFinished() {
                    // 无需收尾
                }
            });
        } else {
            // YIN 路径（原逻辑，修复 SubTask 9.4：classifier.classify 返回值被丢弃的 bug）
            PitchDetectionHandler handler = (result, event) -> {
                long ts = clock.getAsLong();
                float pitch = result.getPitch();
                PitchDetection det = (result.isPitched()
                        && !Float.isNaN(pitch) && pitch > 0)
                        ? new PitchDetection(pitch, result.getProbability(), ts)
                        : PitchDetection.unvoiced(ts);
                for (PitchSmoother s : chain) {
                    det = s.process(det);
                }
                PitchEvent pe = det.isVoiced()
                        ? toEvent(ts, det)
                        : PitchEvent.unvoiced(ts);
                classifier.acceptAudioFrame(event.getFloatBuffer());
                pe = withRegister(pe, classifier.classify(pe));
                sink.accept(pe);
            };

            PitchProcessor yinProcessor = new PitchProcessor(
                    PitchProcessor.PitchEstimationAlgorithm.YIN, SAMPLE_RATE, BUFFER_SIZE, handler);
            // 设置 YIN 阈值为 0.15（减少误检，默认 0.1）
            try {
                Field detectorField = PitchProcessor.class.getDeclaredField("detector");
                detectorField.setAccessible(true);
                Yin yin = new Yin(SAMPLE_RATE, BUFFER_SIZE, 0.15);
                detectorField.set(yinProcessor, yin);
            } catch (Exception e) {
                // 反射失败时兜底使用默认 YIN（threshold=0.1），不影响主流程
                System.err.println("PitchPipeline: 无法设置 YIN 阈值，使用默认值 0.1");
            }
            dispatcher.addAudioProcessor(yinProcessor);
        }

        dispatcherThread = new Thread(dispatcher::run, "PitchPipeline-Dispatcher");
        dispatcherThread.start();
    }

    /**
     * 停止管线：停源 → 关队列（使 read 返 -1，dispatcher 自然退出）→ 有界等待线程终止。
     * 若 2s 未终止则强制中断（兜底，正常不触发）。
     * v6 Task 9：dispatcher 线程终止后再调用 detector.close()，避免使用中释放资源。
     */
    public void stop() {
        source.stop();
        if (queue != null) {
            queue.close();
        }
        if (dispatcherThread != null) {
            try {
                dispatcherThread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (dispatcherThread.isAlive()) {
                System.err.println("PitchPipeline: dispatcher 未在 2s 内终止，强制中断");
                dispatcherThread.interrupt();
            }
        }
        if (detector != null) {
            detector.close();
        }
    }

    /** 等待 dispatcher 线程终止（测试用），返回是否已终止。 */
    public boolean awaitTermination(long timeoutMs) {
        if (dispatcherThread == null) {
            return true;
        }
        try {
            dispatcherThread.join(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return !dispatcherThread.isAlive();
    }

    /** 把平滑后的 PitchDetection 转换为 PitchEvent（含音名、cents）。 */
    private PitchEvent toEvent(long ts, PitchDetection det) {
        Note note = converter.convert(det.getFrequency());
        return new PitchEvent(ts, det.getFrequency(), note.getMidi(),
                note.getName(), note.getCents(), det.getProbability(), true);
    }

    /** 用分类器返回的 register 构造新的 PitchEvent（SubTask 9.4：不可变值对象回写）。
     *  原 L116 直接 {@code classifier.classify(pe)} 丢弃返回值，导致事件 register 恒为 NONE。 */
    private PitchEvent withRegister(PitchEvent pe, Register register) {
        return new PitchEvent(pe.getTimeMs(), pe.getFrequency(), pe.getMidi(),
                pe.getNoteName(), pe.getCents(), pe.getProbability(), pe.isVoiced(), register);
    }
}
