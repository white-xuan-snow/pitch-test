package com.echovale.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

/**
 * 时间轴+播放控制条：水平进度条 + 播放/暂停按钮 + 时间显示。
 *
 * <p>录制模式：进度条跟随实时位置，不可拖动。
 * 播放模式：可拖动定位，松手后触发 onSeek 回调。
 */
public class TimelineBar extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint playBtnPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private volatile float progress = 0f;  // 0-1
    private volatile long durationMs = 0;
    private volatile long positionMs = 0;
    private volatile boolean playing = false;
    private volatile boolean recordMode = true;

    private float trackHeight;
    private float handleRadius;
    private float playBtnRadius;
    private float textMargin;

    private OnTimelineListener listener;

    /** 时间轴回调。 */
    public interface OnTimelineListener {
        void onSeek(long positionMs);
        void onPlayClick();
        void onPauseClick();
    }

    public TimelineBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public TimelineBar(Context context) {
        super(context);
        init(context);
    }

    private void init(Context context) {
        trackHeight = 6f;
        handleRadius = 10f;
        playBtnRadius = 24f;
        textMargin = 80f;

        // 从 M3 主题解析颜色
        TypedValue tv = new TypedValue();

        // track 颜色 = colorSurfaceVariant
        context.getTheme().resolveAttribute(
                com.google.android.material.R.attr.colorSurfaceVariant, tv, true);
        int trackColor = tv.resourceId != 0 ? context.getColor(tv.resourceId) : 0xFF262D38;
        trackPaint.setColor(trackColor);
        trackPaint.setStyle(Paint.Style.FILL);

        // progress/handle/playBtn 颜色 = colorPrimary
        context.getTheme().resolveAttribute(
                android.R.attr.colorPrimary, tv, true);
        int primaryColor = tv.resourceId != 0 ? context.getColor(tv.resourceId) : 0xFF38E1C3;
        progressPaint.setColor(primaryColor);
        progressPaint.setStyle(Paint.Style.FILL);
        handlePaint.setColor(primaryColor);
        handlePaint.setStyle(Paint.Style.FILL);
        playBtnPaint.setColor(primaryColor);
        playBtnPaint.setStyle(Paint.Style.FILL);

        // text 颜色 = colorOnSurfaceVariant
        context.getTheme().resolveAttribute(
                com.google.android.material.R.attr.colorOnSurfaceVariant, tv, true);
        int textColor = tv.resourceId != 0 ? context.getColor(tv.resourceId) : 0xFF8B949E;
        textPaint.setColor(textColor);
        textPaint.setTextSize(28f);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setListener(OnTimelineListener l) {
        this.listener = l;
    }

    /** 设置总时长。 */
    public void setDuration(long ms) {
        this.durationMs = ms;
        invalidate();
    }

    /** 设置当前位置。 */
    public void setPosition(long ms) {
        this.positionMs = ms;
        this.progress = durationMs > 0 ? (float) ms / durationMs : 0f;
        invalidate();
    }

    /** 设置播放状态。 */
    public void setPlaying(boolean playing) {
        this.playing = playing;
        invalidate();
    }

    /** 设置录制/播放模式。录制模式不可拖动。 */
    public void setRecordMode(boolean record) {
        this.recordMode = record;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = c.getWidth();
        int h = c.getHeight();
        float cy = h / 2f;

        // 播放/暂停按钮
        float btnX = playBtnRadius + 8f;
        if (playing) {
            // 暂停符号（两个竖条）
            playBtnPaint.setColor(0xFFF2A65A);
            c.drawCircle(btnX, cy, playBtnRadius, playBtnPaint);
            Paint pausePaint = new Paint();
            pausePaint.setColor(0xFF0E1116);
            pausePaint.setStyle(Paint.Style.FILL);
            c.drawRect(btnX - 6f, cy - 8f, btnX - 2f, cy + 8f, pausePaint);
            c.drawRect(btnX + 2f, cy - 8f, btnX + 6f, cy + 8f, pausePaint);
        } else {
            // 播放符号（三角形）
            playBtnPaint.setColor(0xFF38E1C3);
            c.drawCircle(btnX, cy, playBtnRadius, playBtnPaint);
            Paint triPaint = new Paint();
            triPaint.setColor(0xFF0E1116);
            triPaint.setStyle(Paint.Style.FILL);
            android.graphics.Path tri = new android.graphics.Path();
            tri.moveTo(btnX - 6f, cy - 9f);
            tri.lineTo(btnX - 6f, cy + 9f);
            tri.lineTo(btnX + 8f, cy);
            tri.close();
            c.drawPath(tri, triPaint);
        }

        // 进度条轨道
        float trackStart = btnX + playBtnRadius + 16f;
        float trackEnd = w - 8f;
        float trackY = cy - trackHeight / 2f;
        c.drawRoundRect(trackStart, trackY, trackEnd, trackY + trackHeight,
                trackHeight / 2f, trackHeight / 2f, trackPaint);

        // 进度填充
        float progressEnd = trackStart + (trackEnd - trackStart) * progress;
        c.drawRoundRect(trackStart, trackY, progressEnd, trackY + trackHeight,
                trackHeight / 2f, trackHeight / 2f, progressPaint);

        // 拖动手柄
        if (durationMs > 0) {
            c.drawCircle(progressEnd, cy, handleRadius, handlePaint);
        }

        // 时间文字
        String timeText = formatTime(positionMs) + " / " + formatTime(durationMs);
        textPaint.setTextAlign(Paint.Align.RIGHT);
        c.drawText(timeText, trackEnd, cy + 10f, textPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX();
        int w = getWidth();
        float btnX = playBtnRadius + 8f;
        float trackStart = btnX + playBtnRadius + 16f;
        float trackEnd = w - 8f;

        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            // 检查是否点击播放按钮
            float cy = getHeight() / 2f;
            if (Math.hypot(x - btnX, e.getY() - cy) < playBtnRadius + 8f) {
                if (playing) {
                    if (listener != null) listener.onPauseClick();
                } else {
                    if (listener != null) listener.onPlayClick();
                }
                return true;
            }
        }

        if (!recordMode && durationMs > 0) {
            // 播放模式：可拖动进度条
            if (x >= trackStart - handleRadius && x <= trackEnd + handleRadius) {
                float p = (x - trackStart) / (trackEnd - trackStart);
                p = Math.max(0f, Math.min(1f, p));
                long seekMs = (long) (p * durationMs);
                if (e.getAction() == MotionEvent.ACTION_DOWN
                        || e.getAction() == MotionEvent.ACTION_MOVE) {
                    progress = p;
                    positionMs = seekMs;
                    invalidate();
                } else if (e.getAction() == MotionEvent.ACTION_UP) {
                    if (listener != null) listener.onSeek(seekMs);
                }
                return true;
            }
        }

        return super.onTouchEvent(e);
    }

    private String formatTime(long ms) {
        long s = ms / 1000;
        return String.format("%d:%02d", s / 60, s % 60);
    }
}
