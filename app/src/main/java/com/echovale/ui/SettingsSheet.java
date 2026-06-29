package com.echovale.ui;

import android.app.Dialog;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.fragment.app.DialogFragment;

import com.echovale.settings.AppSettings;

/**
 * 设置面板：用 AlertDialog + SeekBar 展示所有可调变量。
 *
 * <p>分组：音域、滤波、平滑、显示。设置变更即时通过 AppSettings.Listener 回调生效。
 */
public class SettingsSheet extends DialogFragment {

    private AppSettings settings;

    public static SettingsSheet newInstance(AppSettings settings) {
        SettingsSheet sheet = new SettingsSheet();
        sheet.settings = settings;
        return sheet;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        ScrollView root = new ScrollView(requireContext());
        LinearLayout layout = new LinearLayout(requireContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);

        // === 音域 ===
        layout.addView(sectionTitle("音域"));

        final TextView tvLo = new TextView(requireContext());
        tvLo.setText("最低音: " + midiToName(settings.getMidiLo()));
        SeekBar sbLo = makeSeekBar(21, 108, settings.getMidiLo());
        sbLo.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                settings.setMidiLo(v);
                tvLo.setText("最低音: " + midiToName(v));
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvLo);
        layout.addView(sbLo);

        final TextView tvHi = new TextView(requireContext());
        tvHi.setText("最高音: " + midiToName(settings.getMidiHi()));
        SeekBar sbHi = makeSeekBar(21, 108, settings.getMidiHi());
        sbHi.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                settings.setMidiHi(v);
                tvHi.setText("最高音: " + midiToName(v));
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvHi);
        layout.addView(sbHi);

        // === 滤波 ===
        layout.addView(sectionTitle("滤波"));
        Switch swFilter = new Switch(requireContext());
        swFilter.setText("人声过滤");
        swFilter.setChecked(settings.isVoiceFilterOn());
        swFilter.setOnCheckedChangeListener((b, checked) -> settings.setVoiceFilterOn(checked));
        layout.addView(swFilter);

        final TextView tvLowCut = new TextView(requireContext());
        tvLowCut.setText("低截: " + (int) settings.getLowCutHz() + "Hz");
        SeekBar sbLowCut = makeSeekBar(50, 200, (int) settings.getLowCutHz());
        sbLowCut.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                settings.setLowCutHz((float) v);
                tvLowCut.setText("低截: " + v + "Hz");
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvLowCut);
        layout.addView(sbLowCut);

        final TextView tvHighCut = new TextView(requireContext());
        tvHighCut.setText("高截: " + (int) settings.getHighCutHz() + "Hz");
        SeekBar sbHighCut = makeSeekBar(500, 4000, (int) settings.getHighCutHz());
        sbHighCut.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                settings.setHighCutHz((float) v);
                tvHighCut.setText("高截: " + v + "Hz");
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvHighCut);
        layout.addView(sbHighCut);

        // === 平滑 ===
        layout.addView(sectionTitle("平滑"));

        // 置信度门限（0.30~0.70，步进 0.05）：SeekBar 6~14，每个单位 = 0.05
        final TextView tvConf = new TextView(requireContext());
        tvConf.setText("置信度门限: " + String.format("%.2f", settings.getCrepeConfidenceThreshold()));
        SeekBar sbConf = makeSeekBar(6, 14, Math.round(settings.getCrepeConfidenceThreshold() / 0.05f));
        sbConf.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                float val = (v + 6) * 0.05f;  // makeSeekBar 以 min=6 为偏移，需加回
                settings.setCrepeConfidenceThreshold(val);
                tvConf.setText("置信度门限: " + String.format("%.2f", val));
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvConf);
        layout.addView(sbConf);

        final TextView tvProb = new TextView(requireContext());
        tvProb.setText("概率门限: " + String.format("%.2f", settings.getProbThreshold()));
        SeekBar sbProb = makeSeekBar(50, 100, (int)(settings.getProbThreshold() * 100));
        sbProb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                float val = v / 100f;
                settings.setProbThreshold(val);
                tvProb.setText("概率门限: " + String.format("%.2f", val));
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvProb);
        layout.addView(sbProb);

        final TextView tvMedian = new TextView(requireContext());
        tvMedian.setText("中值窗口: " + settings.getMedianWindow());
        SeekBar sbMedian = makeSeekBar(3, 9, settings.getMedianWindow());
        sbMedian.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                settings.setMedianWindow(v);
                tvMedian.setText("中值窗口: " + v);
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvMedian);
        layout.addView(sbMedian);

        final TextView tvMinCutoff = new TextView(requireContext());
        tvMinCutoff.setText("One-Euro minCutoff: " + String.format("%.1f", settings.getOneEuroMinCutoff()));
        SeekBar sbMinCutoff = makeSeekBar(1, 50, (int)(settings.getOneEuroMinCutoff() * 10));
        sbMinCutoff.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                float val = v / 10f;
                settings.setOneEuroMinCutoff(val);
                tvMinCutoff.setText("One-Euro minCutoff: " + String.format("%.1f", val));
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvMinCutoff);
        layout.addView(sbMinCutoff);

        final TextView tvBeta = new TextView(requireContext());
        tvBeta.setText("One-Euro beta: " + String.format("%.2f", settings.getOneEuroBeta()));
        SeekBar sbBeta = makeSeekBar(0, 50, (int)(settings.getOneEuroBeta() * 100));
        sbBeta.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                float val = v / 100f;
                settings.setOneEuroBeta(val);
                tvBeta.setText("One-Euro beta: " + String.format("%.2f", val));
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvBeta);
        layout.addView(sbBeta);

        // === 显示 ===
        layout.addView(sectionTitle("显示"));

        Switch swRegister = new Switch(requireContext());
        swRegister.setText("声区显示");
        swRegister.setChecked(settings.getRegisterDisplayEnabled());
        swRegister.setOnCheckedChangeListener((b, checked) -> settings.setRegisterDisplayEnabled(checked));
        layout.addView(swRegister);

        final TextView tvScroll = new TextView(requireContext());
        tvScroll.setText("滚动速度: " + (int) settings.getScrollSpeed() + "px/s");
        SeekBar sbScroll = makeSeekBar(50, 300, (int) settings.getScrollSpeed());
        sbScroll.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                settings.setScrollSpeed((float) v);
                tvScroll.setText("滚动速度: " + v + "px/s");
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvScroll);
        layout.addView(sbScroll);

        final TextView tvKeyH = new TextView(requireContext());
        tvKeyH.setText("行高: " + (int) settings.getKeyHeight() + "dp");
        SeekBar sbKeyH = makeSeekBar(14, 56, (int) settings.getKeyHeight());
        sbKeyH.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                settings.setKeyHeight((float) v);
                tvKeyH.setText("行高: " + v + "dp");
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvKeyH);
        layout.addView(sbKeyH);

        // 缩放（0.5~2.0，步进 0.1）：SeekBar 5~20，显示时除以 10
        final TextView tvScale = new TextView(requireContext());
        tvScale.setText("缩放: " + String.format("%.1f", settings.getScale()) + "x");
        SeekBar sbScale = makeSeekBar(5, 20, Math.round(settings.getScale() * 10));
        sbScale.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                float val = v / 10f;
                settings.setScale(val);
                tvScale.setText("缩放: " + String.format("%.1f", val) + "x");
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvScale);
        layout.addView(sbScale);

        // 冻结延迟（0~3000ms，步进 100）：松手后曲线冻结持续时间
        final TextView tvFreeze = new TextView(requireContext());
        tvFreeze.setText("冻结延迟: " + settings.getFreezeDelayMs() + "ms");
        SeekBar sbFreeze = new SeekBar(requireContext());
        sbFreeze.setMax(30);  // 0~30，乘以 100 得 ms
        sbFreeze.setProgress((int) (settings.getFreezeDelayMs() / 100));
        sbFreeze.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                long ms = v * 100L;
                settings.setFreezeDelayMs(ms);
                tvFreeze.setText("冻结延迟: " + ms + "ms");
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvFreeze);
        layout.addView(sbFreeze);

        // v7.2 需求 7：波形图高度比例（0.08~0.30，步进 0.01）
        final TextView tvWaveH = new TextView(requireContext());
        tvWaveH.setText("波形高度: " + String.format("%.2f", settings.getWaveformHeightRatio()));
        SeekBar sbWaveH = makeSeekBar(8, 30, Math.round(settings.getWaveformHeightRatio() * 100));
        sbWaveH.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                float val = (v + 8) / 100f;  // makeSeekBar 以 min=8 为偏移，需加回
                settings.setWaveformHeightRatio(val);
                tvWaveH.setText("波形高度: " + String.format("%.2f", val));
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvWaveH);
        layout.addView(sbWaveH);

        // v7.2 需求 7：播放头位置比例（0.10~0.40，步进 0.01）
        final TextView tvPlayhead = new TextView(requireContext());
        tvPlayhead.setText("播放头位置: " + String.format("%.2f", settings.getPlayheadPositionRatio()));
        SeekBar sbPlayhead = makeSeekBar(10, 40, Math.round(settings.getPlayheadPositionRatio() * 100));
        sbPlayhead.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                float val = (v + 10) / 100f;  // makeSeekBar 以 min=10 为偏移，需加回
                settings.setPlayheadPositionRatio(val);
                tvPlayhead.setText("播放头位置: " + String.format("%.2f", val));
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvPlayhead);
        layout.addView(sbPlayhead);

        // v7.2 需求 7：曲线笔触宽度（1.0~8.0，步进 0.5）
        final TextView tvStroke = new TextView(requireContext());
        tvStroke.setText("曲线笔触: " + String.format("%.1f", settings.getCurveStrokeWidth()) + "px");
        SeekBar sbStroke = makeSeekBar(2, 16, Math.round(settings.getCurveStrokeWidth() * 2));
        sbStroke.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                float val = (v + 2) / 2f;  // makeSeekBar 以 min=2 为偏移，需加回；除以 2 还原 0.5 步进
                settings.setCurveStrokeWidth(val);
                tvStroke.setText("曲线笔触: " + String.format("%.1f", val) + "px");
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        layout.addView(tvStroke);
        layout.addView(sbStroke);

        root.addView(layout);
        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle("设置")
                .setView(root)
                .setPositiveButton("完成", null)
                .create();
    }

    /** 创建 SeekBar，范围 min~max，初始值 current。 */
    private SeekBar makeSeekBar(int min, int max, int current) {
        SeekBar sb = new SeekBar(requireContext());
        sb.setMax(max - min);
        sb.setProgress(current - min);
        return sb;
    }

    private TextView sectionTitle(String text) {
        TextView tv = new TextView(requireContext());
        tv.setText(text);
        tv.setTextSize(16f);
        tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
        tv.setPadding(0, 32, 0, 16);
        return tv;
    }

    /** MIDI 音符号转音名（如 69 → A4）。 */
    private static String midiToName(int midi) {
        String[] names = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
        return names[midi % 12] + (midi / 12 - 1);
    }
}
