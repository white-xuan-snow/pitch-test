package com.echovale.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import com.echovale.MainActivity;
import com.echovale.R;
import com.echovale.audio.AudioCacheManager;
import com.echovale.audio.MicrophoneSource;
import com.echovale.audio.SystemAudioSource;
import com.echovale.dsp.CrepePitchDetector;
import com.echovale.dsp.PitchDetector;
import com.echovale.dsp.filter.VoiceFilter;
import com.echovale.dsp.pipeline.PitchPipeline;
import com.echovale.dsp.register.RegisterClassifier;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.smooth.ConfidenceFilter;
import com.echovale.dsp.smooth.MedianPitchSmoother;
import com.echovale.dsp.smooth.MinDurationFilter;
import com.echovale.dsp.smooth.OctaveConsistencyFilter;
import com.echovale.dsp.smooth.OneEuroPitchSmoother;
import com.echovale.dsp.smooth.PitchSmoother;
import com.echovale.dsp.source.AudioSource;
import com.echovale.dsp.source.SourceKind;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * 采集前台服务（Android 14 C1/C2）。
 * 管理 AudioSource（麦克风/系统内录）+ PitchPipeline 生命周期。
 * 文件源不经过此服务。
 */
public class CaptureService extends Service {

    private static final String TAG = "CaptureService";
    private static final String EXTRA_KIND = "source_kind";
    private static final String EXTRA_RESULT_CODE = "result_code";
    private static final String EXTRA_RESULT_DATA = "result_data";
    private static final int NOTIF_ID = 1001;
    private static final String CHANNEL_ID = "pitch_capture";

    /** Activity 设置的 sink，service 的 PitchPipeline 把事件推到这里。 */
    public static volatile Consumer<PitchEvent> sink;

    /** Activity 设置的音频缓存管理器（v2：录制时落盘）。 */
    public static volatile AudioCacheManager audioCache;

    /** Activity 设置的人声过滤配置。 */
    public static volatile VoiceFilterConfig voiceFilterConfig;

    /** Activity 设置的 CREPE 置信度门限（v6 Task 10/13），默认 0.4。 */
    public static volatile float confidenceThreshold = 0.4f;

    /** 时间偏移 ms：定位后继续录制时，使新事件时间戳从截断点开始累加。 */
    public static volatile long startTimeOffsetMs = 0;

    /** 人声过滤配置值对象。 */
    public static class VoiceFilterConfig {
        public final boolean enabled;
        public final float lowCut;
        public final float highCut;
        public VoiceFilterConfig(boolean enabled, float lowCut, float highCut) {
            this.enabled = enabled;
            this.lowCut = lowCut;
            this.highCut = highCut;
        }
    }

    private PitchPipeline pipe;
    private AudioSource source;
    private MediaProjection mediaProjection;
    private Intent pendingIntent; // 保存 onStartCommand 的 intent

    /** 便捷启动方法（麦克风）。 */
    public static void start(Context ctx, SourceKind kind) {
        Intent intent = new Intent(ctx, CaptureService.class);
        intent.putExtra(EXTRA_KIND, kind.name());
        ctx.startForegroundService(intent);
    }

    /** 便捷启动方法（系统内录，需传 MediaProjection 授权结果）。 */
    public static void start(Context ctx, SourceKind kind, int resultCode, Intent data) {
        Intent intent = new Intent(ctx, CaptureService.class);
        intent.putExtra(EXTRA_KIND, kind.name());
        intent.putExtra(EXTRA_RESULT_CODE, resultCode);
        intent.putExtra(EXTRA_RESULT_DATA, data);
        ctx.startForegroundService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        SourceKind kind = SourceKind.MICROPHONE;
        if (intent != null && intent.hasExtra(EXTRA_KIND)) {
            kind = SourceKind.valueOf(intent.getStringExtra(EXTRA_KIND));
        }

        // C1: 首行立即 startForeground（5s 内）
        int fgsType = (kind == SourceKind.SYSTEM)
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                : ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        startForeground(NOTIF_ID, buildNotification(), fgsType);

        // 如果源类型变了，重启管线（D17）
        SourceKind currentKind = (source != null) ? source.kind() : null;
        if (currentKind != kind) {
            stopPipeline();
            startPipeline(kind, intent);
        }

        return START_STICKY;
    }

