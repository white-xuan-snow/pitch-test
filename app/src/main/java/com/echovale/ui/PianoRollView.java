package com.echovale.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import com.echovale.R;
import com.echovale.dsp.register.PitchEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * 钢琴卷帘视图（v2）：暗色"录音棚控制台"风格，细曲线展示音高变化。
 *
 * <p>v2 改动：
 * <ul>
 *   <li>矩形条 → 细曲线（相邻 voiced 点直线连接，未发声断开）</li>
 *   <li>音域可配（setRange），支持纵向拖动查看不同区间</li>
 *   <li>横向拖动查看历史（播放模式），录制模式跟随实时</li>
 *   <li>保留双指缩放行高（0.5x–2.0x）</li>
 * </ul>
 *
 * <p>数据流：{@code onPitchEvent} → 事件队列 → 渲染线程 → 曲线绘制。
 */
public class PianoRollView extends SurfaceView implements SurfaceHolder.Callback {

    // ---- 音域（可配） ----
    private volatile int midiLo = 45;    // A2 默认
    private volatile int midiHi = 84;    // C6 默认

    // ---- 时间 ----
    private static final int FPS_SLEEP_MS = 33;            // ~30fps
    private volatile float pxPerSec = 100f;                 // 滚动速度（可配）

    // ---- 队列 ----
    private static final int QUEUE_CAP = 256;

    // ---- 缩放 D20 ----
    private static final float MIN_SCALE = 0.5f;
    private static final float MAX_SCALE = 2.0f;

    // ---- 段合并：同 midi 且间隔 < 100ms → 延长 ----
    private static final long MERGE_GAP_MS = 100;

    // ---- 资源颜色 ----
    private final int colorBgDeep, colorBgSurface, colorBgSurfaceAlt, colorGridLine;
    private final int colorTextSecondary, colorAccentCyan, colorAccentAmber;

    // ---- 资源尺寸 ----
    private final float labelWidth, playheadInset, barCorner, baseKeyHeight, textSize;

    // ---- 画笔 ----
    private final Paint bgPaint = new Paint();
    private final Paint rowWhitePaint = new Paint();
    private final Paint rowBlackPaint = new Paint();
    private final Paint gridPaint = new Paint();
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint playheadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // 钢琴键盘画笔
    private final Paint keyWhitePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyBlackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // 交点标签画笔
    private final Paint labelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path curvePath = new Path();

    // ---- 状态 ----
    private final ArrayBlockingQueue<PitchEvent> eventQueue = new ArrayBlockingQueue<>(QUEUE_CAP);
    private final List<PitchEvent> allEvents = new ArrayList<>();  // 完整会话事件（v2）
    private volatile boolean running = false;
    private Thread renderThread;
    private volatile float scale = 1.0f;
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector panDetector;

    // ---- 拖动偏移 ----
    private volatile float scrollX = 0f;   // 横向偏移（像素，正值=向右拖看历史）
    private volatile float scrollY = 0f;   // 纵向偏移（像素，正值=向下拖看更高音）
    private volatile boolean playbackMode = false;  // true=可拖动历史，false=跟随实时
    private volatile long sessionStartMs = 0;  // 会话起始时间（用于计算时间偏移）
    private volatile long playbackPositionMs = 0;  // 播放头位置（0 起始，由轮询更新）
    private volatile int highlightMidi = -1;  // 当前高亮琴键 MIDI 音符号

