package com.echovale.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import com.echovale.R;
import com.echovale.dsp.register.PitchEvent;

import java.util.ArrayDeque;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * 钢琴卷帘视图：暗色"录音棚控制台"风格，实时滚动展示音高。
 *
 * <p>设计决策 D20（仅缩放行高 0.5x–2.0x，C3–C6 始终可见）。
 *
 * <p>数据流：{@code onPitchEvent} → {@link ArrayBlockingQueue}(64, 非阻塞 offer 满即丢)
 * → 渲染线程 poll → 合并为连续段 {@link Segment} → 30fps 绘制。
 *
 * <p>绘制层次：背景 → 音域行（白/黑交替）→ 标签列 → 时间网格 → 发声段（cents 调色相 +
 * 概率降 alpha）→ 游标（固定右侧琥珀色 + 辉光）。内容以 100px/s 向左滚动，游标不动。
 */
public class PianoRollView extends SurfaceView implements SurfaceHolder.Callback {

    // ---- 音域 ----
    private static final int MIDI_LO = 48;               // C3
    private static final int MIDI_HI = 84;               // C6
    private static final int NUM_KEYS = MIDI_HI - MIDI_LO + 1;  // 37

    // ---- 时间 ----
    private static final int WINDOW_MS = 30_000;          // 只显示最近 30 秒
    private static final int FPS_SLEEP_MS = 33;            // ~30fps
    private static final float PX_PER_SEC = 100f;           // 滚动速度
    private static final float PX_PER_MS = PX_PER_SEC / 1000f;

    // ---- 队列 ----
    private static final int QUEUE_CAP = 64;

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
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint playheadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // ---- 状态 ----
    private final ArrayBlockingQueue<PitchEvent> eventQueue = new ArrayBlockingQueue<>(QUEUE_CAP);
    private final ArrayDeque<Segment> segments = new ArrayDeque<>();
    private volatile boolean running = false;
    private Thread renderThread;
    private volatile float scale = 1.0f;
    private final ScaleGestureDetector scaleDetector;

    /** 连续发声段（同一音高、间隔 < 100ms 视为连续）。 */
    private static final class Segment {
        long startMs, endMs;
        final int midi;
        float cents, prob;

        Segment(long t, int m, float c, float p) {
            startMs = endMs = t;
            midi = m;
            cents = c;
            prob = p;
        }
    }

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

        barPaint.setStyle(Paint.Style.FILL);

        playheadPaint.setColor(colorAccentAmber);
        playheadPaint.setStyle(Paint.Style.FILL);

