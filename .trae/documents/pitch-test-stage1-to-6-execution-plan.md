# 音高测试 Android App — 执行计划（Stage 1 收尾 → Stage 6）

> 状态：**已获批，待执行**。本计划承接 `android-pitch-test-app-plan.md`（D1–D11 沿用），本轮已核对磁盘实况并用官方文档核实 Android 14 三项关键技术时序，新增 D12–D17。
> 工作方式：TDD 红-绿-重构（`:core-dsp` 纯 JVM）、Conventional Commits、README 文档先行、对已有源文件只做精准修改。

---

## 一、摘要

竖屏 Android 音高测试 App（Java，minSdk 34 / Android 14+）。三种实时滚动音频输入——麦克风、导入文件（MediaCodec 流式解码）、系统播放音频（AudioPlaybackCapture）——统一转为单声道 float 44100Hz PCM，经 TarsosDSP **YIN** 提取基频，转科学音名（C4=中央 do），过平滑链（概率门限→中值→八度一致性→One-Euro）去抖，UI 用横向时间轴 + 纵向音名网格的钢琴卷帘实时滚动。声区分类做可插拔接口先搁置。音频仅内存 30s 短片段。

本计划覆盖：①Stage 1 收尾（验证 17 测试、提交 Unit D、更新 README）；②AndroidX 离线缺口用一次性联网解决；③Stage 2–6 落地，纯逻辑下沉 `:core-dsp` 做 TDD，设备代码做 `:app` 薄包装。

---

## 二、现状分析（已核对磁盘实况）

工程根：`C:\Users\30531\AppData\Roaming\TRAE SOLO CN\ModularData\ai-agent\work-mode-projects\6a3ccc1dcf6250ae131c17fb`

**git 已提交 7 个 commit**（最新 `b05a8a9 feat(dsp): pluggable voice register classifier interface`）。Stage 0 脚手架完成；Stage 1 的 Unit A/B/C（MedianPitchSmoother、OneEuroPitchSmoother、VoiceRegisterClassifier）已实现并提交。

**未提交（git status 恰好 3 个，对应 Unit D）：**
- ` M core-dsp/build.gradle` — 仅新增 `showStandardStreams = true`
- `?? core-dsp/src/test/java/com/echovale/dsp/FloatArrayAudioInputStream.java` — float[]→16bit 小端 PCM 适配 `TarsosDSPAudioInputStream`（`TarsosDSPAudioFormat` 参数已修正为 `(sampleRate,16,1,true,false)` 即 signed/little-endian）
- `?? core-dsp/src/test/java/com/echovale/dsp/PitchPipelineTest.java` — 440Hz 正弦→YIN 集成测试（已本地验证 43/43 帧 pitched，pitch≈440.02Hz）

**测试清单（17 = 6+4+4+2+1）：**

| 测试类 | 用例 | 已提交 |
|---|---|---|
| `PitchToNoteConverterTest` | 6（C4/A4/A5/C0/sharpA4/未发声） | ✓ |
| `MedianPitchSmootherTest` | 4（低概率/高概率/离群剔除/恒定稳定） | ✓ |
| `OneEuroPitchSmootherTest` | 4（恒定/阶跃收敛/未发声透传/reset） | ✓ |
| `NoOpClassifierTest` | 2（voiced→NONE / unvoiced→NONE） | ✓ |
| `PitchPipelineTest` | 1（440Hz 正弦 YIN 集成） | ✗ Unit D |

**关键阻塞：** `:app:assembleDebug` 离线不可用——本机 Gradle 缓存（`~/.gradle/caches/modules-2/files-2.1/`）零 `androidx.appcompat`/`androidx.constraintlayout`/`com.google.android.material` AAR。`:core-dsp` 纯 Java 离线完全可用。

---

## 三、假设与决策

