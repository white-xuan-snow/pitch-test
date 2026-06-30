package com.echovale;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.echovale.BuildConfig;
import com.echovale.audio.AudioCacheManager;
import com.echovale.audio.FileDecodeSource;
import com.echovale.audio.PianoSynth;
import com.echovale.audio.PlaybackEngine;
import com.echovale.dsp.CrepePitchDetector;
import com.echovale.dsp.PitchDetector;
import com.echovale.dsp.filter.VoiceFilter;
import com.echovale.dsp.pipeline.PitchPipeline;
import com.echovale.dsp.queue.ClipBuffer;
import com.echovale.dsp.register.RegisterClassifier;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.smooth.ConfidenceFilter;
import com.echovale.dsp.smooth.MinDurationFilter;
import com.echovale.dsp.smooth.OneEuroPitchSmoother;
import com.echovale.dsp.smooth.PitchSmoother;
import com.echovale.dsp.source.AudioSource;
import com.echovale.dsp.source.SourceKind;
import com.echovale.service.CaptureService;
import com.echovale.settings.AppSettings;
import com.echovale.ui.PianoRollView;
import com.echovale.ui.SettingsSheet;
import com.echovale.ui.TimelineBar;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 主界面入口（v2）：三种音频源 → VoiceFilter → PitchPipeline → 曲线卷帘 + 回放。
 */
public class  MainActivity extends AppCompatActivity {

    private PitchPipeline pipe;
    private CrepePitchDetector crepePitchDetector;   // v6 Task 10：CREPE 检测器（pipe.stop 会关闭，onDestroy 兜底）
    private ConfidenceFilter confidenceFilter;       // v6 Task 13：置信度门限过滤（设置变更时重建）
    private TextView tvStatus;
    private PianoRollView pianoRoll;
    private TimelineBar timelineBar;
    private final ClipBuffer clipBuffer = new ClipBuffer();
    private AppSettings settings;
    private AudioCacheManager audioCache;
    private PlaybackEngine playbackEngine;
    private PianoSynth pianoSynth;
    private File cachedWavFile;
    private ActivityResultLauncher<String[]> openDoc;
    private ActivityResultLauncher<String[]> permLauncher;
    private ActivityResultLauncher<Intent> screenCaptureLauncher;
    private boolean isRecording = false;
    /** 悬浮窗模式：系统录制时是否将音高事件转发到 FloatingPitchService。 */
    private boolean floatingMode = false;
    private SessionState sessionState = SessionState.IDLE;
    private SourceKind currentSourceKind = null;
    private int savedResultCode;
    private Intent savedData;
    private final Handler playbackHandler = new Handler(Looper.getMainLooper());
    private Runnable playbackPollRunnable;
    /** v7 tvStatus 节流：pitchSink ~86Hz 回调，setText 节流到 50ms 避免高频文本测量 */
    private long lastStatusTextMs = 0;

    private enum SessionState { IDLE, RECORDING, PLAYING }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // 设置首选刷新率（在支持120Hz的设备上生效）
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.preferredRefreshRate = 120.0f;
        getWindow().setAttributes(params);

        tvStatus = findViewById(R.id.tvStatus);
        pianoRoll = findViewById(R.id.pianoRoll);
        timelineBar = findViewById(R.id.timelineBar);

        // 左上角显示构建版本标识（构建时间戳），用于区分当前 APK 来自哪次构建
        TextView tvBuild = findViewById(R.id.tvBuildVersion);
        tvBuild.setText("build " + BuildConfig.BUILD_TIME);

        // 初始化钢琴音色合成器
        pianoSynth = new PianoSynth(this);

        // 钢琴卷帘曲线区点击 → 跳转播放（仅播放模式生效，录制模式点击由 View 内部处理为回跳）
        pianoRoll.setOnTapListener((timeMs, midiFloat) -> {
            if (isRecording) {
                stopRecording();
                enterPlaybackMode();
            }
            startPlaybackAt(Math.max(0, timeMs));
        });

        // 钢琴键点击 → 播放对应标准钢琴音色（所有模式均生效）
        pianoRoll.setOnPianoKeyListener(midi -> pianoSynth.play(midi));

        // v7.2 需求 4：曲线滑动 → 进度条显示高亮竖条；松手/跳转 → 取消高亮
        pianoRoll.setOnScrollListener(new PianoRollView.OnScrollListener() {
            @Override public void onScrollActive(long viewMs) {
                timelineBar.setHighlightMs(viewMs, true);
            }
            @Override public void onScrollSettled() {
                timelineBar.setHighlightMs(0, false);
            }
        });

