# 音高测试 (PitchTest)

一个安卓 App：输入音频 → 提取音高信息（如国际谱 C4 = 中央 do）→ 按时间线平滑地展示在竖屏 UI 上。

> 本文件是项目的**功能说明书**，用通俗中文记录功能、用法与参数。每次新增功能后都会更新。

---

## 一、它能做什么（v2）

- **三种音频输入方式**：
  1. **麦克风**：实时采集你唱的声音。
  2. **导入音频**：从手机里选一个音频文件分析。
  3. **系统内录**：录制手机正在播放的声音（如音乐 App）。
- **人声过滤**：二阶 Butterworth 带通滤波器（80-1000Hz），过滤乐器伴奏，只对人声做音高分析，提升检测稳定性。
- **完整音频缓存**：录制/导入的原始音频写入 WAV 临时文件，分析结果（PitchEvent）存内存，不丢失数据。
- **录制/播放双模式**：
  - 录制模式：采集音频 + 分析音高，不出声。
  - 播放模式：回放已缓存的音频（出声）+ 同步展示音高曲线。
- **曲线展示**：音高用细曲线展示（相邻 voiced 点直线连接），未发声段断开，比矩形条更直观。
- **四向拖动**：纵向拖动查看不同音域区间，横向拖动查看历史时间点，支持双指缩放行高。
- **时间轴+播放控制**：底部进度条可拖动定位，点播放从该位置回放。
- **设置面板**：统一管控所有可调变量（音域范围、滤波频率、平滑参数、显示参数）。
- **声区识别**（真声 / 弱混 / 强混 / 假声）：**首版暂不实现**，已预留可插拔接口和 UI 占位。

## 二、技术栈

- 语言：**Java**，构建：**Gradle（多模块）**
- 最低系统：**Android 14（API 34）**，目标/编译：API 35
- 音频处理：**TarsosDSP**（只用 `core` 模块的 YIN 音高检测）
- 界面：原生 Android View（竖屏），自定义 `SurfaceView` 绘制钢琴卷帘

## 三、工程结构

```
PitchTest/
├── core-dsp/        # 纯 Java 库（不依赖 Android，可单独跑单元测试）
│   └── src/main/java/com/echovale/dsp/
│       ├── audio/   # PCM 转换、线性重采样
│       ├── filter/  # 人声带通滤波器（VoiceFilter, 80-1000Hz）
│       ├── note/    # 音名转换（频率 ↔ C4/D4... ↔ MIDI ↔ cents）
│       ├── pipeline/# 音高管线（AudioSource → YIN → 平滑 → sink）
│       ├── queue/   # 帧队列、完整会话缓冲（ClipBuffer）
│       ├── register/# PitchEvent 值对象、声区分类接口（可插拔，默认 NoOp）
│       ├── smooth/  # 平滑器（概率门限 + 中值 + One-Euro + 八度一致性）
│       └── source/  # 音频源接口（AudioSource / SourceKind）
└── app/             # Android 应用
    └── src/main/java/com/echovale/
        ├── audio/   # 三种音频源 + AudioCacheManager + PlaybackEngine
        ├── service/ # 前台采集服务（含 VoiceFilter 包装）
        ├── settings/# AppSettings 设置数据模型
        └── ui/      # PianoRollView / TimelineBar / SettingsSheet
```

## 四、用法（开发/运行）

1. 用 Android Studio 打开本目录，或命令行：
   - 跑纯逻辑单元测试：`./gradlew :core-dsp:test`
   - 编译 Debug APK：`./gradlew :app:assembleDebug`
2. 安装到 Android 14 及以上设备，打开"音高测试"。
3. 选择输入源（麦克风 / 导入 / 系统内录），授权后即可看到音高曲线实时滚动。

## 五、关键参数表

| 参数 | 默认值 | 说明 |
|------|--------|------|
| 采样率 | 44100 Hz | 内部统一格式（单声道 float） |
| 缓冲区 | 2048 采样 | TarsosDSP AudioDispatcher 缓冲 |
| Hop（步进） | 1024 采样 | 每次分析前进的样本数 |
| 人声过滤低截 | 80 Hz | 低于此频率过滤（去鼓点） |
| 人声过滤高截 | 1000 Hz | 高于此频率过滤（去泛音） |
| 概率门限 | 0.9 | 低于此值视为未发声，曲线留空 |
| 中值滤波窗口 | 5 | 去除八度跳变/离群点 |
| One-Euro mincutoff | 1.0 | 平滑强度（偏低延迟） |
| One-Euro beta | 0.05 | 速度系数 |
| 卷帘默认音域 | A2–C6 | 可在设置中调整（A0–C8） |
| 卷帘速度 | 100 px/s | 横向滚动速度，可调 |
| 音频缓存格式 | WAV 44100Hz/mono/PCM16 | 临时文件，不落盘持久化 |

