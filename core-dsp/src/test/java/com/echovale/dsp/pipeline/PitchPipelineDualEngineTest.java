package com.echovale.dsp.pipeline;

import com.echovale.dsp.PitchDetection;
import com.echovale.dsp.PitchDetector;
import com.echovale.dsp.register.NoOpClassifier;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.register.Register;
import com.echovale.dsp.register.VoiceRegisterClassifier;
import com.echovale.dsp.smooth.MedianPitchSmoother;
import com.echovale.dsp.smooth.OctaveConsistencyFilter;
import com.echovale.dsp.smooth.OneEuroPitchSmoother;
import com.echovale.dsp.source.FakeAudioSource;
import com.echovale.dsp.source.SourceKind;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.junit.Assert.assertTrue;

/**
 * v6 Task 9 双引擎路由测试：验证 {@link PitchPipeline} 支持 YIN（默认）与可插拔
 * {@link PitchDetector}（CREPE 等）两种路径，且两条路径都正确回写声区。
 *
 * <p>纯 JVM 测试，通过注入 stub PitchDetector 与 stub VoiceRegisterClassifier 验证：
 * <ul>
 *   <li>null detector → 走 YIN 路径（SubTask 9.3）</li>
 *   <li>非 null detector → 走自定义检测器路径（SubTask 9.2）</li>
 *   <li>分类器返回的 Register 被回写到最终 PitchEvent（SubTask 9.4，两条路径）</li>
 *   <li>stop() 调用 detector.close()（SubTask 9.4 close）</li>
 * </ul>
 *
 * <p>设计要点：stub 检测器路径用空平滑链，避免 OneEuro 对时间戳的依赖，
 * 聚焦验证路由与回写逻辑；YIN 路径沿用集成测试的完整平滑链以确保检测稳定。
 */
public class PitchPipelineDualEngineTest {

    /** stub PitchDetector：忽略输入帧，poll() 恒返回固定频率，跟踪 close() 调用。 */
    private static final class StubPitchDetector implements PitchDetector {
        private final double frequency;
        private final double probability;
        private volatile boolean closed = false;

        StubPitchDetector(double frequency, double probability) {
            this.frequency = frequency;
            this.probability = probability;
        }

        @Override
        public void acceptFrame(float[] samples) {
            // canned 检测器——忽略输入，仅用于验证路由
        }

        @Override
        public Optional<PitchDetection> poll() {
            return Optional.of(new PitchDetection(frequency, probability, 0L));
        }

        @Override
        public void close() {
            closed = true;
        }

        boolean wasClosed() {
            return closed;
        }
    }

    /** stub 分类器：恒返回指定 Register。 */
    private static final class FixedRegisterClassifier implements VoiceRegisterClassifier {
        private final Register register;

        FixedRegisterClassifier(Register register) {
            this.register = register;
        }

        @Override
        public Register classify(PitchEvent event) {
            return register;
        }
    }

    // ===== helpers =====

    /** 1s 正弦（振幅 0.5），切 1024-float 帧。
     *  YIN 路径会检出输入频率；stub 路径忽略输入恒返回 stub 频率——
     *  用不同频率分离两条路径，避免 YIN 误检导致测试假通过。 */
    private static float[][] sineFrames(double freq) {
        float[] sine = new float[44100];
        for (int i = 0; i < sine.length; i++) {
            sine[i] = 0.5f * (float) Math.sin(2.0 * Math.PI * freq * i / 44100.0);
        }
        return split(sine, 1024);
    }

    private static float[][] split(float[] data, int frameSize) {
        int count = (data.length + frameSize - 1) / frameSize;
        float[][] frames = new float[count][];
        for (int i = 0; i < count; i++) {
            int start = i * frameSize;
            int end = Math.min(start + frameSize, data.length);
            frames[i] = Arrays.copyOfRange(data, start, end);
        }
        return frames;
    }

    /** 确定性递增时钟：每次 +23ms（≈1024/44100*1000），供 OneEuro 计算 dt。 */
    private static LongSupplier deterministicClock(AtomicLong ts) {
        return () -> ts.getAndAdd(23);
    }

    // ===== tests =====

    /** SubTask 9.3：detector=null 时走 YIN 路径，440Hz 正弦应检出 A4。 */
    @Test
    public void constructor_withNullDetector_usesYinPath() throws Exception {
        float[][] frames = sineFrames(440.0);
        AtomicLong ts = new AtomicLong();

        List<PitchEvent> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch voicedLatch = new CountDownLatch(20);
        FakeAudioSource source = new FakeAudioSource(SourceKind.FILE, frames);

        PitchPipeline pipe = new PitchPipeline(
                source,
                Arrays.asList(
                        new MedianPitchSmoother(0.9, 5),
                        new OctaveConsistencyFilter(),
                        new OneEuroPitchSmoother(1.0, 0.05)),
                new NoOpClassifier(),
                e -> {
                    events.add(e);
                    if (e.isVoiced()) {
                        voicedLatch.countDown();
                    }
                },
                deterministicClock(ts),
                null);  // null detector → YIN path

        pipe.start();
        assertTrue("5s 内应收 ≥20 voiced 帧", voicedLatch.await(5, TimeUnit.SECONDS));
        pipe.stop();
        assertTrue("stop 后 2s 内 dispatcher 应终止", pipe.awaitTermination(2000));

        boolean a4 = events.stream().anyMatch(e -> e.isVoiced()
                && "A4".equals(e.getNoteName())
                && e.getFrequency() >= 438 && e.getFrequency() <= 442);
        assertTrue("YIN 路径应检测到 A4 440±2Hz", a4);
    }

