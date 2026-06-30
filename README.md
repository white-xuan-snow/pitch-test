# echovale — 音高检测 App

一个 Material Design 风格的 Android 音高检测应用，支持三种音频输入源，实时检测并显示音高曲线，可定位回放。

## 功能说明

### 三种音频输入源

| 来源 | 说明 | 录制 | 定位续录 |
|------|------|------|----------|
| 麦克风 | 实时采集麦克风输入 | ✅ | ✅ |
| 系统内录 | 通过 MediaProjection 采集系统音频 | ✅ | ✅ |
| 导入文件 | 一次性全量解码本地音频 | ❌ | ❌ |

### 主要交互

- **音高曲线卷帘（PianoRollView）**：左侧拟物钢琴键（黑键左对齐、夹在白键间），上侧音频波形概览固定置顶，中央显示音高随时间变化的曲线
- **音高线布局**：仅自然音（C/D/E/F/G/A/B）画一根横线，对数刻度等半音间距，升号隐藏；每条线右侧显示小字体国际谱音高（如 C4）
- **渲染层级**：背景 → 音高线 → 音高曲线 → 定位轴 → 音频波形 → 钢琴键（琴键最顶层覆盖波形左侧）
- **vsync 对齐高刷渲染**：渲染线程使用 `Choreographer.postFrameCallback` 对齐屏幕 vsync 信号，自动适配 60/90/120Hz 刷新率，无撕裂无卡顿
- **播放头左移 20%**：回放模式下曲线从屏幕右侧滚入，录制模式下新事件精准出现在播放头处
- **四向滑动（OverScroller 标准阻尼）**：X/Y 两轴均使用安卓原生 OverScroller 物理阻尼，1:1 跟手 + fling 惯性衰减；双指缩放行高（0.5x–2.0x）
- **双模式触摸交互**：
  - 录制模式：拖动曲线可查看历史，松手后平滑动画回正到当前录制位置（不允许跳转）
  - 播放模式：拖动可查看历史/未来（不超过缓存末尾），点击（位移 < 20px）定位到对应时间并开始回放
- **钢琴键点击试听**：点击任意琴键播放对应 MIDI 音号的真实钢琴采样音色（SoundPool 加载 88 键 MP3，A0-C8）
- **音名显示**：所有琴键（黑键 + 白键）标注国际谱音高（如 C4、F#3）
- **底部时间轴（TimelineBar）**：左侧两个圆形按钮（录制 / 播放），右侧进度条可拖动定位

### 按钮触摸目标

TimelineBar 上的按钮使用 **dp 单位**（非 raw px）：
- 圆形按钮半径：20dp（直径 40dp，接近 Material 推荐 48dp 触摸目标）
- 触摸判定区域：按钮半径 + 8dp 容差
- 进度条触摸范围：上下扩展 16dp，方便拖动

## 已修复的关键 Bug

### Bug 1：导入文件后音高图形几秒后消失
**根因**：`enterPlaybackMode()` 通过 `onPitchEvent()` 推送事件，走容量为 256 的 `ArrayBlockingQueue`，大文件事件溢出丢失。

**修复**：新增 `PianoRollView.setEventsDirectly(List<PitchEvent>)`，直接批量写入 `allEvents`，绕过队列。

### Bug 2：频繁闪退（并发 AudioTrack 写入）
**根因**：`seekTo()` 调用 `playThread.interrupt()` 但不等待线程终止，旧线程仍在 `track.write()` 阻塞时新线程启动，两个线程同时操作 AudioTrack 导致 native 崩溃。

**修复**：`PlaybackEngine.stopPlayThread()` 使用 `join(2000)` 等待线程完全终止后再操作 AudioTrack。

### Bug 3：拖动进度时电流声 / 闪退
**根因**：
1. `FileInputStream.skip()` 不保证全量跳过，导致 PCM 数据错位 → 电流声
2. 同 Bug 2 的并发问题

**修复**：
1. `skipFully()` 循环跳过，保证精确字节数
2. WAV 文件头 RIFF 校验，防止损坏文件
3. `stopPlayThread()` 串行化 AudioTrack 操作

### Bug 4：TimelineBar 按钮无法点击
**根因**：所有尺寸用 raw px（如 `playBtnRadius = 24f` = 8dp），在 density=3 的设备上触摸目标严重不足。

**修复**：引入 `density` 字段和 `dp()` 辅助方法，所有尺寸改为 dp 单位。

### Bug 5：播放结束后 UI 不复位
**根因**：`PlaybackEngine.playLoop()` EOF 后只设 `playing = false`，UI 无感知，轮询循环无条件 `postDelayed` 永远跑。

**修复**：
1. `PlaybackEngine.setCompletionCallback(Consumer<Boolean>)`，仅 EOF（非 pause/stop/seek）触发
2. `MainActivity` 轮询循环改为 PLAYING 状态才续发，并增加 `isPlaying()` 兜底检测
3. completion 回调中复位 `tvStatus` 文字与 `highlightMidi`，避免残留末尾事件信息

### Bug 6：导入文件后音高曲线只显示前半段（核心数据丢失）
**现象**：44 秒参考音频，PitchEvent 只到 25077ms（约 57%），播放到 25 秒后曲线消失（voiced=0）。

**根因**：`PcmFrameQueue` 容量只有 64，满时"丢最旧帧"（为实时录制设计的背压策略）。文件解码速度远超 YIN 检测速度，队列始终满，约 43% 的帧被丢弃，YIN 只处理了前半段数据。

**修复**：`PcmFrameQueue` 新增 `offerBlocking(float[])` 方法（满时阻塞等待，不丢帧）。`PitchPipeline.start()` 根据 `source.kind()` 选择入队策略：
- 文件离线解码（`SourceKind.FILE`）→ `offerBlocking`，全量处理不丢帧
- 实时录制（麦克风/系统内录）→ `offer`，丢最旧保证采集线程不阻塞

**代价**：导入 44 秒音频需等约 44 秒（解码速度 = YIN 处理速度 ≈ 实时），但数据完整。验证：事件数 1081 → 1911（+77%），覆盖完整 44 秒。

### Bug 7：播放位置超出音频实际时长
**现象**：seek 后 `playbackPosMs` 到 44030ms 后继续涨，超出 PitchEvent 覆盖范围，波形播放头越界。

**根因**：`AudioTrack.flush()` 后 `getPlaybackHeadPosition()` 不保证归零，可能累计历史值。`PlaybackEngine.getPositionMs()` 未钳制，导致位置越界。

**修复**：`getPositionMs()` 返回值钳制到 `[0, durationMs]`。

### Bug 8：导入后初始视图 viewLatestMs=0 导致曲线消失
**根因**：`PianoRollView.renderFrame()` 中，`playbackMode=true` 但 `playbackPositionMs=0`（未开始播放）时，`referenceMs=0`，导致 `drawCurve` 过滤掉 `t > 500ms` 的事件，98.7% 事件不可见。

**修复**：`playbackMode && playbackPositionMs > 0` 才用播放头位置作为参考；否则用 `allEvents` 最后事件时间，显示完整曲线概览。

### Bug 9：seek 定位后播放电流声（PCM 帧错位）
**现象**：回放模式下随机定位到某个时间点，播放出纯电流声。

**根因**：`PlaybackEngine.playLoop()` 中 `skipBytes = (WAV_HEADER_SIZE - 4) + (startPosMs * SAMPLE_RATE * 2 / 1000)` 计算的字节偏移可能为奇数，导致 PCM16 半帧错位，每个采样高低字节颠倒 → 电流声。此外定位超出文件范围时未做边界检查，可能读到文件末尾不完整数据。

**修复**：
1. `skipBytes &= ~1L` — 向下对齐到偶数，保证 PCM16 帧边界对齐
2. 边界检查：`if (skipBytes >= fileRemaining)` → 视为自然结束，避免越界读取

### Bug 10：定位轴与音高曲线未对齐
**现象**：播放头（定位轴）在屏幕右侧，但新事件出现在播放头左侧，曲线和播放头不同步。

**根因**：播放头位置在屏幕右侧（`w - playheadInset`），录制模式下新事件应出现在播放头处，但视图参考时间计算不一致。回放模式下有缓存的曲线应从屏幕右侧滚入，但由于播放头在右侧，曲线无法延伸到右侧。

**修复**：
1. 播放头左移到 `labelWidth + (w - labelWidth) * 0.2f`（约屏幕 20% 处），给右侧留出曲线滚动空间
2. 统一用 `getViewPositionMs()` 作为录制和播放模式的视图参考时间
3. `drawCurve` 的 xMax 从 `playheadX + 50` 扩展到 `screenW + 50`，允许曲线延伸到屏幕右边缘

