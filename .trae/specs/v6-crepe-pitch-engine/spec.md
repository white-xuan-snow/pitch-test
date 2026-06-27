# v6 CREPE 音高引擎与声区分析 Spec

## Why

现有 YIN 时域算法在噪声/和声丰富段易误判，无法区分声区，且 `PitchEvent.probability` 字段虽已存在但 UI 未消费（`drawCurve` 中 alpha 计算是死代码）。用户要求替换为更准确的 CREPE 模型，激活置信度可视化，并新增真声/强混/弱混/假声/头声/咽声/哨声 7 类声区分析显示在曲线交点旁。

## What Changes

### 核心替换
- **BREAKING** 移除 TarsosDSP `PitchProcessor` + YIN 反射注入，改用 TensorFlow Lite + CREPE `tiny` 模型（5MB，实时录制可用）
- 新增 `CrepePitchDetector`：累积 3 个源帧（3072 样本 @ 44100Hz）→ 重采样到 1024 @ 16kHz → TFLite 推理 → 输出 (frequency, confidence)
- 新增 `assets/models/crepe_tiny.tflite` 模型文件

### 数据结构扩展
- **PitchEvent 新增 `register` 字段**（`Register` 类型，不可变对象，新增构造重载）
- **Register 枚举扩展为 7 类**：`NONE, CHEST, WEAK_MIX, STRONG_MIX, FALSETTO, HEAD, WHISTLE`（移除原 5 类的隐式假设，新增 `HEAD` 头声、`WHISTLE` 哨声；"咽声" 合并到 `FALSETTO` 类别，因 DSP 难以区分咽声与假声）

### 声区分类
- 新增 `RegisterClassifier implements VoiceRegisterClassifier`：基于音高范围 + 频谱特征（谱平坦度、高频能量比、基频稳定性）判定声区
- `PitchPipeline` 修正：`classifier.classify(pe)` 返回值不再丢弃，构造带 register 的新 PitchEvent 替换原事件

### UI 可视化
- `PianoRollView.drawCurve` 激活 alpha：confidence 0→1 映射 alpha 60→255（低置信度曲线变淡）
- 曲线按声区着色：每种声区一种颜色（CHEST=暖红、WEAK_MIX=紫、STRONG_MIX=橙、FALSETTO=蓝、HEAD=青、WHISTLE=粉）
- `drawIntersectionLabel` 扩展：在定位轴与曲线交点旁显示声区中文名（如"强混"）

### 误差过滤
- 多级过滤链（在现有 Median → Octave → OneEuro 之前插入）：
  1. CREPE confidence < 0.4 直接判为 unvoiced
  2. 现有 MedianPitchSmoother 概率门限保留
  3. 新增 `MinDurationFilter`：连续 voiced 段 < 50ms 视为噪声丢弃（避免曲线割裂的短跳变）

### 设置参数
- 新增 `KEY_CREPE_CONFIDENCE_THRESHOLD`（0.3~0.7，默认 0.4）
- 新增 `KEY_REGISTER_DISPLAY_ENABLED`（开关，默认开）

## Impact

### 受影响 specs
- v5-ui-piano-waveform（drawCurve 渲染逻辑变更）
- v4-playback-swipe-optimization（曲线数据源变更，但接口不变）

### 受影响代码
- **core-dsp**：
  - `PitchPipeline.java`（替换 YIN 为 CREPE，修正 classify 回写）
  - `PitchEvent.java`（新增 register 字段 + 构造重载）
  - `Register.java`（枚举扩展为 7 类 + 中文显示名）
  - `VoiceRegisterClassifier.java`（接口契约不变）
  - `NoOpClassifier.java`（保留，作为关闭声区分析的兜底）
  - 新增 `CrepePitchDetector.java`、`RegisterClassifier.java`、`MinDurationFilter.java`、`SpectrumFeatures.java`、`Resampler16k.java`
- **app**：
  - `PianoRollView.java`（drawCurve 激活 alpha + 声区着色 + 交点标签扩展）
  - `MainActivity.java`（装配新分类器 + 新设置项）
  - `CaptureService.java`（同步装配新分类器）
  - `AppSettings.java`（新增 2 个设置键）
  - `SettingsSheet.java`（新增 2 个 UI 控件）
  - `app/build.gradle`（新增 tensorflow-lite 依赖）
  - 新增 `assets/models/crepe_tiny.tflite`

### 新增依赖
- `org.tensorflow:tensorflow-lite:2.14.0`（约 8MB AAR）

## ADDED Requirements

### Requirement: CREPE 音高检测
系统 SHALL 使用 TensorFlow Lite 加载 CREPE `tiny` 模型，对 1024 样本 @ 16kHz 的 PCM 窗口进行推理，输出基频（Hz）和置信度（0..1）。

#### Scenario: 实时麦克风录制
- **WHEN** 用户点击麦克风按钮开始录制
- **THEN** 系统累积 3 个源帧（3072 样本 @ 44100Hz）后重采样到 1024 @ 16kHz，调用 CREPE 推理，每 ~70ms 输出一个 (frequency, confidence) 结果
- **AND** 推理在 dispatcher 线程同步执行，不阻塞主线程