| # | 决策 | 取值 | 依据 |
|---|------|------|------|
| D1 | 统一音频格式 | 44100Hz 单声道 float | 不变 |
| D2 | 前台服务类型 | `mediaProjection\|microphone` | 不变 |
| D3 | 平滑分层 | 概率门限(0.9)→中值(window5)→One-Euro(1.0/0.05) | 不变 |
| **D3a** | **八度一致性（新增）** | 中值后、One-Euro 前插 `OctaveConsistencyFilter`，对 EWMA 参考的倍/半频跳变做 snap | YIN 八度误差的补充防线，不改变 D3 主链 |
| D4 | 渲染 | SurfaceView + 独立 RenderThread | 不变 |
| D5 | 卷帘音域 | C3–C6，双指缩放 | 不变 |
| D6 | 平滑偏好 | 偏低延迟 | 不变 |
| D7 | 文件源出声 | AudioTrack 监听 + 静音开关 | 不变 |
| D8 | 内存回看 | 最近 30s 环形缓冲 | 不变 |
| D9 | 声区接口 | `Register classify(PitchEvent)` | 不变 |
| D10 | UI 美学 | 暗色"录音棚控制台"（#0E1116 + 电光青 #38E1C3 + 暖琥珀 #F2A65A） | 不变 |
| D11 | 离线构建 | vendored libs/ + JUnit4 | 不变 |
| **D12** | **AndroidX 缺口（新增）** | **一次性联网 `:app:assembleDebug` 灌缓存，之后恢复 `--offline`** | 用户已决定 |
| **D13** | **PCM 格式（新增）** | 麦克风/系统源优先请求 `ENCODING_PCM_FLOAT`，不支持则降级 `PCM_16BIT` 走 `PcmConverters` | 文件源 MediaCodec 多输出 PCM_16BIT，统一经转换器 |
| **D14** | **可测逻辑下沉（新增）** | `AudioSource` 接口、`PcmFrameQueue`、`PcmFrameQueueInputStream`、`PitchPipeline`、`PcmConverters`、`LinearResampler`、`ClipBuffer`、`OctaveConsistencyFilter` 全部进 `:core-dsp` | 仅依赖 TarsosDSP + java.util.concurrent，可纯 JVM TDD |
| **D15** | **队列背压（新增）** | `PcmFrameQueue` 固定容量，满时丢最旧帧（poll+offer） | 实时优先低延迟 |
| **D16** | **MediaProjection 一次性（新增）** | 每次系统源会话用全新 Intent 取全新实例，用一次即停 | Android 14：复用抛 SecurityException |
| **D17** | **前台服务源切换（新增）** | 麦克风↔系统源切换需 stopForeground→重启服务改类型；文件源不进服务 | Android 14 严查 startForeground 5s 内类型匹配 |

---

## 四、Stage 1 收尾

### 4.1 验证 17 测试全绿
**命令**（`:core-dsp` 纯 Java，不受 AndroidX 阻塞）：
```
.\gradlew.bat --offline --no-daemon :core-dsp:test
```
**预期**：17 全绿。`PitchPipelineTest.sineWave440_detectsApproximately440` 通过（>50% 帧 freq∈[438,442]）。
**若 YIN 检测率不足**：当前 `TarsosDSPAudioFormat(sampleRate,16,1,true,false)` 已核对正确；仍失败则方案 A 缓冲调 4096；方案 B 放宽至 ±5Hz；两次未解决则停止给三方案。

### 4.2 提交 Unit D
精准 add 3 个文件：
```
git add core-dsp/src/test/java/com/echovale/dsp/FloatArrayAudioInputStream.java core-dsp/src/test/java/com/echovale/dsp/PitchPipelineTest.java core-dsp/build.gradle
git commit -m "test(dsp): yin integration on 440hz sine"
```

### 4.3 更新 README.md「数据处理模块」段
**文件**：`README.md`。**改什么**：在「七、已知限制」前插入新节「数据处理模块（core-dsp）」，记录已测逻辑、关键参数（概率门限 0.9 / 中值窗口 5 / One-Euro 1.0·0.05 / A4=440Hz=MIDI69 / 缓冲 2048·hop 1024）、17 条测试清单与命令、通俗说明。**怎么做**：精准插入，不重写全文。
**提交**：`docs: document core-dsp data processing module`

**Stage 1 完成标志**：`:core-dsp:test` 17 绿 + Unit D 提交 + README 提交。

---

## 五、AndroidX 离线缺口解决（D12）

**操作**：首次构建去 `--offline`，让 Gradle 下载并缓存 appcompat1.7.1/material1.13.0/constraintlayout2.2.1 及全部传递依赖：
```
.\gradlew.bat --no-daemon :app:assembleDebug
```
**验证缓存就绪**：联网成功后立即离线复跑：
```
.\gradlew.bat --offline --no-daemon clean :app:assembleDebug
```
**预期**：离线 BUILD SUCCESSFUL。若离线仍报缺失，记录坐标后定向 `:app:dependencies` 排查补拉。

