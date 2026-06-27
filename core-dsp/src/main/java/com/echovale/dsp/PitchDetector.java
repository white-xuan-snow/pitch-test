package com.echovale.dsp;

import java.util.Optional;

/**
 * 音高检测器抽象接口（v6 Task 4）。
 *
 * <p>支持可插拔引擎：YIN（原）、CREPE（新）、未来其他模型。
 * 定义在 core-dsp 纯 Java 模块，不依赖 Android，便于在普通 JVM 上对实现类的
 * 非 Android 逻辑（如 CREPE 输出解码）做单元测试。
 *
 * <ul>
 *   <li>{@link #acceptFrame(float[])}：生产端，写入一帧 PCM。</li>
 *   <li>{@link #poll()}：消费端，拉取最近一次检测结果（无则 empty）。</li>
 *   <li>{@link #close()}：释放底层资源（如 TFLite Interpreter）。</li>
 * </ul>
 */
public interface PitchDetector {
    /** 接收一帧音频（float[] PCM，单声道，已归一化到 [-1,1]）。 */
    void acceptFrame(float[] samples);

    /** 拉取最近一次检测结果（无则 empty）。 */
    Optional<PitchDetection> poll();

    /** 释放资源。 */
    void close();
}
