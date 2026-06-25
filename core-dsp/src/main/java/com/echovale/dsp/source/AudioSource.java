package com.echovale.dsp.source;

import java.util.function.Consumer;

/**
 * 音频源抽象（决策 D2：三源统一接口）。
 *
 * <p>三种实现：
 * <ul>
 *   <li>{@link SourceKind#MICROPHONE}：实时麦克风采集（{@code app} 模块）</li>
 *   <li>{@link SourceKind#FILE}：导入音频文件解码（{@code app} 模块）</li>
 *   <li>{@link SourceKind#SYSTEM}：系统内录 AudioPlaybackCapture（{@code app} 模块）</li>
 * </ul>
 *
 * <p>源在独立线程上把单声道 float 帧（[-1,1]）推给 {@code sink}；
 * 消费方（{@code PitchPipeline}）通常把 {@code sink} 绑定为 {@code PcmFrameQueue::offer}，
 * 由队列的丢最旧背压（D15）兜底。{@link #stop()} 必须能从阻塞的采集/读取中退出并释放资源。
 */
public interface AudioSource {

    /**
     * 开始推送：在独立线程上持续把 float 帧交给 {@code sink}。
     *
     * @param sink 帧消费者（每帧一个 float[]，单声道）
     */
    void start(Consumer<float[]> sink);

    /** 停止推送并释放底层资源；调用后不应再向 sink 推数据。 */
    void stop();

    /** 返回该源的类别。 */
    SourceKind kind();
}