## 六、所需权限

| 权限 | 用途 | 何时申请 |
|------|------|----------|
| `RECORD_AUDIO` | 麦克风采集 | 选"麦克风"时运行时申请 |
| `POST_NOTIFICATIONS` | 前台服务通知（Android 13+） | 首次启动采集时 |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_MICROPHONE` | 麦克风前台服务 | 麦克风源 |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | 系统内录前台服务 | 系统音频源 |
| `READ_MEDIA_AUDIO` | 读取音频文件 | 选"导入"时（按系统版本） |
| MediaProjection 用户同意弹窗 | 系统音频采集授权 | 选"系统内录"时 |

## 七、数据处理模块（core-dsp）

这一块是 app 的"大脑"，专门算音高。它是个**纯 Java 库**，不依赖手机硬件，所以能在电脑上直接跑测试，不用连手机。

### 它做了什么

1. **音名转换**：把频率转成国际谱音名。比如 440Hz → A4（标准音 la），261.6Hz → C4（中央 do）。还会算 cents（音分），表示偏离标准音多少，范围 ±50。
2. **概率门限**：YIN 算法每次会给一个"把握值"（0~1）。低于 0.9 就当没唱准，这帧丢弃、曲线留空——避免噪声乱跳。
3. **中值平滑**：取最近 5 帧的中间值，挡住偶尔的八度跳变（比如突然蹦到倍频）。
4. **One-Euro 平滑**：一种自适应滤波——唱得快就跟得快，唱得稳就压得住抖动，兼顾流畅和低延迟。
5. **声区接口**：真声 / 弱混 / 强混 / 假声的分类做成可插拔接口，首版只放一个"什么都不分"的占位实现，留好位置以后接。

### 关键参数

| 参数 | 值 | 通俗解释 |
|------|-----|---------|
| 标准音 | A4 = 440Hz = MIDI 69 | la 是基准音 |
| 概率门限 | 0.9 | 把握不到 90% 就当没唱 |
| 中值窗口 | 5 帧 | 看最近 5 帧取中间值 |
| One-Euro mincutoff | 1.0 | 平滑强度，越小越稳 |
| One-Euro beta | 0.05 | 动得越快跟得越紧 |
| 缓冲区 / 步进 | 2048 / 1024 采样 | 每次分析多长、前进多少 |

### 测试

共 **61 条**单元测试，全在普通电脑上跑（不用手机）：

- 音名转换 6 条（C4 / A4 / A5 / C0 / 升 A4 / 未发声）
- 中值平滑 4 条（低概率 / 高概率 / 离群剔除 / 恒定稳定）
- One-Euro 4 条（恒定 / 阶跃收敛 / 未发声透传 / 重置）
- 声区接口 2 条（契约验证）
- YIN 集成 1 条（440Hz 正弦波检测 ≈ 440Hz）
- PCM 转换 7 条（float↔PCM16 往返 / 立体声降混 / 边界）
- 线性重采样 6 条（升采样 / 降采样 / 跨 buffer 连续性 / 比例）
- 帧队列 5 条（丢最旧背压 / 阻塞 take / 关闭后 EOF）
- TarsosDSP 流适配 5 条（跨帧填满 / 往返精度 / 阻塞 / EOF / 格式）
- 音频源接口 4 条（按序推送 / kind / stop 阻断 / 枚举）
- 八度一致性 5 条（倍频纠偏 / 半频纠偏 / 渐变透传 / 重置）
- 管线端到端 1 条（1s 440Hz 正弦 → A4 检测 + 线程终止）
- 人声滤波 4 条（低频衰减 / 高频衰减 / 人声频段透传 / 跨帧连续性）
- 回看缓冲 7 条（完整保留 / 顺序 / 空 / 范围查询 / 空范围 / 首末时间戳 / 清空）

跑测试命令：

```
./gradlew :core-dsp:test
```

## 八、音频源（文件）

导入音频文件时，用 Android 系统的 **MediaExtractor + MediaCodec** 做"流式解码"——边读边解码，不用把整个文件塞进内存。

### 它做了什么

1. **选音轨**：`MediaExtractor` 打开文件（支持 content Uri 直传，不用拷贝），找到第一条 `audio/*` 轨道。
2. **解码**：`MediaCodec` 按轨道 MIME 创建解码器（AAC / MP3 / FLAC 等），同步循环：喂输入缓冲 → 取输出缓冲。
3. **转 float**：解码器输出 PCM16 小端 → `PcmConverters.pcm16ToFloat` 转成 float（多声道自动降混为单声道）。
4. **重采样**：`LinearResampler` 把原始采样率（如 44100/48000）统一到 44100 Hz，支持跨 buffer 连续性。
5. **喂管线**：积累到 1024 样本一帧，推给 `PitchPipeline` 的 sink。
6. **出声（默认静音）**：同步把 PCM16 写入 `AudioTrack` 播放，**默认音量 0**（避免突然大音量），可随时开关切到满音量。AudioTrack 的 write 会阻塞，把解码节流到实时速度——这样卷帘才能"跟着音乐走"实时滚动。

### 关键参数

| 参数 | 值 | 通俗解释 |
|------|-----|---------|
| 解码超时 | 10000 μs | `dequeueInput/OutputBuffer` 等待上限 |
| 帧长 | 1024 样本 | 攒满一帧才推给管线 |
| 采样率 | 44100 Hz | 内部统一格式 |
| 默认音量 | 0（静音） | 可开关切到 1.0 |

## 九、钢琴卷帘（PianoRollView v2）

音高检测结果用"钢琴卷帘"式 UI 展示——竖屏、暗色"录音棚控制台"风格，**细曲线**展示音高变化。

### v2 改动

1. **曲线展示**：相邻 voiced PitchEvent 用直线连接（Path lineTo），未发声段断开留空。Y 轴精确到 cents（midi + cents/100），比 v1 的矩形条更直观。
2. **可配音域**：音域范围可在设置中调整（默认 A2-C6），不再硬编码 C3-C6。
3. **纵向拖动**：GestureDetector onScroll 控制纵向偏移，当音域范围超过屏幕可见高度时可上下拖动查看不同区间。
4. **横向拖动**：播放模式下可横向拖动查看历史时间点，录制模式跟随实时不可拖动。
5. **双指缩放**：保留行高缩放（0.5x-2.0x）。
6. **完整会话存储**：所有 PitchEvent 存入 `allEvents` 列表，不再有 30s 窗口淘汰。

### 技术实现

- `SurfaceView` + 独立渲染线程（30fps），`lockHardwareCanvas` 硬件加速。
- `ArrayBlockingQueue<PitchEvent>(256)` 非阻塞接收事件（满即丢）。
- `Path` 绘制曲线，`ANTI_ALIAS` 抗锯齿。
- `GestureDetector` 处理拖动手势，`ScaleGestureDetector` 处理缩放。

### 关键参数

| 参数 | 值 | 通俗解释 |
|------|-----|---------|
| 音域 | A2–C6（可配） | 可在设置中调整 A0–C8 |
| 滚动速度 | 100 px/s（可配） | 内容向左移动速度 |
| 帧率 | 30 fps | 渲染线程刷新率 |
| 缩放范围 | 0.5x–2.0x | 双指缩放行高倍数 |
| 游标位置 | 右侧固定 | 距右 64dp |
| 队列容量 | 256 | 事件缓冲队列大小 |

## 十、已知限制

- **系统内录**只能采集允许被捕获的应用（`allowAudioPlaybackCapture`），部分 App 会禁止，此时采不到数据并会提示用户。
- **声区识别**首版不提供，UI 预留位置显示"待接入"。
- YIN 偶尔会出现八度误差（半倍/倍频），已用中值滤波 + 八度一致性校验缓解。

## 十一、音频源（麦克风）

麦克风实时采集声音，用 `AudioRecord` 读取 PCM 数据。

### 它做了什么

1. **采集**：`AudioRecord` 用 MIC 音源，44100Hz、单声道、PCM_FLOAT 格式。每次读 1024 样本，推给 `PitchPipeline`。
2. **降级（D13）**：如果设备不支持 PCM_FLOAT，自动回退到 PCM_16BIT，再用 `PcmConverters` 转 float。
3. **前台服务**：Android 14 要求麦克风采集必须在**前台服务**中进行。`CaptureService` 负责显示通知、管理生命周期。
4. **权限**：需要 `RECORD_AUDIO`（录音）和 `POST_NOTIFICATIONS`（前台服务通知）两个权限。

### Android 14 前台服务约束（C1/C2）

| 约束 | 说明 |
|------|------|
| C1 5 秒内 | `onStartCommand` 首行必须调 `startForeground`，否则系统抛异常杀服务 |
| C2 类型匹配 | 运行时 `foregroundServiceType` 必须是清单声明的子集（清单声明了 microphone\|mediaProjection） |

### 关键参数

| 参数 | 值 | 通俗解释 |
|------|-----|---------|
| 采样率 | 44100 Hz | 统一格式 |
| 声道 | 单声道 | 降混到 mono |
| 帧长 | 1024 样本 | 每次读取 |
| 编码 | PCM_FLOAT（首选）/ PCM_16BIT（降级） | D13 |

## 十二、音频源（系统内录）

录制手机正在播放的声音（如音乐 App），用 `AudioPlaybackCaptureConfiguration` + `MediaProjection` 实现。

### 它做了什么

1. **授权流程**：用户点"系统"按钮 → 弹出系统屏幕采集授权窗 → 用户同意后，`resultCode` + `Intent` 传给 `CaptureService`。
2. **前台服务**：`CaptureService` 以 `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` 类型启动前台服务（C2 清单已声明）。
3. **MediaProjection**：服务内调 `getMediaProjection(resultCode, data)` 获取实例（C3 每会话全新、不缓存），并注册 `Callback`（C4 必须在操作前注册），`onStop` 时自动停止管线。
4. **采集配置**：`AudioPlaybackCaptureConfiguration` 只采 `USAGE_MEDIA` / `USAGE_GAME` / `USAGE_UNKNOWN` 三类播放（C5 可采 usage 约束）。
5. **降级（D13）**：首选 PCM_FLOAT，不支持则回退 PCM_16BIT 再转 float。
6. **限制**：只能采集允许被捕获的应用（`allowAudioPlaybackCapture=true`），部分 App 会禁止。

### Android 14 时序约束（C3/C4/C5）

| 约束 | 说明 |
|------|------|
| C3 单次使用 | `MediaProjection` 实例每会话全新，不缓存复用 |
| C4 先注册 Callback | `registerCallback` 必须在任何操作前调用，`onStop` 时释放资源 |
| C5 先前台后获取 | `getMediaProjection` 必须在 `startForeground(MEDIA_PROJECTION)` 之后调用 |

### 关键参数

| 参数 | 值 | 通俗解释 |
|------|-----|---------|
| 采样率 | 44100 Hz | 统一格式 |
| 声道 | 单声道 | 降混到 mono |
| 帧长 | 1024 样本 | 每次读取 |
| 采集 usage | MEDIA / GAME / UNKNOWN | 只采这三类播放 |
| 编码 | PCM_FLOAT（首选）/ PCM_16BIT（降级） | D13 |

## 十三、回看缓冲（ClipBuffer v2）

管线输出的每个 `PitchEvent` 同时推给钢琴卷帘和 `ClipBuffer`——v2 改为完整会话保留（无窗口淘汰），供回放模式按时间范围查询。

### v2 改动

1. **去窗口淘汰**：v1 有 30s 滑动窗口淘汰；v2 保留完整会话的所有 PitchEvent。
2. **范围查询**：新增 `getEventsInRange(fromMs, toMs)` 供 PlaybackEngine 按时间范围取出事件。
3. **首末时间戳**：新增 `getFirstTimeMs()` / `getLastTimeMs()` 供 TimelineBar 计算总时长。
4. **线程安全**：所有方法 synchronized（采集线程写、UI 线程读）。

### 关键参数

| 参数 | 值 | 通俗解释 |
|------|-----|---------|
| 保留策略 | 完整会话 | 不淘汰，存到 clear() |
| 存储内容 | PitchEvent | 不存音频帧（D24） |
| 线程安全 | synchronized | 采集线程写、UI 线程读 |
| 范围查询 | getEventsInRange | 按时间范围返回事件子集 |

## 十四、人声过滤（VoiceFilter）

在 YIN 音高检测之前过滤掉乐器伴奏，只保留人声频段，提升检测稳定性。

### 它做了什么

1. **带通滤波**：二阶 Butterworth 带通（默认 80-1000Hz），串联高通（低截 80Hz 去鼓点）和低通（高截 1000Hz 去泛音）。
2. **跨帧连续**：内部 Biquad 滤波器维护状态（x1/x2/y1/y2），跨帧连续不突变。
3. **可配参数**：低截/高截频率可在设置面板调整。
4. **可开关**：设置面板可关闭人声过滤（此时原始音频直接送 YIN）。
5. **纯 Java**：不依赖 Android，可 TDD。

### 关键参数

| 参数 | 默认值 | 通俗解释 |
|------|--------|---------|
| 低截频率 | 80 Hz | 低于此频率被衰减（去鼓点） |
| 高截频率 | 1000 Hz | 高于此频率被衰减（去泛音） |
| 滤波器阶数 | 二阶 | Butterworth Q=0.707 |

## 十五、音频缓存（AudioCacheManager）

录制/导入的原始音频写入 app 缓存目录的 WAV 文件，供 PlaybackEngine 回放。

### 它做了什么

1. **开始缓存**：`beginCache(prefix)` 创建临时 WAV 文件，预留 44 字节 header 空间。
2. **追加写入**：`writeFrames(float[])` 把 PCM float 转 PCM16 追加写入文件。
3. **完成缓存**：`finishCache()` 补全 WAV header（回填 RandomAccessFile），返回可回放文件。
4. **清理**：`clear()` 删除缓存文件。
5. **WAV 格式**：44100Hz / mono / PCM16。

## 十六、回放引擎（PlaybackEngine）

回放已缓存的 WAV 文件 + 同步推送 PitchEvent，实现音画同步回放。

### 它做了什么

1. **播放**：从指定时间点读 WAV PCM16 → AudioTrack 播放（出声）。
2. **音画同步**：按时间戳推送对应的 PitchEvent 给 UI。
3. **节流**：AudioTrack.write 阻塞把回放节流到实时速度。
4. **控制**：`play(fromMs)` / `pause()` / `stop()` / `seekTo(ms)`。

## 十七、时间轴（TimelineBar）

底部进度条 + 播放/暂停按钮 + 时间显示。

### 它做了什么

1. **进度条**：水平进度条显示当前播放位置/总时长。
2. **播放/暂停**：左侧圆形按钮，点击切换播放/暂停。
3. **拖动定位**：播放模式下可拖动进度条定位历史时间点。
4. **录制模式**：进度条跟随实时位置，不可拖动。
5. **回调**：`onSeek(ms)` / `onPlayClick()` / `onPauseClick()`。

## 十八、设置面板（SettingsSheet）

AlertDialog + SeekBar 统一管控所有可调变量。

### 设置项

| 分组 | 设置项 | 范围 | 默认值 |
|------|--------|------|--------|
| 音域 | 最低音 | A0–C8 (MIDI 21-108) | A2 (45) |
| 音域 | 最高音 | A0–C8 (MIDI 21-108) | C6 (84) |
| 滤波 | 人声过滤开关 | 开/关 | 开 |
| 滤波 | 低截频率 | 50–200 Hz | 80 Hz |
| 滤波 | 高截频率 | 500–4000 Hz | 1000 Hz |
| 平滑 | 概率门限 | 0.50–1.00 | 0.90 |
| 平滑 | 中值窗口 | 3–9 | 5 |
| 平滑 | One-Euro minCutoff | 0.1–5.0 | 1.0 |
| 平滑 | One-Euro beta | 0.00–0.50 | 0.05 |
| 显示 | 滚动速度 | 50–200 px/s | 100 |
| 显示 | 行高 | 14–56 dp | 28 |

设置项变更通过 `AppSettings.Listener` 回调即时通知相关模块。用 `SharedPreferences` 持久化。

## 十九、开发约定

- **TDD**：`core-dsp` 纯逻辑先写测试再写实现（红-绿-重构）。
- **提交规范**：Conventional Commits，如 `feat(dsp): add pitch-to-note converter`。
- **改文件**：对已有文件只做精准修改，不重写整文件。

## 二十、v3 重构（已完成）

v2 产物存在三大不可用问题，v3 通过 11 个提交全部修复并新增 UI 功能。

### 修复的 Bug

1. **文件源无法进入播放**：`FileDecodeSource` 有自己的 `AudioTrack` 实时阻塞解码，缓存写入从未完成。v3 删除 AudioTrack，新增 `onComplete` 回调（用 `completed` flag 确保只在自然 EOS 时触发），文件导入后全量解码 → 自动进入播放模式。同时用 `AtomicLong` 样本计数生成 0 起始音频时钟（替代 `SystemClock::elapsedRealtime`），解决解码远超实时导致时间戳不匹配的问题。包装 `FileDecodeSource` 为匿名 `AudioSource`，每帧先写 `audioCache` 再过滤送管线。
2. **麦克风/系统回放损坏**：事件时间戳用 wall-clock 绝对值（如 12345678ms），`PlaybackEngine` 从 0 计算音频位置，永远不匹配。v3 采用 **Hybrid 归零模型**：PlaybackEngine 持有 `firstEventTs = events.get(0).getTimeMs()`，`playLoop()` 比较改为 `event.getTimeMs() - firstEventTs <= currentMs`；pianoRoll 在 `enterPlaybackMode()` 时将事件归一化为 0 起始副本。`play()`/`seekTo()` 时 `track.flush()` 把 head 归零，统一用 `currentMs = startPosMs + head*1000/SR`。播放期 pitchSink 只更新 tvStatus + setHighlightMidi，不再重复 onPitchEvent。
3. **PianoRollView 渲染不同步**：播放模式下用 `allEvents` 最后时间戳渲染，不跟音频位置同步。v3 新增 `playbackPositionMs` 字段，由 `Handler.postDelayed` 50ms 轮询 `playbackEngine.getPositionMs()` 更新。`renderFrame()` 播放模式用 `playbackPositionMs - scrollX/pxPerMs` 作为渲染基准。`getViewPositionMs()` 播放模式返回 `playbackPositionMs - scrolled`（播放头所指时间），点播放从此处回放。

### 新增功能

1. **Material Design 3**：主题从 `Theme.MaterialComponents` 迁移到 `Theme.Material3.Dark.NoActionBar`，按钮改为 `MaterialButton`（TonalButton 样式），设置面板改为 `MaterialAlertDialogBuilder`，TimelineBar 颜色从 M3 主题属性解析。
2. **左侧钢琴键盘**：白键全宽 + 黑键 60% 宽右对齐，当前音高琴键高亮（`highlightMidi`，amber alpha=80）。C 键保留八度文字标注。键盘随 `scrollY` 同步滚动。
3. **交点音高标签**：播放头与曲线交点处显示圆角背景 + 音高文字（如"A4 440Hz"），同时设置 `highlightMidi` 高亮对应琴键。`drawIntersectionLabel()` 遍历 allEvents 找 x 最接近 playheadX 的 voiced 事件。
4. **点击定位播放**：拖动到历史位置（定位轴固定不动）→ 点播放 → `startPlaybackAt(getViewPositionMs())` → 从该位置回放。`onSeek` 回调接 `playbackEngine.seekTo()` + `pianoRoll.setPlaybackPositionMs()` + `resetScrollX()`。

### 架构决策

| 决策 | 选择 | 理由 |
|------|------|------|
| 文件解码时钟 | AtomicLong 样本计数 | 解码远超实时，wall-clock 无法用于回放同步 |
| 事件时间戳归零 | Hybrid 模型 | PlaybackEngine 持绝对+firstEventTs，pianoRoll 灌归一化副本，零换算 |
| 播放头基线 | track.flush() 归零 | seek 后也能正确计算位置 |
| 播放期事件灌入 | enterPlaybackMode 全量灌一次 | 避免 v2 重复灌入 bug |
| 播放位置同步 | Handler.postDelayed 50ms | 20fps 足够流畅 |
| 键盘渲染位置 | 复用 PianoRollView 左侧 labelWidth | 自动同步 scrollY |

### 新增参数

| 参数 | 默认值 | 说明 |
|------|--------|------|
| firstEventTs | 事件首时间戳 | PlaybackEngine 时间戳归零基准 |
| playbackPositionMs | 0 | 播放头位置（0 起始，50ms 轮询更新） |
| 播放位置轮询间隔 | 50ms | Handler.postDelayed 更新频率 |
| highlightMidi | -1 | 当前高亮琴键 MIDI 音符号 |
| 键盘宽度 | labelWidth (56dp) | 左侧钢琴键条宽度 |
| 交点标签字号 | text_caption (14sp) | 播放头音高文字大小 |
| 交点标签圆角 | barCorner (4dp) | 播放头音高背景圆角 |

### 已知限制

- **文件解码时钟丢帧**：`AtomicLong` 计数按每次检测 +1024 样本递增，若 `PcmFrameQueue(64)` 满丢帧，事件时间戳会略前于实际音频位置。队列容量 64≈1.5s 缓冲，丢帧概率低。
- **seek 后非无缝续播**：`seekTo()` → `play(startPosMs)` 会 flush+重开 FileInputStream，有轻微音频断点。这是"从位置回放"语义，非"暂停续播"。
- **M3 Slider 降级**：设置面板仍用 SeekBar（离线 M3 Slider 需额外验证），v2 已有降级经验。