**注意**：`settings.gradle` 已含 `google()`/`mavenCentral()`/`gradlePluginPortal()`；TarsosDSP 已 vendored 在 `libs/`（本地仓库优先级在前，不受影响）。之后所有 `:app` 构建一律 `--offline --no-daemon`。
**网络不可用时**：`:core-dsp` 仍可完整推进；`:app` 代码可先写但无法编译验证。两次失败则停止，三方案：①手动 vendor 缺失 AAR；②削减依赖改纯 Activity+Canvas（违 D10，不推荐）；③锁定到本机已缓存版本。

---

## 六、TDD 放置策略（D14）

凡仅依赖 TarsosDSP + JDK（含 java.util.concurrent）的逻辑 → `:core-dsp` 先写测试；凡依赖 Android 框架 API 的 → `:app` 薄包装，靠集成/真机验证。

| 组件 | 模块 | 包路径 | 可纯 JVM 测 |
|------|------|--------|------------|
| `PcmConverters` | `:core-dsp` | `com.echovale.dsp.audio` | ✓ |
| `LinearResampler` | `:core-dsp` | `com.echovale.dsp.audio` | ✓ |
| `PcmFrameQueue` | `:core-dsp` | `com.echovale.dsp.queue` | ✓ |
| `PcmFrameQueueInputStream` | `:core-dsp` | `com.echovale.dsp.queue` | ✓ |
| `PitchPipeline` | `:core-dsp` | `com.echovale.dsp.pipeline` | ✓ |
| `OctaveConsistencyFilter` | `:core-dsp` | `com.echovale.dsp.smooth` | ✓ |
| `ClipBuffer` | `:core-dsp` | `com.echovale.dsp.queue` | ✓ |
| `AudioSource` 接口 + `SourceKind` | `:core-dsp` | `com.echovale.dsp.source` | ✓（假源） |
| `FileDecodeSource` | `:app` | `com.echovale.audio` | ✗ |
| `MicrophoneSource` | `:app` | `com.echovale.audio` | ✗ |
| `SystemAudioSource` | `:app` | `com.echovale.audio` | ✗ |
| `PianoRollView` | `:app` | `com.echovale.ui` | ✗ |
| `CaptureService` | `:app` | `com.echovale.service` | ✗（改已有 stub） |

---

## 七、Stage 2：音频源抽象 + 文件源 + 管线接线

> 前置：第五节 AndroidX 联网灌缓存已完成。

### 7.1 `:core-dsp` 新增可测逻辑（TDD，逐类红-绿-重构）

**`PcmConverters`** — `core-dsp/src/main/java/com/echovale/dsp/audio/PcmConverters.java` + 测试
- `pcm16ToFloat(byte[] pcmLe, off, frames, channels, float[] outMono)`：short 小端→`s/32768f`→多声道求均值降混；`floatToPcm16` 反向。
- 测试：幅值正确（32767→≈1.0）、立体声降混为均值、clip 越界、往返误差<1e-4。

**`LinearResampler`** — `.../audio/LinearResampler.java` + 测试
- 线性插值 `ratio=srcRate/dstRate`，状态化保留末样本支持跨 buffer 连续。
- 测试：44100→44100 恒等；48000→44100 长度/频率不变；96000→44100；跨 buffer 连续性；22050→44100 上采样。

**`PcmFrameQueue`** — `.../queue/PcmFrameQueue.java` + 测试
- `ArrayBlockingQueue<float[]>(capacity)`；`offer` 满时 `poll()` 丢最旧再 `offer`（D15）；`take()` 阻塞；`close()` 唤醒。
- 测试：顺序取出、超容量丢最旧、关闭后 take 不永久阻塞、小规模并发线程安全。

**`PcmFrameQueueInputStream`** — `.../queue/PcmFrameQueueInputStream.java` + 测试
- 实现 `TarsosDSPAudioInputStream`；当前帧 float→16bit 小端字节填 buffer，耗尽 `queue.take()` 取下一帧；`getFormat()` 返 44100/16/1/signed/little-endian。
- 测试：N 帧读出字节总量正确、字节解码回 float≈原值、空队列 read 阻塞（超时断言）、close 后 read 返 -1。