### Bug 11：拖动受当前播放时间限制，无法查看未来段落
**现象**：播放模式下左右拖动只能看到当前播放时间之前的曲线，无法提前查看后续段落。

**根因**：录制模式下 `scrollX` 钳制为 `>= 0`（无未来数据），但该限制被错误地套用到播放模式，导致播放模式也无法拖到未来。

**修复**：新增 `clampScrollX(x)`，按模式分别钳制：
- 录制模式：`scrollX >= 0`（无未来时间，不可拖到未来）
- 播放模式：`scrollX >= (playbackPositionMs - durationMs) * pxPerSec / 1000`，允许拖到未来（负值），但不能超过缓存音频末尾
- 由 `setDurationMs()` 在进入播放模式时注入总时长

### Bug 12：录制模式拖动后不回正（必须点击才回正）
**现象**：录制模式下拖动曲线查看历史后，松手不会回正，必须再点击一次才回到当前录制位置。

**根因**：`onTouchEvent` 的 ACTION_UP 仅在判定为点击（位移 < 20px）时才执行 `scrollX = 0`；拖动（位移 >= 20px）后松手不触发任何回正逻辑，`scrollX` 保持非零，视图停留在历史位置。

**修复**：
1. 录制模式下 `ACTION_UP` 无论点击或拖动，一律调用 `animateScrollXToZero()` 平滑回正
2. `animateScrollXToZero()` 使用 `ValueAnimator`（300ms）将 `scrollX` 从当前值动画归零，避免突跳
3. 拖动开始时（`onScroll`）调用 `cancelScrollAnimator()` 取消未完成的回正动画，防止动画与拖动冲突

### Bug 13：播放中拖动曲线后点击跳转闪退
**现象**：播放模式下在曲线区域拖动后点击跳转，音频不卡但页面卡住 1-2 秒后闪退；底部进度条跳转正常。

**根因**：`PlaybackEngine.play(fromMs)` 调用 `stopPlayThread()` 前未设置 `running=false`、`playing=false`，旧播放线程因 `while(running && playing)` 永不退出，`join(2000)` 超时后两个线程同时操作同一个 `AudioTrack` → native 闪退。1-2 秒卡顿正是 `join(2000)` 超时等待。而 `seekTo()` 因先设 `playing=false; running=false;` 再 `stopPlayThread()`，旧线程正常退出，所以不闪退。

**修复**：`play()` 在调用 `stopPlayThread()` 前先 `running = false; playing = false;`，与 `seekTo()` 保持一致的线程终止协议。

### Bug 14：120fps 渲染不流畅
**现象**：使用 `Thread.sleep(8ms)` 模拟 120fps 渲染，画面仍有卡顿，且与屏幕 vsync 不同步导致撕裂/抖动。

**根因**：`Thread.sleep(8ms)` 是固定睡眠，无法对齐屏幕 vsync 信号；当设备刷新率为 60Hz/90Hz 时，sleep 8ms 会导致帧重复或丢帧；且 sleep 精度受系统调度影响，实际帧率波动大。

**修复**：改用 Android 标准 `Choreographer.postFrameCallback` 对齐 vsync：
1. 渲染线程改用 `HandlerThread`（提供 Looper，Choreographer 需要线程本地 Looper）
2. `startRender()` 在渲染线程上注册 `Choreographer.FrameCallback`
3. `doFrame()` 每帧由 vsync 信号触发，绘制完成后调用 `Choreographer.getInstance().postFrameCallback(this)` 请求下一帧
4. `stopRender()` 在渲染线程上 `removeFrameCallback` + `quitSafely()`
5. 自动适配设备刷新率（60Hz/90Hz/120Hz），无需手动 sleep，无撕裂

### Bug 15：滑动曲线无阻尼（一甩到底，手感过滑）
**现象**：手指拖动曲线后松手，画面瞬间停止，没有任何惯性衰减；fling 手势速度过快导致曲线飞出可视范围，手感生硬。

**根因**：`onScroll` 直接 `scrollX -= distanceX`（1:1 映射，无阻尼系数），且未实现 `onFling` 惯性滑动，松手即停。

**修复**（PianoRollView.java）：
1. `onScroll` 阻尼系数 0.5：`scrollX -= distanceX * 0.5f`，拖动手感更沉稳
2. 新增 `onFling`：初速 = 手指速度 × 0.15（`flingVelocityX = velocityX * 0.15f`），仅横向 fling 生效
3. `doFrame()` 每帧施加 fling 速度并衰减：`scrollX += flingVelocityX; flingVelocityX *= 0.93f`
4. 速度低于 `FLING_MIN_VELOCITY`(1.5) 时停止，调用 `onInteractionEnd()` 进入松手处理流程
5. `onDown` 时清零 fling 速度并取消回正动画，避免与新拖动冲突

### Bug 16：曲线/钢琴键仅 60fps（操作 120fps 但视觉 60fps）
**现象**：触摸操作跟手（120fps），但曲线和钢琴键的视觉位置更新有肉眼可见的抖动/滞后，整体只呈现 60fps 效果。

**根因**：渲染线程（Choreographer）已 vsync 对齐，但 `playbackPositionMs` 由主线程 8ms `postDelayed` 轮询更新。主线程被 UI 任务阻塞时，位置更新延迟导致渲染线程读到旧位置，产生 60fps 抖动。

**修复**（PianoRollView.java + MainActivity.java）：
1. PianoRollView 新增 `positionProvider`（`LongSupplier`）字段 + `setPositionProvider()` 方法
2. `doFrame()` 每帧直接调用 `positionProvider.getAsLong()` 拉取最新播放位置，绕过主线程轮询
3. MainActivity `enterPlaybackMode()` 设置 `pianoRoll.setPositionProvider(playbackEngine::getPositionMs)`
4. MainActivity `stopPlayback()` 清除 `pianoRoll.setPositionProvider(null)`，避免悬空引用
5. 移除轮询循环中的 `pianoRoll.setPlaybackPositionMs(pos)`（改由渲染线程自取），轮询仅用于自然结束检测

### Bug 17：播放暂停跳回开头 / 停止录制跳回开头
**现象**：播放模式下点击暂停，播放头跳回 0 而非停留在当前播放时间；录制模式下停止录制，视图跳回开头而非停留在录制末尾。

**根因**：主线程轮询循环的 else 分支（用于检测自然结束）在 `isPlaying()` 返回 false 时触发，而暂停后 `isPlaying()` 恰为 false，导致误判为"播放结束"并复位到 0。

**修复**（MainActivity.java）：
1. `onPlayClick`/`onPauseClick` 暂停时：先记录 `currentPos = getPositionMs()`，再 `pause()`，立即 `stopPlaybackPositionPolling()`（停止轮询避免 else 误触发），最后 `setPosition(currentPos)` 保留位置
2. `onRecordPauseClick`/录制→播放切换：停留 `pianoRoll.getSessionDurationMs()`（录制末尾），不跳回 0
3. 轮询 else 分支增加 `pos >= dur - 50` 守卫：仅当位置接近结尾时才判定为自然结束并复位，否则视为暂停状态保留当前位置

### Bug 18：滑动曲线时播放驱动叠加移动（无法精准定位）
**现象**：播放中拖动曲线时，曲线位置同时受拖动和播放驱动双重控制，互相叠加导致曲线持续漂移；松手后想点击曲线跳转定位时，因曲线仍在播放驱动下移动，最终定位点偏离预期。

**根因**：`getViewPositionMs()` 始终使用实时 `playbackPositionMs` 作为参考，拖动时未冻结播放驱动，导致拖动偏移与播放前进叠加。

**修复**（PianoRollView.java 冻结机制）：
1. 新增冻结状态：`freezeActive`（交互中）、`frozenRefMs`（冻结参考时间）、`freezeEndTimeMs`（冻结到期时间）
2. 首次 `onScroll` 时调用 `activateFreeze()`：冻结参考时间 = 当前实时位置，停止播放驱动叠加
3. `getViewPositionMs()` 在 `isFrozen()` 时使用 `frozenRefMs`（固定值），否则使用实时位置
4. `onInteractionEnd()`（松手/fling 停止）：播放模式设置 `freezeEndTimeMs = now + 1000ms`（1s 延迟恢复播放驱动），录制模式触发回正动画
5. `isFrozen()` 判定：交互中 OR 未到冻结到期时间 OR fling 仍在衰减 → 继续冻结
6. 1s 延迟设计目的：松手后给用户充足时间点击曲线跳转，避免播放驱动移动干扰最终定位

### Bug 19：滑动灵敏度太高（无物理阻尼）
**现象**：手指拖动曲线后松手，滑动过于灵敏，没有安卓原生的物理惯性手感。

