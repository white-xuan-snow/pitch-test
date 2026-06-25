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

    // ---- 默认值 ----
    public static final int DEFAULT_MIDI_LO = 45;      // A2
    public static final int DEFAULT_MIDI_HI = 84;      // C6
    public static final boolean DEFAULT_VOICE_FILTER = true;
    public static final float DEFAULT_LOW_CUT = 80f;
    public static final float DEFAULT_HIGH_CUT = 1000f;
    public static final float DEFAULT_PROB_THRESHOLD = 0.9f;
    public static final int DEFAULT_MEDIAN_WINDOW = 5;
    public static final float DEFAULT_ONE_EURO_MIN_CUTOFF = 1.0f;
    public static final float DEFAULT_ONE_EURO_BETA = 0.05f;
    public static final float DEFAULT_SCROLL_SPEED = 100f;
    public static final float DEFAULT_KEY_HEIGHT = 28f;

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

    /** 设置变更回调。 */
    public interface Listener {
        void onRangeChanged();
        void onFilterChanged();
        void onSmoothingChanged();
        void onDisplayChanged();
    }
}