        // v7.2 需求 6：波形图拖动高亮矩形 → 实时 seek（轻量：只更新位置，不重启播放线程）
        pianoRoll.setOnWaveformSeekListener(timeMs -> {
            if (playbackEngine != null) {
                playbackEngine.seekTo(timeMs);
            }
            pianoRoll.setPlaybackPositionMs(timeMs);
            timelineBar.setPosition(timeMs);
        });

        Button btnFile = findViewById(R.id.btnFile);
        Button btnMic = findViewById(R.id.btnMic);
        Button btnSys = findViewById(R.id.btnSys);
        Button btnSettings = findViewById(R.id.btnSettings);

        // 初始化设置 + 音频缓存
        settings = new AppSettings(this);
        confidenceFilter = new ConfidenceFilter(settings.getCrepeConfidenceThreshold());
        audioCache = new AudioCacheManager(this);
        applySettingsToPianoRoll();

        // 设置变更回调
        settings.setListener(new AppSettings.Listener() {
            @Override public void onRangeChanged() { applySettingsToPianoRoll(); }
            @Override public void onFilterChanged() { /* 下次录制生效 */ }
            @Override public void onSmoothingChanged() {
                // 重建置信度过滤器（阈值可能已变）；下次录制生效
                confidenceFilter = new ConfidenceFilter(settings.getCrepeConfidenceThreshold());
            }
            @Override public void onDisplayChanged() { applySettingsToPianoRoll(); }
        });

        // 设置按钮
        btnSettings.setOnClickListener(v ->
                SettingsSheet.newInstance(settings)
                        .show(getSupportFragmentManager(), "settings"));

        // 时间轴回调
        timelineBar.setListener(new TimelineBar.OnTimelineListener() {
            @Override public void onSeek(long positionMs) {
                if (playbackEngine != null) playbackEngine.seekTo(positionMs);
                pianoRoll.setPlaybackPositionMs(positionMs);
                pianoRoll.resetScrollX();
                timelineBar.setPosition(positionMs);
            }
            @Override public void onPlayClick() {
                if (sessionState == SessionState.RECORDING) {
                    stopRecording();
                    enterPlaybackMode();
                    // 停止录制后停留在当前录制位置（末尾），不跳回开头
                    long sessionDur = pianoRoll.getSessionDurationMs();
                    pianoRoll.setPlaybackPositionMs(sessionDur);
                    startPlaybackAt(pianoRoll.getViewPositionMs());
                } else if (sessionState == SessionState.PLAYING
                        && playbackEngine != null && playbackEngine.isPlaying()) {
                    // 暂停：停留在当前播放时间，不跳回开头
                    long currentPos = playbackEngine.getPositionMs();
                    playbackEngine.pause();
                    stopPlaybackPositionPolling();  // 立即停止轮询，避免 else 分支误触发复位
                    timelineBar.setPlaying(false);
                    timelineBar.setPosition(currentPos);
                    pianoRoll.setPlaybackPositionMs(currentPos);
                } else {
                    // 从暂停处继续播放
                    startPlaybackAt(pianoRoll.getViewPositionMs());
                }
            }
            @Override public void onPauseClick() {
                if (playbackEngine != null) {
                    long currentPos = playbackEngine.getPositionMs();
                    playbackEngine.pause();
                    stopPlaybackPositionPolling();  // 立即停止轮询，避免误触发复位
                    timelineBar.setPlaying(false);
                    timelineBar.setPosition(currentPos);
                    pianoRoll.setPlaybackPositionMs(currentPos);
                }
            }
            @Override public void onRecordClick() {
                if (sessionState == SessionState.RECORDING) return;
                if (sessionState == SessionState.PLAYING) stopPlayback();
                if (currentSourceKind == SourceKind.FILE) {
                    Toast.makeText(MainActivity.this, "导入文件不支持录制", Toast.LENGTH_SHORT).show();
                    return;
                }
                // 定位后继续录制：已有缓存 + 非文件源 → 追加录制
                if (sessionState == SessionState.IDLE && cachedWavFile != null
                        && currentSourceKind != null && currentSourceKind != SourceKind.FILE) {
                    resumeRecordingAfterSeek();
                    return;
                }
                boolean hasMic = ContextCompat.checkSelfPermission(MainActivity.this,
                        Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
                if (hasMic) {
                    startMic();
                } else {
                    permLauncher.launch(new String[]{ Manifest.permission.RECORD_AUDIO });
                }
            }
            @Override public void onRecordPauseClick() {
                stopRecording();
                enterPlaybackMode();
                // 停止录制后停留在当前录制位置（末尾），不跳回开头
                long sessionDur = pianoRoll.getSessionDurationMs();
                pianoRoll.setPlaybackPositionMs(sessionDur);
                timelineBar.setPosition(sessionDur);
            }
        });

        openDoc = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                uri -> { if (uri != null) startFile(uri); });
        btnFile.setOnClickListener(v -> openDoc.launch(new String[]{"audio/*"}));

