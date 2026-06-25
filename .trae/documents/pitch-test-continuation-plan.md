# 音高测试 Android App — 延续执行计划 v2

> 本计划承接已获批的 `android-pitch-test-app-plan.md`（决策 D1–D11 仍有效），根据本轮磁盘实况更新进度与下一步。
> 工作方式：**TDD 红-绿-重构**（`:core-dsp` 纯 JVM）、**Conventional Commits**、**README 文档先行**、对已有源文件只做精准修改（SearchReplace），新文件用 Write。
> 涉及技能：test-driven-development、git-commit、brainstorming（已在上轮完成 4 问 4 答）、frontend-design（Stage 3 落地暗色录音棚美学）。

---

## 一、需求复述（确认版，不变）

竖屏 Android 音高测试 App（Java，minSdk 34 / Android 14+）。三种实时滚动音频输入——麦克风、导入文件、系统播放音频（AudioPlaybackCapture）——统一转单声道 float 44100Hz PCM，经 TarsosDSP **YIN** 提取基频，转科学音名（C4=中央 do），概率门限→中值→One-Euro 平滑去抖，UI 用横向时间轴+纵向音名网格的**钢琴卷帘**实时滚动。声区分类（真声/弱混/强混/假声）做成**可插拔接口先搁置**，首版只出音高。音频仅内存短片段。

## 二、当前状态（本轮已核对磁盘实况）

工程根：`C:\Users\30531\AppData\Roaming\TRAE SOLO CN\ModularData\ai-agent\work-mode-projects\6a3ccc1dcf6250ae131c17fb`

**已完成并提交（git log 已验证 3 个 commit）：**
- `4a79a4f` chore: scaffold gradle multi-module project with offline deps
- `8ca1ce0` build: fix vendored hamcrest pom for offline resolution
- `fccc661` feat(dsp): add frequency-to-note converter

**Stage 0：✓ 全部收尾完成。** `app/build.gradle` 已切 JUnit4、`viewBinding false`；离线 `libs/` 仓库（TarsosDSP core 2.5 / JUnit 4.13.2 / hamcrest-core 1.3，POM 自包含无 parent）；`:core-dsp:test` 离线可跑。

**Stage 1 进行中：**
- ✓ `Note` + `PitchToNoteConverter`：6 测试全绿，已提交。
- ◐ `PitchDetection`（值对象，已写）、`PitchSmoother`（接口，已写）、`MedianPitchSmoother`（**stub，process 返回 unvoiced**，已写）、`MedianPitchSmootherTest`（4 测试，已写）——**尚未跑 RED**。

**关键阻塞（D11 扩展）：** `:app:assembleDebug` 离线不可用——本机 Gradle 缓存内**零 AndroidX AAR**（appcompat/material/constraintlayout 的 POM 元数据能解析，AAR 二进制从未下载）。`:core-dsp` 纯 Java 离线完全可用；凡是需要 `:app` 编译的 Stage 2+ 代码，必须先解决此阻塞。

## 三、沿用决策（D1–D11，节选）

| # | 决策 | 取值 |
|---|------|------|
| D1 | 统一音频格式 | 44100Hz 单声道 float |
| D2 | 前台服务类型 | `mediaProjection\|microphone` |
| D3 | 平滑分层 | 概率门限(0.9)→中值(window5)→One-Euro(mincutoff≈1.0,beta≈0.05) |
| D4 | 渲染 | SurfaceView + 独立 RenderThread |
| D5 | 卷帘音域 | C3–C6（3 八度），双指缩放 |
| D6 | 平滑偏好 | 偏低延迟 |
| D7 | 文件源出声 | AudioTrack 监听 + 静音开关 |
| D8 | 内存回看 | 最近 30s 环形缓冲 |
| D9 | 声区接口 | `Register classify(PitchEvent)` |
| D10 | UI 美学 | 暗色"录音棚控制台" |
| D11 | 离线构建 | vendored libs/ + JUnit4 |

## 四、立即可执行：Stage 1 剩余 TDD 循环

> 严格 TDD：先写失败测试→**跑测试确认失败原因正确**→写最小实现→跑通→重构。每单元完成后 Conventional Commit。