#### Scenario: 文件导入离线分析
- **WHEN** 用户导入音频文件
- **THEN** 系统以相同 CREPE 管线处理，但源帧通过 `offerBlocking()` 入队不丢帧

#### Scenario: 模型加载失败
- **WHEN** TFLite 模型文件缺失或 Interpreter 初始化失败
- **THEN** 系统回退到 YIN 算法（保留原 PitchProcessor 路径作为 fallback），并在 tvStatus 显示"CREPE 加载失败，回退 YIN"

### Requirement: 置信度可视化
系统 SHALL 在 `drawCurve` 中按 PitchEvent 的 confidence 调整曲线 alpha 透明度。

#### Scenario: 高置信度
- **WHEN** PitchEvent.confidence >= 0.9
- **THEN** 曲线 alpha = 255（完全不透明）

#### Scenario: 低置信度
- **WHEN** PitchEvent.confidence = 0.4（门限附近）
- **THEN** 曲线 alpha ≈ 113（约 44% 透明度，曲线变淡但仍可见）

#### Scenario: 低于门限
- **WHEN** PitchEvent.confidence < 0.4
- **THEN** 该帧被过滤为 unvoiced，曲线在此断开

### Requirement: 声区分类
系统 SHALL 基于音高范围 + 频谱特征（谱平坦度、高频能量比、基频稳定性）将每帧 voiced PitchEvent 归类为 7 种声区之一。

#### Scenario: 真声（CHEST）
- **WHEN** MIDI 音高在 C3-G3（48-67）且谱平坦度 < 0.3（谐波结构清晰）且基频稳定
- **THEN** 归类为 CHEST，曲线渲染为暖红色

#### Scenario: 哨声（WHISTLE）
- **WHEN** MIDI 音高 >= C6（84）且高频能量比 > 0.6
- **THEN** 归类为 WHISTLE，曲线渲染为粉色

#### Scenario: 无法判定
- **WHEN** 频谱特征模糊或处于声区边界
- **THEN** 归类为 NONE，曲线渲染为默认青色（不显示声区标签）

### Requirement: 声区标签显示
系统 SHALL 在定位轴与曲线交点旁显示当前声区的中文名。

#### Scenario: 交点处于强混段
- **WHEN** 播放头/录制头与曲线交点的 PitchEvent.register = STRONG_MIX
- **THEN** 在交点标签框中显示"强混"（与音名"MIDI 68 D4"并列）

#### Scenario: 关闭声区显示
- **WHEN** 用户在设置中关闭"声区显示"
- **THEN** 交点标签仅显示音名，不显示声区

### Requirement: 误差音高多级过滤
系统 SHALL 通过多级过滤链移除误差音高，避免曲线割裂。

#### Scenario: 低置信度帧过滤
- **WHEN** CREPE confidence < 0.4（可配）
- **THEN** 该帧直接判为 unvoiced，不进入平滑链

#### Scenario: 短段噪声过滤
- **WHEN** 连续 voiced 段长度 < 50ms（约 2 帧）
- **THEN** 该段视为噪声丢弃，全部改为 unvoiced，曲线在此断开而非显示短跳变

## MODIFIED Requirements

### Requirement: PitchEvent 数据结构
原 PitchEvent 包含 timeMs/frequency/midi/noteName/cents/probability/voiced 7 个字段。现新增 `register` 字段（`Register` 类型，默认 `NONE`），并新增带 register 的构造重载。原构造保持兼容（register 默认 NONE）。

### Requirement: PitchPipeline 检测器装配
原 PitchPipeline 通过反射注入 YIN 阈值。现改为：优先构造 `CrepePitchDetector`，若 TFLite 初始化失败则回退到原 YIN 路径。`classifier.classify(pe)` 返回值不再丢弃，构造带 register 的新 PitchEvent 替换原事件后传递给 sink。

### Requirement: PianoRollView.drawCurve 渲染
原 drawCurve 中 alpha 计算为死代码。现激活：按 confidence 设置 curvePaint alpha；按 register 设置 curvePaint 颜色；曲线段切换时 flush path 并更换 Paint 配置。

### Requirement: Register 枚举
原 5 类（NONE/CHEST/WEAK_MIX/STRONG_MIX/FALSETTO）扩展为 7 类，新增 HEAD（头声）和 WHISTLE（哨声）。每个枚举值新增 `displayName`（中文）和 `colorRes`（颜色资源 ID）属性。

## REMOVED Requirements

### Requirement: YIN 反射阈值注入
**Reason**：CREPE 替换后不再需要 YIN 阈值调整；反射依赖 TarsosDSP 内部字段名 `detector`，脆弱且 CREPE 路径不使用。
**Migration**：YIN 作为 fallback 保留默认阈值 0.1，不再支持自定义阈值。设置中的"概率门限"改为控制 CREPE confidence 门限（语义变更，但 UI 滑块复用）。