**修复**（PianoRollView.java）：
1. 用 `OverScroller` 替换手动 fling 衰减（`flingVelocityX *= 0.93`），使用系统标准物理摩擦系数
2. `onScroll` 改为 1:1 跟手（移除 `* 0.5f` 阻尼系数），fling 物理衰减交由 OverScroller 负责
3. `onFling` 设置 `flingPending` + `pendingVX`/`pendingVY` volatile 标志，渲染线程 `doFrame` 消费并调用 `scroller.fling()`（保证单线程访问 OverScroller）
4. `doFrame` 每帧 `computeScrollOffset()` 推进 fling，越界则 `forceFinished(true)`，结束触发 `onInteractionEnd()`

### Bug 20：上下滑动无阻尼（仅左右有 fling）
**现象**：左右滑动有 fling 惯性，但上下滑动（查看不同音域）松手即停，无惯性。

**修复**（PianoRollView.java）：
1. `onFling` 同时检查 X/Y 两轴速度，均超过 `minFlingVelocity` 阈值才触发
2. `pendingVY = -velocityY`（因 `onScroll` 中 `scrollY += distanceY`，方向需取反）
3. `startFling()` 计算 Y 边界（音域总高与可视区推导），调用 `scroller.fling(sx, sy, vx, vy, minX, maxX, minY, maxY, 0, 0)` 两轴 fling

### Bug 21：方格音高背景不直观（应用横线表示音高）
**现象**：音高区域用方格（白键/黑键行背景）划分，视觉杂乱；升号音（C#4 等）也显示横线和标签。

**修复**（PianoRollView.java）：
1. 移除方格背景（`rowWhitePaint`/`rowBlackPaint` 整宽行填充）
2. 改为仅自然音（C/D/E/F/G/A/B）画一根横线（行中心），升号隐藏不画线不标音名
3. 对数刻度：等半音间距（MIDI 等分），符合音乐标准
4. 每条音高线最右侧（x=w）显示小字体国际谱音高（如 "C4"），字号为标准字号的 0.8 倍

### Bug 22：层级关系错误（波形/定位轴/琴键 z-order 混乱）
**现象**：波形在最底层，定位轴贯穿全屏（包括波形区），琴键与曲线层级不明确。

**修复**（PianoRollView.java renderFrame 重排 z-order）：
1. 新层级（底→顶）：背景 → 音高线 → 音高曲线 → 定位轴 → 音频波形 → 钢琴键
2. 波形固定上侧，在定位轴之上（定位轴从 waveformHeight 开始绘制，不侵入波形区）
3. 钢琴键最顶层，左侧键栏全高延伸到顶部覆盖波形左侧
4. 时间网格从 waveformHeight 开始，避免覆盖波形

### Bug 23：钢琴音色为代码合成（不够真实）
**现象**：钢琴键点击播放的是谐波叠加 + ADSR 合成音色，不够真实。

**修复**（PianoSynth.java + MainActivity.java）：
1. 从 base.apk 提取 88 个真实钢琴采样 MP3（A0-C8，降号命名 Db/Eb/Gb/Ab/Bb）到 `assets/piano/`
2. 重写 PianoSynth：用 `SoundPool` 预加载 88 键，`play(midi)` 查 `midiToSoundId` 映射播放
3. 构造函数改为 `PianoSynth(Context)`，MainActivity 传入 `this`
4. SoundPool 原生支持多音并发（MAX_STREAMS=8）、低延迟，无需手动合成
5. `onDestroy` 调用 `pianoSynth.release()` 释放资源

### Bug 24：黑键夹在两白键之间（未嵌进，视觉不协调）
**现象**：黑键与白键同高度同位置并排排列，看起来像夹在中间，缺少"黑键嵌进白键之间"的真实钢琴视觉。

**修复**（PianoRollView.java drawPianoKeys）：
1. 改为"先画白键再画黑键"两轮循环
2. 白键全高全宽绘制，自然填补黑键上下空隙
3. 黑键高度改为行高 70%，垂直居中跨行（上下各留 15% 白键填充）
4. 黑键仍保持左对齐 60% 宽，3D 凸起效果不变

### Bug 25：钢琴键按下后无持续高亮（无法看出选中的音高）
**现象**：点击钢琴键仅播放音色，琴键和对应音高线无视觉反馈，用户难以分辨当前选中的音高。

**修复**（PianoRollView.java drawPianoKeys + 音高线循环 + onTouchEvent）：
1. 新增 `sustainedHighlightMidi` 字段（区别于 `highlightMidi` 播放跟踪青色）
2. 琴键点击时设置 `sustainedHighlightMidi = midi`，按其他键时自动切换
3. 持续高亮使用琥珀色：琴键描边 + 半透明填充
4. 音高线循环同步高亮：被隐藏的黑键音高线临时显示，自然音线变琥珀色加粗
5. 右侧音名标签同步变琥珀色

### Bug 26：拖动松手后曲线对齐偏移（冻结→解冻切换时参考时间不一致）
**现象**：拖动冻结期间 `getViewPositionMs()` 基于固定 `frozenRefMs`，松手解冻后切换到实时 `liveRefMs`，两者差异导致曲线瞬间偏移到错误位置。

**修复**（PianoRollView.java doFrame）：
1. 新增 `wasFrozen` 字段记录上一帧冻结状态
2. doFrame 中检测 `wasFrozen && !nowFrozen` 解冻瞬间
3. 解冻瞬间强制 `scrollX = 0f`，并终止 scroller 和回正动画
4. 曲线立即对齐当前播放位置，消除偏移

### Bug 27：可调参数缺失（缩放/冻结延迟未暴露到设置面板）
**现象**：用户无法通过设置面板调整曲线缩放比例和拖动冻结延迟，影响不同使用场景。

**修复**（AppSettings.java + SettingsSheet.java + MainActivity.java）：
1. AppSettings 新增 `KEY_SCALE`（0.5~2.0）和 `KEY_FREEZE_DELAY_MS`（0~3000ms）及对应 getter/setter
2. SettingsSheet 显示组新增两个滑块：缩放（0.5~2.0x，步进 0.1）、冻结延迟（0~3000ms，步进 100）
3. 滚动速度滑块范围从 50-200 扩展到 50-300
4. MainActivity `applySettingsToPianoRoll()` 新增 `setScale()` + `setFreezeDelayMs()` 调用
5. 设置变更通过 `onDisplayChanged` 回调即时生效

### Bug 28：YIN 音高检测精度不足
**现象**：YIN 算法对噪声/弱信号/泛音敏感，产生跳变和八度错误。
**修复**：新增 CREPE tiny 模型（TFLite）作为可选检测引擎。CREPE 是基于深度学习的音高检测模型，对噪声鲁棒性更强。PitchPipeline 通过 PitchDetector 接口支持双引擎，CREPE 初始化失败时自动回退 YIN。

### Bug 29：低置信度检测污染曲线
**现象**：检测器对静音段或弱信号输出低置信度 voiced 检测，导致曲线出现伪影。
**修复**：新增 ConfidenceFilter（PitchSmoother 实现），probability < 0.4 的 voiced 检测转为 unvoiced。门限可在设置面板调整（0.3-0.7）。

### Bug 30：短时噪声产生曲线割裂
**现象**：1-2 帧的瞬时噪声被检测为 voiced，导致曲线出现短跳变。
**修复**：新增 MinDurationFilter（PitchSmoother 实现），连续 voiced 帧数 < 3（≈70ms）的段视为噪声丢弃。前 minFrames-1 帧输出 unvoiced 占位，达到 minFrames 后开始输出 voiced。

### Bug 31：声区无法可视化
**现象**：用户无法分辨当前演唱的声区（真声/混声/假声等）。
**修复**：新增 RegisterClassifier 基于 MIDI + 谱平坦度 + 高频能量比分类 7 种声区。drawCurve 按 register.getColor() 着色（真声暖红、弱混紫、强混橙、假声蓝、头声青、哨声粉）。drawIntersectionLabel 在音名旁追加声区中文名（如 "D4 293Hz · 强混"），可在设置面板关闭。

### Bug 32：黑键嵌入不符合真实钢琴视觉（v7.2 需求 1）
**现象**：白键统一向上下延伸半格填补黑键空隙，没有"1格/1.5格两种类型"的真实钢琴布局；白键无拟物3D效果。
**修复**（PianoRollView.java drawPianoKeys + ensureKeyGradients + 音高线循环）：
1. 白键改为两种类型：下方有黑键(midi-1)→1.5格白键（向下延伸0.5格）；上方有黑键(midi+1)→向上延伸0.15格填补黑键下方间隙
2. 白键渐变从2色改为3色（高光→本色→阴影），与黑键一致的拟物风格；延伸部分用衔接色填充（上方colorKeyWhiteHi、下方colorKeyWhiteShadow）保证无缝过渡
3. 白键音名按1格中心对齐（1.5格白键不看延伸的0.5格）
4. 黑键高亮时音高线左端=黑键右侧（labelWidth*0.6），因为黑键原本隐藏，高亮时线应从黑键右端开始
5. 高亮（持续+播放跟踪）覆盖整个延伸区域

