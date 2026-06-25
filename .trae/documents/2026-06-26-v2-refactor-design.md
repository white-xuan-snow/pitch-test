# 音高测试 v2 重构设计文档

> 承接 v1（3 源 + 钢琴卷帘 + ClipBuffer，29 提交 56 测试绿）。v1 产物不可用：音高不平滑、UI 不可拖动、无回放、无人声过滤。v2 做后端+前端全面重构。

---

## 一、后端改动

### 1.1 人声分离（VoiceFilter）

**新建** `core-dsp/src/main/java/com/echovale/dsp/filter/VoiceFilter.java`

纯 Java 带通滤波器（80-1000Hz），插入 PitchPipeline 的平滑链之前。不依赖 Android，可 TDD。

- 二阶 Butterworth 带通：低截 80Hz（去鼓点/低频嗡嗡），高截 1000Hz（去高频乐器泛音）
- `process(float[] in, float[] out)` 逐帧过滤，内部维护滤波器状态（跨帧连续性）
- 后续 Android 端可选叠加 `NoiseSuppressor`（app 层，非 core-dsp）

**测试**（4 条）：80Hz 以下衰减、1000Hz 以上衰减、人声频段透传、跨帧连续性

### 1.2 完整音频缓存（AudioCacheManager）

**新建** `app/src/main/java/com/echovale/audio/AudioCacheManager.java`

把三种源的原始 PCM 音频写入 app 缓存目录的 WAV 文件。

- `File beginCache(SourceKind kind)`：创建临时 WAV 文件，返回文件句柄
- `void writeFrames(float[] pcm)`：追加写入（WAV header 延后填充，先写 PCM body）
- `File finishCache()`：补全 WAV header，返回可回放文件
- `void clear()`：删除缓存文件
- WAV 格式：44100Hz / mono / PCM16
- 每个源会话一个文件；切换源时 finish 旧文件或丢弃

**PitchEvent 存储**：ClipBuffer 改为无窗口限制（去掉 30s eviction），存完整会话的所有 PitchEvent。提供 `getEventsInRange(long fromMs, long toMs)` 供回放查询。

### 1.3 录制/播放双模式

**新建** `app/src/main/java/com/echovale/audio/PlaybackEngine.java`

回放已缓存的音频文件 + 同步推送 PitchEvent。

- `PlaybackEngine(File wavFile, List<PitchEvent> events, Consumer<float[]> audioSink, Consumer<PitchEvent> pitchSink)`
- `play()`：从当前位置读 WAV → 推 audioSink（AudioTrack 播放）+ 按时间戳推 pitchSink
- `pause()` / `seekTo(long timeMs)`：定位播放位置
- `long getDurationMs()` / `long getPositionMs()`
- 独立线程读文件；播放速度 = 实时（AudioTrack write 阻塞节流）

### 1.4 PitchPipeline 改动

在 YIN 检测之前插入 VoiceFilter：
- AudioSource → PcmFrameQueue → **VoiceFilter.process** → AudioDispatcher(YIN) → 平滑链 → sink
- 或者：AudioSource → **VoiceFilter.process** → PcmFrameQueue → AudioDispatcher(YIN)
- 选择后者：在入队前过滤，减少队列中无效数据

### 1.5 AudioSource 改动

三种源的 `start(sink)` 的 sink 之前插入 AudioCacheManager.writeFrames：
- MicrophoneSource：读取的每帧同时推 sink + writeFrames
- SystemAudioSource：同上
- FileDecodeSource：解码的每帧同时推 sink + writeFrames（去掉原有 AudioTrack 实时播放逻辑）

---

## 二、前端改动

### 2.1 曲线展示（PianoRollView 重构）

将矩形条改为平滑曲线：
- 相邻 voiced PitchEvent 用直线连接（或 Catmull-Rom 样条圆滑）
- Y 轴 = 精确频率对应的 MIDI 分数位置（midi + cents/100）
- 未发声段断开（不画线）
- 概率低 → 线条透明度降低
- 线宽 2dp，ANTI_ALIAS

### 2.2 四向拖动

- **纵向拖动**：音域窗口可在配置范围内上下平移（如配置 A2-C6，屏幕显示 2.5 个八度时可拖动查看不同区间）
  - `scrollY` 偏移量（像素），GestureDetector onScroll 控制
  - 边界钳制：不超出配置的 MIDI 范围
- **横向拖动**：时间轴可左右拖动，查看已缓存的历史
  - `scrollX` 偏移量（像素），对应时间偏移
  - 录制模式：禁止横向拖动（跟随实时）
  - 播放模式：可自由拖动，松手后可点播放从当前位置回放
- **缩放**：保留双指缩放行高（0.5x-2.0x）

### 2.3 时间轴 + 播放控制（TimelineBar）

**新建** `app/src/main/java/com/echovale/ui/TimelineBar.java`

- 水平进度条 + 播放/暂停按钮 + 时间显示
- 录制模式：进度条跟随实时位置，不可拖动
- 播放模式：可拖动定位，点播放从该位置回放音频+音高
- 回调接口：`onSeek(long positionMs)` / `onPlayClick()` / `onPauseClick()`

### 2.4 设置面板（SettingsSheet）

