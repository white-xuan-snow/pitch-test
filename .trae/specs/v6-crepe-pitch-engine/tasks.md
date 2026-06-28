# Tasks

## 阶段 1：模型与依赖准备
- [x] Task 1: 准备 CREPE tiny 模型文件
  - [x] SubTask 1.1: 下载或转换 `crepe_tiny.tflite`（约 5MB）到 `app/src/main/assets/models/`
  - [x] SubTask 1.2: 在 `app/build.gradle` 添加 `org.tensorflow:tensorflow-lite:2.14.0` 依赖
  - [x] SubTask 1.3: 在 `android` block 添加 `aaptOptions { noCompress "tflite" }` 防止模型被压缩
  - [x] 验证：`./gradlew :app:assembleDebug` 构建通过，APK 内含 models/crepe_tiny.tflite

## 阶段 2：数据结构扩展
- [x] Task 2: 扩展 Register 枚举与 PitchEvent
  - [x] SubTask 2.1: 修改 `Register.java`，新增 `HEAD`、`WHISTLE` 枚举值；为每个值添加 `displayName`（中文：无/真声/弱混/强混/假声/头声/哨声）和 `colorRes`（颜色资源 ID）
  - [x] SubTask 2.2: 在 `app/src/main/res/values/colors.xml` 新增 6 种声区颜色（register_chest 暖红 #E57373、register_weak_mix 紫 #BA68C8、register_strong_mix 橙 #FF8A65、register_falseTto 蓝 #5C9CE6、register_head 青 #4DD0E1、register_whistle 粉 #F06292）
  - [x] SubTask 2.3: 修改 `PitchEvent.java`，新增 `register` 字段（`Register` 类型，默认 `NONE`）；新增带 register 的构造重载；新增 `getRegister()` getter；原构造保持兼容（内部调用新构造并传 NONE）
  - [x] 验证：编译通过，现有 PitchEvent 调用点无需修改即可工作

## 阶段 3：CREPE 检测器实现
- [x] Task 3: 实现 `Resampler16k`（44100Hz → 16000Hz 线性重采样）
  - [x] SubTask 3.1: 新建 `core-dsp/src/main/java/com/echovale/dsp/Resampler16k.java`
  - [x] SubTask 3.2: 实现 `float[] resample(float[] input44100)` 方法，线性插值，输出长度 = input.length * 16000 / 44100
  - [x] 验证：单元测试 4/4 通过（resample_1024samples_returns371samples、resample_sineWave_preservesFrequency、resample_emptyInput_returnsEmpty、resample_dcSignal_preservesDcValue）

- [x] Task 4: 实现 `CrepePitchDetector`（架构调整：因 core-dsp 是纯 Java 库，detector 接口与数学放 core-dsp，TFLite 实现放 app）
  - [x] SubTask 4.1: 新建 `core-dsp/.../PitchDetector.java`（接口）+ `core-dsp/.../CrepeMath.java`（纯 Java 数学）+ `app/.../CrepePitchDetector.java`（TFLite 实现）
  - [x] SubTask 4.2: 构造函数接收 `Context`（用于 AssetManager 加载模型），初始化 `Interpreter`（options.setNumThreads(2)）；加载失败标志 `fallback = true`
  - [x] SubTask 4.3: 实现 `void acceptFrame(float[] samples1024)`，内部用环形缓冲累积 3 帧后触发推理
  - [x] SubTask 4.4: 实现 `Optional<PitchDetection> poll()`，返回最近一次推理结果（frequency Hz + confidence 0..1）
  - [x] SubTask 4.5: 推理逻辑：重采样到 1024@16kHz → 归一化 → 输入 [1][1024] float → 输出 [1][360] 概率分布 → argmax + parabolic 插值得 frequency → confidence = max prob
  - [x] SubTask 4.6: 实现 `void close()` 释放 Interpreter
  - [x] 验证：CrepeMathTest 9/9 通过（binToFrequency、parabolicInterp、argmax、decode 全覆盖）；app 模块编译通过