### Bug 33：音高线与右侧音名文字重叠（v7.2 需求 2）
**现象**：音高线右端画到屏幕右边缘 w，与右对齐的音名文字重叠。
**修复**：音高线右端改为动态留白 `w - noteNameW - 6dp`，根据音名文字实际宽度让出空间。

### Bug 34：滑动后点击定位轴跳转存在偏移（v7.2 需求 3）
**现象**：滑动曲线后通过定位轴点击跳转，理应从滑动后定位轴与曲线交点处开始播放，但实际存在偏移。
**根因**：点击跳转公式符号反了——`tapTimeMs = getViewPositionMs() + (lastPlayheadX - ex) / pxPerMs`，点击左侧（过去）时算出更晚的时间，方向反了。
**修复**：改为 `tapTimeMs = getViewPositionMs() + (ex - lastPlayheadX) / pxPerMs`，点击右侧→未来时间(+)，点击左侧→过去时间(-)。

### Bug 35：导入分析期间进度条不同步（v7.2 需求 4）
**现象**：导入文件分析时，下方进度条不显示进度，右侧时间未显示音频总时长。
**修复**（FileDecodeSource.java + MainActivity.java startFile）：
1. FileDecodeSource 新增 `setOnDurationKnown(Consumer<Long>)` 回调，在 selectTrack 后从 MediaFormat.KEY_DURATION 获取总时长（微秒→毫秒）立即通知
2. MainActivity.startFile 注册回调：`timelineBar.setDuration(ms)` + `setPosition(0)`，进度条右侧一开始就显示音频总时长
3. pitchSink 回调中追加 `timelineBar.setPosition(ev.getTimeMs())`，事件时间戳=已分析音频时间，进度条随分析同步推进

### Bug 36：交点标签位置错误 + 背景遮罩干扰（v7.2 需求 5）
**现象**：定位轴与曲线交点的提示信息在定位轴左侧（会向左越过定位轴），且有半透明背景遮罩。
**修复**（PianoRollView.java drawIntersectionLabel）：
1. 标签放在定位轴右侧（`playheadX + pad`），左对齐（`setTextAlign(Paint.Align.LEFT)`）
2. 左对齐保证信息变多也只向右扩展，不会向左越过定位轴
3. 取消 `c.drawRoundRect(bg, ...)` 背景遮罩绘制

## 关键技术参数

| 参数 | 值 | 说明 |
|------|------|------|
| 采样率 | 44100 Hz | AudioTrack + AudioRecord |
| 编码 | PCM 16-bit 小端 | 单声道 |
| 帧大小 | 1024 samples | PlaybackEngine 读取块 |
| WAV 头 | 44 字节 | 标准 RIFF/WAVE |
| 事件队列 | 256 容量 | 仅用于实时录制；播放模式用 setEventsDirectly 绕过 |
| 渲染帧率 | vsync 对齐 | Choreographer.postFrameCallback，自动适配 60/90/120Hz |
| 位置拉取 | 渲染线程每帧 | doFrame 直接调 positionProvider，绕过主线程轮询，曲线/琴键全 120fps |
| 轮询间隔 | 8 ms | 仅用于自然结束检测，不再驱动曲线位置 |
| 播放头位置 | 屏幕左侧 20% | 曲线从右侧滚入，录制模式事件精准出现在播放头 |
| 钢琴音色 | SoundPool 真实采样 | 88 键 MP3（A0-C8），从 base.apk 提取，MAX_STREAMS=8 并发 |
| 黑键宽度 | 标签宽 60% | 左对齐，高度 70% 居中跨行；白键1格/1.5格两种类型（下方有黑键→1.5格），3色渐变拟物 |
| 音高线右端 | 动态留白 | w - 音名文字宽 - 6dp，避免与右侧音名重叠 |
| 滑动阻尼 | OverScroller 标准 | 系统物理摩擦系数，X/Y 两轴通用，1:1 跟手 |
| fling 触发阈值 | 系统最小 fling 速度 | ViewConfiguration.getScaledMinimumFlingVelocity() |
| 音高线刻度 | 对数（等半音间距） | 仅自然音 C/D/E/F/G/A/B 画线，升号隐藏；持续高亮时黑键线临时显示 |
| 音高线右侧标签 | 标准字号 0.8 倍 | 国际谱音高（如 C4），右对齐在 x=w |
| 渲染 z-order | 背景<音高线<曲线<定位轴<波形<琴键 | 琴键最顶层覆盖波形左侧，波形固定上侧 |
| 持续高亮 | 琥珀色 | 手动按键持续保持（按其他键切换），描边+填充；区别于播放跟踪青色高亮 |
| 冻结延迟 | 默认 1000 ms（可配 0~3000ms） | 松手后曲线不随播放移动，便于点击跳转；可在设置面板调整 |
| 行高缩放 | 默认 1.0x（可配 0.5~2.0x） | 影响卷帘垂直密度，可在设置面板调整 |
| 滚动速度 | 默认 100 px/s（可配 50~300） | 曲线横向移动速度，可在设置面板调整 |
| CREPE 模型 | crepe_tiny.tflite (1.87MB) | 输入 [1,1024]@16kHz，输出 [1,360] 概率分布 |
| CREPE 频率范围 | C2 (32.70Hz) ~ C7 (2093Hz) | 60 bin/八度，6 八度，360 bins |
| CREPE 推理周期 | 3 帧 @ 44.1kHz | ≈70ms 一次推理（1024 样本缓冲） |
| 置信度门限 | 默认 0.4（可配 0.3-0.7） | 低于门限的 voiced 检测转为 unvoiced |
| 最短持续时间 | 默认 3 帧（≈70ms） | 短于阈值的 voiced 段视为噪声丢弃 |
| 声区分类 | 7 类（NONE/CHEST/WEAK_MIX/STRONG_MIX/FALSETTO/HEAD/WHISTLE） | 基于 MIDI + 谱平坦度 + 高频能量比 |
| FFT 点数 | 1024 | 内联 radix-2 Cooley-Tukey |

## 工程约束

