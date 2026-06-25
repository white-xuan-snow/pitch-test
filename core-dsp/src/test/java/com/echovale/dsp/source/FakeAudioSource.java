package com.echovale.dsp.source;

import java.util.function.Consumer;

/**
 * 测试用 {@link AudioSource}：在独立线程上按序把构造时给定的 float 帧推给 sink。
 *
 * <p>无 sleep 快速灌入；背压由消费方的 {@code PcmFrameQueue} 丢最旧兜底（D15）。
 * {@link #stop()} 置 {@code running=false} 并中断线程，使正在阻塞的 sink（如测试中的 gate）
 * 也能被唤醒退出。供 {@code PitchPipeline} 集成测试复用，验证"源→队列→YIN→平滑→事件"全链路。
 */
public class FakeAudioSource implements AudioSource {

    private final SourceKind kind;
    private final float[][] frames;
    private volatile boolean running = false;
    private Thread thread;

    public FakeAudioSource(SourceKind kind, float[][] frames) {
        this.kind = kind;
        this.frames = frames;
    }

    @Override
    public void start(Consumer<float[]> sink) {
        running = true;
        thread = new Thread(() -> {
            for (float[] f : frames) {
                if (!running) {
                    break;
                }
                sink.accept(f);
            }
        }, "FakeAudioSource");
        thread.start();
    }

    @Override
    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public SourceKind kind() {
        return kind;
    }
}