**`AudioSource` 接口 + `SourceKind`** — `.../source/AudioSource.java`、`SourceKind.java`
- `interface AudioSource { void start(Consumer<float[]> sink); void stop(); SourceKind kind(); }`；`enum SourceKind { MICROPHONE, FILE, SYSTEM }`；附 `FakeAudioSource`（测试用）。

**`PitchPipeline`** — `.../pipeline/PitchPipeline.java` + 测试
- 构造 `(AudioSource, PitchSmoother... chain, VoiceRegisterClassifier, Consumer<PitchEvent> sink)`。
- `start()`：建 `PcmFrameQueue`，`AudioSource.start(queue::offer)`，建 `PcmFrameQueueInputStream`，`new AudioDispatcher(stream,2048,1024)` + `PitchProcessor(YIN,44100,2048,handler)`，起专用线程 `dispatcher.run()`。
- handler：`PitchDetectionResult`→`PitchDetection`→平滑链（Median→Octave→OneEuro）→`PitchToNoteConverter`→组 `PitchEvent`→`classifier.classify`→`sink.accept`。
- `stop()`：`AudioSource.stop()` + `queue.close()` + 中断 dispatcher 线程。
- 测试：`FakeAudioSource` 推 1s 440Hz 正弦（分帧），断言多数 voiced 且 noteName="A4"、freq∈[438,442]。

**`OctaveConsistencyFilter`**（D3a）— `.../smooth/OctaveConsistencyFilter.java` + 测试
- `implements PitchSmoother`；维护 voiced 输出 EWMA `ref`(α=0.2)；输入 voiced 且 `ratio=f/ref` 落 [1.9,2.1]→输出 `f/2`，落 [0.45,0.55]→输出 `f*2`，否则透传并更新 `ref`；未发声透传+重置。
- 测试：稳态 440 后突入 880→≈440；突入 220→≈440；渐变 440→494 不误 snap；未发声透传；reset 清状态。

**提交粒度**：每类一个 `feat(dsp): ...` / `test(dsp): ...`。

### 7.2 `:app` 文件源（薄包装）

**`FileDecodeSource`** — `app/src/main/java/com/echovale/audio/FileDecodeSource.java`
- MediaExtractor 选 audio track → `MediaCodec.createDecoderByType` → 同步循环：`dequeueInputBuffer` 喂 `extractor.readSampleData`，EOS 置 `BUFFER_FLAG_END_OF_STREAM`；`dequeueOutputBuffer` 处理 `INFO_OUTPUT_FORMAT_CHANGED`（以输出格式为准读采样率/声道/编码），输出 PCM16→`PcmConverters`→`LinearResampler` 到 44100→`sink.accept`。
- 用 `getInputBuffer(id)`/`getOutputBuffer(id)`（API 21+），不用废弃 API；超时 10000μs。
- 出声监听（D7）：PCM 喂 `AudioTrack`(STREAM_MUSIC,44100,mono,PCM_16BIT)，带静音开关。
- 异常 `IOException`/`IllegalStateException` 上报回调 + Log.e。

### 7.3 管线接线 + 文本验证
- `MainActivity` 临时加"选文件"按钮（`ActivityResultContracts.OpenDocument`，mime `audio/*`），选完构造 `FileDecodeSource` + `PitchPipeline`，回调把 `PitchEvent.toString()` 显示到 `tvStatus`。
- **验证**：导入 440Hz wav，显示"检测到 A4 440.xHz"。
**提交**：`feat(capture): file decode source`、`feat(pitch): pipeline text validation`

---

## 八、Stage 3：钢琴卷帘可视化（D4 + D10）

**`PianoRollView`** — `app/src/main/java/com/echovale/ui/PianoRollView.java`
- `extends SurfaceView implements SurfaceHolder.Callback`；内部 `RenderThread` 循环 `lockHardwareCanvas()`（失败回退 `lockCanvas`）→ 绘制 → `unlockCanvasAndPost`，~33ms 节流 30fps，`running` 标志控制。
- `surfaceCreated` 启动线程，`surfaceDestroyed` 置 `running=false` 并 `join()`。
- 绘制：纵向 C3–C6（36 键）白/黑键明暗分区 + 左侧音名（`sans-serif-condensed`）；横向时间网格（100px/s）；发声段圆角矩形按 cents 微调色相（基准 `accent_cyan`），概率低降透明度；"现在"游标固定右侧 `accent_amber` + 轻辉光；仅绘 [now-30s, now]。
- 数据接入：`PitchEvent` 经 ~16ms 节流 `ArrayBlockingQueue` 送渲染线程，`onPitchEvent` 非阻塞 offer。
- 缩放：`ScaleGestureDetector` 纵向双指缩放。
- 颜色/尺寸全部取自 `colors.xml`/`dimens.xml`，不硬编码。

