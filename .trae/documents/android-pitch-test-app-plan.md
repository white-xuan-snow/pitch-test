# 音高测试 Android App — 实施计划（延续版）

> 状态：**已获批计划，执行中**。本文为延续计划，反映 Stage 0 实际进度并锁定后续 Stage 1–6。
> 上轮会话已完成：技术调研、Phase 1 追问（4 问 4 答）、Plan 代理起草、用户审批、Stage 0 脚手架搭建（约 90%）。
> 本轮不重复已完成步骤，聚焦“收尾 Stage 0 + 推进 Stage 1–6”。
> 工作方式遵循：TDD（红-绿-重构）、Conventional Commits、README 文档先行、对已有源文件只做精准修改。

---

## 一、需求复述（确认版）

构建一个**竖屏** Android 音高测试 App（Java，minSdk 34 / Android 14 及以上）。三种**实时滚动**音频输入——麦克风、导入文件（MediaCodec 流式解码）、系统播放音频（AudioPlaybackCapture）——统一转为单声道 float PCM，经 TarsosDSP 的 **YIN** 提取基频，转换为科学音名（C4 = 中央 do），再做平滑去抖；UI 用**横向时间轴 + 纵向音名网格**的钢琴卷帘实时滚动显示。声区分类（真声/弱混/强混/假声）做成**可插拔接口先搁置**，首版只出音高。音频仅**内存短片段**保存。纯 DSP 逻辑用 **TDD**。

> 技术栈说明：用户规则模板默认 Vue3/Vuetify（echovale Web 项目）；本次用户明确要求“安卓 app、Java 开发、适配 Android 14”，显式请求覆盖静态栈规则，采用原生 Android (Java) + Vuetify 不可用，UI 走原生 Canvas/SurfaceView。

## 二、当前状态分析（已核对磁盘实况）

工程根：`C:\Users\30531\AppData\Roaming\TRAE SOLO CN\ModularData\ai-agent\work-mode-projects\6a3ccc1dcf6250ae131c17fb`

**Stage 0 已完成项（✓）：**
- ✓ Gradle 多模块脚手架：`settings.gradle`（含本地 `libs/` 仓库 + google + mavenCentral + 0110.be）、根 `build.gradle`（AGP 8.13.2 apply false）、`core-dsp/build.gradle`（java-library, Java 11, JUnit4）、`app/build.gradle`（com.android.application, minSdk 34, compileSdk 36, targetSdk 35, viewBinding）。
- ✓ Gradle Wrapper 已生成（`gradlew`/`gradlew.bat` + `gradle-wrapper.properties`，Gradle 8.13）。
- ✓ 离线本地 Maven 仓库 `libs/`：TarsosDSP core 2.5（jar+pom，POM 无传递依赖）、JUnit 4.13.2、hamcrest-core 1.3。
- ✓ `app` 源码骨架：`AndroidManifest.xml`（权限齐全：RECORD_AUDIO、FOREGROUND_SERVICE、FOREGROUND_SERVICE_MICROPHONE、FOREGROUND_SERVICE_MEDIA_PROJECTION、POST_NOTIFICATIONS、READ_MEDIA_AUDIO；MainActivity 竖屏；CaptureService foregroundServiceType="microphone|mediaProjection"）、`MainActivity.java`、`service/CaptureService.java`(stub)。
- ✓ 资源：`colors.xml`（暗色录音棚配色）、`themes.xml`、`dimens.xml`、`strings.xml`（app_name="音高测试"）、`activity_main.xml`、`ic_launcher` 自适应图标。
- ✓ `README.md` 中文功能说明书骨架、`.gitignore`、`local.properties`(sdk.dir)、`gradle.properties`。

**Stage 0 剩余项（☐，本轮先收尾）：**
- ☐ `app/build.gradle` 仍残留 JUnit5 依赖（`junit-jupiter:5.10.2`、`assertj-core:3.25.3`、`junit-platform-launcher`）与 `useJUnitPlatform()` —— 与离线 JUnit4 策略不一致，离线构建会解析失败。需改为 `testImplementation 'junit:junit:4.13.2'` 并 `useJUnit()`。
- ☐ 离线 sanity 构建：`.\gradlew.bat --offline --no-daemon :app:assembleDebug` 与 `:core-dsp:test`。
- ☐ git 初始化 + 首次 Conventional Commits（`chore: scaffold gradle multi-module project` 等）。

**环境事实（已验证）：** Java 21 (Temurin)；Android SDK platforms 35/36 + build-tools 35/36；Gradle 8.13 与 8.14.3 已缓存于 wrapper dists；`ANDROID_HOME` 需靠 `local.properties` 指定；全程采用 `--offline --no-daemon`。

## 三、已定关键决策与假设

