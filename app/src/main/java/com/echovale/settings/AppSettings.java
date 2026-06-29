package com.echovale.settings;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 应用设置数据模型（SharedPreferences 包装）。
 *
 * <p>统一管理所有可调变量，供 SettingsSheet 读写、各模块查询。
 * 设置变更通过 {@link Listener} 回调通知相关模块即时生效。
 */
public class AppSettings {

    private static final String PREFS_NAME = "pitch_settings";
    private final SharedPreferences prefs;
    private Listener listener;

    // ---- 设置键 ----
    public static final String KEY_MIDI_LO = "midi_lo";
    public static final String KEY_MIDI_HI = "midi_hi";
    public static final String KEY_VOICE_FILTER_ON = "voice_filter_on";
    public static final String KEY_LOW_CUT_HZ = "low_cut_hz";
    public static final String KEY_HIGH_CUT_HZ = "high_cut_hz";
    public static final String KEY_PROB_THRESHOLD = "prob_threshold";
    public static final String KEY_MEDIAN_WINDOW = "median_window";
    public static final String KEY_ONE_EURO_MIN_CUTOFF = "one_euro_min_cutoff";
    public static final String KEY_ONE_EURO_BETA = "one_euro_beta";
    public static final String KEY_SCROLL_SPEED = "scroll_speed";
    public static final String KEY_KEY_HEIGHT = "key_height";
    public static final String KEY_SCALE = "scale";               // 行高缩放（0.5~2.0）
    public static final String KEY_FREEZE_DELAY_MS = "freeze_delay_ms";  // 拖动冻结延迟（0~3000ms）
    public static final String KEY_CREPE_CONFIDENCE_THRESHOLD = "crepe_confidence_threshold";  // CREPE 置信度门限（0.3~0.7）
    public static final String KEY_REGISTER_DISPLAY_ENABLED = "register_display_enabled";      // 声区显示开关
    // v7.2 需求 7：可调显示参数
    public static final String KEY_WAVEFORM_HEIGHT_RATIO = "waveform_height_ratio";            // 波形图高度占屏幕高度比例（0.08~0.30）
    public static final String KEY_PLAYHEAD_POSITION_RATIO = "playhead_position_ratio";        // 播放头水平位置比例（0.10~0.40）
    public static final String KEY_CURVE_STROKE_WIDTH = "curve_stroke_width";                  // 音高曲线笔触宽度（1~8 px）

    // ---- 默认值 ----
    public static final int DEFAULT_MIDI_LO = 45;      // A2
    public static final int DEFAULT_MIDI_HI = 84;      // C6
    public static final boolean DEFAULT_VOICE_FILTER = true;
    public static final float DEFAULT_LOW_CUT = 80f;
    public static final float DEFAULT_HIGH_CUT = 1000f;
    public static final float DEFAULT_PROB_THRESHOLD = 0.9f;
    public static final int DEFAULT_MEDIAN_WINDOW = 5;
    public static final float DEFAULT_ONE_EURO_MIN_CUTOFF = 0.5f;
    public static final float DEFAULT_ONE_EURO_BETA = 0.02f;
    public static final float DEFAULT_SCROLL_SPEED = 100f;
    public static final float DEFAULT_KEY_HEIGHT = 28f;
    public static final float DEFAULT_SCALE = 1.0f;
    public static final long DEFAULT_FREEZE_DELAY_MS = 1000L;
    public static final float DEFAULT_CREPE_CONFIDENCE_THRESHOLD = 0.3f;   // v7：放宽 0.4→0.3，减少异常音高过滤
    public static final boolean DEFAULT_REGISTER_DISPLAY_ENABLED = true;   // v6 Task 13：声区显示默认开启
    // v7.2 需求 7：默认值与原硬编码一致，保证升级后视觉无变化
    public static final float DEFAULT_WAVEFORM_HEIGHT_RATIO = 0.15f;       // 原 renderFrame 中 h * 0.15f
    public static final float DEFAULT_PLAYHEAD_POSITION_RATIO = 0.20f;     // 原 renderFrame 中 * 0.2f
    public static final float DEFAULT_CURVE_STROKE_WIDTH = 3.0f;           // 原 curvePaint.setStrokeWidth(3f)

