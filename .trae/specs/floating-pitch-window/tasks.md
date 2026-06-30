# Tasks

- [x] Task 1: 添加 SYSTEM_ALERT_WINDOW 权限到 AndroidManifest
  - [x] 在 AndroidManifest.xml 添加 `<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />`
  - [x] 注册 FloatingPitchService（`<service android:name=".service.FloatingPitchService" />`）

- [x] Task 2: 创建悬浮窗布局 floating_pitch.xml
  - [x] 半透明深色圆角卡片背景（与 app 主题一致 #0E1116）
  - [x] 音名大字号 TextView（tvNote，如 "A4"）
  - [x] 频率小字号 TextView（tvFreq，如 "440.0 Hz"）
  - [x] 声区 TextView（tvRegister，带声区颜色）
  - [x] 关闭按钮 ImageButton（btnClose，右上角）
  - [x] 尺寸：宽 wrap_content，高度紧凑（约 80dp）

- [x] Task 3: 创建 FloatingPitchService.java
  - [x] extends Service，使用 WindowManager.addView 显示悬浮窗
  - [x] WindowManager.LayoutParams TYPE_APPLICATION_OVERLAY，flag NOT_FOCUSABLE
  - [x] 初始位置：屏幕右上角（留出状态栏空间）
  - [x] OnTouchListener 实现拖动：ACTION_DOWN 记录起点，ACTION_MOVE 更新 x/y via updateViewLayout
  - [x] `updatePitch(PitchEvent)` 方法：更新音名/频率/声区显示
  - [x] 关闭按钮：停止 CaptureService + 自身 stopSelf()
  - [x] onDestroy：移除悬浮窗 view

- [x] Task 4: MainActivity 添加系统录制模式选择对话框
  - [x] 在 screenCaptureLauncher 回调中（RESULT_OK 后），弹出 AlertDialog 选择「留在应用」/「悬浮窗模式」
  - [x] 「留在应用」：调用 startSystem()（现有流程）
  - [x] 「悬浮窗模式」：检查 Settings.canDrawOverlays()，已授权→startSystem()+startFloatingMode()，未授权→跳转 Settings.ACTION_MANAGE_OVERLAY_PERMISSION + Toast 提示
  - [x] 新增 startFloatingMode()：startService(FloatingPitchService) + 标记 floatingMode=true
  - [x] createPitchSink() 增加转发：if (floatingMode) FloatingPitchService.updatePitch(ev)

- [x] Task 5: 录制停止时关闭悬浮窗
  - [x] stopRecording() 中：if (floatingMode) stopService(FloatingPitchService) + floatingMode=false
  - [x] FloatingPitchService.onDestroy 移除悬浮窗 view

- [x] Task 6: 新增字符串资源
  - [x] strings.xml: dialog_stay_in_app, dialog_floating_window, dialog_select_mode_title, floating_permission_hint

- [x] Task 7: 编译验证 + APK 构建
  - [x] :app:assembleDebug 编译成功
  - [x] APK 构建成功

# Task Dependencies
- Task 2 → Task 3（Service 依赖布局）
- Task 1 → Task 3（Service 需要注册）
- Task 3 → Task 4（MainActivity 启动 Service）
- Task 4 → Task 5（停止逻辑依赖启动逻辑）
- Task 6 可并行
- Task 7 依赖所有前置任务
