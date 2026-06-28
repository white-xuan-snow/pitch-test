# Checklist

## 阶段 1：模型与依赖
- [x] `app/src/main/assets/models/crepe_tiny.tflite` 文件存在且约 5MB（实际 1.87MB，tiny 模型 487096 参数 × 4 字节 = 1.95MB，符合预期）
- [x] `app/build.gradle` 包含 `org.tensorflow:tensorflow-lite:2.14.0` 依赖
- [x] `app/build.gradle` 包含 `aaptOptions { noCompress "tflite" }`
- [x] `./gradlew :app:assembleDebug` 构建通过（BUILD SUCCESSFUL，34.32MB APK）

## 阶段 2：数据结构
- [x] `Register.java` 包含 7 个枚举值：NONE/CHEST/WEAK_MIX/STRONG_MIX/FALSETTO/HEAD/WHISTLE
- [x] 每个 Register 枚举值有 `displayName`（中文）和 `color`（ARGB 整数，因 core-dsp 是纯 Java 库不依赖 app 资源系统）属性
- [x] `colors.xml` 包含 6 种声区颜色资源
- [x] `PitchEvent.java` 新增 `register` 字段（Register 类型）
- [x] `PitchEvent` 原构造保持兼容（register 默认 NONE，内部委托 8-arg 构造）
- [x] `PitchEvent.getRegister()` getter 存在
- [x] 现有 PitchEvent 调用点编译通过无需修改

## 阶段 3：CREPE 检测器
- [x] `Resampler16k.java` 存在，`resample(float[])` 方法正确（1024→371 样本，4/4 测试通过）
- [x] `PitchDetector.java` 接口存在（core-dsp 纯 Java，可插拔引擎抽象）
- [x] `CrepeMath.java` 存在（纯 Java 数学：binToFrequency、parabolicInterp、argmax、decodeCrepeOutput，9/9 测试通过）
- [x] `CrepePitchDetector.java` 存在（app 模块，TFLite 实现）
- [x] 构造函数加载 tflite 模型，失败时 `fallback=true`
- [x] `acceptFrame` 累积 3 帧触发推理
- [x] `poll` 返回 Optional<PitchDetection>（frequency + confidence）
- [x] 推理逻辑：argmax + parabolic 插值
- [x] `close` 释放 Interpreter
- [x] 单元测试覆盖纯 Java 数学（CrepeMathTest 9/9 通过；TFLite 部分需端到端验证）

## 阶段 4：声区分类器
- [x] `SpectrumFeatures.java` 实现 `spectralFlatness` 和 `highFreqRatio`（5/5 测试通过）
- [x] 单元测试覆盖纯音和白噪声场景
- [x] `RegisterClassifier.java` 实现 `VoiceRegisterClassifier`
- [x] classify 方法按音高+频谱特征返回 7 种声区之一
- [x] 单元测试覆盖 7 种声区的典型组合（10/10 测试通过）
- [x] 内联 1024 点 radix-2 FFT 实现（无需 Android 依赖）

## 阶段 5：多级过滤
- [x] `MinDurationFilter.java` 实现 PitchSmoother（10/10 测试通过）
- [x] voiced→unvoiced 转换时检查段长度 < minFrames（默认 3 ≈ 70ms）则前 minFrames-1 帧输出 unvoiced 占位
- [x] 单元测试覆盖短段过滤和长段保留
- [x] `ConfidenceFilter.java` 实现 PitchSmoother（8/8 测试通过）；voiced 且 probability < threshold 转 unvoiced