    /** SubTask 9.2：注入 stub detector 返回 440Hz，管线应输出该频率事件。 */
    @Test
    public void constructor_withCustomDetector_usesDetectorPath() throws Exception {
        float[][] frames = sineFrames(220.0);
        AtomicLong ts = new AtomicLong();

        StubPitchDetector detector = new StubPitchDetector(440.0, 0.95);
        List<PitchEvent> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch voicedLatch = new CountDownLatch(10);
        FakeAudioSource source = new FakeAudioSource(SourceKind.FILE, frames);

        PitchPipeline pipe = new PitchPipeline(
                source,
                Collections.emptyList(),
                new NoOpClassifier(),
                e -> {
                    events.add(e);
                    if (e.isVoiced()) {
                        voicedLatch.countDown();
                    }
                },
                deterministicClock(ts),
                detector);

        pipe.start();
        assertTrue("5s 内应收 ≥10 voiced 帧", voicedLatch.await(5, TimeUnit.SECONDS));
        pipe.stop();
        assertTrue("stop 后 2s 内 dispatcher 应终止", pipe.awaitTermination(2000));

        boolean a4 = events.stream().anyMatch(e -> e.isVoiced()
                && "A4".equals(e.getNoteName())
                && e.getFrequency() >= 438 && e.getFrequency() <= 442);
        assertTrue("自定义检测器路径应输出 stub 的 440Hz A4", a4);
    }

    /** SubTask 9.4：分类器返回 CHEST，最终 PitchEvent.register 应为 CHEST（自定义检测器路径）。 */
    @Test
    public void classifierReturnedRegister_isWrittenToEvent() throws Exception {
        float[][] frames = sineFrames(220.0);
        AtomicLong ts = new AtomicLong();

        StubPitchDetector detector = new StubPitchDetector(440.0, 0.95);
        List<PitchEvent> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch chestLatch = new CountDownLatch(5);
        FakeAudioSource source = new FakeAudioSource(SourceKind.FILE, frames);

        PitchPipeline pipe = new PitchPipeline(
                source,
                Collections.emptyList(),
                new FixedRegisterClassifier(Register.CHEST),
                e -> {
                    events.add(e);
                    if (e.isVoiced() && e.getRegister() == Register.CHEST) {
                        chestLatch.countDown();
                    }
                },
                deterministicClock(ts),
                detector);

        pipe.start();
        assertTrue("5s 内应收 ≥5 个 register=CHEST 的 voiced 事件",
                chestLatch.await(5, TimeUnit.SECONDS));
        pipe.stop();
        assertTrue("stop 后 2s 内 dispatcher 应终止", pipe.awaitTermination(2000));
    }

    /** SubTask 9.4 close：stop() 应调用 detector.close()。 */
    @Test
    public void detectorClose_calledOnStop() throws Exception {
        float[][] frames = sineFrames(220.0);
        AtomicLong ts = new AtomicLong();

        StubPitchDetector detector = new StubPitchDetector(440.0, 0.95);
        List<PitchEvent> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch voicedLatch = new CountDownLatch(5);
        FakeAudioSource source = new FakeAudioSource(SourceKind.FILE, frames);

        PitchPipeline pipe = new PitchPipeline(
                source,
                Collections.emptyList(),
                new NoOpClassifier(),
                e -> {
                    events.add(e);
                    if (e.isVoiced()) {
                        voicedLatch.countDown();
                    }
                },
                deterministicClock(ts),
                detector);

        pipe.start();
        assertTrue("5s 内应收 ≥5 voiced 帧", voicedLatch.await(5, TimeUnit.SECONDS));
        pipe.stop();
        assertTrue("stop 后 2s 内 dispatcher 应终止", pipe.awaitTermination(2000));

        assertTrue("stop() 后应调用 detector.close()", detector.wasClosed());
    }

    /** SubTask 9.4：YIN 路径也应把分类器返回的 register 回写到事件（修复原 L116 bug）。 */
    @Test
    public void yinPath_classifierRegisterAlsoWritten() throws Exception {
        float[][] frames = sineFrames(440.0);
        AtomicLong ts = new AtomicLong();

        List<PitchEvent> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch chestLatch = new CountDownLatch(5);
        FakeAudioSource source = new FakeAudioSource(SourceKind.FILE, frames);

        PitchPipeline pipe = new PitchPipeline(
                source,
                Arrays.asList(
                        new MedianPitchSmoother(0.9, 5),
                        new OctaveConsistencyFilter(),
                        new OneEuroPitchSmoother(1.0, 0.05)),
                new FixedRegisterClassifier(Register.CHEST),
                e -> {
                    events.add(e);
                    if (e.isVoiced() && e.getRegister() == Register.CHEST) {
                        chestLatch.countDown();
                    }
                },
                deterministicClock(ts),
                null);  // YIN path

        pipe.start();
        assertTrue("5s 内应收 ≥5 个 register=CHEST 的 voiced 事件",
                chestLatch.await(5, TimeUnit.SECONDS));
        pipe.stop();
        assertTrue("stop 后 2s 内 dispatcher 应终止", pipe.awaitTermination(2000));
    }
}
