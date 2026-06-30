# Checklist

- [x] AndroidManifest.xml 已添加 SYSTEM_ALERT_WINDOW 权限
- [x] AndroidManifest.xml 已注册 FloatingPitchService
- [x] floating_pitch.xml 布局包含音名/频率/声区/关闭按钮
- [x] FloatingPitchService 使用 WindowManager.addView 显示悬浮窗
- [x] FloatingPitchService 支持拖动（OnTouchListener + updateViewLayout）
- [x] FloatingPitchService.updatePitch(PitchEvent) 正确更新音名/频率/声区
- [x] 悬浮窗关闭按钮可停止录制并关闭悬浮窗
- [x] MainActivity 系统录制启动后弹出选择对话框（留在应用/悬浮窗模式）
- [x] 「悬浮窗模式」未授权时跳转权限设置页并提示
- [x] 「悬浮窗模式」已授权时启动 FloatingPitchService
- [x] createPitchSink 在悬浮窗模式下转发 PitchEvent 给 FloatingPitchService
- [x] 录制停止时自动关闭悬浮窗
- [x] 未发声时悬浮窗显示 "—"/"静音"/"无"
- [x] 发声时悬浮窗显示音名/频率/声区（带颜色）
- [x] strings.xml 已添加新增字符串
- [x] :app:assembleDebug 编译成功
- [x] APK 构建成功
