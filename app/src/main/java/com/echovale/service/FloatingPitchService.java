package com.echovale.service;

import android.app.Service;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.echovale.R;
import com.echovale.dsp.register.PitchEvent;
import com.echovale.dsp.register.Register;

/**
 * 悬浮窗 Service：系统录制时在其它应用之上显示实时音高卡片。
 *
 * <p>设计要点：
 * <ul>
 *   <li>采用 static volatile instance 模式，供 {@link com.echovale.MainActivity}
 *       直接调用 {@link #updatePitch(PitchEvent)} 转发音高事件。</li>
 *   <li>通过 {@link WindowManager} 添加一个可拖动的半透明深色圆角卡片。</li>
 *   <li>关闭按钮停止 {@link CaptureService} 并 {@link #stopSelf()}。</li>
 *   <li>{@link #updatePitch} 对 instance==null 安全（录制未走悬浮窗模式时直接返回）。</li>
 * </ul>
 *
 * <p>数据流：CaptureService.sink → MainActivity.createPitchSink →
 * (悬浮窗模式) FloatingPitchService.updatePitch → 主线程刷新 UI。
 */
public class FloatingPitchService extends Service {

    private static final String TAG = "FloatingPitchService";

    /** 当前实例；MainActivity 通过它转发音高事件。volatile 保证多线程可见性。 */
    private static volatile FloatingPitchService instance;

    /** 主线程 Handler，用于跨线程刷新悬浮窗 UI。 */
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private WindowManager windowManager;
    private View floatingView;
    private TextView tvNote;
    private TextView tvFreq;
    private TextView tvRegister;
    private ImageButton btnClose;
    private WindowManager.LayoutParams params;

    /** 缓存的次要文本色（未发声时声区文字使用），避免高频回调重复资源查找。 */
    private int colorTextSecondary;

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        colorTextSecondary = ContextCompat.getColor(this, R.color.text_secondary);

        // inflate 悬浮窗布局
        floatingView = android.view.LayoutInflater.from(this).inflate(R.layout.floating_pitch, null);
        tvNote = floatingView.findViewById(R.id.tvNote);
        tvFreq = floatingView.findViewById(R.id.tvFreq);
        tvRegister = floatingView.findViewById(R.id.tvRegister);
        btnClose = floatingView.findViewById(R.id.btnClose);

        // LayoutParams：API 26+ 用 TYPE_APPLICATION_OVERLAY，低版本用 TYPE_PHONE
        int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        // 初始位置：左侧 16dp-ish，顶部留出状态栏
        params.x = 16;
        params.y = 200;

        setupDrag();
        setupCloseButton();

        try {
            windowManager.addView(floatingView, params);
        } catch (Exception e) {
            // 缺少 SYSTEM_ALERT_WINDOW 权限或其它异常时记录并放弃显示
            Log.e(TAG, "无法添加悬浮窗", e);
            stopSelf();
            return;
        }

        instance = this;
        Log.i(TAG, "悬浮窗已显示");
    }

    /** 配置悬浮窗拖动：按下记录起点，移动更新 params.x/y 并刷新布局。 */
    private void setupDrag() {
        floatingView.setOnTouchListener(new View.OnTouchListener() {
            private int initialX;
            private int initialY;
            private float touchX;
            private float touchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x;
                        initialY = params.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        // 点击落在关闭按钮区域内则放行，让按钮自行处理点击
                        float lx = event.getX();
                        float ly = event.getY();
                        return !(lx >= btnClose.getLeft() && lx <= btnClose.getRight()
                                && ly >= btnClose.getTop() && ly <= btnClose.getBottom());
                    case MotionEvent.ACTION_MOVE:
                        params.x = initialX + (int) (event.getRawX() - touchX);
                        params.y = initialY + (int) (event.getRawY() - touchY);
                        try {
                            windowManager.updateViewLayout(floatingView, params);
                        } catch (Exception e) {
                            Log.w(TAG, "更新悬浮窗位置失败", e);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    /** 关闭按钮：停止采集服务并销毁自身。 */
    private void setupCloseButton() {
        btnClose.setOnClickListener(v -> {
            try {
                stopService(new Intent(this, CaptureService.class));
            } catch (Exception e) {
                Log.w(TAG, "停止 CaptureService 失败", e);
            }
            stopSelf();
        });
    }

    /**
     * 更新悬浮窗显示的音高信息。对 instance==null 安全（直接返回）。
     * 已在主线程则立即刷新，否则 post 到主线程。
     */
    public static void updatePitch(final PitchEvent ev) {
        final FloatingPitchService s = instance;
        if (s == null || ev == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            s.applyPitch(ev);
        } else {
            mainHandler.post(() -> {
                FloatingPitchService cur = instance;
                if (cur != null) cur.applyPitch(ev);
            });
        }
    }

    /** 主线程实际刷新逻辑：发声显示音名/频率/声区，未发声显示占位。 */
    private void applyPitch(PitchEvent ev) {
        if (ev.isVoiced()) {
            tvNote.setText(ev.getNoteName());
            tvFreq.setText(String.format("%.1f Hz", ev.getFrequency()));
            Register reg = ev.getRegister();
            tvRegister.setText(reg.getDisplayName());
            tvRegister.setTextColor(reg.getColor());
        } else {
            tvNote.setText("—");
            tvFreq.setText("静音");
            tvRegister.setText("无");
            tvRegister.setTextColor(colorTextSecondary);
        }
    }

    /** 当前悬浮窗是否处于活动状态。 */
    public static boolean isActive() {
        return instance != null;
    }

    @Override
    public void onDestroy() {
        if (floatingView != null && windowManager != null) {
            try {
                windowManager.removeView(floatingView);
            } catch (Exception e) {
                Log.w(TAG, "移除悬浮窗失败", e);
            }
        }
        instance = null;
        Log.i(TAG, "悬浮窗已关闭");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