| # | 决策项 | 取值 | 说明 |
|---|--------|------|------|
| D1 | 内部统一音频格式 | 44100Hz 单声道 float | 简化平滑/可视化/剪辑时间基准；文件源解码后必要时线性重采样 |
| D2 | 前台服务类型 | `mediaProjection\|microphone` | 系统音频源需 mediaProjection；麦克风源在 Android 14 需 microphone；文件源不进前台服务 |
| D3 | 平滑器分层 | 概率门限→中值滤波(window5)→One-Euro | 放在纯逻辑模块，可 TDD |
| D4 | 可视化渲染 | SurfaceView + 独立渲染线程 | 稳定 30–60fps，避免主线程丢帧 |
| D5 | 卷帘默认音域 | C3–C6（3 八度），支持双指缩放 | 覆盖人声主要范围 |
| D6 | 平滑偏好 | 偏低延迟（One-Euro `mincutoff≈1.0, beta≈0.05`） | 实时反馈优先；参数可调 |
| D7 | 文件源是否出声 | 出声监听 + 静音开关（AudioTrack） | 导入分析时便于用户对照聆听 |
| D8 | 内存回看片段 | 最近 30 秒环形缓冲 | 可调；不落盘 |
| D9 | 声区接口粒度 | 单事件 `Register classify(PitchEvent)` | 最简契约；后续可叠加窗口统计包装 |
| D10 | UI 美学方向 | 暗色"录音棚控制台"风格 | 见下「UI 设计方向」 |
| D11 | **离线构建策略（新增）** | 本地 `libs/` Maven 仓库 + JUnit4（非 JUnit5） | 本机未缓存 JUnit5/AssertJ 及其传递依赖；vendored TarsosDSP core 2.5（POM 零依赖）、JUnit 4.13.2、hamcrest-core 1.3，确保 `--offline` 可复现构建。原计划“JUnit5+AssertJ”作废 |

> 以上任一项你可在评审时要求调整，不影响整体架构。

## 四、UI 设计方向（frontend-design 原则应用于原生 Android）

`frontend-design` 技能面向 Web，但其美学原则可迁移到原生 Android Canvas 绘制与 XML 资源。承诺一个**鲜明、不雷同**的方向：

- **概念**：暗色"录音棚控制台"。深炭灰背景（#0E1116 系）+ 单一高饱和强调色（电光青 #38E1C3 用于发声曲线）+ 暖琥珀（#F2A65A 用于游标/未发声占位），避免白底紫渐变等套路配色。
- **排版**：音名标签用一款有辨识度的等宽/显示字体（Android 端用可下载字体或自带 `sans-serif-condensed` 变体，避免默认 Roboto 单字族铺满）；时间刻度小号灰字。
- **空间构图**：纵向音名网格做白/黑键明暗分区 + 细分割线营造层次；横向时间用淡网格；"现在"游标固定在右侧偏内，历史向左流动，留出顶部状态条与底部控制条。
- **动效**：发声圆角矩形按 cents 微调色相；游标处做极轻辉光；无散乱微交互，聚焦"流动的时间线"这一高光时刻。
- **落地方式**：颜色/尺寸/字体集中在 `colors.xml`/`dimens.xml`/`themes.xml`；绘制在 `PianoRollView` 的 Canvas。

## 五、架构设计

### 模块划分（双模块：纯逻辑与设备解耦，便于 TDD）

- **`:core-dsp`（纯 Java 库，`java-library`，Java 11）**：不依赖 Android，可在普通 JVM 跑单测。
  - 音名转换、平滑器、`Note`/`PitchEvent` 值对象、`VoiceRegisterClassifier` 可插拔接口 + 默认 NoOp。
- **`:app`（Android 应用，`com.android.application`，minSdk 34，Java 11）**：依赖 `:core-dsp` + TarsosDSP core。
  - 三种 `AudioSource` 实现、前台采集服务、TarsosDSP 管线、PianoRollView、Activity/权限流程。
- 包名：`com.echovale`（项目代号 echovale），App 显示名"音高测试"。

### 数据流

```
AudioSource (Mic/File/System) → float[] 单声道44100 → PcmFrameQueue(BlockingQueue)
   → PcmFrameQueueInputStream(适配 TarsosDSP pull 模型)
   → AudioDispatcher(buf2048, hop1024) + PitchProcessor(YIN) → 原始 PitchDetectionResult
   → PitchSmoother(概率门限→中值→One-Euro) → PitchEvent{timeMs,freq,midi,noteName,cents,probability,voiced}
   → VoiceRegisterClassifier(可插拔, 默认NoOp)
   → PianoRollView(SurfaceView渲染线程, 横向滚动) + ClipBuffer(内存环形30s)
```

### 关键抽象（接口先行，便于 TDD 与替换）