### 单元 A：MedianPitchSmoother（RED 待验证 → GREEN）
- **RED 验证**：`.\gradlew.bat --offline --no-daemon :core-dsp:test`。stub 对所有输入返回 unvoiced，预期：
  - `lowProbability_outputIsUnvoiced` ✓ 通过（断言未发声）
  - `highProbability_staysVoiced` ✗ 失败（断言发声）
  - `outlierFrequency_replacedByMedian` ✗ 失败（0≠440）
  - `constantFrequency_staysStable` ✗ 失败（0≠440）
  - 即 3 失败 1 通过 = 失败原因正确。
- **GREEN 实现**（SearchReplace 替换 `MedianPitchSmoother.process` stub）：
  - 若 `!input.isVoiced() || input.getProbability() < probabilityThreshold` → 返回 `PitchDetection.unvoiced(ts)`。
  - 否则：频率写入环形 `window[nextIdx]`，`size=min(size+1,windowSize)`，`nextIdx=(nextIdx+1)%windowSize`；拷贝已填部分排序取中值（偶数取中间两数均值）；返回 `new PitchDetection(median, input.getProbability(), ts)`。
- **验证 GREEN**：4 测试全绿。
- **提交**：`feat(dsp): median pitch smoother with probability gate`

### 单元 B：OneEuroPitchSmoother（完整 TDD 循环）
- **新文件**：`OneEuroPitchSmoother.java`（`.../smooth/`）、`OneEuroPitchSmootherTest.java`。
- **测试用例**：
  1. `constantInput_outputStable` — 连续喂 440×20 帧（每 10ms），断言输出 ≈440±1。
  2. `noisyInput_varianceReduced` — 喂 440±随机(±20Hz)，断言输出标准差 < 输入标准差。
  3. `unvoicedInput_passesThrough` — 喂未发声帧，断言输出未发声。
  4. `reset_clearsState` — 处理若干帧后 reset，再喂 440，断言首帧 ≈440（无残留）。
- **实现要点**（1€ 滤波器）：
  - `alpha(cutoff,dt) = 2·π·cutoff·dt / (2·π·cutoff·dt + 1)`；`lowpass(prev,val,a) = a·val + (1-a)·prev`。
  - `process`：未发声→返回未发声并置 `hasPrev=false`（断流后重新初始化）；发声且 `!hasPrev`→直接透传并记录；否则 `dt=max(t-prevT,1e-5)`，`dx=(freq-prevFreq)/dt`，`edx=lowpass(prevDx,dx,alpha(dcutoff=1.0,dt))`，`cutoff=mincutoff+beta·|edx|`，`filteredFreq=lowpass(prevFreq,freq,alpha(cutoff,dt))`。
  - 构造参数：`(mincutoff=1.0, beta=0.05, dcutoff=1.0)`（对齐 D6）。
- **提交**：`feat(dsp): one-euro pitch smoother`

### 单元 C：VoiceRegisterClassifier 接口 + NoOpClassifier（契约 TDD）
- **新文件**：`register/PitchEvent.java`、`register/VoiceRegisterClassifier.java`、`register/Register.java`（枚举 NONE/CHEST/WEAK_MIX/STRONG_MIX/FALSETTO）、`register/NoOpClassifier.java`、对应测试。
- **PitchEvent**：不可变值对象，字段 `timeMs,frequency,midi,noteName,cents,probability,voiced` + `unvoiced(timeMs)` 工厂 + getter。
- **测试用例**：`noOpClassifier_returnsNone`（任意 voiced 事件 → NONE）；`noneIsDefault`。
- **实现**：`NoOpClassifier.classify` 恒返回 `NONE`。
- **提交**：`feat(dsp): pluggable voice register classifier interface`

### 单元 D：PitchPipelineTest 集成（纯 JVM，验证 TarsosDSP 接入无需设备）
- **新文件**：`PitchPipelineTest.java`（`core-dsp/src/test/.../`）。
- **已验证可用 API**（`jar tf core-2.5.jar` 确认）：`be.tarsos.dsp.AudioDispatcher`、`be.tarsos.dsp.io.TarsosDSPAudioInputStream`、`be.tarsos.dsp.io.UniversalAudioInputStream`、`be.tarsos.dsp.pitch.PitchProcessor`、`PitchProcessor$PitchEstimationAlgorithm`、`PitchDetectionHandler`、`PitchDetectionResult`。
- **测试用例**：`sineWave440_detectsApproximately440`
  - 生成 1s 440Hz 正弦 float[]（44100 采样，振幅 0.5）。
  - 实现一个 `FloatArrayAudioInputStream implements TarsosDSPAudioInputStream`（`read(float[],int,int)` 从内部数组拷贝，`skip`/`close`/`getFormat` 各就位），或用 `UniversalAudioInputStream` 包装 float→byte 流。
  - `new AudioDispatcher(stream, 2048, 1024)` + `addAudioProcessor(new PitchProcessor(PitchEstimationAlgorithm.YIN, 44100, 2048, handler))`；`dispatcher.run()`（阻塞，测试线程内即可）。
  - handler 收集所有 `PitchDetectionResult`，断言 >50% 帧 freq∈[438,442]。
