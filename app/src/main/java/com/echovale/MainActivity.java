package com.echovale;

import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.echovale.audio.FileDecodeSource;
import com.echovale.dsp.pipeline.PitchPipeline;
import com.echovale.dsp.register.NoOpClassifier;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.smooth.MedianPitchSmoother;
import com.echovale.dsp.smooth.OctaveConsistencyFilter;
import com.echovale.dsp.smooth.OneEuroPitchSmoother;
import com.echovale.ui.PianoRollView;

/**
 * 主界面入口：文件源 → PitchPipeline → 钢琴卷帘 + 状态条（Stage 3）。
 */
public class MainActivity extends AppCompatActivity {

    private PitchPipeline pipe;
    private TextView tvStatus;
    private PianoRollView pianoRoll;
    private ActivityResultLauncher<String[]> openDoc;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvStatus = findViewById(R.id.tvStatus);
        pianoRoll = findViewById(R.id.pianoRoll);
        Button btnFile = findViewById(R.id.btnFile);

        openDoc = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                uri -> { if (uri != null) startFile(uri); });
        btnFile.setOnClickListener(v -> openDoc.launch(new String[]{"audio/*"}));
    }

    /** 构造 FileDecodeSource + PitchPipeline，sink 同时推给卷帘和状态条。 */
    private void startFile(Uri uri) {
        if (pipe != null) pipe.stop();
        pianoRoll.clear();
        FileDecodeSource src = new FileDecodeSource(this, uri);
        pipe = new PitchPipeline(
                src,
                new NoOpClassifier(),
                ev -> runOnUiThread(() -> {
                    pianoRoll.onPitchEvent(ev);
                    tvStatus.setText(ev.toString());
                }),
                SystemClock::elapsedRealtime,
                new MedianPitchSmoother(0.9, 5),
                new OctaveConsistencyFilter(),
                new OneEuroPitchSmoother(1.0, 0.05));
        pipe.start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (pipe != null) pipe.stop();
    }
}
