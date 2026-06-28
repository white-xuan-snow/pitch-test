# v7.2 UI 增强 — 7 项交互与视觉改进

## 背景

v7.1 修复了音画不同步和回放卡顿后，用户提出 7 项 UI/交互改进需求，覆盖标签可读性、钢琴键视觉、亮屏策略、进度条反馈、波形图布局与控制、设置参数化。

## 范围

仅修改 `app` 模块 UI 层与设置层，不涉及 `core-dsp` 信号处理。所有修改为精准 Edit，禁止全文件重写。

## 7 项需求与实现方案

### 需求 1：交点标签遮罩改为半透明

**文件**：`app/src/main/java/com/echovale/ui/PianoRollView.java`

**现状**：`drawIntersectionLabel` 中 `labelBgPaint` 颜色为 `#161B22` 且 alpha=255（完全不透明），遮挡曲线。

**方案**：将 `labelBgPaint` 的 alpha 设为 140（约 55% 不透明度）。标签位置 `playheadX + 12f` 已在定位轴右侧，无需调整。

**验收**：标签背景半透明，曲线在标签后隐约可见，文字仍清晰可读。

---

### 需求 2：钢琴黑键嵌入修复（白键延伸填补空隙）

**文件**：`app/src/main/java/com/echovale/ui/PianoRollView.java` 的 `drawPianoKeys`

**现状**：白键全高全宽绘制（x: 0→labelWidth, y: 0→keyHeight），黑键 70% 高度居中（上下各留 15% 空隙）。空隙处露出背景色，视觉不协调。

**方案**：
- 白键仍按全宽绘制（labelWidth）
- 白键高度向相邻黑键方向延伸半格（keyHeight/2），即白键 y 范围扩展到 `keyY - keyHeight/2` 至 `keyY + keyHeight + keyHeight/2`（仅在相邻位置有黑键时延伸）
- 简化实现：所有白键统一上下延伸半格（视觉一致，简化判定逻辑）
- 黑键仍按原位置、原尺寸（70% 高、60% 宽、左对齐）渲染在白键图层之上
- 黑键的 3D 凸起效果（渐变 + 阴影）保持不变

**z-order**：白键层 → 黑键层（黑键在上），与现状一致。

**验收**：黑键上下不再有背景色空隙；黑键右侧 40% 区域可见白键延伸部分；视觉接近真实钢琴。

---

### 需求 3：播放/录制时强制亮屏

**文件**：`app/src/main/java/com/echovale/MainActivity.java`

**方案**：
- 新增私有方法 `setKeepScreenOn(boolean on)`：
  - `on=true` → `getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)`
  - `on=false` → `getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)`
- 调用点：
  - `startMic()` / `startSystem()` / 文件导入开始时：`setKeepScreenOn(true)`
  - `stopRecording()` 后：保持亮屏（因为通常立即进入播放模式）
  - `startPlaybackAt()` 调用时：`setKeepScreenOn(true)`（已在播放则幂等）
  - `stopPlayback()` / `onPauseClick()` / `onDestroy()`：`setKeepScreenOn(false)`

**验收**：录制/播放中屏幕常亮；停止后恢复正常息屏。

---

### 需求 4：进度条高亮（滑动时显示当前位置竖条）

**文件**：
- `app/src/main/java/com/echovale/ui/TimelineBar.java`
- `app/src/main/java/com/echovale/ui/PianoRollView.java`
- `app/src/main/java/com/echovale/MainActivity.java`

**方案**：
- TimelineBar 新增字段：`highlightMs`（long）、`highlightActive`（boolean）、`highlightPaint`（4dp 宽青色竖条）
- 新增 public 方法：`setHighlightMs(long ms, boolean active)` — 更新位置和激活状态，invalidate
- `onDraw` 中：若 `highlightActive`，在进度条上 `x = padding + progressWidth * (highlightMs / durationMs)` 位置画 4dp 宽青色竖条（覆盖进度条全高）
- PianoRollView 新增回调接口 `OnScrollListener`：
  - `onScrollActive(long viewMs)` — 滑动开始/持续时触发，传入当前查看位置
  - `onScrollSettled()` — scrollX 归零（跳转/回退/回正动画结束）时触发
- PianoRollView 在以下位置触发回调：
  - `onScroll` 首次激活 freeze 时 → `onScrollActive(getViewPositionMs())`
  - `doFrame` 中若 `isFrozen()` 且 `scrollX != 0` → 持续触发 `onScrollActive`（节流到 60Hz）
  - `resetScrollX()` / `animateScrollXToZero()` 结束 / 解冻瞬间 `scrollX=0` → `onScrollSettled()`
- MainActivity 中连接：`pianoRoll.setOnScrollListener(...)` → `timelineBar.setHighlightMs(...)`

**验收**：拖动曲线时进度条出现青色竖条跟随；松手回正或 seek 后竖条消失。

---

### 需求 5：波形图左端点改为 labelWidth

**文件**：`app/src/main/java/com/echovale/ui/PianoRollView.java` 的 `drawWaveform`

**现状**：波形 x 起点为 0，被钢琴键覆盖（钢琴键 z-order 在上）。

**方案**：
- 波形 `xStart = labelWidth`，`xEnd = w`，宽度 = `w - labelWidth`
- 波形数据归一化映射：`x = labelWidth + (w - labelWidth) * (i / totalSamples)`
- 波形播放头竖线也起始于 `labelWidth`

**验收**：波形完整显示在钢琴键右侧，无遮挡。

---

### 需求 6：波形图高亮矩形 + 滑动控制曲线

