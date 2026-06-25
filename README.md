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
- **声区识别**（真声 / 弱混 / 强混 / 假声）：**首版暂不实现**，已预留可插拔接口，后续接入。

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
│       ├── note/    # 音名转换（频率 ↔ C4/D4... ↔ MIDI ↔ cents）
│       ├── smooth/  # 平滑器（概率门限 + 中值 + One-Euro）
│       ├── register/# 声区分类接口（可插拔，默认 NoOp）
│       └── pitch/   # PitchEvent 值对象、管线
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

## 七、已知限制

- **系统内录**只能采集允许被捕获的应用（`allowAudioPlaybackCapture`），部分 App 会禁止，此时采不到数据并会提示用户。
- **声区识别**首版不提供，UI 预留位置显示"待接入"。
- YIN 偶尔会出现八度误差（半倍/倍频），已用中值滤波 + 八度一致性校验缓解。

## 八、开发约定

- **TDD**：`core-dsp` 纯逻辑先写测试再写实现（红-绿-重构）。
- **提交规范**：Conventional Commits，如 `feat(dsp): add pitch-to-note converter`。
- **改文件**：对已有文件只做精准修改，不重写整文件。