- **AudioTrack 单线程**：所有操作前必须 `stopPlayThread()` + `join()` 等待线程终止
- **FileInputStream.skip 不可靠**：必须用 `skipFully()` 循环跳过
- **WAV 文件校验**：播放前校验 RIFF 魔数，防止损坏文件导致噪音
- **PCM16 帧对齐**：seek 字节偏移必须 `&= ~1L` 向下对齐到偶数，否则半帧错位导致电流声
- **seek 边界检查**：`skipBytes >= fileRemaining` 时视为自然结束，避免越界读取导致电流声/闪退
- **事件批量加载**：大文件用 `setEventsDirectly()`，不用容量受限的队列
- **队列入队策略区分实时/离线**：实时录制用 `offer()`（丢最旧背压），文件解码用 `offerBlocking()`（阻塞不丢帧），否则离线数据会丢失
- **播放位置钳制**：`getPositionMs()` 必须钳制到 `[0, durationMs]`，因为 `AudioTrack.flush()` 后播放头位置不可靠
- **completion 回调必须复位全部 UI**：`tvStatus`、`highlightMidi`、`timelineBar`、`pianoRoll` 播放头都要复位，避免残留
- **播放头位置统一参考**：录制和播放模式均用 `getViewPositionMs()` 作为视图参考时间，保证播放头与曲线对齐
- **触摸交互区分模式**：录制模式不允许跳转，拖动松手后 `animateScrollXToZero()` 平滑回正（ValueAnimator 300ms）；播放模式仅点击（位移 < 20px）触发 seek+回放，拖动后松手不跳转
- **拖动边界钳制**：`clampScrollX()` 按模式分别处理 —— 录制模式 `scrollX >= 0`；播放模式 `scrollX >= (playbackPositionMs - durationMs) * pxPerSec / 1000`，允许查看未来但不能超过缓存末尾
- **PianoSynth SoundPool 采样**：88 键真实钢琴 MP3 预加载到 SoundPool，`play(midi)` 查映射播放；`onDestroy` 必须 `release()` 释放；构造需传 Context
- **渲染对齐 vsync**：必须用 `Choreographer.postFrameCallback`（在 HandlerThread 上注册），不能用 `Thread.sleep` 模拟帧率；`stopRender` 必须先 `removeFrameCallback` 再 `quitSafely`
- **PlaybackEngine 线程终止协议**：`play()` 和 `seekTo()` 在调用 `stopPlayThread()` 前都必须先 `running=false; playing=false;`，否则旧线程因 `while(running && playing)` 永不退出，`join` 超时后双线程并发操作 AudioTrack → 闪退
- **120fps 位置拉取**：渲染线程 `doFrame()` 必须通过 `positionProvider` 直接从 PlaybackEngine 拉位置，不能依赖主线程 8ms 轮询更新 `playbackPositionMs`，否则主线程阻塞时曲线/琴键位置抖动仅 60fps
- **暂停位置保留**：暂停时必须先 `getPositionMs()` 记录当前位置再 `pause()`，并立即 `stopPlaybackPositionPolling()`；轮询 else 分支必须用 `pos >= dur - 50` 守卫，仅自然结束才复位，否则暂停被误判为结束导致跳回开头
- **拖动冻结机制**：拖动开始时 `activateFreeze()` 冻结参考时间，`getViewPositionMs()` 用 `frozenRefMs` 替代实时位置，避免拖动与播放驱动叠加；松手后播放模式延迟 1s（`freezeEndTimeMs = now + 1000`）才恢复播放驱动，给点击跳转留窗口
- **拖动冻结→解冻瞬间同步**：解冻时 `getViewPositionMs` 从 `frozenRefMs` 切换到 `liveRefMs` 会导致曲线偏移；doFrame 中用 `wasFrozen` 字段检测冻结→解冻瞬间，强制 `scrollX=0` 同步当前播放位置，消除偏移
- **fling OverScroller 跨线程安全**：OverScroller 需单线程访问；`onFling`（主线程）设置 `volatile flingPending`/`pendingVX`/`pendingVY` 标志，`doFrame`（渲染线程）消费并调用 `scroller.fling()`，保证 OverScroller 仅在渲染线程操作
- **渲染 z-order 固定**：背景 → 音高线 → 曲线 → 定位轴 → 波形 → 琴键（不可乱序）；定位轴从 waveformHeight 起绘不侵入波形区；琴键最顶层覆盖波形左侧
- **音高线仅自然音**：升号（黑键）不画线不标音名；对数刻度等半音间距；右侧标签字号为标准 0.8 倍；持续高亮时黑键音高线临时显示
- **黑键嵌进白键**：白键全高全宽，黑键高度 70% 垂直居中跨行（上下各留 15% 白键填补）；先画白键再画黑键，自然呈现"黑键嵌进两白键之间"的真实钢琴视觉
- **持续高亮与播放跟踪高亮分离**：`sustainedHighlightMidi`（琥珀色，手动按键持续保持）vs `highlightMidi`（青色，跟随曲线交点）；两者可并存，优先级为持续高亮 > 播放跟踪
- **可配置参数集中在 AppSettings**：缩放、冻结延迟、滚动速度、音域等均通过 AppSettings + SettingsSheet 暴露，设置变更通过 `onDisplayChanged` 回调即时同步到 PianoRollView
- **core-dsp 是纯 Java 库**：TFLite 相关代码必须在 app 模块
- **PitchPipeline 通过 PitchDetector 接口注入检测器**：null 时回退 YIN
- **RegisterClassifier 需通过 acceptAudioFrame 接收音频帧**才能进行频谱分析
- **VoiceRegisterClassifier 接口的 acceptAudioFrame 是 default 方法**：向后兼容 NoOpClassifier
- **曲线段在 register 切换时 flush path 并更换 Paint 配置**：避免单 Path 内颜色突变

## 声区分类（v6 Task 2）

`Register` 枚举从 5 类扩展为 7 类，新增头声（HEAD）与哨声（WHISTLE）。颜色采用 RGB 整数（ARGB 0xAARRGGBB）存储在枚举中，core-dsp 模块不依赖 app 资源系统；同时在 `colors.xml` 中定义同名资源供 UI 层直接引用。

| 枚举值 | 中文显示名 | RGB 颜色值 | colors.xml 资源名 |
|--------|-----------|-----------|-------------------|
| NONE | 无 | 0xFF4DD0E1（青） | —（默认，无对应资源） |
| CHEST | 真声 | 0xFFE57373（暖红） | register_chest |
| WEAK_MIX | 弱混 | 0xFFBA68C8（紫） | register_weak_mix |
| STRONG_MIX | 强混 | 0xFFFF8A65（橙） | register_strong_mix |
| FALSETTO | 假声 | 0xFF5C9CE6（蓝） | register_falsetto |
| HEAD | 头声 | 0xFF26C6DA（深青） | register_head |
| WHISTLE | 哨声 | 0xFFF06292（粉） | register_whistle |

**用法**：
- `Register.getDisplayName()` 返回中文名（如 "真声"）
- `Register.getColor()` 返回 ARGB 整数，可直接用于 `Paint.setColor()` / `Color` 绘制
- UI 层也可用 `R.color.register_chest` 等资源引用，值与枚举 RGB 一一对应

**PitchEvent 新增 `register` 字段**（v6）：
- 类型 `Register`，默认 `Register.NONE`，final 字段（保持不可变值对象语义）
- 新增 8 参数构造函数 `PitchEvent(..., Register register)`
- 原 7 参数构造函数保持向后兼容：内部委托 8 参数构造并传 `Register.NONE`，现有调用点无需修改
- `unvoiced(long timeMs)` 工厂返回的事件 register 为 NONE
- 新增 `getRegister()` getter；`toString()` 末尾追加 ` register=xxx`

> 说明：HEAD 用深青（0xFF26C6DA）与 NONE 的青色（0xFF4DD0E1）区分；NONE 不在 colors.xml 中定义资源，因其为默认/未知状态，UI 通常不渲染或用通用色。

## CREPE 音高引擎（v6 Task 4）

新增基于 CREPE tiny 神经网络的音高检测器，与原 YIN 引擎并存，支持可插拔切换。模型文件 `app/src/main/assets/models/crepe_tiny.tflite`（输入 `[1,1024]` float32 @16kHz，输出 `[1,360]` float32 概率分布）。

### 架构决策（偏离 spec 原文）

spec 原文要把 `CrepePitchDetector` 放在 core-dsp，但 core-dsp 是纯 Java 库（`java-library`，不依赖 Android），而 TFLite `Interpreter` 必须运行在 Android 上。因此拆分为两部分：

| 文件 | 模块 | 依赖 | 职责 |
|------|------|------|------|
| `core-dsp/.../PitchDetector.java` | core-dsp | 纯 Java | 音高检测器抽象接口（YIN/CREPE/未来引擎通用） |
| `core-dsp/.../CrepeMath.java` | core-dsp | 纯 Java | CREPE 输出解码数学（argmax + 抛物线插值 + bin→频率），TDD 单测覆盖 |
| `app/.../CrepePitchDetector.java` | app | Android + TFLite | CREPE 引擎实现：加载模型、累积帧、推理、调 CrepeMath 解码 |

### PitchDetector 接口

```java
public interface PitchDetector {
    void acceptFrame(float[] samples);          // 写入一帧 PCM（单声道，[-1,1]）
    Optional<PitchDetection> poll();            // 拉取最近一次检测结果（无则 empty）
    void close();                               // 释放资源
}
```

### CrepeMath 解码逻辑（纯 Java，TDD）

把 360-bin 概率分布解码为 `PitchDetection`，三步：

1. **argmax**：找最大概率 bin 索引 `idx`。
2. **抛物线插值**：用 `idx-1 / idx / idx+1` 三点拟合抛物线，求顶点亚 bin 偏移 `p = 0.5*(left-right)/(left-2*center+right)`，对称峰（分母为 0）安全返回 0。
3. **bin → 频率**：`frequency = 32.70 * 2^(finalBin / 60)`，60 bin/八度，360 bin 共 6 个八度。

> 频率公式采用本工程非标准标注：32.70 Hz 记作 "C2"（标准音乐中为 C1），故 "C6" = 523.20 Hz、bin 360 ≈ 2093 Hz（"C7"）。`confidence` = 最大概率，钳制到 `[0,1]`。

**单元测试**（`CrepeMathTest`，9/9 通过）：bin0→32.70、bin60→65.41、bin240→523.20、抛物线插值三种情形、argmax、纯音解码到 C3、置信度钳制。

### CrepePitchDetector 实现（Android）