**文件**：`app/src/main/java/com/echovale/ui/PianoRollView.java`

**方案**：

**6.1 高亮矩形绘制**（在 drawWaveform 末尾、钢琴键之前）：
- 矩形宽度 = `(w - labelWidth) * (visibleTimeSpanMs / durationMs)`
  - `visibleTimeSpanMs` = 屏幕可视时间宽度 = `(w - labelWidth) / pxPerMs`
- 矩形左边界 = `labelWidth + (w - labelWidth) * (viewLeftMs / durationMs)`
  - `viewLeftMs` = `getViewPositionMs() - (playheadX - labelWidth) / pxPerMs`（曲线左侧可视时间）
- 颜色：半透明青色（alpha=60）+ 1dp 青色描边
- 仅在 `playbackMode && durationMs > 0` 时绘制

**6.2 波形图滑动交互**（onTouchEvent 中新增波形区判定）：
- 触摸区域：`y < waveformHeight && x > labelWidth`
- ACTION_DOWN：记录起始 x，标记 `waveformDragging = true`
- ACTION_MOVE：计算 delta x → 时间增量 = `deltaX / (w - labelWidth) * durationMs`
  - 新查看位置 = 起始 viewMs + 累计时间增量
  - 钳制到 `[visibleTimeSpanMs/2, durationMs - visibleTimeSpanMs/2]`
  - **实时 seek**：调用 `tapListener.onTap(newViewMs, -1)` 复用现有 seek 逻辑
  - 同时 `scrollX = 0`（避免双重控制）
- ACTION_UP：`waveformDragging = false`，触发 `onInteractionEnd`
- 仅播放模式生效（录制模式无意义）

**6.3 滑动速度全局**：delta x → 时间映射使用 `durationMs` 全局比例（而非曲线局部 `pxPerMs`），与曲线滑动体验区分。

**验收**：波形图上拖动高亮矩形，下方曲线实时跟随到对应位置；播放中拖动则音频同步 seek。

---

### 需求 7：新增 3 个可调节参数

**文件**：
- `app/src/main/java/com/echovale/settings/AppSettings.java`
- `app/src/main/java/com/echovale/ui/SettingsSheet.java`
- `app/src/main/java/com/echovale/MainActivity.java`
- `app/src/main/java/com/echovale/ui/PianoRollView.java`

**新增参数**：

| Key | 默认值 | 范围 | 说明 |
|-----|--------|------|------|
| `KEY_WAVEFORM_HEIGHT_RATIO` | 0.15f | 0.08~0.25 | 波形图占屏幕高度比例 |
| `KEY_PLAYHEAD_POSITION_RATIO` | 0.2f | 0.1~0.5 | 播放头在曲线区左侧的位置比例 |
| `KEY_CURVE_STROKE_WIDTH` | 3f | 1~8 | 音高曲线笔触宽度（px） |

**AppSettings 实现**：
- 新增 `KEY_*` 常量、`get/set` 方法、默认值常量
- 现有 `Listener` 接口不变（`onDisplayChanged` 已覆盖显示变更）

**SettingsSheet 实现**：
- 在"显示"分组下新增 3 个滑块：
  - 波形高度比例（0.08~0.25，步进 0.01，显示百分比）
  - 播放头位置（0.1~0.5，步进 0.05，显示百分比）
  - 曲线笔触宽度（1~8，步进 0.5，显示 px）

**PianoRollView 接入**：
- 新增 `setWaveformHeightRatio(float)`、`setPlayheadPositionRatio(float)`、`setCurveStrokeWidth(float)` 方法
- `waveformHeight` 在 onLayout/onMeasure 时按 ratio × 总高度计算
- `playheadX` 在 renderFrame 中按 `labelWidth + (w - labelWidth) * ratio` 计算
- `curvePaint.setStrokeWidth(strokeWidth)`

**MainActivity 接入**：
- `applySettingsToPianoRoll()` 中调用 3 个新 setter
- `settings.setListener` 的 `onDisplayChanged` 已能触发即时生效

**验收**：设置面板可调节 3 个参数，调节后立即生效；波形高度、播放头位置、曲线粗细随设置变化。

---

## 测试策略

### 单元测试（core-dsp，纯 Java 可测）
- 本期无 core-dsp 改动，无需新增单测

### UI/集成验证（编译 + 手动）
- `:app:compileDebugJavaWithJavac` 编译通过
- APK 构建成功
- 用户在真机/模拟器验证 7 项需求效果

## 提交策略

按需求分组提交，每组编译通过后提交：
1. `feat(ui): 半透明标签 + 黑键嵌入 + 波形图左端点（需求 1/2/5）`
2. `feat(ui): 播放录制强制亮屏（需求 3）`
3. `feat(ui): 进度条滑动高亮竖条（需求 4）`
4. `feat(ui): 波形图高亮矩形 + 滑动控制曲线（需求 6）`
5. `feat(settings): 新增波形高度/播放头位置/曲线笔触参数（需求 7）`
6. `docs: 更新 README 添加 v7.2 功能说明`

## 风险与边界

- **需求 2 简化**：所有白键统一延伸半格（而非仅相邻黑键处），视觉一致但顶部/底部白键可能延伸到视图边界外，需在 drawPianoKeys 中按 midiLo/midiHi 钳制
- **需求 4 节流**：onScrollActive 回调节流到 60Hz，避免 120fps 渲染压垮主线程
- **需求 6 边界**：durationMs=0 时不绘制高亮矩形也不响应滑动；录制模式下禁用波形滑动
- **需求 7 onLayout**：波形高度比例变更后需触发 re-layout，否则 waveformHeight 不会立即更新
