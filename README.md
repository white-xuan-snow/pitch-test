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
| 黑键宽度 | 标签宽 60% | 左对齐，高度 70% 居中跨行（白键全高全宽填补上下空隙） |
| 滑动阻尼 | OverScroller 标准 | 系统物理摩擦系数，X/Y 两轴通用，1:1 跟手 |
| fling 触发阈值 | 系统最小 fling 速度 | ViewConfiguration.getScaledMinimumFlingVelocity() |
| 音高线刻度 | 对数（等半音间距） | 仅自然音 C/D/E/F/G/A/B 画线，升号隐藏；持续高亮时黑键线临时显示 |
| 音高线右侧标签 | 标准字号 0.8 倍 | 国际谱音高（如 C4），右对齐在 x=w |
| 渲染 z-order | 背景<音高线<曲线<定位轴<波形<琴键 | 琴键最顶层覆盖波形左侧，波形固定上侧 |
| 持续高亮 | 琥珀色 | 手动按键持续保持（按其他键切换），描边+填充；区别于播放跟踪青色高亮 |
| 冻结延迟 | 默认 1000 ms（可配 0~3000ms） | 松手后曲线不随播放移动，便于点击跳转；可在设置面板调整 |
| 行高缩放 | 默认 1.0x（可配 0.5~2.0x） | 影响卷帘垂直密度，可在设置面板调整 |
| 滚动速度 | 默认 100 px/s（可配 50~300） | 曲线横向移动速度，可在设置面板调整 |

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

## 构建

```bash
./gradlew :app:installDebug   # 构建并安装到模拟器
./gradlew :app:assembleDebug  # 仅构建 APK
```

应用 ID：`com.echovale.pitchtest`
主 Activity：`com.echovale.MainActivity`