    private void startPipeline(SourceKind kind, Intent intent) {
        if (kind == SourceKind.MICROPHONE) {
            source = new MicrophoneSource();
        } else if (kind == SourceKind.SYSTEM) {
            // C5: getMediaProjection 必须在 startForeground(MEDIA_PROJECTION) 之后
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
            Intent data = intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent.class);
            if (resultCode == 0 || data == null) {
                Log.e(TAG, "缺少 MediaProjection 授权数据");
                return;
            }
            MediaProjectionManager mpm = (MediaProjectionManager)
                    getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            // C3: 每会话全新实例，不缓存
            mediaProjection = mpm.getMediaProjection(resultCode, data);
            if (mediaProjection == null) {
                Log.e(TAG, "getMediaProjection 返回 null");
                return;
            }
            // C4: 必须注册 Callback（含 onStop 释放）
            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    Log.i(TAG, "MediaProjection onStop");
                    stopPipeline();
                    stopSelf();
                }
            }, null);
            source = new SystemAudioSource(mediaProjection);
        } else {
            Log.w(TAG, "文件源不经过此服务");
            return;
        }

        Consumer<PitchEvent> s = sink;
        if (s == null) {
            Log.e(TAG, "sink 未设置，无法启动管线");
            return;
        }

        // v2: 用 VoiceFilter 包装 AudioSource（过滤后人声才送 YIN）
        final VoiceFilter vf;
        VoiceFilterConfig vfc = voiceFilterConfig;
        if (vfc != null && vfc.enabled) {
            vf = new VoiceFilter(vfc.lowCut, vfc.highCut, 44100);
        } else {
            vf = null;
        }
        final AudioCacheManager cache = audioCache;
        final AudioSource rawSource = source;
        final AudioSource filteredSource = new AudioSource() {
            @Override
            public void start(Consumer<float[]> downstream) {
                rawSource.start(frames -> {
                    // 缓存原始音频（未过滤）
                    if (cache != null) cache.writeFrames(frames);
                    // 过滤后送 YIN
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
            public void stop() { rawSource.stop(); }
            @Override
            public SourceKind kind() { return rawSource.kind(); }
        };

        final long startTimeMs = SystemClock.elapsedRealtime();
        // v6 Task 10.3 平滑链顺序：ConfidenceFilter → MinDurationFilter → Median → Octave → OneEuro
        float cThreshold = confidenceThreshold;
        List<PitchSmoother> chain = Arrays.asList(
                new ConfidenceFilter(cThreshold),
                new MinDurationFilter(),
                new MedianPitchSmoother(0.0, 5),
                new OctaveConsistencyFilter(),
                new OneEuroPitchSmoother(1.0, 0.05));
        // v6 Task 10：注入 CREPE 检测器；模型不可用时回退 YIN（det=null）
        CrepePitchDetector crepe = new CrepePitchDetector(this);
        PitchDetector det;
        if (crepe.isFallback()) {
            crepe.close();
            det = null;
        } else {
            det = crepe;
        }
        pipe = new PitchPipeline(
                filteredSource,
                chain,
                new RegisterClassifier(),
                s,
                () -> SystemClock.elapsedRealtime() - startTimeMs + startTimeOffsetMs,
                det);
        pipe.start();
        Log.i(TAG, "管线启动: " + kind);
    }

    private void stopPipeline() {
        if (pipe != null) {
            pipe.stop();
            pipe = null;
        }
        source = null;
        if (mediaProjection != null) {
            try { mediaProjection.stop(); } catch (Exception ignored) { }
            mediaProjection = null;
        }
    }

    @Override
    public void onDestroy() {
        stopPipeline();
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---- 通知 ----

    private void createChannel() {
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel),
                NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(getString(R.string.notif_title_mic))
                .setContentText(getString(R.string.notif_text_mic))
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