- `AudioSource`：`start(Consumer<float[]> sink)` / `stop()` / `SourceKind`。三实现各把 PCM 推入同一队列。
- `PcmFrameQueueInputStream implements TarsosDSPAudioInputStream`：基于 `BlockingQueue<float[]>` 的阻塞适配器，统一三源的 push→pull。
- `PitchPipeline`：持 `AudioDispatcher` 线程 + `PitchProcessor`，handler 交平滑器，产出 `PitchEvent` 回调 UI。
- `VoiceRegisterClassifier`（在 `:core-dsp`）：`Register classify(PitchEvent)`；默认 `NoOpClassifier` 返 `NONE`。
- `PianoRollView extends SurfaceView`：独立 `RenderThread` 按 FPS 绘制。

## 六、分阶段实施（每阶段结束更新 README，Conventional Commits）

### 阶段 0：工程脚手架与依赖（收尾）
- ✓ 脚手架与依赖（见第二节已完成项）。
- ☐ 精准修改 `app/build.gradle`：JUnit5 三行 → `testImplementation 'junit:junit:4.13.2'`；`useJUnitPlatform()` → `useJUnit()`（对齐 D11）。
- ☐ 离线 sanity 构建：`:app:assembleDebug`、`:core-dsp:test`（无测试时应 trivially 通过）。
- ☐ `git init` + `.gitignore` 已就位 + 首次提交 `chore: scaffold gradle multi-module project`、`docs: add README skeleton`、`build: vendor offline deps and switch to junit4`。

### 阶段 1：纯 DSP 逻辑（TDD 红-绿-重构，跑在普通 JVM）
严格 TDD：先写失败测试→确认失败原因正确→写最小实现→确认通过→重构。
- `Note` + `PitchToNoteConverter`（`core-dsp/.../note/`）：`midi=69+12·log2(f/440)`、音名数组、`cents=1200·log2(f/f_nearest)` 范围±50。
  - 测试用例：261.626Hz→C4/中央C/MIDI60/cents0；440→A4/MIDI69；880→A5；16.35→C0；f≤0→未发声。
- `PitchSmoother`（中值+概率门限）与 `OneEuroPitchSmoother`（`.../smooth/`）。
  - 测试：恒440稳定；混入880离群被剔除；`probability<0.9`→静音段；One-Euro 后方差下降。
- `VoiceRegisterClassifier` 接口 + `NoOpClassifier`（`.../register/`），仅契约测试。
- 纯 JVM 集成测试 `PitchPipelineTest`：构造1秒440Hz正弦 float[]，`AudioDispatcher`+`UniversalAudioInputStream`(内存)+YIN，断言≈440±2Hz、音名 A4（验证 TarsosDSP 接入无需设备）。
- 提交：`feat(dsp): ...` / `test(dsp): ...`。

### 阶段 2：音频源抽象与文件源（无需权限，最快闭环）
- `AudioSource` 接口 + `PcmFrameQueue`（`app/.../audio/`）。
- `FileDecodeSource`：`MediaExtractor`+`MediaCodec` 同步解码循环；处理 `INFO_OUTPUT_FORMAT_CHANGED`；PCM16→单声道 float；必要时线性重采样到44100；EOS 通知。出声用 `AudioTrack`（带静音开关）。
- 打通 `PitchPipeline`→`PitchEvent`，先用文本控件打印"检测到 A4 440.1Hz"验证。
- 提交：`feat(capture): file decode source`、`feat(pitch): pipeline wiring`。

### 阶段 3：钢琴卷帘可视化
- `PianoRollView extends SurfaceView`（`app/.../ui/`），`RenderThread` 按 FPS 绘制：纵向白/黑键网格+音名、横向时间轴(px/s 可调)、右侧游标、发声段圆角矩形按 cents/概率着色、未发声留空、超时左移出屏。
- `PitchEvent` 经~16ms 节流队列送渲染线程。
- 落实"暗色录音棚控制台"美学（见第四节）。
- 文件源回放时卷帘实时滚动验证闭环。
- 提交：`feat(ui): piano-roll surface view`。

