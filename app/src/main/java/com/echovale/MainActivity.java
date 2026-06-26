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
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.echovale.audio.AudioCacheManager;
import com.echovale.audio.FileDecodeSource;
import com.echovale.audio.PlaybackEngine;
import com.echovale.dsp.filter.VoiceFilter;
import com.echovale.dsp.pipeline.PitchPipeline;
import com.echovale.dsp.queue.ClipBuffer;
import com.echovale.dsp.register.NoOpClassifier;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.smooth.MedianPitchSmoother;
import com.echovale.dsp.smooth.OctaveConsistencyFilter;
import com.echovale.dsp.smooth.OneEuroPitchSmoother;
import com.echovale.dsp.source.AudioSource;
import com.echovale.dsp.source.SourceKind;
import com.echovale.service.CaptureService;
import com.echovale.settings.AppSettings;
import com.echovale.ui.PianoRollView;
import com.echovale.ui.SettingsSheet;
import com.echovale.ui.TimelineBar;

import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 主界面入口（v2）：三种音频源 → VoiceFilter → PitchPipeline → 曲线卷帘 + 回放。
 */
public class MainActivity extends AppCompatActivity {

    private PitchPipeline pipe;
    private TextView tvStatus;
    private PianoRollView pianoRoll;
    private TimelineBar timelineBar;
    private final ClipBuffer clipBuffer = new ClipBuffer();
    private AppSettings settings;
    private AudioCacheManager audioCache;
    private PlaybackEngine playbackEngine;
    private File cachedWavFile;
    private ActivityResultLauncher<String[]> openDoc;
    private ActivityResultLauncher<String[]> permLauncher;
    private ActivityResultLauncher<Intent> screenCaptureLauncher;
    private boolean isRecording = false;
    private final Handler playbackHandler = new Handler(Looper.getMainLooper());
    private Runnable playbackPollRunnable;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvStatus = findViewById(R.id.tvStatus);
        pianoRoll = findViewById(R.id.pianoRoll);
        timelineBar = findViewById(R.id.timelineBar);
        Button btnFile = findViewById(R.id.btnFile);
        Button btnMic = findViewById(R.id.btnMic);
        Button btnSys = findViewById(R.id.btnSys);
        Button btnSettings = findViewById(R.id.btnSettings);

        // 初始化设置 + 音频缓存
        settings = new AppSettings(this);
        audioCache = new AudioCacheManager(this);
        applySettingsToPianoRoll();