## 阶段 4：声区分类器实现
- [x] Task 5: 实现 `SpectrumFeatures`（频谱特征提取）
  - [x] SubTask 5.1: 新建 `core-dsp/src/main/java/com/echovale/dsp/SpectrumFeatures.java`
  - [x] SubTask 5.2: 实现 `static double spectralFlatness(float[] fftMag)`（几何均值/算术均值）
  - [x] SubTask 5.3: 实现 `static double highFreqRatio(float[] fftMag, int sampleRate, double cutoffHz)`（cutoffHz 以上能量占比）
  - [x] 验证：单元测试 5/5 通过（spectralFlatness_pureTone_lowValue、spectralFlatness_whiteNoise_highValue、spectralFlatness_emptyInput_returnsZero、highFreqRatio_lowCutoff_includesMostEnergy、highFreqRatio_allLowFreq_returnsZero）

- [x] Task 6: 实现 `RegisterClassifier`（架构调整：core-dsp 是纯 Java 库，构造器不接收 Context，用内联 radix-2 FFT 替代）
  - [x] SubTask 6.1: 新建 `core-dsp/src/main/java/com/echovale/dsp/register/RegisterClassifier.java` 实现 `VoiceRegisterClassifier`
  - [x] SubTask 6.2: 无参构造器；额外方法 `acceptAudioFrame(float[])` 维护内部环形缓冲供频谱分析
  - [x] SubTask 6.3: 实现 `Register classify(PitchEvent event)`：
    - MIDI < 48 或 > 108 → NONE
    - MIDI >= 84 且 highFreqRatio > 0.6 → WHISTLE
    - MIDI 72-83 且 spectralFlatness > 0.4 → HEAD
    - MIDI 60-71 且 spectralFlatness 0.3-0.5 → FALSETTO
    - MIDI 60-71 且 spectralFlatness < 0.3 且基频稳定 → STRONG_MIX
    - MIDI 55-67 且 spectralFlatness 0.2-0.4 → WEAK_MIX
    - MIDI 48-67 且 spectralFlatness < 0.3 → CHEST
    - 其他 → NONE
  - [x] 验证：单元测试 10/10 通过，覆盖 7 种声区 + FFT 正确性

## 阶段 5：多级过滤
- [x] Task 7: 实现 `MinDurationFilter`（尾部发射策略：前 minFrames-1 帧输出 unvoiced 占位，达到 minFrames 后开始输出 voiced）
  - [x] SubTask 7.1: 新建 `core-dsp/src/main/java/com/echovale/dsp/smooth/MinDurationFilter.java` 实现 `PitchSmoother`
  - [x] SubTask 7.2: 维护 `consecutiveVoiced` 计数；达到 minFrames（默认 3，≈70ms）后透传 voiced，否则输出 unvoiced 占位
  - [x] 验证：单元测试 10/10 通过（短段丢弃、长段从第 minFrames 帧起 voiced、边界、reset、默认构造器、minFrames=1）

- [x] Task 8: 集成置信度门限过滤（架构调整：实现为 PitchSmoother 而非修改 PitchPipeline，便于 TDD 与并行开发）
  - [x] SubTask 8.1: 新建 `core-dsp/src/main/java/com/echovale/dsp/smooth/ConfidenceFilter.java` 实现 `PitchSmoother`；voiced 且 probability < threshold（默认 0.4）转 unvoiced
  - [x] 验证：单元测试 8/8 通过（未发声透传、高置信 voiced 透传、低置信转 unvoiced、边界、默认构造器、reset、时间戳保留）

## 阶段 6：管线装配
- [x] Task 9: 重构 `PitchPipeline` 支持双引擎（架构调整：通过 `PitchDetector` 接口注入，core-dsp 不依赖 Android）
  - [x] SubTask 9.1: 新增 `PitchDetector` 字段（接口，nullable）+ 6-arg 构造函数；原 5-arg 委托传 null
  - [x] SubTask 9.2: `detector != null` 时走自定义 AudioProcessor：`acceptFrame` + `poll` → 平滑链 → PitchEvent
  - [x] SubTask 9.3: `detector == null` 时保留原 YIN PitchProcessor 路径
  - [x] SubTask 9.4: 修正 `classifier.classify(pe)` 回写：两条路径均用 `withRegister(pe, classifier.classify(pe))` 构造带 register 的新事件；`stop()` 关闭 detector
  - [x] 验证：PitchPipelineDualEngineTest 5/5 通过；现有 PitchPipelineTest + PitchPipelineIntegrationTest 无回归