**布局** — `app/src/main/res/layout/activity_main.xml`：占位 TextView 换为顶部状态条 + 中部 `PianoRollView`(match_parent) + 底部控制条；新增 dimens。精准替换不重写根布局。
**验证**：440Hz wav 播放，A4 行画持续青色条，cents 趋近 0。
**提交**：`feat(ui): piano-roll surface view with render thread`

---

## 九、Stage 4：麦克风源 + 前台服务（D2/D17）

**`CaptureService`**（改已有 stub）— `app/src/main/java/com/echovale/service/CaptureService.java`
- `onCreate` 建通知通道（IMPORTANCE_LOW，id `"pitch_capture"`）。
- `onStartCommand`：读 `EXTRA_SOURCE_KIND`；**立即** `startForeground(NOTIF_ID, notif, FOREGROUND_SERVICE_TYPE_MICROPHONE)` 满足 5s 限制；托管活跃 `AudioSource`。
- 源切换（D17）：切系统源 `stopForeground(STOP_FOREGROUND_REMOVE)`→重启服务改 `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION`。
- `onDestroy`：`audioSource.stop()` + `pitchPipeline.stop()` + `stopForeground`。文件源不经服务。`onStartCommand` 返 `START_STICKY` 自恢复。

**`MicrophoneSource`** — `app/src/main/java/com/echovale/audio/MicrophoneSource.java`
- `AudioRecord.Builder` MIC/44100/mono/`ENCODING_PCM_FLOAT`；读循环 `rec.read(float[],0,n)`→`sink.accept`。
- 降级（D13）：`getState()!=STATE_INITIALIZED` 则改 `PCM_16BIT` + `PcmConverters.pcm16ToFloat`。独立线程，`stop()` 置标志 + `rec.stop()/release()`。

**`MainActivity`**（精准改）— 加麦克风按钮→运行时申请 `RECORD_AUDIO`+`POST_NOTIFICATIONS`→`startForegroundService`→绑定选麦克风。
**验证**：哼唱 do re mi 卷帘随唱随画、无卡顿；静音段留空。
**提交**：`feat(capture): microphone source`、`feat(service): foreground capture service`

---

## 十、Stage 5：系统音频源（AudioPlaybackCapture，D16 时序）

**官方文档已核实**：①可采 usage 仅 `USAGE_MEDIA`/`USAGE_GAME`/`USAGE_UNKNOWN`；②目标 App 需 `allowAudioPlaybackCapture=true` 或 `targetSdk>=Q`；③Android 14：`createVirtualDisplay` 在前台服务类型非 `mediaProjection` 时抛 `SecurityException`；④复用 Intent/实例多次创建抛 `SecurityException`，每会话需全新同意+全新实例；⑤必须注册 `MediaProjection.Callback#onStop` 否则 `createVirtualDisplay` 抛 `IllegalStateException`。

**`SystemAudioSource`** — `app/src/main/java/com/echovale/audio/SystemAudioSource.java`，严格时序：
1. Activity：`MediaProjectionManager.createScreenCaptureIntent()`→`startActivityForResult`→用户同意得 `(resultCode,data)`→`startForegroundService` 传给服务。
2. Service（严格顺序）：
   - `startForeground(NOTIF_ID, notif, FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` — **先于 getMediaProjection**。
   - `mp = mgr.getMediaProjection(resultCode, data)`。
   - `mp.registerCallback(callback, handler)`（实现 `onStop` 释放）。
   - `AudioPlaybackCaptureConfiguration.Builder(mp).addMatchingUsage(USAGE_MEDIA/GAME/UNKNOWN).build()`。
   - `AudioRecord.Builder().setAudioFormat(44100/mono/PCM_FLOAT).setAudioPlaybackCaptureConfig(config).build()`。
   - 读循环→sink。
