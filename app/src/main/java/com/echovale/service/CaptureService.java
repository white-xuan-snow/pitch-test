package com.echovale.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import com.echovale.MainActivity;
import com.echovale.R;
import com.echovale.audio.MicrophoneSource;
import com.echovale.dsp.pipeline.PitchPipeline;
import com.echovale.dsp.register.NoOpClassifier;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.smooth.MedianPitchSmoother;
import com.echovale.dsp.smooth.OctaveConsistencyFilter;
import com.echovale.dsp.smooth.OneEuroPitchSmoother;
import com.echovale.dsp.source.AudioSource;
import com.echovale.dsp.source.SourceKind;

import java.util.function.Consumer;

/**
 * 采集前台服务（Android 14 C1/C2）。
 * 管理 AudioSource（麦克风/系统内录）+ PitchPipeline 生命周期。
 * 文件源不经过此服务。
 */
public class CaptureService extends Service {

    private static final String TAG = "CaptureService";
    private static final String EXTRA_KIND = "source_kind";
    private static final int NOTIF_ID = 1001;
    private static final String CHANNEL_ID = "pitch_capture";

    /** Activity 设置的 sink，service 的 PitchPipeline 把事件推到这里。 */
    public static volatile Consumer<PitchEvent> sink;

    private PitchPipeline pipe;
    private AudioSource source;

    /** 便捷启动方法。 */
    public static void start(Context ctx, SourceKind kind) {
        Intent intent = new Intent(ctx, CaptureService.class);
        intent.putExtra(EXTRA_KIND, kind.name());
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
            startPipeline(kind);
        }

        return START_STICKY;
    }

    private void startPipeline(SourceKind kind) {
        if (kind == SourceKind.MICROPHONE) {
            source = new MicrophoneSource();
        } else if (kind == SourceKind.SYSTEM) {
            // Stage 5: SystemAudioSource
            Log.w(TAG, "系统内录源尚未实现（Stage 5）");
            return;
        } else {
            Log.w(TAG, "文件源不经过此服务");
            return;
        }

        Consumer<PitchEvent> s = sink;
        if (s == null) {
            Log.e(TAG, "sink 未设置，无法启动管线");
            return;
        }

        pipe = new PitchPipeline(
                source,
                new NoOpClassifier(),
                s,
                SystemClock::elapsedRealtime,
                new MedianPitchSmoother(0.9, 5),
                new OctaveConsistencyFilter(),
                new OneEuroPitchSmoother(1.0, 0.05));
        pipe.start();
        Log.i(TAG, "管线启动: " + kind);
    }

    private void stopPipeline() {
        if (pipe != null) {
            pipe.stop();
            pipe = null;
        }
        source = null;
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