    // ---- 音名表 ----
    private static final String[] NOTE_NAMES = {
            "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    };

    // ==================== 构造 ====================

    public PianoRollView(Context context, AttributeSet attrs) {
        super(context, attrs);
        getHolder().addCallback(this);

        // 加载颜色资源
        colorBgDeep = context.getColor(R.color.bg_deep);
        colorBgSurface = context.getColor(R.color.bg_surface);
        colorBgSurfaceAlt = context.getColor(R.color.bg_surface_alt);
        colorGridLine = context.getColor(R.color.grid_line);
        colorTextSecondary = context.getColor(R.color.text_secondary);
        colorAccentCyan = context.getColor(R.color.accent_cyan);
        colorAccentAmber = context.getColor(R.color.accent_amber);

        // 加载尺寸资源
        labelWidth = getResources().getDimension(R.dimen.roll_label_width);
        playheadInset = getResources().getDimension(R.dimen.roll_playhead_inset);
        barCorner = getResources().getDimension(R.dimen.roll_bar_corner);
        baseKeyHeight = getResources().getDimension(R.dimen.roll_key_height);
        textSize = getResources().getDimension(R.dimen.text_caption);

        // 初始化画笔
        bgPaint.setColor(colorBgDeep);
        bgPaint.setStyle(Paint.Style.FILL);

        rowWhitePaint.setColor(colorBgSurface);
        rowWhitePaint.setStyle(Paint.Style.FILL);

        rowBlackPaint.setColor(colorBgSurfaceAlt);
        rowBlackPaint.setStyle(Paint.Style.FILL);

        gridPaint.setColor(colorGridLine);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1f);

        labelPaint.setColor(colorTextSecondary);
        labelPaint.setTextSize(textSize);
        labelPaint.setTypeface(Typeface.create("sans-serif-condensed", Typeface.NORMAL));
        labelPaint.setTextAlign(Paint.Align.RIGHT);

        curvePaint.setStyle(Paint.Style.STROKE);
        curvePaint.setStrokeWidth(3f);
        curvePaint.setStrokeCap(Paint.Cap.ROUND);
        curvePaint.setStrokeJoin(Paint.Join.ROUND);

        playheadPaint.setColor(colorAccentAmber);
        playheadPaint.setStyle(Paint.Style.FILL);

        glowPaint.setColor(colorAccentAmber);
        glowPaint.setStyle(Paint.Style.FILL);
        glowPaint.setAlpha(40);

        // 钢琴键盘画笔
        keyWhitePaint.setColor(context.getColor(R.color.key_white));
        keyWhitePaint.setStyle(Paint.Style.FILL);
        keyBlackPaint.setColor(context.getColor(R.color.key_black));
        keyBlackPaint.setStyle(Paint.Style.FILL);
        keyHighlightPaint.setColor(colorAccentAmber);
        keyHighlightPaint.setStyle(Paint.Style.FILL);
        keyBorderPaint.setColor(colorGridLine);
        keyBorderPaint.setStyle(Paint.Style.STROKE);
        keyBorderPaint.setStrokeWidth(1f);

        // 交点标签画笔
        labelBgPaint.setColor(colorBgSurface);
        labelBgPaint.setStyle(Paint.Style.FILL);
        labelTextPaint.setColor(context.getColor(R.color.text_primary));
        labelTextPaint.setTextSize(textSize);
        labelTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        // 缩放手势
        scaleDetector = new ScaleGestureDetector(context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        scale *= detector.getScaleFactor();
                        scale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale));
                        return true;
                    }
                });

        // 拖动手势（横向=时间，纵向=音域）
        panDetector = new GestureDetector(context,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onScroll(MotionEvent e1, MotionEvent e2,
                            float distanceX, float distanceY) {
                        if (playbackMode) {
                            scrollX += distanceX;
                            scrollX = Math.max(0f, scrollX); // 不能拖到未来
                        }
                        scrollY += distanceY;
                        // 纵向边界钳制在 renderFrame 中处理
                        return true;
                    }
                });
    }

    // ==================== 公共 API ====================

    /** 接收音高事件（线程安全：非阻塞 offer，满即丢）。 */
    public void onPitchEvent(PitchEvent ev) {
        if (sessionStartMs == 0) {
            sessionStartMs = ev.getTimeMs();
        }
        eventQueue.offer(ev);
    }

    /** 清空所有事件（切换音源时调用）。 */
    public void clear() {
        eventQueue.clear();
        synchronized (allEvents) {
            allEvents.clear();
        }
        sessionStartMs = 0;
        scrollX = 0;
        scrollY = 0;
    }

    /** 设置音域范围（MIDI 音符号）。 */
    public void setRange(int lo, int hi) {
        this.midiLo = lo;
        this.midiHi = hi;
    }

    /** 设置播放/录制模式。播放模式可横向拖动查看历史。 */
    public void setPlaybackMode(boolean playback) {
        this.playbackMode = playback;
        if (!playback) {
            scrollX = 0; // 回到实时模式，重置横向偏移
        }
    }

    /** 设置播放头位置（ms，0 起始），由 Activity 50ms 轮询调用。 */
    public void setPlaybackPositionMs(long ms) {
        this.playbackPositionMs = ms;
    }

    /** 重置横向拖动偏移（切到播放头位置时调用）。 */
    public void resetScrollX() {
        scrollX = 0;
    }

    /** 设置当前高亮琴键（-1 表示无高亮）。 */
    public void setHighlightMidi(int midi) {
        this.highlightMidi = midi;
    }

    /** 设置滚动速度（px/s）。 */
    public void setScrollSpeed(float pxPerSec) {
        this.pxPerSec = pxPerSec;
    }

    /** 获取播放头所指时间（ms，0 起始）。 */
    public long getViewPositionMs() {
        long scrolled = (long) (scrollX / pxPerSec * 1000);
        if (playbackMode) {
            return Math.max(0, playbackPositionMs - scrolled);
        }
        if (allEvents.isEmpty()) return 0;
        long latest = allEvents.get(allEvents.size() - 1).getTimeMs();
        return Math.max(0, latest - scrolled);
    }

    /** 获取会话总时长（ms）。 */
    public long getSessionDurationMs() {
        if (allEvents.isEmpty()) return 0;
        return allEvents.get(allEvents.size() - 1).getTimeMs() - sessionStartMs;
    }

    // ==================== SurfaceHolder.Callback ====================

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        startRender();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        // 尺寸变化由渲染循环自动适应
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        stopRender();
    }

    // ==================== 渲染线程 ====================

    private void startRender() {
        running = true;
        renderThread = new Thread(this::renderLoop, "PianoRollRender");
        renderThread.start();
    }

    private void stopRender() {
        running = false;
        if (renderThread != null) {
            try {
                renderThread.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void renderLoop() {
        while (running) {
            // 排空事件队列 → 存入完整事件列表
            drainQueue();
            // 绘制
            SurfaceHolder holder = getHolder();
            Canvas c = null;
            try {
                c = holder.lockHardwareCanvas();
                if (c != null) {
                    renderFrame(c);
                }
            } catch (Exception e) {
                // surface 可能已销毁
            } finally {
                if (c != null) {
                    try { holder.unlockCanvasAndPost(c); } catch (Exception ignored) { }
                }
            }
            try {
                Thread.sleep(FPS_SLEEP_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** 排空事件队列，存入完整事件列表。 */
    private void drainQueue() {
        PitchEvent ev;
        while ((ev = eventQueue.poll()) != null) {
            synchronized (allEvents) {
                allEvents.add(ev);
            }
        }
    }

    // ==================== 绘制 ====================

    private void renderFrame(Canvas c) {
        int w = c.getWidth();
        int h = c.getHeight();
        float s = scale;
        int lo = midiLo;
        int hi = midiHi;
        int numKeys = hi - lo + 1;
        float pxPerMs = pxPerSec / 1000f;

        // 1. 背景
        c.drawRect(0, 0, w, h, bgPaint);

        // 2. 音域行 + 标签（含纵向拖动偏移）
        float keyHeight = baseKeyHeight * s;
        float totalH = numKeys * keyHeight;
        // 纵向拖动：scrollY 正值向下拖 → 显示更高音
        float yOffset = (h - totalH) / 2f - scrollY;
        // 钳制纵向边界
        float minYOffset = h - totalH - labelWidth;  // 最低可拖到显示底部音
        float maxYOffset = labelWidth;                 // 最高可拖到显示顶部音
        if (totalH <= h) {
            yOffset = (h - totalH) / 2f;  // 内容比屏幕小，居中不拖
        } else {
            yOffset = Math.max(minYOffset, Math.min(maxYOffset, yOffset));
        }

        for (int i = 0; i < numKeys; i++) {
            int midi = hi - i; // 高音在顶部
            float y = yOffset + i * keyHeight;
            if (y + keyHeight < 0 || y > h) continue; // 裁剪不可见行
            // 行背景（整宽，作为卷帘底色）
            c.drawRect(0, y, w, y + keyHeight, isBlackKey(midi) ? rowBlackPaint : rowWhitePaint);
            // 左侧钢琴键条
            if (isBlackKey(midi)) {
                // 黑键：60% 宽，右对齐
                c.drawRect(labelWidth * 0.4f, y, labelWidth, y + keyHeight, keyBlackPaint);
            } else {
                // 白键：全宽
                c.drawRect(0, y, labelWidth, y + keyHeight, keyWhitePaint);
            }
            // 当前音高琴键高亮
            if (midi == highlightMidi) {
                keyHighlightPaint.setAlpha(80);
                c.drawRect(0, y, labelWidth, y + keyHeight, keyHighlightPaint);
            }
            // 键条边框
            c.drawRect(0, y, labelWidth, y + keyHeight, keyBorderPaint);
            // C 键标注八度文字
            if (midi % 12 == 0) {
                String name = NOTE_NAMES[midi % 12] + (midi / 12 - 1);
                float textY = y + keyHeight / 2f - (labelPaint.ascent() + labelPaint.descent()) / 2f;
                c.drawText(name, labelWidth - 8f, textY, labelPaint);
            }
        }

        // 3. 横向行间线
        for (int i = 0; i <= numKeys; i++) {
            float y = yOffset + i * keyHeight;
            if (y < 0 || y > h) continue;
            c.drawLine(0, y, w, y, gridPaint);
        }

        // 4. 游标位置（右侧固定）
        float playheadX = w - playheadInset;

        // 5. 纵向时间网格（每 1s 一条）
        long referenceMs;
        if (playbackMode) {
            referenceMs = Math.max(0, playbackPositionMs - (long)(scrollX / pxPerMs));
        } else {
            synchronized (allEvents) {
                referenceMs = allEvents.isEmpty() ? 0 : allEvents.get(allEvents.size() - 1).getTimeMs();
            }
        }
        long viewLatestMs = referenceMs;
        for (long dt = 0; dt <= 30000; dt += 1000) {
            float x = playheadX - dt * pxPerMs;
            if (x >= labelWidth) {
                c.drawLine(x, 0, x, h, gridPaint);
            }
        }

        // 6. 绘制音高曲线
        drawCurve(c, playheadX, yOffset, keyHeight, lo, hi, pxPerMs, viewLatestMs);

        // 7. 游标（固定右侧）
        c.drawRect(playheadX - 8f, 0, playheadX + 8f, h, glowPaint);     // 辉光
        c.drawRect(playheadX - 1f, 0, playheadX + 1f, h, playheadPaint); // 主线

        // 8. 播放头交点音高标签
        drawIntersectionLabel(c, playheadX, yOffset, keyHeight, lo, hi, pxPerMs, viewLatestMs);
    }

    /** 绘制音高曲线：相邻 voiced 点直线连接，未发声段断开。 */
    private void drawCurve(Canvas c, float playheadX, float yOffset,
            float keyHeight, int lo, int hi, float pxPerMs, long viewLatestMs) {
        curvePath.reset();
        boolean pathStarted = false;
        float prevX = 0, prevY = 0;

        List<PitchEvent> snapshot;
        synchronized (allEvents) {
            snapshot = new ArrayList<>(allEvents);
        }

        for (PitchEvent ev : snapshot) {
            long t = ev.getTimeMs();
            float x = playheadX - (viewLatestMs - t) * pxPerMs;
            if (x < labelWidth - 50 || x > playheadX + 50) {
                if (pathStarted) {
                    // 超出可视范围，绘制已有路径
                    curvePaint.setColor(colorAccentCyan);
                    curvePaint.setAlpha(255);
                    c.drawPath(curvePath, curvePaint);
                    curvePath.reset();
                    pathStarted = false;
                }
                continue;
            }

            if (!ev.isVoiced()) {
                // 未发声：断开曲线
                if (pathStarted) {
                    curvePaint.setColor(colorAccentCyan);
                    curvePaint.setAlpha(255);
                    c.drawPath(curvePath, curvePaint);
                    curvePath.reset();
                    pathStarted = false;
                }
                continue;
            }

            // Y 位置：精确到 cents（midi + cents/100）
            float midiFloat = ev.getMidi() + (float) ev.getCents() / 100f;
            int rowIdx = hi - (int) midiFloat;  // 高音在顶部
            float fracY = 1f - (midiFloat - (int) midiFloat); // 小数部分 → 偏移
            float y = yOffset + (rowIdx + fracY) * keyHeight;

            // 概率低降 alpha
            float prob = (float) ev.getProbability();
            float alpha = Math.min(1f, prob / 0.9f);

            if (!pathStarted) {
                curvePath.moveTo(x, y);
                pathStarted = true;
            } else {
                curvePath.lineTo(x, y);
            }
            prevX = x;
            prevY = y;
        }

        if (pathStarted) {
            curvePaint.setColor(colorAccentCyan);
            curvePaint.setAlpha(255);
            c.drawPath(curvePath, curvePaint);
        }
    }

    /** 在播放头与曲线交点处绘制音高标签。 */
    private void drawIntersectionLabel(Canvas c, float playheadX, float yOffset,
            float keyHeight, int lo, int hi, float pxPerMs, long referenceMs) {
        List<PitchEvent> snap;
        synchronized (allEvents) {
            snap = new ArrayList<>(allEvents);
        }
        PitchEvent closest = null;
        float minDist = Float.MAX_VALUE;
        for (PitchEvent ev : snap) {
            if (!ev.isVoiced()) continue;
            float x = playheadX - (referenceMs - ev.getTimeMs()) * pxPerMs;
            float d = Math.abs(x - playheadX);
            if (d < minDist) {
                minDist = d;
                closest = ev;
            }
        }
        if (closest == null) {
            highlightMidi = -1;
            return;
        }
        highlightMidi = closest.getMidi();  // 同步键盘高亮

        float midiFloat = closest.getMidi() + (float) closest.getCents() / 100f;
        int rowIdx = hi - (int) midiFloat;
        float fracY = 1f - (midiFloat - (int) midiFloat);
        float y = yOffset + (rowIdx + fracY) * keyHeight;

        String text = closest.getNoteName() + " "
                + String.format("%.0f", closest.getFrequency()) + "Hz";
        float textW = labelTextPaint.measureText(text);
        float pad = 6f * getResources().getDisplayMetrics().density;
        RectF bg = new RectF(
                playheadX + 12f, y - textSize - pad,
                playheadX + 12f + textW + pad * 2, y + pad);
        c.drawRoundRect(bg, barCorner, barCorner, labelBgPaint);
        c.drawText(text, bg.left + pad,
                y - pad / 2f - (labelTextPaint.ascent() + labelTextPaint.descent()) / 2f,
                labelTextPaint);
    }

    // ==================== 触摸 ====================

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        panDetector.onTouchEvent(event);
        return true;
    }

    // ==================== 辅助 ====================

    /** 黑键判定（C#/D#/F#/G#/A#）。 */
    private static boolean isBlackKey(int midi) {
        int pc = midi % 12;
        return pc == 1 || pc == 3 || pc == 6 || pc == 8 || pc == 10;
    }

    /** 把颜色色相按 cents 偏移（±30 cents → ±18°）。 */
    private static int shiftHue(int color, float cents) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[0] += cents * 0.6f; // 18 / 30 = 0.6
        hsv[0] = (hsv[0] + 360f) % 360f; // 环绕
        return Color.HSVToColor(hsv);
    }
}
