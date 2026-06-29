package com.echovale.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

/**
 * 进度轨道视图：绘制 track + progress + handle + 高亮竖条，处理拖动 seek。
 *
 * <p>从 TimelineBar 拆分，使 TimelineBar 可改用 Material 组件组合。
 * 录制模式禁用拖动（setSeekEnabled(false)），仅显示进度。
 */
public class ProgressTrackView extends View {

    public interface OnSeekListener {
        void onSeekTouch(long positionMs);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private volatile float progress = 0f;
    private volatile long durationMs = 0;
    private volatile boolean seekEnabled = false;
    private volatile long highlightMs = 0;
    private volatile boolean highlightActive = false;

    private final float density;
    private final float trackHeight;
    private final float handleRadius;

    private OnSeekListener listener;

    public ProgressTrackView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        trackHeight = dp(4f);
        handleRadius = dp(7f);
        initColors(context);
    }

    private void initColors(Context context) {
        TypedValue tv = new TypedValue();
        context.getTheme().resolveAttribute(
                com.google.android.material.R.attr.colorSurfaceVariant, tv, true);
        int trackColor = tv.resourceId != 0 ? context.getColor(tv.resourceId) : 0xFF262D38;
        trackPaint.setColor(trackColor);
        trackPaint.setStyle(Paint.Style.FILL);

        context.getTheme().resolveAttribute(android.R.attr.colorPrimary, tv, true);
        int primaryColor = tv.resourceId != 0 ? context.getColor(tv.resourceId) : 0xFF38E1C3;
        progressPaint.setColor(primaryColor);
        progressPaint.setStyle(Paint.Style.FILL);
        handlePaint.setColor(primaryColor);
        handlePaint.setStyle(Paint.Style.FILL);

        highlightPaint.setColor(0xFF7CFFEB);
        highlightPaint.setStyle(Paint.Style.FILL);
    }

    private float dp(float v) { return v * density; }

    public void setListener(OnSeekListener l) { this.listener = l; }

    public void setProgress(float p) {
        this.progress = Math.max(0f, Math.min(1f, p));
        invalidate();
    }

    public void setDuration(long ms) {
        this.durationMs = ms;
        invalidate();
    }

    public void setSeekEnabled(boolean enabled) {
        this.seekEnabled = enabled;
    }

    public void setHighlight(long ms, boolean active) {
        this.highlightMs = ms;
        this.highlightActive = active;
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        float cy = h / 2f;
        float trackStart = dp(4f);
        float trackEnd = w - dp(4f);
        float trackY = cy - trackHeight / 2f;

        // 轨道
        c.drawRoundRect(new RectF(trackStart, trackY, trackEnd, trackY + trackHeight),
                trackHeight / 2f, trackHeight / 2f, trackPaint);

        // 进度填充
        float progressEnd = trackStart + (trackEnd - trackStart) * progress;
        if (progressEnd > trackStart) {
            c.drawRoundRect(new RectF(trackStart, trackY, progressEnd, trackY + trackHeight),
                    trackHeight / 2f, trackHeight / 2f, progressPaint);
        }

        // 高亮竖条（4dp 宽，16dp 高）
        if (highlightActive && durationMs > 0) {
            float hp = (float) highlightMs / durationMs;
            hp = Math.max(0f, Math.min(1f, hp));
            float hx = trackStart + (trackEnd - trackStart) * hp;
            float barHalfH = dp(8f);
            float barHalfW = dp(2f);
            c.drawRoundRect(new RectF(hx - barHalfW, cy - barHalfH, hx + barHalfW, cy + barHalfH),
                    barHalfW, barHalfW, highlightPaint);
        }

        // 手柄
        if (durationMs > 0) {
            c.drawCircle(progressEnd, cy, handleRadius, handlePaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!seekEnabled || durationMs <= 0) return false;
        float x = e.getX();
        int w = getWidth();
        float cy = getHeight() / 2f;
        float trackStart = dp(4f);
        float trackEnd = w - dp(4f);
        float touchTop = cy - trackHeight / 2f - dp(16f);
        float touchBot = cy + trackHeight / 2f + dp(16f);

        if (x < trackStart - handleRadius || x > trackEnd + handleRadius
                || e.getY() < touchTop || e.getY() > touchBot) {
            return false;
        }

        float p = (x - trackStart) / (trackEnd - trackStart);
        p = Math.max(0f, Math.min(1f, p));
        long seekMs = (long) (p * durationMs);

        if (e.getAction() == MotionEvent.ACTION_DOWN
                || e.getAction() == MotionEvent.ACTION_MOVE) {
            progress = p;
            invalidate();
        } else if (e.getAction() == MotionEvent.ACTION_UP) {
            if (listener != null) listener.onSeekTouch(seekMs);
        }
        return true;
    }
}
