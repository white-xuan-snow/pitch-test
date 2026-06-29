package com.echovale.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.echovale.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;

/**
 * 时间轴+播放控制条（Material Design 重建版）。
 *
 * <p>由 LinearLayout 组合 MaterialButton（录制/播放）+ ProgressTrackView（进度轨道）
 * + TextView（时间显示）实现，替代原纯 Canvas 自绘方案。
 *
 * <p>录制模式：进度条跟随实时位置，不可拖动。
 * 播放模式：可拖动定位，松手后触发 onSeek 回调。
 */
public class TimelineBar extends LinearLayout {

    /** 时间轴回调。 */
    public interface OnTimelineListener {
        void onSeek(long positionMs);
        void onPlayClick();
        void onPauseClick();
        void onRecordClick();
        void onRecordPauseClick();
    }

    private MaterialButton btnRecord;
    private MaterialButton btnPlay;
    private ProgressTrackView trackView;
    private TextView tvTime;

    private volatile long durationMs = 0;
    private volatile long positionMs = 0;
    private volatile boolean playing = false;
    private volatile boolean recording = false;
    private volatile boolean recordEnabled = true;
    private volatile boolean recordMode = true;

    private OnTimelineListener listener;

    public TimelineBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public TimelineBar(Context context) {
        super(context);
        init(context);
    }

    private void init(Context context) {
        LayoutInflater.from(context).inflate(R.layout.timeline_bar, this, true);
        btnRecord = findViewById(R.id.btnRecord);
        btnPlay = findViewById(R.id.btnPlay);
        trackView = findViewById(R.id.trackView);
        tvTime = findViewById(R.id.tvTime);

        // 录制按钮：根据状态切换图标和背景色
        btnRecord.setOnClickListener(v -> {
            if (listener == null) return;
            if (recording) {
                listener.onRecordPauseClick();
            } else {
                listener.onRecordClick();
            }
        });

        // 播放/暂停按钮：根据状态切换图标
        btnPlay.setOnClickListener(v -> {
            if (listener == null) return;
            if (playing) {
                listener.onPauseClick();
            } else {
                listener.onPlayClick();
            }
        });

        // 进度轨道 seek 回调
        trackView.setListener(seekMs -> {
            if (listener != null) listener.onSeek(seekMs);
        });

        updateButtonState();
    }

    public void setListener(OnTimelineListener l) {
        this.listener = l;
    }

    /** 设置总时长。 */
    public void setDuration(long ms) {
        this.durationMs = ms;
        trackView.setDuration(ms);
        updateTimeText();
    }

    /** 设置当前位置。 */
    public void setPosition(long ms) {
        this.positionMs = ms;
        float p = durationMs > 0 ? (float) ms / durationMs : 0f;
        trackView.setProgress(p);
        updateTimeText();
    }

    /** 设置播放状态。 */
    public void setPlaying(boolean playing) {
        this.playing = playing;
        updateButtonState();
    }

    /** 设置录制/播放模式。录制模式不可拖动进度条。 */
    public void setRecordMode(boolean record) {
        this.recordMode = record;
        trackView.setSeekEnabled(!record);
    }

    /** 设置录制状态。 */
    public void setRecording(boolean rec) {
        this.recording = rec;
        updateButtonState();
    }

    /** 设置录制按钮是否可用（导入文件模式禁用）。 */
    public void setRecordEnabled(boolean enabled) {
        this.recordEnabled = enabled;
        btnRecord.setEnabled(enabled);
        updateButtonState();
    }

    /** 设置曲线滑动时进度条上的高亮竖条位置。 */
    public void setHighlightMs(long ms, boolean active) {
        trackView.setHighlight(ms, active);
    }

    /** 更新按钮图标和背景色。 */
    private void updateButtonState() {
        // 播放/暂停图标
        btnPlay.setIcon(getResources().getDrawable(
                playing ? R.drawable.ic_pause : R.drawable.ic_play, getContext().getTheme()));

        // 录制/停止图标 + 背景色
        if (recording) {
            btnRecord.setIcon(getResources().getDrawable(
                    R.drawable.ic_stop, getContext().getTheme()));
            btnRecord.setBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(
                            getContext().getColor(R.color.record_btn_bg)));
        } else {
            btnRecord.setIcon(getResources().getDrawable(
                    R.drawable.ic_record, getContext().getTheme()));
            int idleColor = MaterialColors.getColor(getContext(),
                    com.google.android.material.R.attr.colorSurfaceVariant, 0xFF2A3038);
            btnRecord.setBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(idleColor));
        }
    }

    /** 更新时间文字。 */
    private void updateTimeText() {
        tvTime.setText(formatTime(positionMs) + " / " + formatTime(durationMs));
    }

    private String formatTime(long ms) {
        long s = ms / 1000;
        return String.format("%d:%02d", s / 60, s % 60);
    }
}
