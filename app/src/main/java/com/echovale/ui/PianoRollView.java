package com.echovale.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewConfiguration;
import android.widget.OverScroller;

import java.util.function.LongSupplier;

import com.echovale.R;
import com.echovale.dsp.register.ConfidenceAlpha;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.register.Register;
import com.echovale.dsp.register.RegisterColorUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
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

    /** 钢琴卷帘曲线区点击回调接口（播放模式下生效，定位到指定时间并回放）。 */
    public interface OnPianoRollTapListener {
        void onTap(long timeMs, float midiFloat);
    }
    private OnPianoRollTapListener tapListener;
    public void setOnTapListener(OnPianoRollTapListener listener) {
        this.tapListener = listener;
    }

    /** 钢琴键点击回调接口（点击左侧琴键时触发，用于播放标准钢琴音色）。 */
    public interface OnPianoKeyListener {
        void onPianoKey(int midi);
    }
    private OnPianoKeyListener keyListener;
    public void setOnPianoKeyListener(OnPianoKeyListener listener) {
        this.keyListener = listener;
    }

    /** v7.2 需求 4：曲线滑动状态回调（用于通知进度条显示/取消高亮竖条）。 */
    public interface OnScrollListener {
        /** 滑动激活/持续中，viewMs 为当前查看位置（ms）。 */
        void onScrollActive(long viewMs);
        /** 滑动结束（scrollX 归零、跳转、回退或回正完成）。 */
        void onScrollSettled();
    }
    private OnScrollListener scrollListener;
    public void setOnScrollListener(OnScrollListener listener) {
        this.scrollListener = listener;
    }
    /** v7.2 需求 4：onScrollActive 60Hz 节流时间戳（避免 120fps 渲染压垮主线程） */
    private long lastScrollNotifyMs = 0;

    /** v7.2 需求 6：波形图滑动 seek 回调（拖动高亮矩形实时定位曲线）。 */
    public interface OnWaveformSeekListener {
        void onWaveformSeek(long timeMs);
    }
    private OnWaveformSeekListener waveformSeekListener;
    public void setOnWaveformSeekListener(OnWaveformSeekListener listener) {
        this.waveformSeekListener = listener;
    }
    /** v7.2 需求 6：波形图拖动状态（仅在播放模式生效，录制模式禁用） */
    private boolean waveformDragging = false;
    private float waveformDragStartX = 0f;
    private long waveformDragStartMs = 0;
    /** v7.2 需求 6：高亮矩形画笔（半透明填充 + 描边） */
    private final Paint waveformHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint waveformHighlightStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // ---- 音域（可配） ----
    private volatile int midiLo = 45;    // A2 默认
    private volatile int midiHi = 84;    // C6 默认

    // ---- 时间 ----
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
    // 波形画笔
    private final Paint waveformBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint waveformPlayheadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // 3D 写实琴键画笔
    private final Paint keyWhiteTopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyWhiteBotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyBlackTopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyBlackBotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyHighlightStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // v7 缓存：钢琴键渐变 + 颜色，避免每帧 40+ 次 LinearGradient 分配 + getColor 资源查找
    private LinearGradient whiteKeyGradient;
    private LinearGradient blackKeyGradient;
    private float cachedGradientKeyHeight = -1f;
    private final Matrix shaderMatrix = new Matrix();
    private int colorKeyWhiteHi;
    private int colorKeyWhite;
    private int colorKeyWhiteShadow;  // v7.2 需求 1：白键底部阴影色（3 色渐变第 3 色）
    private int colorKeyBlackHi;
    private int colorKeyBlack;
    private int colorKeyBlackShadow;

    // ---- 状态 ----
    private final ArrayBlockingQueue<PitchEvent> eventQueue = new ArrayBlockingQueue<>(QUEUE_CAP);
    private final List<PitchEvent> allEvents = new ArrayList<>();  // 完整会话事件（v2）
    private volatile boolean running = false;
    private HandlerThread renderThread;
    private Handler renderHandler;
    private volatile float scale = 1.0f;
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector panDetector;

    // ---- 拖动偏移 ----
    private volatile float scrollX = 0f;   // 横向偏移（像素，正值=向右拖看历史，负值=向左拖看未来）
    private volatile float scrollY = 0f;   // 纵向偏移（像素，正值=向下拖看更高音）
    private volatile boolean playbackMode = false;  // true=可拖动历史，false=跟随实时
    private volatile long sessionStartMs = 0;  // 会话起始时间（用于计算时间偏移）
    private volatile long playbackPositionMs = 0;  // 播放头位置（0 起始，由轮询更新）
    private volatile long durationMs = 0;  // 音频总时长（用于播放模式拖动边界钳制）
    private volatile int highlightMidi = -1;  // 播放跟踪高亮（青色，跟随曲线交点）
    private volatile int sustainedHighlightMidi = -1;  // 手动按键持续高亮（琥珀色，直到按其他键）
    private volatile boolean registerDisplayEnabled = true;  // 交点标签是否显示声区名（v6 Task 12）

    // ---- 录制模式松手回正动画 ----
    private ValueAnimator scrollAnimator;

    // ---- fling 惯性滑动：OverScroller 标准物理阻尼（X/Y 两轴通用） ----
    private OverScroller scroller;
    private int minFlingVelocity = 50;  // 系统最小 fling 速度阈值（px/s），低于此不触发
    private volatile boolean flingPending = false;  // 主线程 onFling 置位，渲染线程消费
    private volatile float pendingVX = 0f;
    private volatile float pendingVY = 0f;

    // ---- 拖动冻结：滑动时停止播放驱动曲线移动，松手后延迟恢复 ----
    private volatile boolean freezeActive = false;      // 用户正在交互（拖动/fling中）
    private volatile long frozenRefMs = 0;              // 冻结时的参考时间（播放头/录制头位置）
    private volatile long freezeEndTimeMs = 0;          // 冻结到期时间（松手 +延迟），到期后恢复播放驱动
    private volatile long freezeDelayMs = 1000;         // 松手后冻结持续时间（可配）
    private boolean wasFrozen = false;                  // 上一帧是否冻结（检测解冻瞬间，强制同步位置）

    // ---- 120fps 位置拉取：渲染线程每帧直接从 PlaybackEngine 拉取最新位置 ----
    private volatile LongSupplier positionProvider = null;

    // ---- 波形数据 ----
    private float[] waveformPeaks;       // 降采样振幅峰值 [0,1]
    private long waveformDurationMs = 0; // 波形对应音频总时长
    private float waveformHeight = 0;    // 渲染时计算的波形区高度

    // ---- v7.2 需求 7：可调显示参数（由 AppSettings 注入，默认值与原硬编码一致） ----
    private volatile float waveformHeightRatio = 0.15f;     // 波形图高度占屏幕高度比例
    private volatile float playheadPositionRatio = 0.20f;   // 播放头水平位置比例

    // ---- 渲染参数缓存（供 onTouchEvent 点击反算用） ----
    private float lastPlayheadX = 0;
    private float lastYOffset = 0;
    private float lastKeyHeight = 0;

    // ---- 触摸起点（区分拖动/点击） ----
    private float downX, downY;
    private boolean dragStarted = false;  // 是否已开始实际拖动（用于延迟激活冻结）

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
        // v7 缓存琴键颜色（避免每帧 40+ 次 getColor 资源查找）
        colorKeyWhiteHi = context.getColor(R.color.key_white_highlight);
        colorKeyWhite = context.getColor(R.color.key_white);
        colorKeyWhiteShadow = context.getColor(R.color.key_white_shadow);
        colorKeyBlackHi = context.getColor(R.color.key_black_highlight);
        colorKeyBlack = context.getColor(R.color.key_black);
        colorKeyBlackShadow = context.getColor(R.color.key_black_shadow);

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

        // 波形画笔
        waveformBarPaint.setStyle(Paint.Style.FILL);
        waveformPlayheadPaint.setStyle(Paint.Style.FILL);
        // v7.2 需求 6：波形高亮矩形画笔（半透明青色填充 + 1dp 描边）
        waveformHighlightPaint.setColor(colorAccentCyan);
        waveformHighlightPaint.setAlpha(60);
        waveformHighlightPaint.setStyle(Paint.Style.FILL);
        waveformHighlightStrokePaint.setColor(colorAccentCyan);
        waveformHighlightStrokePaint.setStyle(Paint.Style.STROKE);
        waveformHighlightStrokePaint.setStrokeWidth(
                1f * context.getResources().getDisplayMetrics().density);

        // 3D 写实琴键画笔
        keyWhiteTopPaint.setColor(context.getColor(R.color.key_white_highlight));
        keyWhiteTopPaint.setStyle(Paint.Style.FILL);
        keyWhiteBotPaint.setColor(context.getColor(R.color.key_white_shadow));
        keyWhiteBotPaint.setStyle(Paint.Style.FILL);
        keyBlackTopPaint.setColor(context.getColor(R.color.key_black_highlight));
        keyBlackTopPaint.setStyle(Paint.Style.FILL);
        keyBlackBotPaint.setColor(context.getColor(R.color.key_black_shadow));
        keyBlackBotPaint.setStyle(Paint.Style.FILL);
        keyShadowPaint.setColor(0x66000000);
        keyShadowPaint.setStyle(Paint.Style.FILL);
        keyHighlightStrokePaint.setColor(colorAccentCyan);
        keyHighlightStrokePaint.setStyle(Paint.Style.STROKE);
        keyHighlightStrokePaint.setStrokeWidth(1.5f);

        // 交点标签画笔
        labelBgPaint.setColor(colorBgSurface);
        labelBgPaint.setStyle(Paint.Style.FILL);
        // v7.2 需求 1：半透明背景（alpha=140），不完全遮挡曲线
        labelBgPaint.setAlpha(140);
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
        // 录制模式：scrollX >= 0（不能拖到未来，实时录制无未来数据）
        // 播放模式：scrollX 可为负（拖到未来），但 getViewPositionMs() 不超过 durationMs
        panDetector = new GestureDetector(context,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(MotionEvent e) {
                        // 手指按下：取消正在进行的 fling / 回正动画
                        if (scroller != null && !scroller.isFinished()) scroller.forceFinished(true);
                        flingPending = false;
                        cancelScrollAnimator();
                        dragStarted = false;  // 重置，等首次 onScroll 才激活冻结
                        return true;
                    }
                    @Override
                    public boolean onScroll(MotionEvent e1, MotionEvent e2,
                            float distanceX, float distanceY) {
                        // v7.2 需求 6：波形区拖动由 onTouchEvent 单独处理，跳过曲线拖动逻辑
                        if (waveformDragging) return false;
                        cancelScrollAnimator();
                        if (scroller != null && !scroller.isFinished()) scroller.forceFinished(true);
                        // 首次拖动：激活冻结（停止播放驱动叠加）
                        if (!dragStarted) {
                            dragStarted = true;
                            activateFreeze();
                        }
                        // 安卓标准 1:1 跟手滑动（fling 物理衰减交由 OverScroller 负责）
                        scrollX -= distanceX;
                        scrollX = clampScrollX(scrollX);
                        scrollY += distanceY;
                        // v7.2 需求 4：通知进度条显示高亮竖条（UI 线程，直接调用）
                        if (scrollListener != null && scrollX != 0f) {
                            scrollListener.onScrollActive(getViewPositionMs());
                        }
                        return true;
                    }
                    @Override
                    public boolean onFling(MotionEvent e1, MotionEvent e2,
                            float velocityX, float velocityY) {
                        // X/Y 两轴 fling 均生效，使用系统标准最小 fling 速度阈值
                        if (!dragStarted) return false;  // 未拖动不触发 fling
                        if (Math.abs(velocityX) < minFlingVelocity && Math.abs(velocityY) < minFlingVelocity) {
                            return false;
                        }
                        cancelScrollAnimator();
                        // 交由渲染线程启动 OverScroller.fling（保证单线程访问，避免数据竞争）
                        // onScroll 中 scrollX -= distanceX、scrollY += distanceY；
                        // GestureDetector velocityX 正=手指右移=看历史=scrollX 增大 → 直接传入；
                        // velocityY 正=手指下移=scrollY 减小 → 取反保持方向一致
                        pendingVX = velocityX;
                        pendingVY = -velocityY;
                        flingPending = true;
                        // fling 期间冻结保持激活，由渲染线程 doFrame 驱动物理衰减
                        return true;
                    }
                });
        // OverScroller 标准物理阻尼：fling 用系统摩擦系数，X/Y 两轴通用
        scroller = new OverScroller(context);
        minFlingVelocity = ViewConfiguration.get(context).getScaledMinimumFlingVelocity();
    }

    // ==================== 公共 API ====================

    /** 接收音高事件（线程安全：非阻塞 offer，满即丢）。 */
    public void onPitchEvent(PitchEvent ev) {
        if (sessionStartMs == 0) {
            sessionStartMs = ev.getTimeMs();
        }
        eventQueue.offer(ev);
    }

    /**
     * 直接批量设置事件列表（绕过容量为 256 的队列）。
     * 用于播放模式一次性灌入完整会话事件，避免队列溢出丢事件。
     */
    public void setEventsDirectly(List<PitchEvent> events) {
        eventQueue.clear();
        synchronized (allEvents) {
            allEvents.clear();
            allEvents.addAll(events);
        }
        if (!events.isEmpty()) {
            sessionStartMs = events.get(0).getTimeMs();
        }
        android.util.Log.i("PianoRollView",
                "setEventsDirectly: " + events.size() + " events, firstTs=" + sessionStartMs);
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
        freezeActive = false;
        freezeEndTimeMs = 0;
        if (scroller != null && !scroller.isFinished()) scroller.forceFinished(true);
        flingPending = false;
        cancelScrollAnimator();
        positionProvider = null;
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
        // 切换模式时清除冻结状态，避免残留
        freezeActive = false;
        freezeEndTimeMs = 0;
        if (scroller != null && !scroller.isFinished()) scroller.forceFinished(true);
        flingPending = false;
        cancelScrollAnimator();
    }

    /** 设置播放头位置（ms，0 起始），由 Activity 50ms 轮询调用。 */
    public void setPlaybackPositionMs(long ms) {
        this.playbackPositionMs = ms;
    }

    /** 重置横向拖动偏移（切到播放头位置 / seek 跳转时调用）。同时清除冻结状态。 */
    public void resetScrollX() {
        scrollX = 0;
        freezeActive = false;
        freezeEndTimeMs = 0;
        if (scroller != null && !scroller.isFinished()) scroller.forceFinished(true);
        flingPending = false;
        cancelScrollAnimator();
        // v7.2 需求 4：跳转/回退取消进度条高亮
        if (scrollListener != null) scrollListener.onScrollSettled();
    }

    /** 设置当前高亮琴键（-1 表示无高亮）。 */
    public void setHighlightMidi(int midi) {
        this.highlightMidi = midi;
    }

    /** 设置手动按键持续高亮（-1 表示无高亮，按其他键时更新）。 */
    public void setSustainedHighlight(int midi) {
        this.sustainedHighlightMidi = midi;
    }

    /** 设置交点标签是否显示声区名（v6 Task 12）。 */
    public void setRegisterDisplayEnabled(boolean enabled) {
        this.registerDisplayEnabled = enabled;
    }

    /** 设置缩放比例（0.5~2.0，影响行高）。 */
    public void setScale(float s) {
        this.scale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, s));
    }

    /** 设置松手后冻结延迟（ms，0~3000）。 */
    public void setFreezeDelayMs(long ms) {
        this.freezeDelayMs = Math.max(0, ms);
    }

    /** 设置滚动速度（px/s）。 */
    public void setScrollSpeed(float pxPerSec) {
        this.pxPerSec = pxPerSec;
    }

    /** v7.2 需求 7：设置波形图高度比例（0.08~0.30），占屏幕高度的比例。 */
    public void setWaveformHeightRatio(float ratio) {
        this.waveformHeightRatio = Math.max(0.08f, Math.min(0.30f, ratio));
    }

    /** v7.2 需求 7：设置播放头水平位置比例（0.10~0.40），控制曲线区中播放头 x 坐标。 */
    public void setPlayheadPositionRatio(float ratio) {
        this.playheadPositionRatio = Math.max(0.10f, Math.min(0.40f, ratio));
    }

    /** v7.2 需求 7：设置音高曲线笔触宽度（1~8 px），即时更新 curvePaint。 */
    public void setCurveStrokeWidth(float width) {
        float w = Math.max(1f, Math.min(8f, width));
        curvePaint.setStrokeWidth(w);
    }

    /** 设置音频总时长（ms），用于播放模式拖动边界钳制。 */
    public void setDurationMs(long ms) {
        this.durationMs = ms;
    }

    /** 钳制 scrollX：录制模式 >= 0；播放模式允许负值但不超过 durationMs。 */
    private float clampScrollX(float x) {
        if (playbackMode && durationMs > 0 && pxPerSec > 0) {
            // getViewPositionMs() = playbackPositionMs - scrollX/pxPerSec*1000
            // 要求 getViewPositionMs() <= durationMs
            // → scrollX >= (playbackPositionMs - durationMs) * pxPerSec / 1000
            float minScrollX = (playbackPositionMs - durationMs) * pxPerSec / 1000f;
            return Math.max(minScrollX, x);
        }
        // 录制模式：不能拖到未来
        return Math.max(0f, x);
    }

    /** 取消正在进行的松手回正动画。 */
    private void cancelScrollAnimator() {
        if (scrollAnimator != null && scrollAnimator.isRunning()) {
            scrollAnimator.cancel();
        }
    }

    /** 录制模式松手后平滑动画将 scrollX 归零（~300ms）。 */
    private void animateScrollXToZero() {
        cancelScrollAnimator();
        if (Math.abs(scrollX) < 1f) {
            scrollX = 0f;
            // v7.2 需求 4：回正完成取消进度条高亮
            if (scrollListener != null) scrollListener.onScrollSettled();
            return;
        }
        scrollAnimator = ValueAnimator.ofFloat(scrollX, 0f);
        scrollAnimator.setDuration(300);
        scrollAnimator.addUpdateListener(a -> scrollX = (float) a.getAnimatedValue());
        // v7.2 需求 4：动画结束取消进度条高亮
        scrollAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (scrollListener != null) scrollListener.onScrollSettled();
            }
        });
        scrollAnimator.start();
    }

    /**
     * 启动 OverScroller fling（仅在渲染线程调用，保证单线程访问）。
     * X 边界与 clampScrollX 一致；Y 边界由音域总高与可视区推导。
     */
    private void startFling(float vx, float vy) {
        if (scroller == null) return;
        int h = getHeight();
        float waveformHeight = h * 0.15f;
        float s = scale;
        int numKeys = midiHi - midiLo + 1;
        float keyHeight = baseKeyHeight * s;
        // 2:1 非均匀布局总高 = 白键数 * 2u
        int wkiRefFling = computeWkiRef(midiHi);
        int wkiLoFling = whiteKeyIndex(midiLo);
        float totalH = (wkiRefFling - wkiLoFling + 1) * 2f * keyHeight;

        int sx = Math.round(scrollX);
        int sy = Math.round(scrollY);

        // X 边界：播放模式 [playbackPos-dur, playbackPos]；录制模式 [0, 会话时长]
        int minX, maxX;
        if (playbackMode && durationMs > 0 && pxPerSec > 0) {
            minX = Math.round((playbackPositionMs - durationMs) * pxPerSec / 1000f);
            maxX = Math.round(playbackPositionMs * pxPerSec / 1000f);
        } else {
            minX = 0;
            maxX = Math.round(getLiveRefMs() * pxPerSec / 1000f);
        }
        if (maxX < minX) maxX = minX;

        // Y 边界：内容高于可视区时允许在 [base-maxYOffset, base-minYOffset] 滚动
        int minY, maxY;
        if (totalH > h - waveformHeight) {
            float base = (h - waveformHeight - totalH) / 2f + waveformHeight;
            float maxYOffset = labelWidth + waveformHeight;
            float minYOffset = h - totalH - labelWidth;
            minY = Math.round(base - maxYOffset);
            maxY = Math.round(base - minYOffset);
        } else {
            minY = 0;
            maxY = 0;
        }
        if (maxY < minY) maxY = minY;

        scroller.fling(sx, sy, (int) vx, (int) vy, minX, maxX, minY, maxY, 0, 0);
    }

    // ==================== 拖动冻结（停止播放驱动叠加） ====================

    /**
     * 激活冻结：手指按下时调用。冻结后 getViewPositionMs 使用固定参考时间，
     * 不再随 playbackPositionMs / 最新事件时间 变化，曲线仅由 scrollX 控制移动。
     */
    private void activateFreeze() {
        if (freezeActive) return;
        freezeActive = true;
        frozenRefMs = getLiveRefMs();
        freezeEndTimeMs = 0;
    }

    /**
     * 停止交互后的冻结处理：
     * - 播放模式：设置 1s 延迟，到期后恢复播放驱动（让用户有时间点击跳转）
     * - 录制模式：立即解除冻结 + 松手回正动画
     */
    private void onInteractionEnd() {
        boolean flinging = scroller != null && !scroller.isFinished();
        if (!freezeActive && !flinging) return;
        if (flinging) {
            // fling 还在继续，等渲染线程物理衰减完再处理
            return;
        }
        freezeActive = false;
        if (playbackMode) {
            // 播放模式：1s 延迟冻结，避免用户准备点击跳转时曲线被播放驱动移动
            freezeEndTimeMs = SystemClock.uptimeMillis() + freezeDelayMs;
        } else {
            // 录制模式：立即解除冻结，松手回正到当前录制位置
            freezeEndTimeMs = 0;
            animateScrollXToZero();
        }
    }

    /** 判断当前是否处于冻结状态（交互中或延迟期内）。 */
    private boolean isFrozen() {
        return freezeActive
                || SystemClock.uptimeMillis() < freezeEndTimeMs
                || (scroller != null && !scroller.isFinished());
    }

    /** 获取实时参考时间（未冻结时使用）。 */
    private long getLiveRefMs() {
        if (playbackMode) {
            // 120fps：优先从 positionProvider 拉取最新播放位置
            if (positionProvider != null) {
                return Math.max(0, positionProvider.getAsLong());
            }
            return Math.max(0, playbackPositionMs);
        }
        if (allEvents.isEmpty()) return 0;
        return allEvents.get(allEvents.size() - 1).getTimeMs();
    }

    // ==================== 120fps 位置拉取 ====================

    /**
     * 设置播放位置提供者（渲染线程每帧调用以获取最新播放位置）。
     * 传入 playbackEngine::getPositionMs 可实现 120fps 位置更新，无需依赖主线程轮询。
     */
    public void setPositionProvider(LongSupplier provider) {
        this.positionProvider = provider;
    }

    /** 获取播放头所指时间（ms，0 起始）。 */
    public long getViewPositionMs() {
        long scrolled = (long) (scrollX / pxPerSec * 1000);
        long ref;
        if (isFrozen()) {
            // 冻结期间：使用固定参考时间，曲线仅由 scrollX 控制
            ref = frozenRefMs;
        } else {
            ref = getLiveRefMs();
        }
        return Math.max(0, ref - scrolled);
    }

    /** 获取会话总时长（ms）。 */
    public long getSessionDurationMs() {
        if (allEvents.isEmpty()) return 0;
        return allEvents.get(allEvents.size() - 1).getTimeMs() - sessionStartMs;
    }

    /** 设置波形数据：从 WAV 文件提取降采样峰值。 */
    public void setWaveform(File wavFile) {
        if (wavFile == null || !wavFile.exists()) {
            waveformPeaks = null;
            waveformDurationMs = 0;
            return;
        }
        try (FileInputStream fis = new FileInputStream(wavFile)) {
            // 跳过 44 字节 WAV header
            byte[] header = new byte[44];
            fis.read(header);
            // 读取剩余 PCM16 数据
            long dataBytes = wavFile.length() - 44;
            if (dataBytes <= 0) { waveformPeaks = null; return; }
            int numSamples = (int)(dataBytes / 2);
            // 降采样到约 400 个峰值
            int targetPeaks = 400;
            int samplesPerPeak = Math.max(1, numSamples / targetPeaks);
            int numPeaks = numSamples / samplesPerPeak;
            float[] peaks = new float[numPeaks];
            byte[] buf = new byte[samplesPerPeak * 2];
            float maxPeak = 0.0001f;
            for (int i = 0; i < numPeaks; i++) {
                int n = fis.read(buf);
                if (n < buf.length) break;
                float maxAbs = 0;
                for (int j = 0; j < samplesPerPeak; j++) {
                    short s = (short)((buf[j*2+1] << 8) | (buf[j*2] & 0xFF));
                    float v = Math.abs(s / 32768f);
                    if (v > maxAbs) maxAbs = v;
                }
                peaks[i] = maxAbs;
                if (maxAbs > maxPeak) maxPeak = maxAbs;
            }
            // 归一化
            for (int i = 0; i < peaks.length; i++) peaks[i] /= maxPeak;
            waveformPeaks = peaks;
            waveformDurationMs = numSamples * 1000L / 44100;
        } catch (IOException e) {
            waveformPeaks = null;
        }
    }

    /** 清空波形数据。 */
    public void clearWaveform() {
        waveformPeaks = null;
        waveformDurationMs = 0;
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

    // ==================== 渲染线程（Choreographer 对齐 vsync） ====================

    /**
     * 渲染回调：每帧由 Choreographer 在 vsync 信号到达时触发，
     * 自动对齐屏幕刷新率（60Hz/90Hz/120Hz），避免 Thread.sleep 导致的卡顿与功耗浪费。
     * 注意：Choreographer.getInstance() 必须在 renderThread 上调用，
     * 才能绑定到该线程的 Looper。
     */
    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!running) return;
            // 排空事件队列 → 存入完整事件列表
            drainQueue();
            // 120fps 位置拉取：每帧从 PlaybackEngine 获取最新播放位置，
            // 不依赖主线程 8ms 轮询，确保曲线/钢琴键位置以 vsync 帧率更新
            if (positionProvider != null && playbackMode && !isFrozen()) {
                playbackPositionMs = Math.max(0, positionProvider.getAsLong());
            }
            // 解冻瞬间检测：上一帧冻结，本帧已解冻 → 强制 scrollX=0 消除偏移
            // 原因：冻结期间 getViewPositionMs 基于 frozenRefMs，解冻后切换到 liveRefMs
            //       两者差异导致曲线偏移；强制 scrollX=0 让曲线立即对齐当前播放位置
            boolean nowFrozen = isFrozen();
            if (wasFrozen && !nowFrozen) {
                scrollX = 0f;
                if (scroller != null && !scroller.isFinished()) scroller.forceFinished(true);
                cancelScrollAnimator();
                // v7.2 需求 4：解冻后取消进度条高亮（post 到 UI 线程，回调中操作 TimelineBar）
                if (scrollListener != null) {
                    post(() -> scrollListener.onScrollSettled());
                }
            }
            wasFrozen = nowFrozen;
            // v7.2 需求 4：冻结期间持续通知进度条高亮位置（60Hz 节流，post 到 UI 线程）
            if (scrollListener != null && nowFrozen && scrollX != 0f) {
                long now = SystemClock.uptimeMillis();
                if (now - lastScrollNotifyMs >= 16) {  // ~60Hz
                    lastScrollNotifyMs = now;
                    final long viewMs = getViewPositionMs();
                    post(() -> scrollListener.onScrollActive(viewMs));
                }
            }
            // fling 物理衰减：OverScroller 标准阻尼，渲染线程每帧推进
            if (flingPending) {
                flingPending = false;
                if (scroller != null) {
                    scroller.abortAnimation();
                    startFling(pendingVX, pendingVY);
                }
            }
            if (scroller != null && !scroller.isFinished()) {
                scroller.computeScrollOffset();
                scrollX = scroller.getCurrX();
                scrollY = scroller.getCurrY();
                // 安全钳制（边界与 clampScrollX 一致；越界则终止 fling）
                float cx = clampScrollX(scrollX);
                if (cx != scrollX) {
                    scrollX = cx;
                    scroller.forceFinished(true);
                }
                if (scroller.isFinished()) {
                    // fling 结束 → 触发交互结束处理（1s 延迟 / 回正动画）
                    onInteractionEnd();
                }
            }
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
            // 继续请求下一帧 vsync 对齐（Android 标准做法）
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private void startRender() {
        running = true;
        // 使用 HandlerThread 提供 Looper，Choreographer 需要线程本地 Looper
        renderThread = new HandlerThread("PianoRollRender");
        renderThread.start();
        renderHandler = new Handler(renderThread.getLooper());
        // 在渲染线程上注册 Choreographer 回调（绑定到该线程）
        renderHandler.post(() -> Choreographer.getInstance().postFrameCallback(frameCallback));
    }

    private void stopRender() {
        running = false;
        // 在渲染线程上注销回调，避免线程安全风险
        if (renderHandler != null) {
            renderHandler.post(() -> Choreographer.getInstance().removeFrameCallback(frameCallback));
        }
        if (renderThread != null) {
            renderThread.quitSafely();
            try {
                renderThread.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            renderThread = null;
        }
        renderHandler = null;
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
        // v7.2 需求 7：波形高度比例可调（原硬编码 0.15f）
        float waveformHeight = h * waveformHeightRatio;
        this.waveformHeight = waveformHeight;  // 缓存供 onTouchEvent 使用
        float s = scale;
        int lo = midiLo;
        int hi = midiHi;
        int numKeys = hi - lo + 1;
        float pxPerMs = pxPerSec / 1000f;

        // 1. 背景
        c.drawRect(0, 0, w, h, bgPaint);

        // 2. 音域计算（含纵向拖动偏移）
        float keyHeight = baseKeyHeight * s;
        // 2:1 非均匀布局：白键 2u，黑键 1u（u=keyHeight），总高 = 白键数 * 2u
        int wkiRef = computeWkiRef(hi);
        int wkiLo = whiteKeyIndex(lo);
        float totalH = (wkiRef - wkiLo + 1) * 2f * keyHeight;
        // 纵向拖动：scrollY 正值向下拖 → 显示更高音
        float yOffset = (h - waveformHeight - totalH) / 2f - scrollY + waveformHeight;
        // 钳制纵向边界
        float minYOffset = h - totalH - labelWidth;  // 最低可拖到显示底部音
        float maxYOffset = labelWidth + waveformHeight;  // 最高可拖到显示顶部音
        if (totalH <= h - waveformHeight) {
            yOffset = (h - waveformHeight - totalH) / 2f + waveformHeight;  // 内容比屏幕小，居中不拖
        } else {
            yOffset = Math.max(minYOffset, Math.min(maxYOffset, yOffset));
        }

        // 3. 音高线（仅自然音 C/D/E/F/G/A/B，隐藏升号）+ 右侧小字体国际谱音高
        //    对数刻度：等半音间距（MIDI 等分），符合音乐标准
        //    持续高亮时：对应音高线（含隐藏的黑键线）以琥珀色显示
        float density = getResources().getDisplayMetrics().density;
        // 保存 gridPaint 原始颜色
        int origGridColor = gridPaint.getColor();
        float origGridWidth = gridPaint.getStrokeWidth();
        for (int i = 0; i < numKeys; i++) {
            int midi = hi - i; // 高音在顶部
            boolean isBlack = isBlackKey(midi);
            boolean isSustained = (midi == sustainedHighlightMidi);
            // 隐藏升号：除非当前为持续高亮键（黑键被按下时临时显示其音高线）
            if (isBlack && !isSustained) continue;
            float y = yOffset + midiToYOffset(midi, wkiRef, keyHeight);  // 2:1 非均匀布局 Y 中心
            if (y < 0 || y > h) continue;
            // 持续高亮：琥珀色加粗线；普通：默认细灰线
            if (isSustained) {
                gridPaint.setColor(colorAccentAmber);
                gridPaint.setStrokeWidth(2f);
                gridPaint.setAlpha(180);
            } else {
                gridPaint.setColor(origGridColor);
                gridPaint.setStrokeWidth(origGridWidth);
                gridPaint.setAlpha(255);
            }
            // 黑键高亮时音高线左端 = 黑键右侧（labelWidth*0.5，黑键宽度=白键1/2）
            float lineLeft = (isBlack && isSustained) ? labelWidth * 0.5f : labelWidth;
            // v7.2 需求 2：右端动态留白，避免音高线与右侧音名文字重叠
            String noteName = NOTE_NAMES[midi % 12] + (midi / 12 - 1);
            labelTextPaint.setTextSize(textSize * 0.8f);
            float noteNameW = labelTextPaint.measureText(noteName);
            float lineRight = w - noteNameW - 6f * density;
            if (lineRight < lineLeft) lineRight = lineLeft;  // 防止负宽度
            c.drawLine(lineLeft, y, lineRight, y, gridPaint);
            gridPaint.setAlpha(255);  // 恢复 alpha
            // 右侧小字体国际谱音高（如 C4）
            labelTextPaint.setTextAlign(Paint.Align.RIGHT);
            // 持续高亮：琥珀色音名
            int origTextColor = labelTextPaint.getColor();
            if (isSustained) {
                labelTextPaint.setColor(colorAccentAmber);
            }
            float labelY = y - (labelTextPaint.ascent() + labelTextPaint.descent()) / 2f;
            c.drawText(noteName, w - 6f * density, labelY, labelTextPaint);
            labelTextPaint.setColor(origTextColor);  // 恢复
            labelTextPaint.setTextSize(textSize);  // 恢复
        }
        // 恢复 gridPaint 原始状态
        gridPaint.setColor(origGridColor);
        gridPaint.setStrokeWidth(origGridWidth);
        gridPaint.setAlpha(255);

        // 4. 游标位置（v7.2 需求 7：位置比例可调，默认左侧 ~20%，给未来曲线留出右侧滚动空间）
        float playheadX = labelWidth + (w - labelWidth) * playheadPositionRatio;

        // 5. 视图参考时间：统一用 getViewPositionMs()，自动适配录制/播放/暂停/拖动
        //    - 录制模式：参考 = 最后事件时间 - 拖动偏移，新事件精准出现在定位轴
        //    - 播放模式：参考 = 播放头位置 - 拖动偏移，未来曲线从右侧屏幕外滚入
        long viewLatestMs = getViewPositionMs();

        // 6. 纵向时间网格（每 1s 一条，从波形下方开始，避免覆盖波形）
        for (long dt = -30000; dt <= 30000; dt += 1000) {
            float x = playheadX - dt * pxPerMs;
            if (x >= labelWidth && x <= w) {
                c.drawLine(x, waveformHeight, x, h, gridPaint);
            }
        }

        // 7. 绘制音高曲线（在背景和音高线之上）
        // v7 优化：每帧只拷贝一次 allEvents 快照，二分查找裁剪可视区间，O(N)→O(visible)
        List<PitchEvent> snapshot;
        synchronized (allEvents) {
            snapshot = new ArrayList<>(allEvents);
        }
        float leftSpanPx = playheadX - (labelWidth - 50);
        float rightSpanPx = (w + 50) - playheadX;
        long minTimeMs = (long) (viewLatestMs - leftSpanPx / pxPerMs - 50);
        long maxTimeMs = (long) (viewLatestMs + rightSpanPx / pxPerMs + 50);
        int startIdx = lowerBoundTime(snapshot, minTimeMs);
        int endIdx = upperBoundTime(snapshot, maxTimeMs);

        drawCurve(c, playheadX, yOffset, keyHeight, hi, pxPerMs, viewLatestMs, w,
                snapshot, startIdx, endIdx);

        // 8. 游标（定位轴）—— 在音高曲线上，但在音频波形图下
        c.drawRect(playheadX - 8f, waveformHeight, playheadX + 8f, h, glowPaint);     // 辉光
        c.drawRect(playheadX - 1f, waveformHeight, playheadX + 1f, h, playheadPaint); // 主线

        // 9. 播放头交点音高标签（复用同一 snapshot，二分查找最近事件）
        drawIntersectionLabel(c, playheadX, yOffset, keyHeight, hi, snapshot, viewLatestMs);

        // 10. 顶部音频波形图（固定上侧，在定位轴之上、钢琴键之下）
        // v7.2 需求 6：传入 playheadX、pxPerMs 用于绘制高亮矩形
        drawWaveform(c, w, waveformHeight, playheadX, pxPerMs);

        // 11. 钢琴键（最顶层，在音高曲线和音频波形之上；左侧键栏全高覆盖波形左侧）
        c.drawRect(0, 0, labelWidth, h, bgPaint);  // 键栏背景（覆盖波形左侧）
        drawPianoKeys(c, h, hi, numKeys, keyHeight, yOffset, density);

        // 12. 缓存渲染参数供 onTouchEvent 点击反算用
        lastPlayheadX = playheadX;
        lastYOffset = yOffset;
        lastKeyHeight = keyHeight;
    }

    /**
     * 绘制左侧钢琴键（最顶层，覆盖波形左侧）。
     * 白键全高全宽；黑键高度 70% 居中跨行（上下各留 15% 由两侧白键填补），左对齐 60% 宽。
     * 高亮：highlightMidi=青色（播放跟踪），sustainedHighlightMidi=琥珀色（手动按键，直到按其他键）。
     *
     * <p>v7 优化：缓存 LinearGradient + 颜色，仅在 keyHeight 变化时重建渐变，
     * 用 Matrix.setTranslate 平移到各键位置，避免每帧 40+ 次渐变分配 + getColor 资源查找。
     */
    private void drawPianoKeys(Canvas c, int h, int hi, int numKeys,
            float keyHeight, float yOffset, float density) {
        float corner = 2f * density;
        int wkiRef = computeWkiRef(hi);
        ensureKeyGradients(keyHeight);

        // 1. 画所有白键（高度 2u，全宽 labelWidth，3 色渐变拟物风格）
        keyWhitePaint.setShader(whiteKeyGradient);
        for (int i = 0; i < numKeys; i++) {
            int midi = hi - i;
            if (isBlackKey(midi)) continue;
            float yCenter = yOffset + midiToYOffset(midi, wkiRef, keyHeight);
            float keyTop = yCenter - keyHeight;   // 白键高度 = 2u，中心上下各 1u
            float keyBot = yCenter + keyHeight;
            if (keyBot < 0 || keyTop > h) continue;

            // 3D 渐变：平移缓存渐变到当前 keyTop
            shaderMatrix.setTranslate(0, keyTop);
            whiteKeyGradient.setLocalMatrix(shaderMatrix);
            c.drawRoundRect(new RectF(0, keyTop, labelWidth, keyBot), corner, corner, keyWhitePaint);
            c.drawRect(0, keyBot - 2f, labelWidth, keyBot, keyWhiteBotPaint);

            // 音名：按白键中心对齐
            String noteName = NOTE_NAMES[midi % 12] + (midi / 12 - 1);
            float textY = yCenter - (labelPaint.ascent() + labelPaint.descent()) / 2f;
            labelPaint.setTextAlign(Paint.Align.RIGHT);
            labelPaint.setColor(colorKeyBlackShadow);
            c.drawText(noteName, labelWidth - 8f, textY, labelPaint);
            labelPaint.setColor(colorTextSecondary);

            // 持续高亮（琥珀色，手动按键）
            if (midi == sustainedHighlightMidi) {
                keyHighlightPaint.setColor(colorAccentAmber);
                keyHighlightPaint.setAlpha(70);
                c.drawRoundRect(new RectF(0, keyTop, labelWidth, keyBot), corner, corner, keyHighlightPaint);
                keyHighlightPaint.setAlpha(255);
                keyHighlightStrokePaint.setColor(colorAccentAmber);
                keyHighlightStrokePaint.setStrokeWidth(2f);
                c.drawRoundRect(new RectF(0, keyTop, labelWidth, keyBot), corner, corner, keyHighlightStrokePaint);
                keyHighlightStrokePaint.setColor(colorAccentCyan);
                keyHighlightStrokePaint.setStrokeWidth(1.5f);
            }
            // 播放跟踪高亮（青色描边）
            if (midi == highlightMidi && midi != sustainedHighlightMidi) {
                keyHighlightStrokePaint.setAlpha(60);
                c.drawRoundRect(new RectF(0, keyTop, labelWidth, keyBot), corner, corner, keyHighlightStrokePaint);
                keyHighlightStrokePaint.setAlpha(255);
                c.drawRoundRect(new RectF(0, keyTop, labelWidth, keyBot), corner, corner, keyHighlightStrokePaint);
            }
            c.drawRect(0, keyTop, labelWidth, keyBot, keyBorderPaint);
        }
        keyWhitePaint.setShader(null);

        // 2. 画所有黑键（高度 1.3u，宽度 labelWidth*0.62，左对齐，嵌于两白键交界）
        keyBlackPaint.setShader(blackKeyGradient);
        for (int i = 0; i < numKeys; i++) {
            int midi = hi - i;
            if (!isBlackKey(midi)) continue;
            float yCenter = yOffset + midiToYOffset(midi, wkiRef, keyHeight);
            float bkH = keyHeight * 1.3f;    // 黑键高度 = 1.3u（略长于 1u，接近真实钢琴视觉）
            float bkY = yCenter - bkH / 2f;  // 垂直居中于白键交界
            float bkW = labelWidth * 0.62f;  // 黑键宽度 = 白键 0.62，左对齐
            float bkX = 0f;
            if (bkY + bkH < 0 || bkY > h) continue;

            String noteName = NOTE_NAMES[midi % 12] + (midi / 12 - 1);
            float textY = yCenter - (labelPaint.ascent() + labelPaint.descent()) / 2f;
            // 投影
            c.drawRect(bkX, bkY + bkH - 1f, bkX + bkW, bkY + bkH + 2f, keyShadowPaint);
            // 3D 渐变
            shaderMatrix.setTranslate(0, bkY);
            blackKeyGradient.setLocalMatrix(shaderMatrix);
            c.drawRoundRect(new RectF(bkX, bkY, bkX + bkW, bkY + bkH), corner, corner, keyBlackPaint);
            labelTextPaint.setTextAlign(Paint.Align.LEFT);
            c.drawText(noteName, 6f * density, textY, labelTextPaint);
            // 持续高亮（琥珀色，手动按键）
            if (midi == sustainedHighlightMidi) {
                keyHighlightPaint.setColor(colorAccentAmber);
                keyHighlightPaint.setAlpha(70);
                c.drawRoundRect(new RectF(bkX, bkY, bkX + bkW, bkY + bkH), corner, corner, keyHighlightPaint);
                keyHighlightPaint.setAlpha(255);
                keyHighlightStrokePaint.setColor(colorAccentAmber);
                keyHighlightStrokePaint.setStrokeWidth(2f);
                c.drawRoundRect(new RectF(bkX, bkY, bkX + bkW, bkY + bkH), corner, corner, keyHighlightStrokePaint);
                keyHighlightStrokePaint.setColor(colorAccentCyan);
                keyHighlightStrokePaint.setStrokeWidth(1.5f);
            }
            // 播放跟踪高亮（青色）
            if (midi == highlightMidi && midi != sustainedHighlightMidi) {
                keyHighlightStrokePaint.setAlpha(60);
                c.drawRoundRect(new RectF(bkX, bkY, bkX + bkW, bkY + bkH), corner, corner, keyHighlightStrokePaint);
                keyHighlightStrokePaint.setAlpha(255);
                c.drawRoundRect(new RectF(bkX, bkY, bkX + bkW, bkY + bkH), corner, corner, keyHighlightStrokePaint);
            }
        }
        keyBlackPaint.setShader(null);
    }

    /**
     * v7 确保白键/黑键 LinearGradient 缓存与当前 keyHeight 一致。
     * 渐变以 (0,0) 为起点创建，绘制时通过 setLocalMatrix 平移到各键位置。
     * keyHeight 变化（scale 调整）时重建。
     */
    private void ensureKeyGradients(float keyHeight) {
        if (whiteKeyGradient != null && cachedGradientKeyHeight == keyHeight) return;
        // 2:1 布局：白键 3 色渐变跨度 = 2u（白键高度），黑键跨度 = 1.3u（黑键视觉高度）
        whiteKeyGradient = new LinearGradient(0, 0, 0, 2f * keyHeight,
                new int[]{colorKeyWhiteHi, colorKeyWhite, colorKeyWhiteShadow},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        blackKeyGradient = new LinearGradient(0, 0, 0, 1.3f * keyHeight,
                new int[]{colorKeyBlackHi, colorKeyBlack, colorKeyBlackShadow},
                new float[]{0f, 0.3f, 1f}, Shader.TileMode.CLAMP);
        cachedGradientKeyHeight = keyHeight;
    }

    /**
     * 绘制音高曲线：相邻 voiced 点直线连接，未发声段断开。
     *
     * <p>v7 优化：接收外部传入的 snapshot 和可视区间 [startIdx, endIdx)，
     * 避免每帧全量拷贝 + 全量遍历，O(N)→O(visible)。
     *
     * @param screenW 屏幕宽度，用于控制曲线右侧可视边界
     *               （播放模式下曲线可延伸到屏幕右侧，呈现"从右侧滚入"效果）
     */
    private void drawCurve(Canvas c, float playheadX, float yOffset,
            float keyHeight, int hi, float pxPerMs, long viewLatestMs, int screenW,
            List<PitchEvent> snapshot, int startIdx, int endIdx) {
        if (startIdx >= endIdx) return;
        int wkiRefCurve = computeWkiRef(hi);  // 2:1 非均匀映射参考白键索引

        // 可视边界：左侧不超过琴键标签，右侧延伸到屏幕宽度（允许未来曲线滚入）
        float xMin = labelWidth - 50;
        float xMax = screenW + 50;

        // v7 预扫描声区切换点：仅在 [startIdx-1, endIdx) 范围内扫描（含左边界外 1 个事件
        // 以捕获恰好在可视窗口左边缘外的切换点，保证过渡颜色连续）
        int scanStart = Math.max(0, startIdx - 1);
        List<Long> switchTimes = new ArrayList<>();
        List<Register> switchOld = new ArrayList<>();
        List<Register> switchNew = new ArrayList<>();
        PitchEvent prevVoiced = null;
        for (int i = scanStart; i < endIdx; i++) {
            PitchEvent ev = snapshot.get(i);
            if (!ev.isVoiced()) {
                prevVoiced = null;
                continue;
            }
            if (prevVoiced != null && ev.getRegister() != prevVoiced.getRegister()) {
                switchTimes.add(ev.getTimeMs());
                switchOld.add(prevVoiced.getRegister());
                switchNew.add(ev.getRegister());
            }
            prevVoiced = ev;
        }

        // 绘制：逐段画线（每段独立颜色 + alpha），仅遍历可视区间
        float prevX = 0, prevY = 0;
        boolean hasPrev = false;
        for (int i = startIdx; i < endIdx; i++) {
            PitchEvent ev = snapshot.get(i);
            float x = playheadX - (viewLatestMs - ev.getTimeMs()) * pxPerMs;
            if (x < xMin || x > xMax) {
                hasPrev = false;  // 越界：断开线段
                continue;
            }
            if (!ev.isVoiced()) {
                hasPrev = false;  // 未发声：断开线段
                continue;
            }

            // Y 位置：精确到 cents（midi + cents/100），2:1 非均匀映射
            float midiFloat = ev.getMidi() + (float) ev.getCents() / 100f;
            float y = yOffset + midiToYOffsetFloat(midiFloat, wkiRefCurve, keyHeight);

            if (hasPrev) {
                float alpha = ConfidenceAlpha.toAlpha((float) ev.getProbability());
                int color = computeEventColor(ev, switchTimes, switchOld, switchNew);
                curvePaint.setColor(color);
                curvePaint.setAlpha((int) (alpha * 255));
                c.drawLine(prevX, prevY, x, y, curvePaint);
            }
            prevX = x;
            prevY = y;
            hasPrev = true;
        }
    }

    /**
     * v7.3 计算事件的显示颜色：考虑声区切换点前后 125ms 的颜色混合过渡（smoothstep 软插值）。
     *
     * <p>切换点 T（register 从 oldReg 变为 newReg）附近，总过渡窗口 250ms：
     * <ul>
     *   <li>线性比例 ratio = (t-(T-125))/250 ∈ [0, 1]</li>
     *   <li>smoothstep(ratio) = ratio²·(3-2·ratio)：边缘柔和、中段较陡，避免颜色突变</li>
     *   <li>t ∈ [T-125, T]: smoothstep ∈ [0, 0.5]，从 oldColor 渐变到 50/50 混合</li>
     *   <li>t ∈ [T, T+125]: smoothstep ∈ [0.5, 1]，从 50/50 混合渐变到 newColor</li>
     *   <li>超出 ±125ms 窗口：用事件自身声区纯色</li>
     * </ul>
     * 多个切换点在范围内时取最近的。
     */
    private int computeEventColor(PitchEvent ev,
            List<Long> switchTimes, List<Register> switchOld, List<Register> switchNew) {
        Register reg = ev.getRegister();
        int baseColor = (reg == Register.NONE) ? colorAccentCyan : reg.getColor();
        if (switchTimes.isEmpty()) return baseColor;

        long t = ev.getTimeMs();
        long bestDist = Long.MAX_VALUE;
        int bestIdx = -1;
        for (int i = 0; i < switchTimes.size(); i++) {
            long dist = Math.abs(t - switchTimes.get(i));
            if (dist < bestDist && dist <= 125) {
                bestDist = dist;
                bestIdx = i;
            }
        }
        if (bestIdx < 0) return baseColor;

        long T = switchTimes.get(bestIdx);
        float ratio = (t - (T - 125)) / 250f;
        if (ratio < 0f) ratio = 0f;
        if (ratio > 1f) ratio = 1f;
        // smoothstep 软插值：边缘柔和、中段较陡，颜色过渡更平滑
        float smoothRatio = ratio * ratio * (3f - 2f * ratio);

        int oldColor = (switchOld.get(bestIdx) == Register.NONE)
                ? colorAccentCyan : switchOld.get(bestIdx).getColor();
        int newColor = (switchNew.get(bestIdx) == Register.NONE)
                ? colorAccentCyan : switchNew.get(bestIdx).getColor();
        return RegisterColorUtils.mixColor(oldColor, newColor, smoothRatio);
    }

    /**
     * 在播放头与曲线交点处绘制音高标签。
     *
     * <p>v7 优化：接收外部传入的 snapshot，用二分查找定位最接近 referenceMs 的事件，
     * 仅扫描附近少量候选，避免全量遍历。
     */
    private void drawIntersectionLabel(Canvas c, float playheadX, float yOffset,
            float keyHeight, int hi, List<PitchEvent> snapshot, long referenceMs) {
        if (snapshot.isEmpty()) {
            highlightMidi = -1;
            return;
        }

        // 二分查找 referenceMs 的插入位置，向左右扫描最近的 voiced 事件
        int idx = lowerBoundTime(snapshot, referenceMs);
        PitchEvent closest = null;
        long bestDist = Long.MAX_VALUE;
        // 向左扫描
        for (int i = idx - 1; i >= 0; i--) {
            PitchEvent ev = snapshot.get(i);
            if (!ev.isVoiced()) continue;
            long d = Math.abs(ev.getTimeMs() - referenceMs);
            if (d < bestDist) { bestDist = d; closest = ev; }
            break;  // 只取最近的一个 voiced（更远的必然距离更大）
        }
        // 向右扫描
        for (int i = idx; i < snapshot.size(); i++) {
            PitchEvent ev = snapshot.get(i);
            if (!ev.isVoiced()) continue;
            long d = Math.abs(ev.getTimeMs() - referenceMs);
            if (d < bestDist) { bestDist = d; closest = ev; }
            break;
        }

        if (closest == null) {
            highlightMidi = -1;
            return;
        }
        highlightMidi = closest.getMidi();  // 同步键盘高亮

        float midiFloat = closest.getMidi() + (float) closest.getCents() / 100f;
        int wkiRefLabel = computeWkiRef(hi);
        float y = yOffset + midiToYOffsetFloat(midiFloat, wkiRefLabel, keyHeight);

        String text = closest.getNoteName() + " "
                + String.format("%.0f", closest.getFrequency()) + "Hz";
        if (registerDisplayEnabled && closest.getRegister() != Register.NONE) {
            text += " · " + closest.getRegister().getDisplayName();
        }
        // v7.2 需求 5：标签放在定位轴右侧、左对齐，取消背景遮罩
        //   左对齐保证信息变多也只向右扩展，不会向左越过定位轴
        float pad = 6f * getResources().getDisplayMetrics().density;
        labelTextPaint.setTextAlign(Paint.Align.LEFT);
        c.drawText(text, playheadX + pad,
                y - (labelTextPaint.ascent() + labelTextPaint.descent()) / 2f,
                labelTextPaint);
    }

    /** 二分查找：第一个 event.getTimeMs() >= t 的索引，不存在则返回 size()。 */
    private static int lowerBoundTime(List<PitchEvent> events, long t) {
        int lo = 0, hi = events.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (events.get(mid).getTimeMs() < t) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /** 二分查找：第一个 event.getTimeMs() > t 的索引，不存在则返回 size()。 */
    private static int upperBoundTime(List<PitchEvent> events, long t) {
        int lo = 0, hi = events.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (events.get(mid).getTimeMs() <= t) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /**
     * 绘制顶部波形概览条。v7.2：x 起点 = labelWidth（钢琴键右侧），避免被键栏覆盖。
     * v7.2 需求 6：播放模式下绘制高亮矩形标记当前曲线可视区间，支持拖动 seek。
     */
    private void drawWaveform(Canvas c, int w, float waveformHeight, float playheadX, float pxPerMs) {
        float xStart = labelWidth;
        float drawW = w - labelWidth;
        if (drawW <= 0) return;  // 防御：宽度不足时不绘制
        // 背景
        c.drawRect(xStart, 0, w, waveformHeight, rowWhitePaint);
        // 波形数据
        if (waveformPeaks != null && waveformPeaks.length > 0) {
            float barW = drawW / waveformPeaks.length;
            float midY = waveformHeight / 2f;
            float maxH = waveformHeight * 0.9f;
            waveformBarPaint.setColor(getResources().getColor(R.color.waveform_bar));
            for (int i = 0; i < waveformPeaks.length; i++) {
                float barH = waveformPeaks[i] * maxH;
                float x = xStart + i * barW;
                c.drawRect(x, midY - barH / 2f, x + barW - 0.5f, midY + barH / 2f, waveformBarPaint);
            }
        }
        // v7.2 需求 6：高亮矩形（仅播放模式 + 有时长）
        // 矩形显示当前曲线可视区间在整段音频中的位置
        if (playbackMode && durationMs > 0 && pxPerMs > 0) {
            float visibleTimeSpanMs = drawW / pxPerMs;  // 曲线区可视时间宽度
            float viewLeftMs = getViewPositionMs() - (long)((playheadX - labelWidth) / pxPerMs);
            // 钳制到 [0, durationMs - visibleTimeSpanMs]，避免矩形越界
            float clampedLeft = Math.max(0, Math.min(viewLeftMs, durationMs - visibleTimeSpanMs));
            float rectLeft = xStart + drawW * (clampedLeft / durationMs);
            float rectW = drawW * (Math.min(visibleTimeSpanMs, durationMs) / durationMs);
            // 钳制矩形右边界不超过 w
            float rectRight = Math.min(rectLeft + rectW, w);
            c.drawRect(rectLeft, 0, rectRight, waveformHeight, waveformHighlightPaint);
            c.drawRect(rectLeft, 0, rectRight, waveformHeight, waveformHighlightStrokePaint);
        }
        // 播放头竖线
        if (waveformDurationMs > 0) {
            float progress = (float)(playbackPositionMs % waveformDurationMs) / waveformDurationMs;
            float playheadWaveX = xStart + progress * drawW;
            waveformPlayheadPaint.setColor(getResources().getColor(R.color.waveform_playhead));
            c.drawRect(playheadWaveX - 1f, 0, playheadWaveX + 1f, waveformHeight, waveformPlayheadPaint);
        }
        // 分隔线
        c.drawLine(xStart, waveformHeight, w, waveformHeight, gridPaint);
    }

    // ==================== 触摸 ====================

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        panDetector.onTouchEvent(event);

        // 点击检测：按下记录起点，抬起时位移 < 阈值视为点击
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            // 波形区与琴键区点击不参与拖动/缩放
            // v7.2 需求 5：波形 x 范围 = labelWidth → w，左侧属于琴键区
            if (downY < waveformHeight && downX >= labelWidth
                    && waveformPeaks != null && waveformDurationMs > 0) {
                // v7.2 需求 6：播放模式下开启波形拖动 seek（拖动高亮矩形实时定位曲线）
                if (playbackMode && waveformSeekListener != null) {
                    waveformDragging = true;
                    waveformDragStartX = downX;
                    waveformDragStartMs = getViewPositionMs();
                    cancelScrollAnimator();
                    if (scroller != null && !scroller.isFinished()) scroller.forceFinished(true);
                    // 拖动波形时曲线回归播放头位置，确保 seek 后曲线视图对齐
                    resetScrollX();
                }
                return true;
            }
            if (downX < labelWidth) {
                return true; // 琴键区，等待 ACTION_UP 处理
            }
        } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
            // v7.2 需求 6：波形区拖动 seek（仅在播放模式 + 已开启 waveformDragging 时）
            if (waveformDragging && waveformSeekListener != null) {
                float ex = event.getX();
                float drawW = getWidth() - labelWidth;
                if (drawW <= 0) return true;
                long tapMs = (long) (((ex - labelWidth) / drawW) * waveformDurationMs);
                tapMs = Math.max(0, Math.min(tapMs, waveformDurationMs));
                waveformSeekListener.onWaveformSeek(tapMs);
                return true;
            }
        } else if (event.getAction() == MotionEvent.ACTION_CANCEL) {
            // 触摸被系统取消（如父 View 拦截）：结束交互，清除冻结
            waveformDragging = false;  // v7.2 需求 6：清除波形拖动状态
            onInteractionEnd();
            return true;
        } else if (event.getAction() == MotionEvent.ACTION_UP) {
            float ex = event.getX();
            float ey = event.getY();

            // 1) 波形区 → 区分录制/播放模式
            // v7.2 需求 5：x 范围 = labelWidth → w，反算时间用 (ex - labelWidth) / (w - labelWidth)
            if (ey < waveformHeight && ex >= labelWidth
                    && waveformPeaks != null && waveformDurationMs > 0) {
                boolean wasDragging = waveformDragging;
                waveformDragging = false;  // v7.2 需求 6：清除波形拖动状态
                if (!playbackMode) {
                    // 录制模式：不允许跳转，结束交互（触发冻结解除 + 回正）
                    onInteractionEnd();
                } else if (wasDragging) {
                    // v7.2 需求 6：拖动结束 — 最后位置已在 MOVE 中实时 seek，无需再次跳转
                    onInteractionEnd();
                } else if (tapListener != null) {
                    // 播放模式纯点击：按 X 比例反算时间，定位播放
                    float drawW = getWidth() - labelWidth;
                    long tapMs = (long) (((ex - labelWidth) / drawW) * waveformDurationMs);
                    tapMs = Math.max(0, Math.min(tapMs, waveformDurationMs));
                    tapListener.onTap(tapMs, -1f);
                }
                return true;
            }

            // 2) 琴键区点击 → 播放对应标准钢琴音色 + 持续高亮（所有模式均生效）
            if (ex < labelWidth && keyListener != null) {
                // 反算 y 对应的 MIDI 音符号（2:1 非均匀映射）
                if (lastKeyHeight > 0) {
                    int wkiRefTouch = computeWkiRef(midiHi);
                    float mf = yToMidiFloat(ey - lastYOffset, wkiRefTouch, lastKeyHeight);
                    int midi = Math.round(mf);
                    if (midi >= midiLo && midi <= midiHi) {
                        sustainedHighlightMidi = midi;
                        keyListener.onPianoKey(midi);
                    }
                }
                // 琴键区点击也要结束交互（解除冻结）
                onInteractionEnd();
                return true;
            }

            // 3) 曲线区 → 区分录制/播放模式
            if (!playbackMode) {
                // 录制模式：无未来时间，不允许通过定位轴跳转；
                // 拖动可正常进行，松手后结束交互（冻结解除 + 平滑回正）
                onInteractionEnd();
            } else {
                // 播放模式：仅当判定为点击（位移 < 20px）时才触发跳转；
                // 拖动后松手不做 seek，保留用户查看的位置
                float dx = Math.abs(ex - downX);
                float dy = Math.abs(ey - downY);
                if (dx < 20f && dy < 20f && tapListener != null) {
                    float pxPerMs = pxPerSec / 1000f;
                    // 点击定位轴右侧(ex>playheadX)→未来时间(+)，左侧→过去时间(-)
                    // tapTimeMs 必须在重置冻结前计算：冻结期 getViewPositionMs 用
                    // frozenRefMs - scrolled 反映用户当前查看的位置，重置后则变为实时播放位置
                    long tapTimeMs = getViewPositionMs()
                            + (long) ((ex - lastPlayheadX) / pxPerMs);
                    int wkiRefTap = computeWkiRef(midiHi);
                    float midiFloat = yToMidiFloat(ey - lastYOffset, wkiRefTap, lastKeyHeight);
                    tapListener.onTap(tapTimeMs, midiFloat);
                    // 修复：滑动后冻结期内点击跳转不准。
                    // 根因：跳转后视图仍冻结，渲染在旧位置("附近")，1s后解冻 scrollX→0 才 snap。
                    // 修复：onTap seek 完成后立即重置冻结状态 + scrollX，使下一帧渲染在新位置。
                    freezeActive = false;
                    freezeEndTimeMs = 0;
                    scrollX = 0f;
                    wasFrozen = false;
                    if (scroller != null && !scroller.isFinished()) scroller.forceFinished(true);
                    cancelScrollAnimator();
                } else {
                    // 拖动结束：触发冻结延迟（1s 后恢复播放驱动）
                    onInteractionEnd();
                }
            }
        }

        return true;
    }

    // ==================== 辅助 ====================

    /** 黑键判定（C#/D#/F#/G#/A#）。 */
    private static boolean isBlackKey(int midi) {
        int pc = midi % 12;
        return pc == 1 || pc == 3 || pc == 6 || pc == 8 || pc == 10;
    }

    // ==================== 2:1 非均匀 MIDI→Y 映射 ====================
    // 白键高度 = 2u，黑键高度 = 1u（u = keyHeight）。
    // 白键顺序排列，黑键居中于两白键交界（1u），导致 E-F/B-C 间距是其他半音的 2 倍。

    /** 白键在八度内的 pitch class：C=0, D=2, E=4, F=5, G=7, A=9, B=11。 */
    private static final int[] WHITE_PC = {0, 2, 4, 5, 7, 9, 11};

    /** 计算 MIDI 0（C-1，白键）到指定音的白键索引。
     *  黑键返回其下方白键的索引（即 midi-1 的白键索引）。 */
    private static int whiteKeyIndex(int midi) {
        if (midi < 0) midi = 0;
        if (isBlackKey(midi)) midi = midi - 1;
        int octave = midi / 12;
        int pc = midi % 12;
        int idxInOctave = 0;
        for (int i = 0; i < WHITE_PC.length; i++) {
            if (WHITE_PC[i] == pc) { idxInOctave = i; break; }
        }
        return octave * 7 + idxInOctave;
    }

    /** 顶部参考白键索引（用于 Y 映射的基准）。
     *  midiHi 为白键时 = whiteKeyIndex(midiHi)；为黑键时 = whiteKeyIndex(midiHi+1)，
     *  确保黑键 midiHi 完整显示在顶部。 */
    private static int computeWkiRef(int hi) {
        return isBlackKey(hi) ? whiteKeyIndex(hi + 1) : whiteKeyIndex(hi);
    }

    /** 2:1 非均匀布局中 MIDI 音符的 Y 中心（相对 yOffset，向下为正）。
     *  unit = 黑键高度 = keyHeight，白键高度 = 2 * unit。 */
    private static float midiToYOffset(int midi, int wkiRef, float unit) {
        int wki = whiteKeyIndex(midi);
        if (isBlackKey(midi)) {
            // 黑键中心 = 下方白键(wki)与上方白键(wki+1)的交界处
            return (wkiRef - wki) * 2f * unit;
        } else {
            // 白键中心 = 2u 跨度的中点
            return (wkiRef - wki) * 2f * unit + unit;
        }
    }

    /** 分数 MIDI 的 Y 中心（相邻半音间线性插值，用于曲线渲染）。 */
    private static float midiToYOffsetFloat(float midiFloat, int wkiRef, float unit) {
        int midiLoInt = (int) Math.floor(midiFloat);
        float frac = midiFloat - midiLoInt;
        float yLo = midiToYOffset(midiLoInt, wkiRef, unit);
        float yHi = midiToYOffset(midiLoInt + 1, wkiRef, unit);
        return yLo + (yHi - yLo) * frac;
    }

    /** Y 位置反算为分数 MIDI（用于触摸事件，线性扫描找最近区间）。 */
    private float yToMidiFloat(float y, int wkiRef, float unit) {
        for (int m = midiHi + 1; m > midiLo - 1; m--) {
            float yM = midiToYOffset(m, wkiRef, unit);          // m 的 Y（音高高，Y 小）
            float yMminus1 = midiToYOffset(m - 1, wkiRef, unit); // m-1 的 Y（音高低，Y 大）
            if (yM <= y && y <= yMminus1) {
                float frac = (yMminus1 - y) / (yMminus1 - yM);
                return m - 1 + frac;
            }
        }
        if (y < midiToYOffset(midiHi, wkiRef, unit)) return midiHi;
        return midiLo;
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