- **构造**：接收 `Context`，用 `AssetManager.openFd` + `MappedByteBuffer` mmap 加载模型，`Interpreter.Options.setNumThreads(2)`。加载失败置 `fallback = true` 并打日志，**不崩溃**，调用方通过 `isFallback()` 回退 YIN。
- **acceptFrame**：每帧 1024@44.1k 经 `Resampler16k` 重采样为 ≈371@16k 累积进缓冲；缓冲 ≥ 1024 时取末 1024 样本 → 归一化（除以最大绝对值）→ `interpreter.run` → `CrepeMath.decode` 存为最新结果。约每 3 帧（≈14Hz）触发一次推理。
- **poll**：消费语义——返回最近一次推理结果并清空，避免管线重复发事件；无新结果时返回 `empty`。
- **close**：释放 `Interpreter`，清空缓冲与结果。

### 关键参数

| 参数 | 值 | 说明 |
|------|------|------|
| 模型输入 | `[1][1024]` float @16kHz | CREPE tiny 固定 |
| 模型输出 | `[1][360]` float | 360 个频率 bin 概率 |
| 推理线程 | 2 | `Interpreter.Options.setNumThreads(2)` |
| 触发频率 | ≈14 Hz | 每 3 帧 44.1k（≈43fps / 3）触发一次 |
| 频率范围 | 32.70 Hz ~ ≈2093 Hz | bin 0 ~ bin 360（C2~C7，本工程标注） |
| 归一化 | 除以最大绝对值 | 避免幅值过大导致推理异常 |
| 容错 | `fallback=true` 不崩溃 | 模型加载/推理失败均走 YIN 回退 |

## v6 CREPE 音高引擎

v6 在原 YIN 引擎基础上引入 CREPE 神经网络音高检测与声区可视化，整体提升检测鲁棒性与可读性。详细架构见上文「CREPE 音高引擎（v6 Task 4）」与「声区分类（v6 Task 2）」两节，本节为功能总览。

### 新增功能

- **CREPE tiny 模型音高检测（替代 YIN）**：基于深度学习的音高检测，对噪声/弱信号/泛音鲁棒性更强；通过 `PitchDetector` 接口注入 `PitchPipeline`，CREPE 初始化失败时自动回退 YIN，双引擎可插拔切换。
- **置信度可视化（alpha 透明度）**：曲线绘制时按检测置信度调整透明度，置信度越高曲线越实，低置信度段视觉变淡，直观反映检测可信程度。
- **7 类声区分类**：基于 MIDI + 谱平坦度 + 高频能量比判别 NONE/CHEST/WEAK_MIX/STRONG_MIX/FALSETTO/HEAD/WHISTLE 七类声区，曲线按声区颜色着色，音名标签旁追加声区中文名（如 "D4 293Hz · 强混"）。
- **多级过滤（置信度门限 + 最短持续时间）**：`ConfidenceFilter` 将低置信度 voiced 转为 unvoiced（默认门限 0.4，可配 0.3-0.7）；`MinDurationFilter` 丢弃短于 3 帧（≈70ms）的瞬时 voiced 段，消除噪声伪影与曲线割裂。

> 关键修复：`RegisterClassifier` 的频谱特征依赖原始音频帧，`PitchPipeline` 在 YIN 与 CREPE 两条路径的 `classifier.classify(pe)` 之前均调用 `classifier.acceptAudioFrame(...)` 喂入当前帧；`VoiceRegisterClassifier` 接口以 default 方法声明 `acceptAudioFrame`，向后兼容 `NoOpClassifier` 等不消耗音频的实现。

## v7 音高曲线质量提升

v7 针对 v6 CREPE 引擎的曲线质量问题做 5 项改进，目标是"流畅、细节、对比度、颜色过渡"。

### 改进总览

| 维度 | v6 | v7 |
|------|------|------|
| CREPE 推理频率 | ~46ms（累积 2 帧才推理） | ~11.6ms（hop=512 滑动窗口，每次都推理） |
| 平滑链 | ConfidenceFilter(0.4)→MinDuration→Median(5)→Octave→OneEuro(1.0,0.05) | ConfidenceFilter(0.3)→MinDuration→OneEuro(0.5,0.02) |
| 透明度映射 | alpha=min(1, prob/0.9)（对比度弱） | alpha=clamp((prob-0.3)/0.4)（低置信完全透明，高置信完全不透明）→ v7.3 改为 smoothstep 0.15–0.85 |
| 声区颜色 | 7 种差异色硬切换 | 暖→冷渐变（红→浅红→橙黄→黄绿→青绿→蓝）+ 100ms 重叠混合过渡 → v7.3 改为 250ms + smoothstep |

### 1. CREPE 滑动窗口推理

**问题**：v6 累积 2 帧（~46ms）才推理一次，细节不足；且每次推理后重置缓冲，丢失历史样本。

**方案**：新增 `CrepeSlidingBuffer`（core-dsp 纯 Java，环形缓冲，容量 1024@16k）。`CrepePitchDetector.acceptFrame` 每次只接收 hop 个新样本（512@44.1k → ~186@16k），追加到环形缓冲；缓冲满后每次追加都取最新 1024 样本推理。推理频率从 ~22Hz 提升到 ~86Hz，细节提升 4 倍。

**PitchPipeline 配合**：`OVERLAP` 从 1024 改为 1536（hop = 2048-1536 = 512），`process()` 只从 buffer 末尾提取 512 个新样本传给 detector（而非整个 2048 buffer）。

### 2. 平滑链减弱

**问题**：v6 的 Median(5) + Octave 双重平滑抹掉快速音高变化细节，曲线过于平滑。

**方案**：移除 `MedianPitchSmoother` 和 `OctaveConsistencyFilter`，仅保留 `ConfidenceFilter(0.3)` → `MinDurationFilter` → `OneEuroPitchSmoother(0.5, 0.02)`。OneEuro 参数降低（minCutoff 1.0→0.5, beta 0.05→0.02），保留更多细节与快速变化。

### 3. 透明度增强对比度

**问题**：v6 的 `alpha=min(1, prob/0.9)` 对比度不足，prob=0.3 时 alpha=0.33 仍可见。

**方案**：新增 `ConfidenceAlpha.toAlpha(prob)` 工具类（core-dsp）：prob<0.3 完全透明（不显示），prob≥0.7 完全不透明，中间段线性渐变。低置信度噪声自然消失，高置信度曲线清晰锐利。

> **v7.3 更新**：阈值改为 0.15–0.85，插值改为 smoothstep `t²·(3-2t)`，过渡范围更宽、边缘更柔和，整体对比度降低使曲线更平滑。详见 v7.3 章节。

### 4. 声区颜色暖→冷渐变

**问题**：v6 的 7 种声区颜色差异大（红/紫/橙/蓝/青/粉），切换处有明显颜色断点。

**方案**：重新设计 `Register` 颜色，按音高从低到高做暖→冷渐变：

| 声区 | 颜色 | 色值 |
|------|------|------|
| NONE（未分类） | 中性灰 | 0xFFB0BEC5 |
| CHEST（真声） | 暖红 | 0xFFE57373 |
| WEAK_MIX（弱混） | 浅红 | 0xFFEF9A9A |
| STRONG_MIX（强混） | 橙黄 | 0xFFFFCC80 |
| FALSETTO（假声） | 黄绿 | 0xFFC5E1A5 |
| HEAD（头声） | 青绿 | 0xFF80CBC4 |
| WHISTLE（哨声） | 蓝 | 0xFF64B5F6 |

相邻声区 RGB 距离均 < 80，过渡自然（已由 `RegisterColorGradientTest` 验证）。

### 5. 声区颜色 100ms 重叠混合过渡

**问题**：v6 在声区切换时断开 Path 重画，颜色硬切换。

**方案**：新增 `RegisterColorUtils.mixColor(c1, c2, ratio)` 工具类（core-dsp，ARGB 加权混合）。`PianoRollView.drawCurve` 改为逐段 `drawLine`（每段独立颜色），切换点前后各 50ms 内按时间比例混合两种颜色：

- 切换点 T 前 50ms：颜色从旧色渐变到 50/50 混合
- 切换点 T 后 50ms：颜色从 50/50 混合渐变到新色
- 超出 100ms 窗口：用纯声区色

混合公式：`ratio = clamp((t - (T-50)) / 100, 0, 1)`，`color = mixColor(oldColor, newColor, ratio)`。

> **v7.3 更新**：窗口从 100ms（±50ms）增至 250ms（±125ms），插值从线性改为 smoothstep `ratio²·(3-2·ratio)`，颜色过渡更缓慢柔和。详见 v7.3 章节。

### 新增工具类与测试

| 类 | 模块 | 作用 | 测试 |
|----|------|------|------|
| `CrepeSlidingBuffer` | core-dsp | 环形缓冲滑动窗口 | 8 个测试（容量/溢出/回绕/快照顺序） |
| `ConfidenceAlpha` | core-dsp | 置信度→透明度映射 | 8 个测试（边界/线性/越界） |
| `RegisterColorUtils` | core-dsp | ARGB 颜色加权混合 | 7 个测试（ratio/alpha/越界钳制） |

