package com.echovale;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.echovale.audio.FileDecodeSource;
import com.echovale.dsp.pipeline.PitchPipeline;
import com.echovale.dsp.queue.ClipBuffer;
import com.echovale.dsp.register.NoOpClassifier;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.smooth.MedianPitchSmoother;
import com.echovale.dsp.smooth.OctaveConsistencyFilter;
import com.echovale.dsp.smooth.OneEuroPitchSmoother;
import com.echovale.dsp.source.SourceKind;
import com.echovale.service.CaptureService;
import com.echovale.ui.PianoRollView;

/**
 * 主界面入口：文件源 / 麦克风 → PitchPipeline → 钢琴卷帘 + 状态条（Stage 4）。
 */
public class MainActivity extends AppCompatActivity {

    private PitchPipeline pipe;
    private TextView tvStatus;
    private PianoRollView pianoRoll;
    private final ClipBuffer clipBuffer = new ClipBuffer();
    private ActivityResultLauncher<String[]> openDoc;
    private ActivityResultLauncher<String[]> permLauncher;
    private ActivityResultLauncher<Intent> screenCaptureLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvStatus = findViewById(R.id.tvStatus);
        pianoRoll = findViewById(R.id.pianoRoll);
        Button btnFile = findViewById(R.id.btnFile);
        Button btnMic = findViewById(R.id.btnMic);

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
        Button btnSys = findViewById(R.id.btnSys);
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

    /** 构造 FileDecodeSource + PitchPipeline，sink 同时推给卷帘和状态条。 */
    private void startFile(Uri uri) {
        // 切到文件源：停止前台服务
        stopService(new Intent(this, CaptureService.class));
        if (pipe != null) pipe.stop();
        pianoRoll.clear();
        clipBuffer.clear();
        FileDecodeSource src = new FileDecodeSource(this, uri);
        pipe = new PitchPipeline(
                src,
                new NoOpClassifier(),
                ev -> runOnUiThread(() -> {
                    pianoRoll.onPitchEvent(ev);
                    clipBuffer.append(ev);
                    tvStatus.setText(ev.toString());
                }),
                SystemClock::elapsedRealtime,
                new MedianPitchSmoother(0.9, 5),
                new OctaveConsistencyFilter(),
                new OneEuroPitchSmoother(1.0, 0.05));
        pipe.start();
    }

    /** 启动麦克风前台服务。 */
    private void startMic() {
        // 切到麦克风：停止文件管线
        if (pipe != null) { pipe.stop(); pipe = null; }
        pianoRoll.clear();
        clipBuffer.clear();
        // 设置 sink 供 CaptureService 使用
        CaptureService.sink = ev -> runOnUiThread(() -> {
            pianoRoll.onPitchEvent(ev);
            clipBuffer.append(ev);
            tvStatus.setText(ev.toString());
        });
        CaptureService.start(this, SourceKind.MICROPHONE);
    }

    /** 启动系统内录前台服务（C5 时序：用户已授权 → 服务内 getMediaProjection）。 */
    private void startSystem(int resultCode, Intent data) {
        // 设置 sink 供 CaptureService 使用
        CaptureService.sink = ev -> runOnUiThread(() -> {
            pianoRoll.onPitchEvent(ev);
            clipBuffer.append(ev);
            tvStatus.setText(ev.toString());
        });
        CaptureService.start(this, SourceKind.SYSTEM, resultCode, data);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (pipe != null) pipe.stop();
        stopService(new Intent(this, CaptureService.class));
    }
}