        // 权限请求 → 麦克风
        permLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                result -> {
                    Boolean mic = result.get(Manifest.permission.RECORD_AUDIO);
                    if (mic != null && mic) {
                        startMic();
                    } else {
                        Toast.makeText(this, "需要录音权限", Toast.LENGTH_SHORT).show();
                    }
                });
        btnMic.setOnClickListener(v -> {
            boolean hasMic = ContextCompat.checkSelfPermission(this,
                    Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            if (hasMic) {
                startMic();
            } else {
                permLauncher.launch(new String[]{
                        Manifest.permission.RECORD_AUDIO,
                        Manifest.permission.POST_NOTIFICATIONS});
            }
        });

        // 系统内录：先请求屏幕采集授权 → 选择显示模式 → 启动服务
        screenCaptureLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        showSystemRecordModeDialog(result.getResultCode(), result.getData());
                    } else {
                        Toast.makeText(this, "需要屏幕采集授权", Toast.LENGTH_SHORT).show();
                    }
                });
        btnSys.setOnClickListener(v -> {
            if (pipe != null) { pipe.stop(); pipe = null; }
            pianoRoll.clear();
            clipBuffer.clear();
            MediaProjectionManager mpm = (MediaProjectionManager)
                    getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            screenCaptureLauncher.launch(mpm.createScreenCaptureIntent());
        });
    }

    /** 文件导入：全量解码 → 写缓存 → onComplete 自动进入播放模式。 */
    private void startFile(Uri uri) {
        pianoRoll.clearWaveform();
        stopPlayback();
        stopService(new Intent(this, CaptureService.class));
        if (pipe != null) { pipe.stop(); pipe = null; }
        pianoRoll.clear();
        clipBuffer.clear();
        isRecording = true;
        sessionState = SessionState.RECORDING;
        currentSourceKind = SourceKind.FILE;
        setKeepScreenOn(true);  // v7.2 需求 3：导入文件（离线录制）期间亮屏
        timelineBar.setRecordEnabled(false);
        audioCache.beginCache("file");

        VoiceFilter vf = settings.isVoiceFilterOn()
                ? new VoiceFilter(settings.getLowCutHz(), settings.getHighCutHz(), 44100)
                : null;

        final FileDecodeSource rawSrc = new FileDecodeSource(this, uri);
        rawSrc.setOnComplete(() -> runOnUiThread(this::onFileDecodeComplete));
        // v7.2 需求 4：音频总时长已知 → 立即设置进度条总时长，分析期间进度条右侧显示音频时长
        rawSrc.setOnDurationKnown(ms -> runOnUiThread(() -> {
            timelineBar.setDuration(ms);
            timelineBar.setPosition(0);
        }));

        // 解码远超实时，用样本计数生成 0 起始时间戳
        // v7 修复：步长必须与 PitchPipeline dispatcher 的 hop 一致（512），
        // 否则事件时间戳会以 2x 真实音频时间推进，导致回放时曲线滞后音频 50%。
        final AtomicLong sampleCounter = new AtomicLong(0);
        final LongSupplier audioClock = () ->
                sampleCounter.getAndAdd(512) * 1000L / 44100;

        // 包装 FileDecodeSource：每帧先写缓存，再 VoiceFilter 过滤送管线
        final AudioSource wrapped = new AudioSource() {
            @Override
            public void start(Consumer<float[]> downstream) {
                rawSrc.start(frames -> {
                    if (audioCache != null) audioCache.writeFrames(frames);
                    if (vf != null) {
                        float[] out = new float[frames.length];
                        vf.process(frames, out);
                        downstream.accept(out);
                    } else {
                        downstream.accept(frames);
                    }
                });
            }
            @Override
            public void stop() { rawSrc.stop(); }
            @Override
            public SourceKind kind() { return rawSrc.kind(); }
        };

        // v7 平滑链减弱：移除 Median 和 Octave，仅保留轻度 OneEuro，保留更多细节
        // v6 原链：ConfidenceFilter → MinDuration → Median(window) → Octave → OneEuro
        // v7 新链：ConfidenceFilter(settings) → MinDuration → OneEuro(settings, 默认 0.5/0.02)
        List<PitchSmoother> chain = Arrays.asList(
                confidenceFilter,
                new MinDurationFilter(),
                new OneEuroPitchSmoother(settings.getOneEuroMinCutoff(), settings.getOneEuroBeta()));
        pipe = new PitchPipeline(
                wrapped,
                chain,
                new RegisterClassifier(),
                ev -> {
                    clipBuffer.append(ev);
                    runOnUiThread(() -> {
                        pianoRoll.onPitchEvent(ev);
                        tvStatus.setText(ev.toString());
                        // v7.2 需求 4：分析期间进度条同步推进（事件时间戳 = 已分析音频时间）
                        timelineBar.setPosition(ev.getTimeMs());
                    });
                },
                audioClock,
                buildDetector());
        pipe.start();
        timelineBar.setRecordMode(true);
        timelineBar.setPlaying(false);
        tvStatus.setText("正在分析音频...");
    }

    /** 文件全量解码完成：停管线、定稿缓存、进入播放模式。 */
    private void onFileDecodeComplete() {
        if (pipe != null) { pipe.stop(); pipe = null; }
        isRecording = false;
        sessionState = SessionState.IDLE;
        cachedWavFile = audioCache.finishCache();
        enterPlaybackMode();
    }

    /** 进入播放模式：构建引擎、归一化事件灌入卷帘（不立即播放）。 */
    private boolean enterPlaybackMode() {
        if (isRecording) stopRecording();
        if (cachedWavFile == null || !cachedWavFile.exists()) {
            cachedWavFile = audioCache.finishCache();
            if (cachedWavFile == null) {
                Toast.makeText(this, "无缓存音频可回放", Toast.LENGTH_SHORT).show();
                return false;
            }
        }
        List<PitchEvent> snap = clipBuffer.snapshot();
        final long firstTs = snap.isEmpty() ? 0 : snap.get(0).getTimeMs();
        pianoRoll.setPlaybackMode(true);
        // 归一化为 0 起始时间戳，直接批量灌入（绕过容量 256 的队列）
        // Fix-C: 使用 8 参构造器保留 register 字段（7 参版本硬编码 Register.NONE 导致曲线全青色）
        List<PitchEvent> normalized = new java.util.ArrayList<>(snap.size());
        for (PitchEvent ev : snap) {
            normalized.add(new PitchEvent(
                    ev.getTimeMs() - firstTs, ev.getFrequency(), ev.getMidi(),
                    ev.getNoteName(), ev.getCents(), ev.getProbability(), ev.isVoiced(),
                    ev.getRegister()));
        }
        pianoRoll.setEventsDirectly(normalized);
        pianoRoll.setWaveform(cachedWavFile);
        playbackEngine = new PlaybackEngine(cachedWavFile, snap, ev ->
                runOnUiThread(() -> {
                    // v7：setHighlightMidi 保持实时（键盘高亮需与音频同步），
                    // tvStatus.setText 节流到 50ms（~20Hz），避免 86Hz 文本测量拖累 UI 线程
                    pianoRoll.setHighlightMidi(ev.isVoiced() ? ev.getMidi() : -1);
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastStatusTextMs >= 50) {
                        lastStatusTextMs = now;
                        tvStatus.setText(ev.toString());
                    }
                }));
        // 同步音频总时长给卷帘，用于播放模式拖动边界钳制（不能拖过缓存末尾）
        pianoRoll.setDurationMs(playbackEngine.getDurationMs());
        // 120fps：设置位置提供者，渲染线程每帧直接从 PlaybackEngine 拉取最新播放位置，
        // 不依赖主线程 8ms 轮询，确保曲线/钢琴键以 vsync 帧率更新
        pianoRoll.setPositionProvider(playbackEngine::getPositionMs);
        sessionState = SessionState.PLAYING;
        timelineBar.setRecordMode(false);
        timelineBar.setPlaying(false);
        timelineBar.setDuration(playbackEngine.getDurationMs());
        return true;
    }

    /** 启动麦克风前台服务。 */
    private void startMic() {
        pianoRoll.clearWaveform();
        if (sessionState == SessionState.PLAYING) stopPlayback();
        if (pipe != null) { pipe.stop(); pipe = null; }
        pianoRoll.clear();
        clipBuffer.clear();
        isRecording = true;
        sessionState = SessionState.RECORDING;
        currentSourceKind = SourceKind.MICROPHONE;
        setKeepScreenOn(true);  // v7.2 需求 3：录制期间亮屏
        timelineBar.setRecording(true);
        timelineBar.setRecordEnabled(true);

        // 开始音频缓存
        audioCache.beginCache("mic");
        CaptureService.audioCache = audioCache;
        CaptureService.voiceFilterConfig = new CaptureService.VoiceFilterConfig(
                settings.isVoiceFilterOn(), settings.getLowCutHz(), settings.getHighCutHz());
        CaptureService.confidenceThreshold = settings.getCrepeConfidenceThreshold();

        // 设置 sink 供 CaptureService 使用
        CaptureService.sink = createPitchSink();
        CaptureService.start(this, SourceKind.MICROPHONE);
        timelineBar.setRecordMode(true);
        timelineBar.setPlaying(false);
    }

    /** 系统录制授权成功后，让用户选择留在应用或悬浮窗模式。 */
    private void showSystemRecordModeDialog(int resultCode, Intent data) {
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.dialog_select_mode_title)
                .setItems(new CharSequence[]{
                        getString(R.string.dialog_stay_in_app),
                        getString(R.string.dialog_floating_window)
                }, (dialog, which) -> {
                    if (which == 0) {
                        floatingMode = false;
                        startSystem(resultCode, data);
                    } else {
                        if (android.provider.Settings.canDrawOverlays(this)) {
                            floatingMode = true;
                            startSystem(resultCode, data);
                            startService(new Intent(this, com.echovale.service.FloatingPitchService.class));
                        } else {
                            Toast.makeText(this, R.string.floating_permission_hint, Toast.LENGTH_LONG).show();
                            Intent permIntent = new Intent(
                                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    android.net.Uri.parse("package:" + getPackageName()));
                            startActivity(permIntent);
                        }
                    }
                })
                .show();
    }

    /** 启动系统内录前台服务（C5 时序：用户已授权 → 服务内 getMediaProjection）。 */
    private void startSystem(int resultCode, Intent data) {
        pianoRoll.clearWaveform();
        if (sessionState == SessionState.PLAYING) stopPlayback();
        if (pipe != null) { pipe.stop(); pipe = null; }
        pianoRoll.clear();
        clipBuffer.clear();
        isRecording = true;
        sessionState = SessionState.RECORDING;
        currentSourceKind = SourceKind.SYSTEM;
        savedResultCode = resultCode;
        savedData = data;
        setKeepScreenOn(true);  // v7.2 需求 3：录制期间亮屏
        timelineBar.setRecording(true);
        timelineBar.setRecordEnabled(true);

        // 开始音频缓存
        audioCache.beginCache("sys");
        CaptureService.audioCache = audioCache;
        CaptureService.voiceFilterConfig = new CaptureService.VoiceFilterConfig(
                settings.isVoiceFilterOn(), settings.getLowCutHz(), settings.getHighCutHz());
        CaptureService.confidenceThreshold = settings.getCrepeConfidenceThreshold();

        // 设置 sink 供 CaptureService 使用
        CaptureService.sink = createPitchSink();
        CaptureService.start(this, SourceKind.SYSTEM, resultCode, data);
        timelineBar.setRecordMode(true);
        timelineBar.setPlaying(false);
    }

    /** 创建 PitchEvent sink：推给卷帘 + ClipBuffer + 状态条。 */
    private java.util.function.Consumer<PitchEvent> createPitchSink() {
        return ev -> runOnUiThread(() -> {
            pianoRoll.onPitchEvent(ev);
            clipBuffer.append(ev);
            tvStatus.setText(ev.toString());
            // 悬浮窗模式：转发音高事件给悬浮窗实时刷新
            if (floatingMode) {
                com.echovale.service.FloatingPitchService.updatePitch(ev);
            }
            // 更新时间轴位置
            if (isRecording) {
                timelineBar.setDuration(pianoRoll.getSessionDurationMs());
                timelineBar.setPosition(pianoRoll.getSessionDurationMs());
            }
        });
    }

    /** 开始回放（从播放头当前位置）。 */
    private void startPlayback() {
        startPlaybackAt(pianoRoll.getViewPositionMs());
    }

    /** 从指定位置（0 起始 ms）开始播放。 */
    private void startPlaybackAt(long seekMs) {
        if (sessionState == SessionState.RECORDING) stopRecording();
        if (playbackEngine == null && !enterPlaybackMode()) return;
        pianoRoll.resetScrollX();
        // 自然结束回调：复位到起点，停止轮询，UI 恢复"暂停"状态
        playbackEngine.setCompletionCallback(success -> runOnUiThread(() -> {
            if (sessionState != SessionState.PLAYING) return;  // 状态已切走则忽略
            stopPlaybackPositionPolling();
            // Fix-D: 必须调用 seekTo(0) 重置引擎位置，否则 getPositionMs() 持续返回末尾值，
            // 导致 positionProvider 每帧覆盖 playbackPositionMs=0，曲线卡在末尾看似"消失"
            playbackEngine.seekTo(0);
            timelineBar.setPlaying(false);
            timelineBar.setPosition(0);
            pianoRoll.setPlaybackPositionMs(0);
            pianoRoll.resetScrollX();
            pianoRoll.setHighlightMidi(-1);
            tvStatus.setText("播放结束，点击播放按钮可重新开始");
            // 保留 sessionState = PLAYING 以便用户可重新点播放
        }));
        playbackEngine.play(seekMs);
        sessionState = SessionState.PLAYING;
        setKeepScreenOn(true);  // v7.2 需求 3：播放期间亮屏
        pianoRoll.setPlaybackPositionMs(seekMs);
        timelineBar.setPlaying(true);
        startPlaybackPositionPolling();
    }

    /** 16ms 轮询播放位置 → 同步时间轴进度条；同时兜底检测播放结束。
     *  v7：8ms→16ms（60Hz 足够进度条刷新，减少 UI 线程 invalidate 负载）。
     *  PianoRollView 已通过 positionProvider 每帧拉取位置（120fps），不依赖此轮询。 */
    private void startPlaybackPositionPolling() {
        stopPlaybackPositionPolling();
        playbackPollRunnable = new Runnable() {
            @Override
            public void run() {
                if (sessionState != SessionState.PLAYING) {
                    return;  // 不再轮询
                }
                if (playbackEngine != null && playbackEngine.isPlaying()) {
                    long pos = playbackEngine.getPositionMs();
                    // PianoRollView 已通过 positionProvider 每帧拉取位置（120fps），
                    // 此处仅同步时间轴进度条
                    timelineBar.setPosition(pos);
                    playbackHandler.postDelayed(this, 16);
                } else if (playbackEngine != null) {
                    // 兜底：completion callback 失效时，靠 isPlaying() 检测自然结束
                    // 仅当播放位置已到末尾才视为自然结束（避免暂停时误触发复位）
                    long pos = playbackEngine.getPositionMs();
                    long dur = playbackEngine.getDurationMs();
                    if (pos >= dur - 50) {
                        stopPlaybackPositionPolling();
                        // Fix-D: 同步重置引擎位置（与 completion callback 一致）
                        playbackEngine.seekTo(0);
                        timelineBar.setPlaying(false);
                        timelineBar.setPosition(0);
                        pianoRoll.setPlaybackPositionMs(0);
                        pianoRoll.resetScrollX();
                        pianoRoll.setHighlightMidi(-1);
                        tvStatus.setText("播放结束，点击播放按钮可重新开始");
                    }
                    // 否则：暂停状态，不复位，保留当前位置
                }
            }
        };
        playbackHandler.postDelayed(playbackPollRunnable, 16);
    }

    private void stopPlaybackPositionPolling() {
        if (playbackPollRunnable != null) {
            playbackHandler.removeCallbacks(playbackPollRunnable);
            playbackPollRunnable = null;
        }
    }

    /** 停止回放。 */
    private void stopPlayback() {
        stopPlaybackPositionPolling();
        sessionState = SessionState.IDLE;
        if (playbackEngine != null) {
            playbackEngine.stop();
            playbackEngine = null;
        }
        // 清除位置提供者引用，避免渲染线程持有已释放的 PlaybackEngine 引用
        pianoRoll.setPositionProvider(null);
        pianoRoll.setPlaybackMode(false);
        timelineBar.setPlaying(false);
        setKeepScreenOn(false);  // v7.2 需求 3：停止播放后恢复息屏
    }

    /** 停止录制，完成缓存。 */
    private void stopRecording() {
        // 悬浮窗模式：停止录制时同步关闭悬浮窗
        if (floatingMode) {
            stopService(new Intent(this, com.echovale.service.FloatingPitchService.class));
            floatingMode = false;
        }
        isRecording = false;
        sessionState = SessionState.IDLE;
        timelineBar.setRecording(false);
        if (pipe != null) { pipe.stop(); pipe = null; }
        stopService(new Intent(this, CaptureService.class));
        cachedWavFile = audioCache.finishCache();
        CaptureService.startTimeOffsetMs = 0;
        timelineBar.setRecordMode(false);
    }

    /** 定位后继续录制：截断 ClipBuffer + 追加缓存 + 偏移时间戳。 */
    private void resumeRecordingAfterSeek() {
        long resumePosMs = pianoRoll.getViewPositionMs();
        clipBuffer.truncateAfter(resumePosMs);
        audioCache.resumeCache(cachedWavFile);
        CaptureService.startTimeOffsetMs = resumePosMs;
        if (pipe != null) { pipe.stop(); pipe = null; }
        isRecording = true;
        sessionState = SessionState.RECORDING;
        timelineBar.setRecording(true);
        timelineBar.setRecordEnabled(true);
        CaptureService.audioCache = audioCache;
        CaptureService.voiceFilterConfig = new CaptureService.VoiceFilterConfig(
                settings.isVoiceFilterOn(), settings.getLowCutHz(), settings.getHighCutHz());
        CaptureService.confidenceThreshold = settings.getCrepeConfidenceThreshold();
        CaptureService.sink = createPitchSink();
        setKeepScreenOn(true);  // v7.2 需求 3：续录期间亮屏
        if (currentSourceKind == SourceKind.MICROPHONE) {
            CaptureService.start(this, SourceKind.MICROPHONE);
        } else if (currentSourceKind == SourceKind.SYSTEM) {
            CaptureService.start(this, SourceKind.SYSTEM, savedResultCode, savedData);
        }
        timelineBar.setRecordMode(true);
        timelineBar.setPlaying(false);
    }

    /** 创建 CREPE 检测器；模型加载失败时返回 null 以回退 YIN 路径（Task 9 装配）。 */
    private PitchDetector buildDetector() {
        crepePitchDetector = new CrepePitchDetector(this);
        if (crepePitchDetector.isFallback()) {
            Log.w("MainActivity", "CREPE 模型不可用，回退 YIN 路径");
            return null;
        }
        return crepePitchDetector;
    }

    /** 应用设置到 PianoRollView。 */
    private void applySettingsToPianoRoll() {
        if (pianoRoll == null || settings == null) return;
        pianoRoll.setRange(settings.getMidiLo(), settings.getMidiHi());
        pianoRoll.setScrollSpeed(settings.getScrollSpeed());
        pianoRoll.setScale(settings.getScale());
        pianoRoll.setFreezeDelayMs(settings.getFreezeDelayMs());
        pianoRoll.setRegisterDisplayEnabled(settings.getRegisterDisplayEnabled());
        // v7.2 需求 7：应用可调显示参数
        pianoRoll.setWaveformHeightRatio(settings.getWaveformHeightRatio());
        pianoRoll.setPlayheadPositionRatio(settings.getPlayheadPositionRatio());
        pianoRoll.setCurveStrokeWidth(settings.getCurveStrokeWidth());
    }

    /** v7.2 需求 3：录制/播放时保持屏幕常亮，停止后恢复系统默认息屏策略。 */
    private void setKeepScreenOn(boolean on) {
        if (on) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopPlayback();
        setKeepScreenOn(false);  // v7.2 需求 3：销毁时清除亮屏标志
        if (pipe != null) pipe.stop();
        // 安全兜底：pipe.stop() 已会关闭检测器，此处防止未启动管线时泄漏
        if (crepePitchDetector != null) {
            crepePitchDetector.close();
            crepePitchDetector = null;
        }
        stopService(new Intent(this, CaptureService.class));
        audioCache.clear();
        if (pianoSynth != null) pianoSynth.release();
    }
}