- **提交**：`test(dsp): yin integration on 440hz sine`

> Stage 1 完成标志：`:core-dsp:test` 全绿（音名转换 6 + 中值 4 + One-Euro 4 + 声区 2 + 集成 1 = 17 测试）。更新 README「数据处理模块」段。

## 五、Stage 2–6（沿用获批计划，附本轮调研落地的实现要点）

### Stage 2：音频源抽象与文件源
- **前置**：解决 AndroidX AAR 阻塞（见第七节），否则 `:app` 代码写完无法编译验证。
- `AudioSource` 接口（`start(Consumer<float[]> sink)/stop()/SourceKind`）+ `PcmFrameQueue`（`BlockingQueue<float[]>`）+ `PcmFrameQueueInputStream implements TarsosDSPAudioInputStream`（push→pull 适配）。
- `FileDecodeSource`：`MediaExtractor`+`MediaCodec` 同步解码循环；处理 `INFO_OUTPUT_FORMAT_CHANGED`；PCM16→单声道 float；必要时线性重采样到 44100；EOS 通知。出声用 `AudioTrack`（带静音开关，D7）。
- `PitchPipeline`：持 `AudioDispatcher` 线程 + `PitchProcessor(YIN)`，handler 经 `MedianPitchSmoother`→`OneEuroPitchSmoother`→`PitchToNoteConverter` 组装 `PitchEvent` 回调 UI。
- 先用文本控件打印"检测到 A4 440.1Hz"验证闭环。
- 提交：`feat(capture): file decode source`、`feat(pitch): pipeline wiring`。

### Stage 3：钢琴卷帘可视化（frontend-design 落地）
- `PianoRollView extends SurfaceView`（`app/.../ui/`），`RenderThread` 按 FPS 绘制：纵向白/黑键网格+音名（C3–C6）、横向时间轴（px/s 可调）、右侧"现在"游标、发声段圆角矩形按 cents/概率着色、未发声留空、超时左移出屏。
- `PitchEvent` 经 ~16ms 节流队列送渲染线程。
- **美学（D10）**：深炭灰背景 `#0E1116`、电光青 `#38E1C3`（发声曲线）、暖琥珀 `#F2A65A`（游标/未发声占位）；音名用 `sans-serif-condensed` 变体；游标处轻辉光；颜色/尺寸集中在 `colors.xml`/`dimens.xml`/`themes.xml`。
- 文件源回放时卷帘实时滚动验证闭环。
- 提交：`feat(ui): piano-roll surface view`。

### Stage 4：麦克风源 + 前台服务
- `CaptureService`（前台服务）：通知通道、`startForeground`（类型 `microphone`）、生命周期托管活跃 `AudioSource`，源切换停旧启新。
- `MicrophoneSource`：`AudioRecord`(MIC,44100,单声道,PCM_FLOAT) 读循环→队列。
- Activity：运行时申请 `RECORD_AUDIO`/`POST_NOTIFICATIONS`→`startForegroundService`→绑定→选"麦克风"。
- 提交：`feat(capture): microphone source`、`feat(service): foreground capture service`。

### Stage 5：系统音频源（AudioPlaybackCapture，本轮调研已落地写法）
- 顺序：先 `startForeground`（`mediaProjection` 类型）再 `getMediaProjection`（Android 14 强制）。
- `SystemAudioSource` 流程（源自掘金实践 [1]）：
  - `MediaProjectionManager.createScreenCaptureIntent()`→`startActivityForResult`→用户同意。
  - `getMediaProjection(resultCode, data)`。
  - `AudioPlaybackCaptureConfiguration.Builder(mp).addMatchingUsage(USAGE_MEDIA).addMatchingUsage(USAGE_GAME).addMatchingUsage(USAGE_UNKNOWN).build()`。
  - `AudioRecord.Builder().setAudioFormat(44100/单声道/PCM_FLOAT).setAudioPlaybackCaptureConfig(config).build()`→读循环→队列。