## 阶段 6：管线装配
- [x] `PitchPipeline` 新增 6-arg 构造函数接收 `PitchDetector`（接口，nullable；非 Context，因 core-dsp 是纯 Java）
- [x] CREPE 初始化成功（detector != null）时走自定义 AudioProcessor 路径
- [x] CREPE 初始化失败（detector == null）时保留 YIN fallback
- [x] `classifier.classify(pe)` 返回值不再丢弃，通过 `withRegister(pe, register)` 构造带 register 的新 PitchEvent
- [x] `classifier.acceptAudioFrame(buffer)` 在 classify 前调用（VoiceRegisterClassifier 接口新增 default 方法）
- [x] `MainActivity` 装配 `RegisterClassifier` 替代 `NoOpClassifier`，通过 `buildDetector()` 注入 CREPE
- [x] `CaptureService` 同步装配（含静态 `confidenceThreshold` 字段）
- [x] 平滑链顺序：ConfidenceFilter → MinDurationFilter → Median → Octave → OneEuro
- [x] PitchPipelineDualEngineTest 5/5 通过（含 YIN 路径 register 回写验证）
- [ ] 模拟器录制 logcat 显示 "CREPE 引擎就绪" 或 "回退 YIN"（待端到端验证）

## 阶段 7：UI 可视化
- [x] `drawCurve` 按 `ev.getRegister().getColor()` 设置曲线颜色（NONE 回退默认 colorAccentCyan）
- [x] `drawCurve` 激活 alpha 计算（probability 0→1 映射 alpha 0→255）
- [x] 曲线段 register 切换时 flush path 并更换 Paint 配置
- [ ] 低置信度段曲线视觉变淡（待端到端验证）
- [ ] 不同声区段颜色不同（待端到端验证）
- [x] `drawIntersectionLabel` 在音名旁显示声区中文名（"D4 293Hz · 强混" 格式）
- [x] `registerDisplayEnabled` 字段 + setter 存在
- [x] 关闭开关时仅显示音名

## 阶段 8：设置面板
- [x] `AppSettings` 包含 `KEY_CREPE_CONFIDENCE_THRESHOLD`（默认 0.4f）
- [x] `AppSettings` 包含 `KEY_REGISTER_DISPLAY_ENABLED`（默认 true）
- [x] `SettingsSheet` 平滑组有"置信度门限"滑块（0.30~0.70，步进 0.05）
- [x] `SettingsSheet` 显示组有"声区显示"开关
- [x] `MainActivity.applySettingsToPianoRoll` 应用 `setRegisterDisplayEnabled`
- [x] `onSmoothingChanged` 回调重建 `confidenceFilter`；`CaptureService.confidenceThreshold` 静态字段供配置
- [ ] 调整门限后录制行为变化（待端到端验证）

## 阶段 9：端到端验证
- [x] `./gradlew :app:assembleDebug` 构建通过（34.32MB APK）
- [x] `./gradlew :core-dsp:test` 全部通过（117 个测试 PASSED，0 FAILED）
- [ ] emulator-5554 导入参考音频，曲线渲染正确（待用户在模拟器验证）
- [ ] 低置信度段曲线变淡可见（待端到端验证）
- [ ] 声区颜色切换正确（待端到端验证）
- [ ] 无短跳变（曲线连续）（待端到端验证）
- [ ] 交点标签显示声区中文名（待端到端验证）
- [ ] 麦克风实时录制 10 秒无卡顿（待端到端验证）
- [ ] 已安装到用户设备 192.168.5.236:45565（待用户安装）
- [x] README.md 已更新 v6 说明（新增 Bug 28-31、技术参数、工程约束、v6 总览章节）
- [x] 已用 git-commit skill 提交（commit 03aef83）

## 用户原始需求覆盖检查
- [x] 需求 1（更精细化音高提取）：CREPE tiny 模型替换 YIN（PitchDetector 接口双引擎，null 时回退 YIN）
- [x] 需求 2（置信度 + UI 颜色浅淡）：drawCurve alpha 透明度激活（probability 0→1 映射 alpha 0→255）
- [x] 需求 3（准确）：CREPE 精度 + ConfidenceFilter + MinDurationFilter 多级过滤
- [x] 需求 4（过滤误差音高避免割裂）：MinDurationFilter（短段丢弃）+ ConfidenceFilter（低置信转 unvoiced）
- [x] 需求 5（音区分析显示在交点旁）：RegisterClassifier 7 类声区分类 + drawIntersectionLabel 末尾追加声区中文名
