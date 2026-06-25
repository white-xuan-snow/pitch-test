# 音高测试 (PitchTest)

一个安卓 App：输入音频 → 提取音高信息（如国际谱 C4 = 中央 do）→ 按时间线平滑地展示在竖屏 UI 上。

> 本文件是项目的**功能说明书**，用通俗中文记录功能、用法与参数。每次新增功能后都会更新。

---

## 一、它能做什么

- **三种音频输入方式**（都实时滚动展示）：
  1. **麦克风**：实时采集你唱的声音。
  2. **导入音频**：从手机里选一个音频文件分析。
  3. **系统内录**：录制手机正在播放的声音（如音乐 App）。
- **音高提取**：用 YIN 算法算出基频，转成国际谱音名（C4 = 中央 do，A4 = 440Hz 标准音）。
- **平滑展示**：对原始音高做滤波去抖，在"钢琴卷帘"式 UI 上滚动显示。
- **30 秒回看**：内存环形缓冲保留最近 30 秒的音高事件，不落盘。
- **声区识别**（真声 / 弱混 / 强混 / 假声）：**首版暂不实现**，已预留可插拔接口和 UI 占位（右上角"声区分析：待接入"），后续接入。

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
│       ├── note/    # 音名转换（频率 ↔ C4/D4... ↔ MIDI ↔ cents）
│       ├── pipeline/# 音高管线（AudioSource → YIN → 平滑 → sink）
│       ├── queue/   # 帧队列、回看缓冲（ClipBuffer）
│       ├── register/# PitchEvent 值对象、声区分类接口（可插拔，默认 NoOp）
│       ├── smooth/  # 平滑器（概率门限 + 中值 + One-Euro + 八度一致性）
│       └── source/  # 音频源接口（AudioSource / SourceKind）
└── app/             # Android 应用
    └── src/main/java/com/echovale/
        ├── audio/   # 三种音频源（麦克风/文件/系统内录）
        ├── pitch/   # TarsosDSP 管线接入
        ├── service/ # 前台采集服务
        └── ui/      # PianoRollView 钢琴卷帘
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
| 概率门限 | 0.9 | 低于此值视为未发声，曲线留空 |
| 中值滤波窗口 | 5 | 去除八度跳变/离群点 |
| One-Euro mincutoff | 1.0 | 平滑强度（偏低延迟） |
| One-Euro beta | 0.05 | 速度系数 |
| 卷帘默认音域 | C3–C6 | 3 个八度，支持双指缩放 |
| 卷帘速度 | 100 px/s | 横向滚动速度，可调 |
| 内存回看片段 | 30 秒 | 环形缓冲，不落盘 |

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

共 **56 条**单元测试，全在普通电脑上跑（不用手机）：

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
- 回看缓冲 6 条（窗口保留 / 超窗淘汰 / 顺序保持 / 空快照 / 渐进淘汰 / 清空）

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

## 九、钢琴卷帘（PianoRollView）

音高检测结果用"钢琴卷帘"式 UI 展示——竖屏、暗色"录音棚控制台"风格，内容从右向左实时滚动。

### 它做了什么

1. **音域行**：纵向显示 C3–C6（36 个半音）。白键行（C/D/E/F/G/A/B）用深色，黑键行（C#/D#/F#/G#/A#）更深，明暗交替像"推子"质感。左侧固定标签列显示音名（C6 在顶部，C3 在底部）。
2. **时间网格**：横向每 1 秒一条竖线，只绘最近 30 秒的内容。
3. **发声段**：检测到的音高画成圆角矩形条。颜色用电光青（`accent_cyan`），**cents 微调色相**——唱准了是纯青，偏高偏色相偏暖，偏低偏冷；**概率低时降透明度**。
4. **游标**：右侧固定一条琥珀色竖线（`accent_amber`），表示"现在"。内容以 100px/s 向左滚动，游标不动。
5. **双指缩放**：纵向捏合调整行高（0.5x–2.0x），C3–C6 始终可见，不做纵向平移。超出范围的音不绘制。
6. **静音段**：不发声的时段留空，不绘制。

### 技术实现

- `SurfaceView` + 独立渲染线程（30fps），`lockHardwareCanvas` 硬件加速绘制。
- `ArrayBlockingQueue<PitchEvent>(64)` 非阻塞接收事件（满即丢），渲染线程 poll 后合并为连续段。
- 颜色和尺寸全部取自 `colors.xml` / `dimens.xml` 资源，不硬编码。

### 关键参数

| 参数 | 值 | 通俗解释 |
|------|-----|---------|
| 音域 | C3–C6 | 3 个八度，36 半音 |
| 滚动速度 | 100 px/s | 内容向左移动速度 |
| 回看时长 | 30 秒 | 只显示最近 30 秒 |
| 帧率 | 30 fps | 渲染线程刷新率 |
| 缩放范围 | 0.5x–2.0x | 双指缩放行高倍数 |
| 游标位置 | 右侧固定 | 距右 64dp |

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

## 十三、回看缓冲（ClipBuffer）

管线输出的每个 `PitchEvent` 同时推给钢琴卷帘和 `ClipBuffer`——一个 30 秒滑动窗口的内存环形缓冲，不落盘。

### 它做了什么

1. **追加**：每次收到 PitchEvent 就 `append`，自动淘汰时间戳超出 30 秒窗口的最旧条目。
2. **快照**：`snapshot()` 返回当前缓冲内所有事件的副本（插入顺序），UI 线程可安全遍历。
3. **清空**：切换音频源时 `clear()`，避免上一个源的事件残留。
4. **线程安全**：所有方法 `synchronized`（采集线程写、UI 线程读）。
5. **只存 PitchEvent**（D24）：不存 `float[]` 音频帧——声区分类 deferred、无片段音频回放，30s 视觉回看仅需音高事件。

### 关键参数

| 参数 | 值 | 通俗解释 |
|------|-----|---------|
| 窗口 | 30 秒 | 只保留最近 30 秒的事件 |
| 存储内容 | PitchEvent | 不存音频帧（D24） |
| 线程安全 | synchronized | 采集线程写、UI 线程读 |
| 淘汰策略 | 滑动窗口 | 按最新时间戳计算 cutoff |

## 十四、开发约定

- **TDD**：`core-dsp` 纯逻辑先写测试再写实现（红-绿-重构）。
- **提交规范**：Conventional Commits，如 `feat(dsp): add pitch-to-note converter`。
- **改文件**：对已有文件只做精准修改，不重写整文件。