- Manifest 已有 `allowAudioPlaybackCapture=true` 需确认；异常提示（用户拒绝、目标应用 opt-out 采空）。
- 提交：`feat(capture): system audio source`。

### Stage 6：声区接口落地 + 内存片段 + 收尾
- 接 `VoiceRegisterClassifier`(NoOp)，UI 角落预留位（暂显"声区分析：待接入"）。
- `ClipBuffer`：内存环形缓冲，最近 30s PCM + 对应 `PitchEvent` 轨迹，"回看最近片段"按钮（仅内存不落盘）。
- 错误处理/日志：各源异常统一上报 `PitchPipeline` 回调并日志；服务崩溃自恢复。
- 性能：限制 UI 事件频率、SurfaceView 帧率、队列容量与背压。
- README 定稿：通俗中文功能说明、三源用法、权限说明、参数表、已知限制。
- 提交：`feat(register): pluggable interface scaffold`、`feat(clips): in-memory ring buffer`、`docs: finalize README`。

## 六、技能工作流对齐

- **test-driven-development**：每个 Stage 1 单元严格 RED→验证失败→GREEN→验证通过→REFACTOR；不在测试前写实现代码。
- **git-commit**：每单元/每阶段一次 Conventional Commit（type[scope]: desc），分析 diff 后提交，不 force、不 amend。
- **brainstorming**：上轮已完成 4 问 4 答（声区后做、三源实时、钢琴卷帘、短时内存），本轮不重复追问。
- **frontend-design**：Stage 3 落地暗色录音棚控制台美学，避免白底紫渐变等套路配色，聚焦"流动时间线"高光时刻。
- **用户规则**：README 文档先行（根目录已有骨架，每阶段末更新）；对已有文件只精准修改；同一错误两次未解决则停止并给三方案。

## 七、阻塞与缓解（AndroidX AAR 离线）

**事实**：本机 Gradle 缓存零 AndroidX AAR，`:app:assembleDebug` 离线必失败；`:core-dsp:test` 不受影响（纯 Java）。

**进入 Stage 2 前必须解决**（三方案，优缺点）：
1. **一次性联网 `:app:assembleDebug`**（推荐）：有网络时跑一次在线构建，把 appcompat/material/constraintlayout 等 AAR 灌入 Gradle 缓存，之后离线可复现。最省事、最标准。
2. **手工 vendor AAR 到 `libs/`**：把所需 AAR + POM 放进本地仓库。可控但传递依赖多、维护成本高。
3. **削减 :app 依赖**：去掉 appcompat/material，改纯 Activity+Canvas。改动大、违背已选美学方向，不推荐。

> 若当前仍无网络：Stage 1（纯 `:core-dsp`）可完整推进并提交；Stage 2+ 的 `:app` 代码可先编写但无法编译验证，待缓存就绪后再统一构建。执行时按实际网络情况选择。

## 八、验证步骤

1. `:core-dsp` 单测全绿（17 测试）：`.\gradlew.bat --offline --no-daemon :core-dsp:test`。
2. `:app` 编译通过（阻塞解决后）：`.\gradlew.bat --offline --no-daemon :app:assembleDebug`。
3. 文件源导入 440Hz wav，卷帘实时滚动显示 A4，cents 趋近 0。
4. 麦克风源实时哼唱 do re mi，卷帘随唱随画、无卡顿；静音段留空。
5. 系统源播放音乐 App，授权后卷帘显示旋律音高；opt-out 应用给出提示。
6. 30s 回看按钮可回看最近片段。
7. README 含完整中文功能说明与参数表；提交历史符合 Conventional Commits。

## 九、参考资料

1. AudioPlaybackCapture + AudioRecord 内录实践（MediaProjection→AudioPlaybackCaptureConfiguration.Builder→setAudioPlaybackCaptureConfig）：https://juejin.cn/post/7211400484104306743
2. TarsosDSP Android 音高检测（PitchDetectionHandler + AudioDispatcher）：https://cloud.tencent.com.cn/developer/article/1156294
3. Android 14 前台服务类型细分（microphone/mediaProjection 强制）：https://juejin.cn/post/7302268383316181019
4. TarsosDSP GitHub（core/io、PitchProcessor）：https://github.com/JorenSix/TarsosDSP