`Register` 颜色方案由 `RegisterColorGradientTest`（5 个测试）验证暖→冷渐变属性与相邻距离。

### 涉及文件

| 文件 | 修改 |
|------|------|
| `core-dsp/.../CrepeSlidingBuffer.java` | 新建：环形缓冲 |
| `core-dsp/.../ConfidenceAlpha.java` | 新建：透明度映射 |
| `core-dsp/.../RegisterColorUtils.java` | 新建：颜色混合 |
| `core-dsp/.../Register.java` | 颜色改为暖→冷渐变 |
| `core-dsp/.../PitchPipeline.java` | OVERLAP=1536，只传 hop 新样本 |
| `app/.../CrepePitchDetector.java` | 改用 CrepeSlidingBuffer 滑动窗口推理 |
| `app/.../AppSettings.java` | 默认值：ONE_EURO 0.5/0.02, CREPE 0.3 |
| `app/.../CaptureService.java` | 平滑链减弱 |
| `app/.../MainActivity.java` | 平滑链减弱 |
| `app/.../PianoRollView.java` | drawCurve 改用 drawLine + 透明度/颜色混合 |

### v7.1 修复：音画同步 + 回放卡顿

**问题1（文件导入曲线慢）**：`audioClock` 步长 1024 与 PitchPipeline dispatcher hop=512 不匹配，事件时间戳以 2x 真实音频时间推进，回放时曲线滞后音频 50%。
**修复**：`MainActivity.startFile()` 的 `audioClock` 步长 1024→512，与 hop 对齐。

**问题2（回放卡顿，非 120fps）**：每帧 O(N) 全量拷贝 + 遍历（长录音 15000 事件时每帧 30000 拷贝 + 45000 迭代）+ drawPianoKeys 每帧 40+ 次 LinearGradient 分配。
**修复**（全量优化）：
- `renderFrame` 每帧只拷贝一次 snapshot，`drawCurve` + `drawIntersectionLabel` 共享
- 二分查找裁剪可视区间（`lowerBoundTime`/`upperBoundTime`），O(N)→O(visible)
- `drawIntersectionLabel` 二分查找最近事件，仅扫描相邻候选
- `drawPianoKeys` 缓存 5 个颜色为字段 + 2 个 LinearGradient（仅 keyHeight 变化时重建），用 `Matrix.setTranslate` 平移到各键位置
- UI 线程节流：进度轮询 8ms→16ms（60Hz），`tvStatus.setText` 节流 50ms（`setHighlightMidi` 保持实时）

## v7.2 UI / 交互增强

7 项 UI 与交互改进，聚焦视觉清晰度、操作精度与可定制性。

### 1. 交点标签半透明背景
定位轴右侧的音高/音区提示标签，由原不透明背景改为半透明（alpha=140），不再完全遮挡下方曲线，提示与曲线细节并存。
- 文件：`PianoRollView.labelBgPaint`

### 2. 黑键嵌入修复
白键向黑键方向延伸半格填补空隙，黑键渲染在白键图层之上原位置，呈现"黑键嵌在白键之间"的真实钢琴视觉效果。
- 文件：`PianoRollView.drawPianoKeys`（白键延伸层 + 渐变层 + 黑键顶层）

### 3. 播放/录制强制亮屏
导入文件、麦克风录制、系统内录、定位后继续录制、定位播放期间，通过 `FLAG_KEEP_SCREEN_ON` 保持屏幕常亮；停止播放、销毁 Activity 时清除标志。
- 文件：`MainActivity.setKeepScreenOn` + 6 个调用点

### 4. 进度条滑动高亮竖条
滑动曲线时，底部 `TimelineBar` 显示当前位置的青色竖条高亮（4dp 宽，8dp 半高圆角）；跳转/回退/松手回正时自动取消。
- 接口：`PianoRollView.OnScrollListener`（onScrollActive / onScrollSettled）
- 节流：渲染线程通过 `post()` 分发到 UI 线程，60Hz 节流避免 120fps 压垮主线程
- 文件：`PianoRollView`（onScroll / doFrame / resetScrollX / animateScrollXToZero 触发）+ `MainActivity`（连接 listener）+ `TimelineBar.setHighlightMs`

### 5. 波形图左端点对齐
顶部波形概览条 x 起点 = `labelWidth`（钢琴键右侧），避免被左侧琴键栏覆盖。触摸反算时间也以 `labelWidth` 为起点。
- 文件：`PianoRollView.drawWaveform` + `onTouchEvent`

### 6. 波形图高亮矩形 + 拖动 seek
播放模式下，波形图上绘制半透明青色矩形（alpha=60 填充 + 1dp 描边），标记当前曲线可视区间在整段音频中的位置。支持拖动高亮矩形实时 seek 曲线（拖到哪播到哪）。

**交互逻辑**：
- ACTION_DOWN（波形区 + 播放模式）：设置 `waveformDragging=true`，记录起点，`resetScrollX()` 让曲线回归播放头
- ACTION_MOVE：按 X 比例反算时间，通过 `OnWaveformSeekListener.onWaveformSeek` 通知 Activity 执行轻量 seek（`playbackEngine.seekTo` + `setPlaybackPositionMs` + `timelineBar.setPosition`，不重启播放线程）
- ACTION_UP：清除标志，区分纯点击（调用 `tapListener.onTap` 定位播放）与拖动（已在 MOVE 中实时 seek，无需再次跳转）
- `GestureDetector.onScroll` 早返回：`if (waveformDragging) return false;` 防止波形拖动误触曲线拖动

**矩形位置计算**：
- `visibleTimeSpanMs = drawW / pxPerMs`（曲线区可视时间宽度）
- `viewLeftMs = getViewPositionMs() - (playheadX - labelWidth) / pxPerMs`（可视区间左端时间）
- 钳制到 `[0, durationMs - visibleTimeSpanMs]`，避免矩形越界
- 矩形宽度 = `drawW * (visibleTimeSpanMs / durationMs)`

- 文件：`PianoRollView`（OnWaveformSeekListener 接口 + drawWaveform 高亮矩形 + onTouchEvent 拖动逻辑）+ `MainActivity`（连接 listener）

### 7. 新增可调显示参数
设置面板"显示"分组新增 3 个 SeekBar：

| 参数 | 范围 | 默认 | 步进 | 说明 |
|------|------|------|------|------|
| 波形高度 | 0.08~0.30 | 0.15 | 0.01 | 波形图占屏幕高度比例 |
| 播放头位置 | 0.10~0.40 | 0.20 | 0.01 | 播放头在曲线区的水平位置比例 |
| 曲线笔触 | 1.0~8.0 px | 3.0 | 0.5 | 音高曲线笔触宽度 |

默认值与 v7.1 硬编码一致，升级后视觉无变化。变更通过 `AppSettings.Listener.onDisplayChanged` 即时生效。
- 文件：`AppSettings`（3 个 key + getter/setter）+ `PianoRollView`（3 个 setter + renderFrame 使用）+ `SettingsSheet`（3 个 SeekBar）+ `MainActivity.applySettingsToPianoRoll`

### v7.2 涉及文件汇总
| 文件 | 改动 |
|------|------|
| `app/.../MainActivity.java` | setKeepScreenOn + setOnScrollListener + setOnWaveformSeekListener + applySettingsToPianoRoll |
| `app/.../ui/PianoRollView.java` | 4 个接口/字段 + drawWaveform 高亮矩形 + onTouchEvent 波形拖动 + renderFrame 参数化 + 3 个 setter |
| `app/.../ui/TimelineBar.java` | setHighlightMs + 高亮竖条绘制 |
| `app/.../ui/SettingsSheet.java` | 3 个新 SeekBar 控件 |
| `app/.../settings/AppSettings.java` | 3 个 key + 默认值 + getter/setter |

## v7.3 钢琴键布局重做 + Material 控制条 + 曲线平滑

5 项修复，聚焦钢琴键视觉真实性、控制条现代化、曲线与颜色过渡平滑度、点击跳转精度。

### 1. 钢琴键 2:1 布局 + 非均匀音高映射