### 阶段 4：麦克风源 + 前台服务
- `AndroidManifest.xml`：`RECORD_AUDIO`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE`、`POST_NOTIFICATIONS`（已就位）；`CaptureService` 的 `foregroundServiceType` 先 `microphone`。
- `CaptureService`（前台服务）：通知通道、`startForeground`、生命周期托管活跃 `AudioSource`，源切换停旧启新。
- `MicrophoneSource`：`AudioRecord`(MIC,44100,单声道,PCM_FLOAT) 读循环→队列。
- Activity：运行时申请权限→`startForegroundService`→绑定→选"麦克风"。
- 提交：`feat(capture): microphone source`、`feat(service): foreground capture service`。

### 阶段 5：系统音频源（AudioPlaybackCapture）
- Manifest 补 `FOREGROUND_SERVICE_MEDIA_PROJECTION`（已就位）；服务类型 `mediaProjection|microphone`。
- `SystemAudioSource`：`createScreenCaptureIntent()`→用户同意→`getMediaProjection`→`AudioPlaybackCaptureConfiguration.Builder(mp).addMatchingUsage(USAGE_MEDIA/USAGE_GAME/USAGE_UNKNOWN)`→`AudioRecord.Builder().setAudioPlaybackCaptureConfig`→读循环→队列。
- 顺序：先 `startForeground`(mediaProjection 类型) 再 `getMediaProjection`（Android 14 要求）。
- 异常提示：用户拒绝、目标应用 opt-out 采不到时的友好提示与日志。
- 提交：`feat(capture): system audio source`。

### 阶段 6：声区接口落地 + 内存片段 + 收尾
- 接 `VoiceRegisterClassifier`(NoOp)，UI 角落预留位（暂显"声区分析：待接入"）。
- `ClipBuffer`：内存环形缓冲，最近30秒 PCM + 对应 `PitchEvent` 轨迹，"回看最近片段"按钮（仅内存不落盘）。
- 错误处理/日志：各源异常统一上报 `PitchPipeline` 回调并日志；服务崩溃自恢复。
- 性能：限制 UI 事件频率、SurfaceView 帧率、队列容量与背压。
- README 定稿：通俗中文功能说明、三源用法、权限说明、参数表（采样率/缓冲/hop/平滑参数/卷帘 px-s）、已知限制。
- 提交：`feat(register): pluggable interface scaffold`、`feat(clips): in-memory ring buffer`、`docs: finalize README`。

## 七、风险与边界处理

- **离线构建**：本机未缓存 JUnit5/AssertJ；已 vendored JUnit4 + hamcrest。若后续需 JUnit5 须先联网拉取其 platform 依赖，当前不作切换。
- **八度误差**：YIN 偶现半倍/倍频误差 → 中值滤波 + 相邻帧八度一致性校验。
- **噪声/静音**：低概率门限丢弃，卷帘留空不乱跳。
- **系统音频 opt-out**：采空数据时提示用户，不阻塞 App。
- **前台服务时序**：Android 14 严查 startForeground 5s 内调用与类型匹配；源切换涉及类型变化需重启服务；文件源不进服务。
- **主线程过载**：音频/解码/渲染各独立线程，UI 仅收节流后事件。
- **竖屏适配**：中小屏纵向只显示 3 八度并支持纵向缩放；长音名不溢出。
- **深度思考模式**：若同一错误两次未解决，停止并系统分析根源，给三种优缺点方案供选择（用户规则）。

## 八、验证步骤

1. `:core-dsp` 单测全绿（`.\gradlew.bat --offline --no-daemon :core-dsp:test`）：音名转换、平滑、声区契约、440Hz 正弦 YIN 集成。
2. `:app` 编译通过（`.\gradlew.bat --offline --no-daemon :app:assembleDebug`），minSdk 34、Java 11。
3. 文件源导入一段已知音高音频（如 440Hz wav），卷帘实时滚动且显示 A4，cents 趋近 0。
4. 麦克风源实时哼唱 do re mi，卷帘随唱随画、无卡顿；静音段留空。
5. 系统源播放音乐 App，授权后卷帘显示旋律音高；opt-out 应用给出提示。
6. 30 秒回看按钮可回看最近片段。
7. README 含完整中文功能说明与参数表；提交历史符合 Conventional Commits。

## 九、参考资料（调研来源）

1. TarsosDSP GitHub 仓库（2.5、Gradle、core/jvm 模块、io 抽象）：https://github.com/JorenSix/TarsosDSP
2. TarsosDSP core/io 源码（UniversalAudioInputStream）：https://github.com/JorenSix/TarsosDSP/tree/master/core/src/main/java/be/tarsos/dsp/io
3. Android 14 targetSdk 34 行为变更（前台服务类型）：https://juejin.cn/post/7399950274981117979
4. Android 14 前台服务类型细分（microphone/mediaProjection 强制）：https://juejin.cn/post/7302268383316181019
5. AudioPlaybackCapture 可采集 usage 与 capture 策略：https://blog.csdn.net/u011046184/article/details/90543916
6. AudioPlaybackCaptureConfiguration.Builder 实际写法：https://blog.csdn.net/xiaoyan19891227/article/details/162011314
7. MediaCodec 同步解码流程：https://blog.csdn.net/m0_60259116/article/details/125824625
8. AudioPlaybackCapture + AudioRecord 内录实践：https://juejin.cn/post/7211400484104306743
