package com.echovale.dsp.source;

/**
 * 音频源类别（决策 D2）。
 *
 * <ul>
 *   <li>{@link #MICROPHONE}：麦克风实时采集</li>
 *   <li>{@link #FILE}：导入音频文件解码</li>
 *   <li>{@link #SYSTEM}：系统内录（AudioPlaybackCapture）</li>
 * </ul>
 */
public enum SourceKind {
    MICROPHONE,
    FILE,
    SYSTEM
}