旧布局白键/黑键等高（均为 1 格），不符合真实钢琴视觉。v7.3 改为 **2:1 非均匀布局**：
- **白键高度 = 2u**（u = baseKeyHeight），**黑键高度 = 1u**，黑键垂直居中于两白键交界处
- **黑键宽度 = 白键宽度 × 0.5**，左对齐（bkX=0），渲染在白键图层之上
- **非均匀 MIDI→Y 映射**：白键顺序排列（每个占 2u），黑键居中于两白键交界（占 1u）；E-F、B-C 间距是其他半音的 2 倍（无黑键间隔）
- 正向映射 `midiToYOffset(midi, wkiRef, unit)` + 浮点版 `midiToYOffsetFloat`，反向映射 `yToMidiFloat(y, wkiRef, unit)`（用于触摸反算）
- `wkiRef` = 顶部参考白键索引：midiHi 为白键时 = `whiteKeyIndex(midiHi)`，为黑键时 = `whiteKeyIndex(midiHi+1)`
- 白键公式：`y = (wkiRef - wki) * 2u + u`（2u span 中心）；黑键公式：`y = (wkiRef - wki) * 2u`（白键交界处）

适配点：render/fling 的 totalH 计算、音高线循环 Y、drawCurve Y、drawIntersectionLabel Y、drawPianoKeys 完全重写、ensureKeyGradients 渐变高度、琴键/曲线点击反算。

- 文件：`PianoRollView.java`（新增 `WHITE_PC`/`whiteKeyIndex`/`computeWkiRef`/`midiToYOffset`/`midiToYOffsetFloat`/`yToMidiFloat` + 6 处调用点适配）

### 2. TimelineBar Material Design 重建

旧 TimelineBar 继承 View 纯 Canvas 自绘，按钮和进度条混在一起难以维护。v7.3 改为 **Material 组件组合**：
- `TimelineBar extends LinearLayout`，加载 `layout/timeline_bar.xml`
- 布局：`MaterialButton(btnRecord, IconButton.Filled)` + `MaterialButton(btnPlay, IconButton.Filled)` + `ProgressTrackView(weight=1)` + `TextView(tvTime)`
- `updateButtonState()` 根据 playing/recording 状态切换图标（ic_play/ic_pause/ic_record/ic_stop）和背景色
- 录制中：红色背景（`#FF4444`）+ ic_stop；空闲：`#2A3038` 背景 + ic_record
- **API 完全兼容**：setListener/setDuration/setPosition/setPlaying/setRecordMode/setRecording/setRecordEnabled/setHighlightMs 签名不变

新增 `ProgressTrackView`：从 TimelineBar 拆分出的进度轨道自定义 View，负责 track + progress fill + handle + 高亮竖条绘制 + 拖动 seek。
- 文件：`TimelineBar.java`（重写）+ `ProgressTrackView.java`（新建）+ `layout/timeline_bar.xml`（新建）+ `drawable/ic_play|ic_pause|ic_record|ic_stop.xml`（新建）+ `colors.xml`/`strings.xml`（新增条目）

### 3. 置信度曲线平滑（smoothstep 软插值）

旧 `ConfidenceAlpha` 线性映射 0.3–0.7，对比度过高，曲线透明度变化生硬。v7.3 改为 **smoothstep 软插值**：
- 阈值：`LOW_THRESHOLD 0.3 → 0.15`，`HIGH_THRESHOLD 0.7 → 0.85`（过渡范围 0.4 → 0.70，更宽）
- 公式：`t = (prob - 0.15) / 0.70`，`alpha = t² · (3 - 2t)`（smoothstep S 曲线）
- 效果：低置信度区间缓慢渐入、高置信度区间缓慢饱和，中段（t=0.5）仍为 0.5，整体对比度降低，曲线更平滑
- 测试：`ConfidenceAlphaTest` 8 个用例全部更新匹配新公式，全部通过
- 文件：`ConfidenceAlpha.java` + `ConfidenceAlphaTest.java`

### 4. 声区过渡更平滑（250ms 窗口 + smoothstep）

旧 `computeEventColor` 100ms 重叠窗口（切换点 ±50ms）+ 线性插值，声区切换处颜色过渡仍可见边界。v7.3 改为 **250ms 窗口 + smoothstep**：
- 窗口：`±50ms → ±125ms`（总过渡 100ms → 250ms）
- 插值：线性 ratio → `smoothRatio = ratio² · (3 - 2·ratio)`
- 效果：切换点附近颜色变化更缓慢、更柔和，边缘无明显边界
- 文件：`PianoRollView.computeEventColor`

### 5. 滑动后点击跳转不准修复

**现象**：滑动曲线后通过定位轴点击跳转，曲线会先跳动到附近位置再向左滚动归位。

**根因**：冻结期内 `getViewPositionMs()` 用 `frozenRefMs - scrolled` 计算 tapTimeMs（正确），但跳转后视图仍冻结，渲染在旧位置（"附近"），1s 后解冻 `scrollX→0` 才 snap 到正确位置。

**修复**：`onTap` 回调后立即重置冻结状态：
```java
freezeActive = false;
freezeEndTimeMs = 0;
scrollX = 0f;
wasFrozen = false;
if (scroller != null && !scroller.isFinished()) scroller.forceFinished(true);
cancelScrollAnimator();
```
使下一帧渲染在新位置，无需等待 1s 解冻。
- 文件：`PianoRollView.java`（点击分支 onTap 后重置冻结 + doFrame 解冻块清理调试日志）

### v7.3 涉及文件汇总
| 文件 | 改动 |
|------|------|
| `app/.../ui/PianoRollView.java` | 2:1 布局 + 非均匀映射 + 冻结重置 + computeEventColor 250ms smoothstep |
| `app/.../ui/TimelineBar.java` | Material 组件重建（extends LinearLayout） |
| `app/.../ui/ProgressTrackView.java` | 新建：进度轨道自定义 View |
| `app/res/layout/timeline_bar.xml` | 新建：TimelineBar 布局 |
| `app/res/drawable/ic_*.xml` | 新建：4 个 Material 矢量图标 |
| `app/res/values/colors.xml` | 新增 record_btn_bg / record_btn_bg_idle |
| `app/res/values/strings.xml` | 新增 btn_record / btn_play |
| `core-dsp/.../register/ConfidenceAlpha.java` | smoothstep 软插值（0.15–0.85） |
| `core-dsp/.../register/ConfidenceAlphaTest.java` | 8 个测试用例更新 |

## 系统录制悬浮窗模式

系统录制（MediaProjection）时，可选择「留在应用」或「悬浮窗模式」。悬浮窗模式让你在切到其他 App（看视频、听音乐）时，屏幕上始终飘着一个小窗口，实时显示当前音高频率与声区。

### 使用流程
1. 点击「系统」按钮
2. 授权屏幕采集
3. 弹出选择对话框：
   - **留在应用**：在 Activity 内显示音高曲线（默认行为，不变）
   - **悬浮窗模式**：切到悬浮窗显示
4. 选「悬浮窗模式」：
   - 已授权悬浮窗权限 → 悬浮窗立刻出现，开始录制
   - 未授权 → 跳转系统设置页，开启「显示在其他应用上层」后返回重试

### 悬浮窗显示
- **音名**：如 `A4`（24sp 加粗，主色）
- **频率**：如 `440.0 Hz`（12sp，次要色）
- **声区**：如 `真声`/`弱混`/`头声`（14sp，带声区对应颜色）
- 未发声时：音名 `—`、频率 `静音`、声区 `无`

### 悬浮窗交互
- **拖动**：按住悬浮窗任意位置（除关闭按钮外）拖动，松手停留
- **关闭按钮**：右上角 X，点击后停止录制并关闭悬浮窗
- **自动关闭**：录制因任何原因停止时，悬浮窗自动关闭

### 权限
- `SYSTEM_ALERT_WINDOW`（悬浮窗权限）：首次选择悬浮窗模式时引导用户授权

### 涉及文件
| 文件 | 作用 |
|------|------|
| `app/.../service/FloatingPitchService.java` | 新建：悬浮窗 Service，WindowManager 显示可拖动卡片 |
| `app/res/layout/floating_pitch.xml` | 新建：悬浮窗布局（音名/频率/声区/关闭按钮） |
| `app/res/drawable/bg_floating_pitch.xml` | 新建：半透明深色圆角背景 |
| `app/res/drawable/ic_close.xml` | 新建：关闭按钮矢量图标 |
| `AndroidManifest.xml` | 新增 SYSTEM_ALERT_WINDOW 权限 + 注册 FloatingPitchService |
| `app/.../MainActivity.java` | 选择对话框 + 权限校验 + 音高事件转发 + 停止时关闭悬浮窗 |
| `app/res/values/strings.xml` | 新增 4 条字符串 |

### 数据流
```
CaptureService.sink → MainActivity.createPitchSink
  → (floatingMode=true) FloatingPitchService.updatePitch(ev)
  → 主线程刷新悬浮窗音名/频率/声区
```

## 构建

```bash
./gradlew :app:installDebug   # 构建并安装到模拟器
./gradlew :app:assembleDebug  # 仅构建 APK
```

应用 ID：`com.echovale.pitchtest`
主 Activity：`com.echovale.MainActivity`