3. 降级（D13）：PCM_FLOAT 不支持则 PCM_16BIT + `PcmConverters`。
4. 异常提示：拒绝授权/opt-out 采空→友好 Toast + Log，不阻塞。
5. 停：`mp.stop()` + `rec.release()`，实例即弃（D16）。
**验证**：播放音乐 App 授权后卷帘显示旋律；opt-out 应用给提示。
**提交**：`feat(capture): system audio source`

---

## 十一、Stage 6：声区接口落地 + 内存片段 + 收尾

**`ClipBuffer`**（`:core-dsp`，TDD）— `core-dsp/src/main/java/com/echovale/dsp/queue/ClipBuffer.java` + 测试
- 环形数组存 `(timeMs, float[] pcmFrame, PitchEvent)`，按 30000ms 容量淘汰最旧；`append`/`snapshot()`。
- 测试：<30s 全保留、超 30s 淘汰最旧、snapshot 顺序正确、空 buffer 返空。

**声区落地**：接 `NoOpClassifier`（已有），UI 角落预留位显示"声区分析：待接入"。
**错误处理/性能**：各源异常统一经 `PitchPipeline` 回调上报 + Log.e；UI 事件 ~16ms 节流；SurfaceView 30fps；队列容量+背压；`START_STICKY` 自恢复。
**README 定稿** — `README.md`：补三源用法、权限说明、完整参数表、已知限制、构建命令（含 AndroidX 一次性联网说明）。
**提交**：`feat(register): pluggable interface scaffold`、`feat(clips): in-memory ring buffer`、`docs: finalize README`

---

## 十二、风险与边界

- **离线构建**：AndroidX 首次联网后须 `--offline` 复跑确认全缓存。
- **YIN 八度误差**：中值 + OctaveConsistencyFilter 双保险（D3a）。
- **噪声/静音**：概率门限 0.9 丢弃，卷帘留空。
- **系统音频 opt-out**：采空提示，不阻塞。
- **前台服务时序**：Android 14 严查 5s 内 startForeground + 类型匹配；源切换重启改类型（D17）；系统源 startForeground(mediaProjection) 先于 getMediaProjection（D16）。
- **MediaProjection 一次性**：每会话全新 Intent/实例，不缓存复用（D16）。
- **主线程过载**：音频/解码/渲染/管线各独立线程，UI 仅收节流事件。
- **竖屏适配**：3 八度纵向 + 双指缩放；长音名不溢出（label 固定 56dp）。
- **深度思考模式**：同错两次未解决则停止，给三方案。

---

## 十三、验证清单

1. `:core-dsp:test` 全绿（Stage 1：17；Stage 2 后约 35；Stage 6 后含 ClipBuffer）：`.\gradlew.bat --offline --no-daemon :core-dsp:test`。
2. AndroidX 一次性联网后离线可复现：`.\gradlew.bat --offline --no-daemon clean :app:assembleDebug`。
3. 文件源导入 440Hz wav，卷帘实时滚动显示 A4，cents 趋近 0。
4. 麦克风源哼唱 do re mi，卷帘随唱随画、无卡顿；静音段留空。
5. 系统源播放音乐 App，授权后卷帘显示旋律；opt-out 应用给提示。
6. 30s 回看按钮可回看最近片段。
7. README 含完整中文功能说明 + 参数表 + 构建说明；提交历史符合 Conventional Commits。

---

## 十四、参考资料（本轮核实）

1. Android 14 行为变更（前台服务类型必填、MediaProjection 每会话需同意、SecurityException、必须注册 Callback.onStop）：https://developer.android.com/about/versions/14/behavior-changes-14
2. `AudioPlaybackCaptureConfiguration` 官方 API：https://developer.android.com/reference/android/media/AudioPlaybackCaptureConfiguration
3. MediaCodec 同步解码循环：https://blog.csdn.net/tantion/article/details/80239491
4. SurfaceView 独立绘图 Surface + 后台线程绘制：https://blog.csdn.net/TuGeLe/article/details/79199119
5. AudioPlaybackCapture + AudioRecord 内录实践：https://juejin.cn/post/7211400484104306743
6. AudioRecord ENCODING_PCM_FLOAT（不支持时降级 PCM_16BIT）：https://blog.csdn.net/hi_ugly/article/details/102945369
