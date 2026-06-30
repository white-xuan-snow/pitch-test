# 系统录制悬浮窗模式 Spec

## Why
系统录制（MediaProjection）场景下，用户希望在切到其他应用（如看视频、听音乐）时仍能实时看到当前音高频率与声区。当前应用只能在前台显示，切到后台后无法查看音高信息。悬浮窗模式让用户在操作其他应用的同时，通过一个可拖动的小窗口持续监控音高。

## What Changes
- 系统录制启动后，弹出选择对话框：「留在应用」或「悬浮窗模式」
- 「悬浮窗模式」：
  - 请求 `SYSTEM_ALERT_WINDOW` 权限（如未授权跳转设置页）
  - 启动 `FloatingPitchService` 显示悬浮窗
  - Activity 可移到后台，悬浮窗持续显示
- 悬浮窗 UI：音名（如 A4）+ 频率（如 440.0 Hz）+ 声区名称（带声区颜色）
- 悬浮窗可拖动（按住拖动），含关闭按钮（停止录制 + 关闭悬浮窗）
- 数据流：`CaptureService.sink` → `MainActivity` → 转发给 `FloatingPitchService`（悬浮窗模式时）

## Impact
- Affected code:
  - `AndroidManifest.xml`（新增 SYSTEM_ALERT_WINDOW 权限）
  - `MainActivity.java`（选择对话框 + 权限请求 + 转发逻辑）
  - `FloatingPitchService.java`（新建：悬浮窗 Service）
  - `floating_pitch.xml`（新建：悬浮窗布局）
  - `strings.xml`（新增字符串）
- 不影响麦克风录制、文件导入、播放等现有功能
- 仅系统录制（SourceKind.SYSTEM）提供悬浮窗选项

## ADDED Requirements

### Requirement: 系统录制模式选择
系统录制启动前，应用 SHALL 弹出对话框让用户选择「留在应用」或「悬浮窗模式」。

#### Scenario: 用户选择留在应用
- **WHEN** 用户点击「系统」按钮并授权 MediaProjection
- **THEN** 弹出选择对话框
- **WHEN** 用户选择「留在应用」
- **THEN** 按现有流程在 Activity 内显示音高曲线（行为不变）

#### Scenario: 用户选择悬浮窗模式且已授权
- **WHEN** 用户选择「悬浮窗模式」且已拥有 SYSTEM_ALERT_WINDOW 权限
- **THEN** 启动 FloatingPitchService 显示悬浮窗
- **AND** 开始系统录制，音高事件转发给悬浮窗

#### Scenario: 用户选择悬浮窗模式但未授权
- **WHEN** 用户选择「悬浮窗模式」但无 SYSTEM_ALERT_WINDOW 权限
- **THEN** 跳转系统悬浮窗权限设置页
- **AND** 提示用户授权后返回重试

### Requirement: 悬浮窗显示内容
悬浮窗 SHALL 实时显示当前音高的音名、频率与声区。

#### Scenario: 发声状态
- **WHEN** 收到 voiced PitchEvent
- **THEN** 显示音名（如 "A4"）+ 频率（如 "440.0 Hz"）+ 声区名称（带声区对应颜色）

#### Scenario: 未发声状态
- **WHEN** 收到 unvoiced PitchEvent
- **THEN** 音名显示 "—"，频率显示 "静音"，声区显示 "无"

### Requirement: 悬浮窗可拖动
悬浮窗 SHALL 支持按住拖动改变屏幕位置。

#### Scenario: 拖动悬浮窗
- **WHEN** 用户按住悬浮窗并拖动
- **THEN** 悬浮窗跟随手指移动
- **AND** 释放后停留在最后位置

### Requirement: 悬浮窗关闭
悬浮窗 SHALL 提供关闭按钮停止录制并关闭悬浮窗。

#### Scenario: 点击关闭
- **WHEN** 用户点击悬浮窗关闭按钮
- **THEN** 停止系统录制
- **AND** 关闭悬浮窗
- **AND** 如 Activity 在后台，不强制回到前台

### Requirement: 录制停止时自动关闭悬浮窗
当系统录制因任何原因停止时（手动停止、错误、完成），悬浮窗 SHALL 自动关闭。

#### Scenario: 录制停止
- **WHEN** 系统录制停止
- **THEN** FloatingPitchService 自动停止并移除悬浮窗