- [x] Task 10: 装配新分类器与过滤链
  - [x] SubTask 10.1: `MainActivity.startFile/startMic/startSystem` 中 `new NoOpClassifier()` 改为 `new RegisterClassifier()`；同时初始化 `CrepePitchDetector` 并通过新 6-arg 构造函数注入 `PitchPipeline`
  - [x] SubTask 10.2: `CaptureService.startPipeline` 同步修改（含静态 `confidenceThreshold` 字段供 MainActivity 配置）
  - [x] SubTask 10.3: 平滑链顺序改为：`ConfidenceFilter → MinDurationFilter → Median → Octave → OneEuro`（先丢低置信度和短段，再平滑）
  - [x] 验证：app 模块编译通过；CREPE 检测器 fallback 时自动回退 YIN

## 阶段 7：UI 可视化
- [x] Task 11: 激活 `drawCurve` 的 alpha 与声区着色
  - [x] SubTask 11.1: `drawCurve` 中按 `ev.getRegister().getColor()` 设置 curvePaint 颜色（NONE 时回退默认 colorAccentCyan）
  - [x] SubTask 11.2: 激活 alpha 计算，`curvePaint.setAlpha((int)(currentAlpha*255))` 替换硬编码 `setAlpha(255)`
  - [x] SubTask 11.3: register 切换时 flush 当前 path 并更换 Paint 配置（避免单 path 内颜色突变）
  - [x] 验证：app 模块编译通过

- [x] Task 12: 扩展 `drawIntersectionLabel` 显示声区
  - [x] SubTask 12.1: `drawIntersectionLabel` 末尾追加 `" · " + getDisplayName()`（如 "D4 293Hz · 强混"）
  - [x] SubTask 12.2: 新增 `registerDisplayEnabled` 字段 + `setRegisterDisplayEnabled` setter，关闭时仅显示音名
  - [x] 验证：app 模块编译通过

## 阶段 8：设置面板
- [x] Task 13: 新增设置项
  - [x] SubTask 13.1: `AppSettings` 新增 `KEY_CREPE_CONFIDENCE_THRESHOLD`（默认 0.4f）和 `KEY_REGISTER_DISPLAY_ENABLED`（默认 true）及 getter/setter
  - [x] SubTask 13.2: `SettingsSheet` 平滑组新增"置信度门限"滑块（0.30~0.70，步进 0.05）；显示组新增"声区显示"开关
  - [x] SubTask 13.3: `MainActivity.applySettingsToPianoRoll` 新增 `setRegisterDisplayEnabled` 调用；`onSmoothingChanged` 重建 `confidenceFilter`；`CaptureService.confidenceThreshold` 静态字段供 MainActivity 配置
  - [x] 验证：app 模块编译通过；设置变更通过回调即时生效

## 阶段 9：构建与端到端验证
- [x] Task 14: 端到端构建与测试
  - [x] SubTask 14.1: `./gradlew :app:assembleDebug` 构建通过（34.32MB APK）
  - [x] SubTask 14.2: `./gradlew :core-dsp:test` 全部通过（117/117 PASSED，含新增 47 个 v6 测试）
  - [x] SubTask 14.3: 修复 RegisterClassifier 音频帧喂入问题（VoiceRegisterClassifier 接口新增 default acceptAudioFrame 方法）
  - [ ] SubTask 14.4: 安装到 emulator-5554 验证（待用户操作）
  - [ ] SubTask 14.5: 安装到用户设备 192.168.5.236:45565（待用户操作）
  - [x] SubTask 14.6: 更新 README.md 添加 v6 说明（Bug 28-31、技术参数、工程约束、v6 总览章节）
  - [x] SubTask 14.7: 使用 git-commit skill 提交（commit 03aef83，120 文件，2387 insertions）

# Task Dependencies
- Task 2 依赖 Task 1（模型文件先就位才能测试加载）
- Task 4 依赖 Task 1（TFLite 依赖）和 Task 3（重采样器）
- Task 6 依赖 Task 5（频谱特征）
- Task 7、8 独立，可并行
- Task 9 依赖 Task 4（CREPE 检测器）
- Task 10 依赖 Task 6（分类器）和 Task 7（MinDurationFilter）
- Task 11、12 独立于 DSP 层，可并行（依赖 Task 2 的 PitchEvent.register 字段）
- Task 13 依赖 Task 9（管线接收门限）
- Task 14 依赖所有前置任务

# 并行机会
- Task 3（重采样器）与 Task 5（频谱特征）可并行
- Task 7（MinDurationFilter）与 Task 8（置信度门限）可并行
- Task 11（drawCurve）与 Task 12（交点标签）可并行