    public AppSettings(Context context) {
        prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    // ---- 音域 ----
    public int getMidiLo() {
        return prefs.getInt(KEY_MIDI_LO, DEFAULT_MIDI_LO);
    }
    public void setMidiLo(int v) {
        prefs.edit().putInt(KEY_MIDI_LO, v).apply();
        if (listener != null) listener.onRangeChanged();
    }
    public int getMidiHi() {
        return prefs.getInt(KEY_MIDI_HI, DEFAULT_MIDI_HI);
    }
    public void setMidiHi(int v) {
        prefs.edit().putInt(KEY_MIDI_HI, v).apply();
        if (listener != null) listener.onRangeChanged();
    }

    // ---- 滤波 ----
    public boolean isVoiceFilterOn() {
        return prefs.getBoolean(KEY_VOICE_FILTER_ON, DEFAULT_VOICE_FILTER);
    }
    public void setVoiceFilterOn(boolean v) {
        prefs.edit().putBoolean(KEY_VOICE_FILTER_ON, v).apply();
        if (listener != null) listener.onFilterChanged();
    }
    public float getLowCutHz() {
        return prefs.getFloat(KEY_LOW_CUT_HZ, DEFAULT_LOW_CUT);
    }
    public void setLowCutHz(float v) {
        prefs.edit().putFloat(KEY_LOW_CUT_HZ, v).apply();
        if (listener != null) listener.onFilterChanged();
    }
    public float getHighCutHz() {
        return prefs.getFloat(KEY_HIGH_CUT_HZ, DEFAULT_HIGH_CUT);
    }
    public void setHighCutHz(float v) {
        prefs.edit().putFloat(KEY_HIGH_CUT_HZ, v).apply();
        if (listener != null) listener.onFilterChanged();
    }

    // ---- 平滑 ----
    public float getProbThreshold() {
        return prefs.getFloat(KEY_PROB_THRESHOLD, DEFAULT_PROB_THRESHOLD);
    }
    public void setProbThreshold(float v) {
        prefs.edit().putFloat(KEY_PROB_THRESHOLD, v).apply();
        if (listener != null) listener.onSmoothingChanged();
    }
    public int getMedianWindow() {
        return prefs.getInt(KEY_MEDIAN_WINDOW, DEFAULT_MEDIAN_WINDOW);
    }
    public void setMedianWindow(int v) {
        prefs.edit().putInt(KEY_MEDIAN_WINDOW, v).apply();
        if (listener != null) listener.onSmoothingChanged();
    }
    public float getOneEuroMinCutoff() {
        return prefs.getFloat(KEY_ONE_EURO_MIN_CUTOFF, DEFAULT_ONE_EURO_MIN_CUTOFF);
    }
    public void setOneEuroMinCutoff(float v) {
        prefs.edit().putFloat(KEY_ONE_EURO_MIN_CUTOFF, v).apply();
        if (listener != null) listener.onSmoothingChanged();
    }
    public float getOneEuroBeta() {
        return prefs.getFloat(KEY_ONE_EURO_BETA, DEFAULT_ONE_EURO_BETA);
    }
    public void setOneEuroBeta(float v) {
        prefs.edit().putFloat(KEY_ONE_EURO_BETA, v).apply();
        if (listener != null) listener.onSmoothingChanged();
    }

    /** CREPE 置信度门限（0.3~0.7）：低于该概率的 voiced 检测会被 ConfidenceFilter 过滤为 unvoiced。 */
    public float getCrepeConfidenceThreshold() {
        return prefs.getFloat(KEY_CREPE_CONFIDENCE_THRESHOLD, DEFAULT_CREPE_CONFIDENCE_THRESHOLD);
    }
    public void setCrepeConfidenceThreshold(float v) {
        prefs.edit().putFloat(KEY_CREPE_CONFIDENCE_THRESHOLD, v).apply();
        if (listener != null) listener.onSmoothingChanged();
    }

    // ---- 显示 ----
    public float getScrollSpeed() {
        return prefs.getFloat(KEY_SCROLL_SPEED, DEFAULT_SCROLL_SPEED);
    }
    public void setScrollSpeed(float v) {
        prefs.edit().putFloat(KEY_SCROLL_SPEED, v).apply();
        if (listener != null) listener.onDisplayChanged();
    }
    public float getKeyHeight() {
        return prefs.getFloat(KEY_KEY_HEIGHT, DEFAULT_KEY_HEIGHT);
    }
    public void setKeyHeight(float v) {
        prefs.edit().putFloat(KEY_KEY_HEIGHT, v).apply();
        if (listener != null) listener.onDisplayChanged();
    }
    /** 行高缩放（0.5~2.0），影响卷帘垂直方向密度。 */
    public float getScale() {
        return prefs.getFloat(KEY_SCALE, DEFAULT_SCALE);
    }
    public void setScale(float v) {
        prefs.edit().putFloat(KEY_SCALE, v).apply();
        if (listener != null) listener.onDisplayChanged();
    }
    /** 拖动松手后冻结延迟（ms，0~3000），冻结期内曲线不随播放移动。 */
    public long getFreezeDelayMs() {
        return prefs.getLong(KEY_FREEZE_DELAY_MS, DEFAULT_FREEZE_DELAY_MS);
    }
    public void setFreezeDelayMs(long v) {
        prefs.edit().putLong(KEY_FREEZE_DELAY_MS, v).apply();
        if (listener != null) listener.onDisplayChanged();
    }
    /** 是否在卷帘上显示声区分类（v6 Task 12/13）。 */
    public boolean getRegisterDisplayEnabled() {
        return prefs.getBoolean(KEY_REGISTER_DISPLAY_ENABLED, DEFAULT_REGISTER_DISPLAY_ENABLED);
    }
    public void setRegisterDisplayEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_REGISTER_DISPLAY_ENABLED, v).apply();
        if (listener != null) listener.onDisplayChanged();
    }

    // ---- v7.2 需求 7：显示参数（波形高度 / 播放头位置 / 曲线笔触） ----

    /** 波形图高度占屏幕高度比例（0.08~0.30），影响波形概览条厚度。 */
    public float getWaveformHeightRatio() {
        return prefs.getFloat(KEY_WAVEFORM_HEIGHT_RATIO, DEFAULT_WAVEFORM_HEIGHT_RATIO);
    }
    public void setWaveformHeightRatio(float v) {
        prefs.edit().putFloat(KEY_WAVEFORM_HEIGHT_RATIO, v).apply();
        if (listener != null) listener.onDisplayChanged();
    }

    /** 播放头水平位置比例（0.10~0.40），控制曲线区中播放头 x 坐标（小=靠左，大=靠右）。 */
    public float getPlayheadPositionRatio() {
        return prefs.getFloat(KEY_PLAYHEAD_POSITION_RATIO, DEFAULT_PLAYHEAD_POSITION_RATIO);
    }
    public void setPlayheadPositionRatio(float v) {
        prefs.edit().putFloat(KEY_PLAYHEAD_POSITION_RATIO, v).apply();
        if (listener != null) listener.onDisplayChanged();
    }

    /** 音高曲线笔触宽度（1~8 px），影响曲线粗细。 */
    public float getCurveStrokeWidth() {
        return prefs.getFloat(KEY_CURVE_STROKE_WIDTH, DEFAULT_CURVE_STROKE_WIDTH);
    }
    public void setCurveStrokeWidth(float v) {
        prefs.edit().putFloat(KEY_CURVE_STROKE_WIDTH, v).apply();
        if (listener != null) listener.onDisplayChanged();
    }

    /** 设置变更回调。 */
    public interface Listener {
        void onRangeChanged();
        void onFilterChanged();
        void onSmoothingChanged();
        void onDisplayChanged();
    }
}