**新建** `app/src/main/java/com/echovale/ui/SettingsSheet.java`

BottomSheetDialogFragment，分组展示：

| 分组 | 设置项 | 控件类型 | 默认值 |
|------|--------|----------|--------|
| 音域 | 最低音 | Slider (A0-C8) | A2 |
| 音域 | 最高音 | Slider (A0-C8) | C6 |
| 滤波 | 人声过滤开关 | Switch | 开 |
| 滤波 | 低截频率 | Slider (50-200Hz) | 80Hz |
| 滤波 | 高截频率 | Slider (500-4000Hz) | 1000Hz |
| 平滑 | 概率门限 | Slider (0-1) | 0.9 |
| 平滑 | 中值窗口 | Slider (3-9) | 5 |
| 平滑 | One-Euro minCutoff | Slider (0.1-5) | 1.0 |
| 平滑 | One-Euro beta | Slider (0-0.5) | 0.05 |
| 显示 | 滚动速度 | Slider (50-200px/s) | 100 |
| 显示 | 行高 | Slider (14-56dp) | 28dp |

设置项变更即时生效。用 `SharedPreferences` 持久化。

### 2.5 底部按钮栏重构

底部布局改为两行：
- 第一行：音频源按钮（选文件 / 麦克风 / 系统）
- 第二行：模式控制（播放 / 暂停 / 停止 + 设置齿轮图标）

### 2.6 录制/播放模式切换

- **录制模式**（选麦克风/系统/文件后自动进入）：采集音频 → VoiceFilter → YIN → 平滑 → 推给 PianoRollView + ClipBuffer + AudioCacheManager。不播放声音。
- **播放模式**（点播放按钮进入）：从 AudioCacheManager 读 WAV → PlaybackEngine → 同步推 AudioTrack（出声）+ PianoRollView（画曲线）。

---

## 三、文件清单

### 新建（core-dsp）
| 文件 | 说明 |
|------|------|
| `core-dsp/.../filter/VoiceFilter.java` | 带通滤波器（80-1000Hz Butterworth） |
| `core-dsp/test/.../filter/VoiceFilterTest.java` | 4 条 TDD 测试 |

### 新建（app）
| 文件 | 说明 |
|------|------|
| `app/.../audio/AudioCacheManager.java` | WAV 落盘缓存 |
| `app/.../audio/PlaybackEngine.java` | 回放引擎 |
| `app/.../ui/TimelineBar.java` | 时间轴+播放控制 |
| `app/.../ui/SettingsSheet.java` | 设置 BottomSheet |
| `app/.../settings/AppSettings.java` | 设置数据模型（SharedPreferences 包装） |

### 修改（精准修改，不重写）
| 文件 | 改动 |
|------|------|
| `PianoRollView.java` | 矩形条→曲线；纵向+横向拖动；可配音域 |
| `MainActivity.java` | 录制/播放模式切换；新按钮接线；Settings 接线 |
| `activity_main.xml` | 底部两行按钮 + TimelineBar + 设置按钮 |
| `CaptureService.java` | sink 加 AudioCacheManager.writeFrames |
| `MicrophoneSource.java` | sink 加 writeFrames（通过中间层） |
| `SystemAudioSource.java` | 同上 |
| `FileDecodeSource.java` | 去掉 AudioTrack 实时播放；加 writeFrames |
| `ClipBuffer.java` | 去掉 30s 窗口限制；加 getEventsInRange |
| `PitchPipeline.java` | 入队前插入 VoiceFilter |
| `strings.xml` | 新增按钮文案 |
| `dimens.xml` | 新增尺寸 |
| `README.md` | 更新 v2 功能说明 |

---

## 四、实施阶段

| 阶段 | 内容 | 提交 |
|------|------|------|
| S1 | VoiceFilter TDD + PitchPipeline 集成 | `feat(dsp): voice isolation bandpass filter` |
| S2 | ClipBuffer 去窗口 + getEventsInRange | `feat(clips): full session buffer` |
| S3 | AudioCacheManager 落盘 | `feat(cache): wav disk cache manager` |
| S4 | PlaybackEngine 回放 | `feat(playback): audio+pitch replay engine` |
| S5 | PianoRollView 曲线+四向拖动 | `feat(ui): curve rendering with pan` |
| S6 | TimelineBar + 底部按钮重构 | `feat(ui): timeline bar and controls` |
| S7 | SettingsSheet 设置面板 | `feat(ui): settings bottom sheet` |
| S8 | MainActivity 模式切换接线 | `feat(app): record/playback mode switch` |
| S9 | README 定稿 | `docs: finalize v2 README` |

---

## 五、验证标准

1. `:core-dsp:test` 全绿（56 + VoiceFilter 4 = 60）
2. `:app:assembleDebug` BUILD SUCCESSFUL
3. 麦克风录制 → 停止 → 播放：能听到原声 + 看到音高曲线同步
4. 文件导入 → 自动分析 → 播放：音频+曲线同步
5. 钢琴卷帘可四向拖动、可缩放
6. 设置面板可调音域/滤波/平滑参数，即时生效
7. 人声过滤有效：带伴奏音频分析后曲线明显比 v1 平滑