        glowPaint.setColor(colorAccentAmber);
        glowPaint.setStyle(Paint.Style.FILL);
        glowPaint.setAlpha(40);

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
    }

    // ==================== 公共 API ====================

    /** 接收音高事件（线程安全：非阻塞 offer，满即丢）。 */
    public void onPitchEvent(PitchEvent ev) {
        eventQueue.offer(ev);
    }

    /** 清空所有段和队列（切换音源时调用）。 */
    public void clear() {
        eventQueue.clear();
        synchronized (segments) {
            segments.clear();
        }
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
            // 排空事件队列 → 合并为段
            drainQueue();
            // 淘汰过时段
            evictOld();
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

    /** 排空事件队列，合并为连续段。 */
    private void drainQueue() {
        PitchEvent ev;
        while ((ev = eventQueue.poll()) != null) {
            mergeSegment(ev);
        }
    }

    /** 合并事件为段：同 midi 且间隔 < 100ms → 延长 endMs。 */
    private void mergeSegment(PitchEvent ev) {
        long t = ev.getTimeMs();
        if (!ev.isVoiced()) {
            return; // 未发声：不创建段，让上一段自然结束
        }
        int midi = ev.getMidi();
        if (midi < MIDI_LO || midi > MIDI_HI) {
            return; // 超出 C3-C6 范围：裁剪不显示（D20）
        }
        float cents = (float) ev.getCents();
        float prob = (float) ev.getProbability();
        synchronized (segments) {
            Segment last = segments.peekLast();
            if (last != null && last.midi == midi && (t - last.endMs) < MERGE_GAP_MS) {
                last.endMs = t;
                last.cents = cents;
                last.prob = prob;
            } else {
                segments.addLast(new Segment(t, midi, cents, prob));
            }
        }
    }

    /** 淘汰 endMs < now - 30s 的段。 */
    private void evictOld() {
        long now = SystemClock.elapsedRealtime();
        long cutoff = now - WINDOW_MS;
        synchronized (segments) {
            while (!segments.isEmpty() && segments.peekFirst().endMs < cutoff) {
                segments.pollFirst();
            }
        }
    }

    // ==================== 绘制 ====================

    private void renderFrame(Canvas c) {
        int w = c.getWidth();
        int h = c.getHeight();
        long now = SystemClock.elapsedRealtime();
        float s = scale; // 读取 volatile

        // 1. 背景
        c.drawRect(0, 0, w, h, bgPaint);

        // 2. 音域行 + 标签
        float keyHeight = baseKeyHeight * s;
        float totalH = NUM_KEYS * keyHeight;
        float yOffset = Math.max(0f, (h - totalH) / 2f); // 垂直居中

        for (int i = 0; i < NUM_KEYS; i++) {
            int midi = MIDI_HI - i; // C6 在顶部
            float y = yOffset + i * keyHeight;
            // 行底色
            c.drawRect(0, y, w, y + keyHeight, isBlackKey(midi) ? rowBlackPaint : rowWhitePaint);
            // 标签
            String name = NOTE_NAMES[midi % 12] + (midi / 12 - 1);
            float textY = y + keyHeight / 2f - (labelPaint.ascent() + labelPaint.descent()) / 2f;
            c.drawText(name, labelWidth - 8f, textY, labelPaint);
        }

        // 3. 横向行间线
        for (int i = 0; i <= NUM_KEYS; i++) {
            float y = yOffset + i * keyHeight;
            c.drawLine(0, y, w, y, gridPaint);
        }

        // 4. 纵向时间网格（每 1s 一条）
        float playheadX = w - playheadInset;
        for (long dt = 0; dt <= WINDOW_MS; dt += 1000) {
            float x = playheadX - dt * PX_PER_MS;
            if (x >= labelWidth) {
                c.drawLine(x, 0, x, h, gridPaint);
            }
        }

        // 5. 发声段
        synchronized (segments) {
            for (Segment seg : segments) {
                if (seg.endMs < now - WINDOW_MS) continue;
                drawSegment(c, seg, now, playheadX, keyHeight, yOffset);
            }
        }

        // 6. 游标（固定右侧）
        c.drawRect(playheadX - 8f, 0, playheadX + 8f, h, glowPaint);     // 辉光
        c.drawRect(playheadX - 1f, 0, playheadX + 1f, h, playheadPaint); // 主线
    }

    /** 绘制单个发声段（圆角矩形 + cents 色相 + 概率 alpha）。 */
    private void drawSegment(Canvas c, Segment seg, long now, float playheadX,
            float keyHeight, float yOffset) {
        float xStart = playheadX - (now - seg.startMs) * PX_PER_MS;
        float xEnd = playheadX - (now - seg.endMs) * PX_PER_MS;
        if (xEnd < 0) return;        // 已滚出左边
        if (xStart > playheadX) return; // 还没到（不应发生）

        // 最小宽度 2px 保证可见
        if (xEnd - xStart < 2f) xEnd = xStart + 2f;

        int rowIdx = MIDI_HI - seg.midi;
        float y = yOffset + rowIdx * keyHeight;
        float barTop = y + 2f;
        float barBottom = y + keyHeight - 2f;

        // 颜色：accent_cyan + cents 色相偏移
        barPaint.setColor(shiftHue(colorAccentCyan, seg.cents));
        // 概率低降 alpha（prob >= 0.95 为满）
        float alpha = Math.min(1f, seg.prob / 0.95f);
        barPaint.setAlpha((int) (alpha * 255));

        c.drawRoundRect(
                Math.max(0, xStart), barTop,
                Math.min(playheadX, xEnd), barBottom,
                barCorner, barCorner, barPaint);
    }

    // ==================== 触摸 ====================

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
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
