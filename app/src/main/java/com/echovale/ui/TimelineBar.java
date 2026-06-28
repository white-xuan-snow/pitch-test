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
    private final Paint recBtnFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint recBtnStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint recIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // v7.2 需求 4：曲线滑动时进度条上的高亮竖条画笔
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private volatile float progress = 0f;  // 0-1
    private volatile long durationMs = 0;
    private volatile long positionMs = 0;
    private volatile boolean playing = false;
    private volatile boolean recording = false;
    private volatile boolean recordEnabled = true;
    private volatile boolean recordMode = true;
    // v7.2 需求 4：曲线滑动时进度条高亮状态
    private volatile long highlightMs = 0;
    private volatile boolean highlightActive = false;

    private float density;          // 屏幕密度（用于 dp → px）
    private float trackHeight;
    private float handleRadius;
    private float playBtnRadius;
    private float recBtnX;
    private float textMargin;

    private OnTimelineListener listener;

    /** 时间轴回调。 */
    public interface OnTimelineListener {
        void onSeek(long positionMs);
        void onPlayClick();
        void onPauseClick();
        void onRecordClick();
        void onRecordPauseClick();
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
        density = context.getResources().getDisplayMetrics().density;
        // 所有尺寸以 dp 为单位（绘制前乘 density 转像素）。
        // 修复：原值用 raw px，在 density=3 的设备上按钮只有 8dp 半径，
        // 触摸目标严重不足，几乎无法点击。
        trackHeight = dp(4f);      // 进度条高度
        handleRadius = dp(7f);     // 拖动手柄半径
        playBtnRadius = dp(20f);   // 圆形按钮半径（直径 40dp，接近 Material 48dp 触摸目标）
        textMargin = dp(60f);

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

        // 录制按钮颜色 = #FF4444 红色
        recBtnFillPaint.setColor(0xFFFF4444);
        recBtnFillPaint.setStyle(Paint.Style.FILL);
        recBtnStrokePaint.setColor(0xFFFF4444);
        recBtnStrokePaint.setStyle(Paint.Style.STROKE);
        recBtnStrokePaint.setStrokeWidth(dp(2f));
        recIconPaint.setColor(0xFFFFFFFF);
        recIconPaint.setStyle(Paint.Style.FILL);

        // text 颜色 = colorOnSurfaceVariant
        context.getTheme().resolveAttribute(
                com.google.android.material.R.attr.colorOnSurfaceVariant, tv, true);
        int textColor = tv.resourceId != 0 ? context.getColor(tv.resourceId) : 0xFF8B949E;
        textPaint.setColor(textColor);
        textPaint.setTextSize(dp(12f));
        textPaint.setTextAlign(Paint.Align.CENTER);

        // v7.2 需求 4：高亮竖条画笔（4dp 宽，比轨道高，亮青色区分进度填充）
        highlightPaint.setColor(0xFF7CFFEB);
        highlightPaint.setStyle(Paint.Style.FILL);
    }

    /** dp → px 转换。 */
    private float dp(float dp) {
        return dp * density;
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

    /** 设置录制状态。 */
    public void setRecording(boolean rec) {
        this.recording = rec;
        invalidate();
    }

    /** 设置录制按钮是否可用（导入文件模式禁用）。 */
    public void setRecordEnabled(boolean enabled) {
        this.recordEnabled = enabled;
        invalidate();
    }

    /** v7.2 需求 4：设置曲线滑动时进度条上的高亮竖条位置。
     *  active=true 时在 ms 位置画 4dp 宽青色竖条；active=false 时取消高亮。
     *  线程安全：字段 volatile，invalidate 可从任意线程调用（内部 post 到 UI 线程）。 */
    public void setHighlightMs(long ms, boolean active) {
        this.highlightMs = ms;
        this.highlightActive = active;
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = c.getWidth();
        int h = c.getHeight();
        float cy = h / 2f;

        // 录制按钮（中心 X = 左边距 8dp + 半径）
        recBtnX = playBtnRadius + dp(8f);
        if (recording) {
            c.drawCircle(recBtnX, cy, playBtnRadius, recBtnFillPaint);
            // 暂停图标：两竖条，宽 4dp 高 14dp 间距 4dp
            c.drawRect(recBtnX - dp(3f), cy - dp(7f),
                    recBtnX - dp(1f), cy + dp(7f), recIconPaint);
            c.drawRect(recBtnX + dp(1f), cy - dp(7f),
                    recBtnX + dp(3f), cy + dp(7f), recIconPaint);
        } else {
            float alpha = recordEnabled ? 255 : 80;
            recBtnStrokePaint.setAlpha((int) alpha);
            recBtnFillPaint.setAlpha((int) alpha);
            c.drawCircle(recBtnX, cy, playBtnRadius, recBtnStrokePaint);
            // 录制圆点：半径约为按钮半径的 35%
            c.drawCircle(recBtnX, cy, playBtnRadius * 0.35f, recBtnFillPaint);
            recBtnStrokePaint.setAlpha(255);
            recBtnFillPaint.setAlpha(255);
        }

        // 播放/暂停按钮（与录制按钮间距 16dp）
        float playBtnX = recBtnX + playBtnRadius + dp(16f) + playBtnRadius;
        if (playing) {
            playBtnPaint.setColor(0xFF38E1C3);
            c.drawCircle(playBtnX, cy, playBtnRadius, playBtnPaint);
            Paint pausePaint = new Paint();
            pausePaint.setColor(0xFF0E1116);
            pausePaint.setStyle(Paint.Style.FILL);
            // 暂停图标：两竖条
            c.drawRect(playBtnX - dp(3f), cy - dp(7f),
                    playBtnX - dp(1f), cy + dp(7f), pausePaint);
            c.drawRect(playBtnX + dp(1f), cy - dp(7f),
                    playBtnX + dp(3f), cy + dp(7f), pausePaint);
        } else {
            playBtnPaint.setColor(0xFF38E1C3);
            c.drawCircle(playBtnX, cy, playBtnRadius, playBtnPaint);
            Paint triPaint = new Paint();
            triPaint.setColor(0xFF0E1116);
            triPaint.setStyle(Paint.Style.FILL);
            // 播放三角形：底边 16dp，宽 12dp
            android.graphics.Path tri = new android.graphics.Path();
            tri.moveTo(playBtnX - dp(5f), cy - dp(8f));
            tri.lineTo(playBtnX - dp(5f), cy + dp(8f));
            tri.lineTo(playBtnX + dp(7f), cy);
            tri.close();
            c.drawPath(tri, triPaint);
        }

        // 进度条轨道
        float trackStart = playBtnX + playBtnRadius + dp(16f);
        float trackEnd = w - dp(8f);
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

        // v7.2 需求 4：曲线滑动高亮竖条（4dp 宽，16dp 高，超出轨道上下各 6dp）
        if (highlightActive && durationMs > 0) {
            float hp = (float) highlightMs / durationMs;
            hp = Math.max(0f, Math.min(1f, hp));
            float hx = trackStart + (trackEnd - trackStart) * hp;
            float barHalfH = dp(8f);  // 竖条半高
            float barHalfW = dp(2f);  // 竖条半宽
            c.drawRoundRect(hx - barHalfW, cy - barHalfH,
                    hx + barHalfW, cy + barHalfH,
                    barHalfW, barHalfW, highlightPaint);
        }

        // 时间文字（在 trackEnd 处右对齐，纵向居中：用 FontMetrics 修正基线）
        String timeText = formatTime(positionMs) + " / " + formatTime(durationMs);
        textPaint.setTextAlign(Paint.Align.RIGHT);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textY = cy - (fm.ascent + fm.descent) / 2f;
        c.drawText(timeText, trackEnd, textY, textPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX();
        int w = getWidth();
        float rBtnX = recBtnX > 0 ? recBtnX : playBtnRadius + dp(8f);
        float pBtnX = rBtnX + playBtnRadius + dp(16f) + playBtnRadius;
        float trackStart = pBtnX + playBtnRadius + dp(16f);
        float trackEnd = w - dp(8f);
        // 触摸判定扩大 8dp，保证可点性
        float touchPadding = dp(8f);

        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            float cy = getHeight() / 2f;
            // 检查是否点击录制按钮
            if (Math.hypot(x - rBtnX, e.getY() - cy) < playBtnRadius + touchPadding) {
                if (listener != null) {
                    if (recording) {
                        listener.onRecordPauseClick();
                    } else {
                        listener.onRecordClick();
                    }
                }
                return true;
            }
            // 检查是否点击播放按钮
            if (Math.hypot(x - pBtnX, e.getY() - cy) < playBtnRadius + touchPadding) {
                if (listener != null) {
                    if (playing) {
                        listener.onPauseClick();
                    } else {
                        listener.onPlayClick();
                    }
                }
                return true;
            }
        }

        if (!recordMode && durationMs > 0) {
            // 播放模式：可拖动进度条（触摸范围上下扩展 trackHeight + 16dp）
            float trackCY = getHeight() / 2f;
            float touchTop = trackCY - trackHeight / 2f - dp(16f);
            float touchBot = trackCY + trackHeight / 2f + dp(16f);
            if (x >= trackStart - handleRadius && x <= trackEnd + handleRadius
                    && e.getY() >= touchTop && e.getY() <= touchBot) {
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