        // 设置变更回调
        settings.setListener(new AppSettings.Listener() {
            @Override public void onRangeChanged() { applySettingsToPianoRoll(); }
            @Override public void onFilterChanged() { /* 下次录制生效 */ }
            @Override public void onSmoothingChanged() { /* 下次录制生效 */ }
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
                startPlaybackAt(pianoRoll.getViewPositionMs());
            }
            @Override public void onPauseClick() {
                if (playbackEngine != null) playbackEngine.pause();
                timelineBar.setPlaying(false);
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

        // 系统内录：先请求屏幕采集授权 → 启动服务
        screenCaptureLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        startSystem(result.getResultCode(), result.getData());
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
        stopPlayback();
        stopService(new Intent(this, CaptureService.class));
        if (pipe != null) { pipe.stop(); pipe = null; }
        pianoRoll.clear();
        clipBuffer.clear();
        isRecording = true;
        audioCache.beginCache("file");

        VoiceFilter vf = settings.isVoiceFilterOn()
                ? new VoiceFilter(settings.getLowCutHz(), settings.getHighCutHz(), 44100)
                : null;

        final FileDecodeSource rawSrc = new FileDecodeSource(this, uri);
        rawSrc.setOnComplete(() -> runOnUiThread(this::onFileDecodeComplete));

        // 解码远超实时，用样本计数生成 0 起始时间戳
        final AtomicLong sampleCounter = new AtomicLong(0);
        final LongSupplier audioClock = () ->
                sampleCounter.getAndAdd(1024) * 1000L / 44100;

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

        pipe = new PitchPipeline(
                wrapped,
                new NoOpClassifier(),
                ev -> runOnUiThread(() -> {
                    pianoRoll.onPitchEvent(ev);
                    clipBuffer.append(ev);
                    tvStatus.setText(ev.toString());
                }),
                audioClock,
                new MedianPitchSmoother(settings.getProbThreshold(), settings.getMedianWindow()),
                new OctaveConsistencyFilter(),
                new OneEuroPitchSmoother(settings.getOneEuroMinCutoff(), settings.getOneEuroBeta()));
        pipe.start();
        timelineBar.setRecordMode(true);
        timelineBar.setPlaying(false);
        tvStatus.setText("正在分析音频...");
    }

    /** 文件全量解码完成：停管线、定稿缓存、进入播放模式。 */
    private void onFileDecodeComplete() {
        if (pipe != null) { pipe.stop(); pipe = null; }
        isRecording = false;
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
        pianoRoll.clear();
        // 归一化为 0 起始时间戳（Hybrid 模型）
        for (PitchEvent ev : snap) {
            pianoRoll.onPitchEvent(new PitchEvent(
                    ev.getTimeMs() - firstTs, ev.getFrequency(), ev.getMidi(),
                    ev.getNoteName(), ev.getCents(), ev.getProbability(), ev.isVoiced()));
        }
        playbackEngine = new PlaybackEngine(cachedWavFile, snap, ev ->
                runOnUiThread(() -> {
                    tvStatus.setText(ev.toString());
                    pianoRoll.setHighlightMidi(ev.isVoiced() ? ev.getMidi() : -1);
                }));
        timelineBar.setRecordMode(false);
        timelineBar.setPlaying(false);
        timelineBar.setDuration(playbackEngine.getDurationMs());
        return true;
    }

    /** 启动麦克风前台服务。 */
    private void startMic() {
        stopPlayback();
        if (pipe != null) { pipe.stop(); pipe = null; }
        pianoRoll.clear();
        clipBuffer.clear();
        isRecording = true;

        // 开始音频缓存
        audioCache.beginCache("mic");
        CaptureService.audioCache = audioCache;
        CaptureService.voiceFilterConfig = new CaptureService.VoiceFilterConfig(
                settings.isVoiceFilterOn(), settings.getLowCutHz(), settings.getHighCutHz());

        // 设置 sink 供 CaptureService 使用
        CaptureService.sink = createPitchSink();
        CaptureService.start(this, SourceKind.MICROPHONE);
        timelineBar.setRecordMode(true);
        timelineBar.setPlaying(false);
    }

    /** 启动系统内录前台服务（C5 时序：用户已授权 → 服务内 getMediaProjection）。 */
    private void startSystem(int resultCode, Intent data) {
        stopPlayback();
        if (pipe != null) { pipe.stop(); pipe = null; }
        pianoRoll.clear();
        clipBuffer.clear();
        isRecording = true;

        // 开始音频缓存
        audioCache.beginCache("sys");
        CaptureService.audioCache = audioCache;
        CaptureService.voiceFilterConfig = new CaptureService.VoiceFilterConfig(
                settings.isVoiceFilterOn(), settings.getLowCutHz(), settings.getHighCutHz());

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
        if (playbackEngine == null && !enterPlaybackMode()) return;
        pianoRoll.resetScrollX();
        playbackEngine.play(seekMs);
        pianoRoll.setPlaybackPositionMs(seekMs);
        timelineBar.setPlaying(true);
        startPlaybackPositionPolling();
    }

    /** 50ms 轮询播放位置 → 同步卷帘播放头与时间轴。 */
    private void startPlaybackPositionPolling() {
        stopPlaybackPositionPolling();
        playbackPollRunnable = new Runnable() {
            @Override
            public void run() {
                if (playbackEngine != null && playbackEngine.isPlaying()) {
                    long pos = playbackEngine.getPositionMs();
                    pianoRoll.setPlaybackPositionMs(pos);
                    timelineBar.setPosition(pos);
                }
                playbackHandler.postDelayed(this, 50);
            }
        };
        playbackHandler.postDelayed(playbackPollRunnable, 50);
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
        if (playbackEngine != null) {
            playbackEngine.stop();
            playbackEngine = null;
        }
        pianoRoll.setPlaybackMode(false);
        timelineBar.setPlaying(false);
    }

    /** 停止录制，完成缓存。 */
    private void stopRecording() {
        isRecording = false;
        if (pipe != null) { pipe.stop(); pipe = null; }
        stopService(new Intent(this, CaptureService.class));
        cachedWavFile = audioCache.finishCache();
        timelineBar.setRecordMode(false);
    }

    /** 应用设置到 PianoRollView。 */
    private void applySettingsToPianoRoll() {
        if (pianoRoll == null || settings == null) return;
        pianoRoll.setRange(settings.getMidiLo(), settings.getMidiHi());
        pianoRoll.setScrollSpeed(settings.getScrollSpeed());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopPlayback();
        if (pipe != null) pipe.stop();
        stopService(new Intent(this, CaptureService.class));
        audioCache.clear();
    }
}
