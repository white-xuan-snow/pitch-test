# v7 音高曲线质量提升

## 背景与问题

v6 CREPE 重构后，音高检测可用但曲线质量不足：
1. **推理频率低**：CREPE 每 ~46ms 推理一次（累积2帧），细节不够
2. **过滤过严**：ConfidenceFilter(0.4) + MinDurationFilter 过滤过多异常音高，曲线衔接不流畅
3. **平滑过度**：Median(5) + OneEuro(1.0, 0.05) 双重平滑抹掉细节
4. **透明度映射弱**：alpha=min(1,prob/0.9) 对比度不足，置信度差异不直观
5. **声区颜色硬切换**：7种差异色，切换处有明显颜色断点

## 改进目标

| 维度 | 当前 | 目标 |
|------|------|------|
| CREPE 推理频率 | 46ms | 11.6ms（hop=512 + 滑动窗口） |
| 平滑链 | ConfidenceFilter(0.4)→MinDuration→Median(5)→Octave→OneEuro(1.0,0.05) | ConfidenceFilter(0.3)→MinDuration→OneEuro(0.5,0.02) |
| 透明度映射 | alpha=min(1,prob/0.9) | alpha=clamp((prob-0.3)/0.4) |
| 声区颜色 | 7种差异色硬切换 | 暖→冷渐变 + 100ms 重叠混合过渡 |

## 详细设计

### 1. CREPE 滑动窗口推理（CrepePitchDetector.java）

**问题**：当前累积2帧（743×2=1486 > 1024）才推理一次，间隔 46ms。acceptFrame 接收 TarsosDSP 完整 buffer（2048样本），大部分是重叠样本。

**方案**：改为滑动窗口模式
- `acceptFrame(float[] newSamples)` 只接收新样本（hop 大小，512@44.1k）
- 内部维护 1024@16k 环形缓冲（滑动窗口）
- 每次追加新样本后立即取最新 1024 样本推理
- 推理频率 = acceptFrame 调用频率 = 512/44100 ≈ 11.6ms

**PitchPipeline 配合修改**：
- `OVERLAP = 1536`（hop = 2048-1536 = 512）
- `process()` 中从 buffer 末尾提取 512 样本传给 detector
  ```java
  int hop = BUFFER_SIZE - OVERLAP;
  float[] newSamples = new float[hop];
  System.arraycopy(buffer, BUFFER_SIZE - hop, newSamples, 0, hop);
  detector.acceptFrame(newSamples);
  ```

**CrepePitchDetector 核心修改**：
- `buffer` 改为环形缓冲（大小 1024，索引循环）
- `acceptFrame`：重采样 → 追加到环形缓冲 → 若已满则取最新 1024 推理
- 移除"累积到 1024 才推理"的阈值判断，改为"缓冲满后每次都推理"
- 初始填充期（缓冲未满）不推理，避免短样本垃圾结果

**线程安全**：保持 volatile latest + 单生产者单消费者模型不变。

### 2. 平滑链减弱（CaptureService.java + MainActivity.java）

**方案**：移除 Median 和 Octave，仅保留轻度 OneEuro

```java
// CaptureService（实时录制）
List<PitchSmoother> chain = Arrays.asList(
    new ConfidenceFilter(0.3f),        // 放宽 0.4→0.3
    new MinDurationFilter(),
    new OneEuroPitchSmoother(0.5, 0.02));  // minCutoff 1.0→0.5, beta 0.05→0.02

// MainActivity（文件导入）
List<PitchSmoother> chain = Arrays.asList(
    confidenceFilter,                   // 已通过 settings 配置
    new MinDurationFilter(),
    new OneEuroPitchSmoother(0.5, 0.02));
```

**OneEuro 参数说明**：
- `minCutoff=0.5`：降低最小截止频率，减少低速时的平滑（保留更多细节）
- `beta=0.02`：降低速度系数，减少高速时的平滑（保留快速音高变化）

**AppSettings 更新**：
- `DEFAULT_ONE_EURO_MIN_CUTOFF`: 0.8 → 0.5
- `DEFAULT_ONE_EURO_BETA`: 0.03 → 0.02
- `DEFAULT_CREPE_CONFIDENCE_THRESHOLD`: 0.4 → 0.3

### 3. 透明度增强对比度（PianoRollView.drawCurve）

**当前**：`alpha = min(1f, prob / 0.9f)`
- prob=0.3 → alpha=0.33（仍可见）
- prob=0.9 → alpha=1.0（不透明）

**改为**：`alpha = clamp((prob - 0.3f) / 0.4f, 0, 1)`
- prob<0.3 → alpha=0（完全透明，不显示）
- prob=0.5 → alpha=0.5（半透明）
- prob≥0.7 → alpha=1.0（不透明）

低置信度完全透明，高置信度完全不透明，中间段线性渐变，对比度增强。

### 4. 声区颜色相近化（Register.java）

**当前**（7种差异色）：
- NONE: 0xFF4DD0E1 (青)
- CHEST: 0xFFE57373 (红)
- WEAK_MIX: 0xFFBA68C8 (紫)
- STRONG_MIX: 0xFFFF8A65 (橙)
- FALSETTO: 0xFF5C9CE6 (蓝)
- HEAD: 0xFF26C6DA (青)
- WHISTLE: 0xFFF06292 (粉)

**改为**（按音高从低到高，暖→冷渐变）：
- NONE: 0xFFB0BEC5 (中性灰，不参与渐变)
- CHEST: 0xFFE57373 (暖红)
- WEAK_MIX: 0xFFFF8A65 (橙)
- STRONG_MIX: 0xFFFFB74D (橙黄)
- FALSETTO: 0xFFFFD54F (黄)
- HEAD: 0xFF4DD0E1 (青)
- WHISTLE: 0xFF5C9CE6 (蓝)

相邻声区颜色差异小，过渡自然。

### 5. 声区颜色重叠混合过渡（PianoRollView.drawCurve）

**当前**：声区切换时断开 Path 重画，颜色硬切换。

**改为**：切换点前后各 50ms（共 100ms）内，按时间比例混合两种颜色。

**实现**：
- 遍历事件时，检测声区切换点
- 切换点前 50ms：颜色从旧色渐变到 50/50 混合
- 切换点后 50ms：颜色从 50/50 混合渐变到新色
- 混合方式：RGB 加权平均 `mixColor = oldColor*(1-ratio) + newColor*ratio`
- 超出 100ms 窗口：用纯声区色

**绘制策略**：
- 不再在声区切换时断开 Path 重画
- 改为按事件逐点绘制小线段（每段独立颜色）
- 性能考量：100ms 内约 8-9 个事件（11.6ms/事件），逐段绘制可接受

## 涉及文件

| 文件 | 修改内容 |
|------|----------|
| `app/src/main/java/com/echovale/dsp/CrepePitchDetector.java` | 滑动窗口环形缓冲，每次推理 |
| `core-dsp/src/main/java/com/echovale/dsp/pipeline/PitchPipeline.java` | OVERLAP=1536，只传 hop 新样本 |
| `app/src/main/java/com/echovale/service/CaptureService.java` | 平滑链减弱 |
| `app/src/main/java/com/echovale/MainActivity.java` | 文件导入平滑链减弱 |
| `app/src/main/java/com/echovale/settings/AppSettings.java` | 默认值更新 |
| `core-dsp/src/main/java/com/echovale/dsp/register/Register.java` | 颜色改为暖→冷渐变 |
| `app/src/main/java/com/echovale/ui/PianoRollView.java` | 透明度公式 + 声区颜色混合过渡 |

## 测试策略（TDD）

1. **CrepePitchDetector 滑动窗口**：单元测试验证环形缓冲逻辑、滑动推理触发
2. **声区颜色混合**：单元测试验证 mixColor 函数的 RGB 加权平均
3. **透明度映射**：单元测试验证 alpha 公式的边界值
4. **Register 颜色**：单元测试验证相邻声区颜色差异在阈值内

## 风险与权衡

| 风险 | 缓解 |
|------|------|
| hop=512 CPU 负载增加（~86fps 推理） | CREPE tiny 推理 ~1-2ms，占 ~17% CPU，可接受；实测验证 |
| 移除 Median 可能出现少量跳变 | OneEuro beta=0.02 保留轻度抗噪；MinDurationFilter 仍过滤短段 |
| 逐段绘制性能（不再用长 Path） | 100ms 窗口内仅 ~9 段，全局段数受屏幕宽度限制，影响小 |
| 滑动窗口初始填充期无输出 | 首次 1024@16k 需 11.6ms×11≈128ms 填充，用户无感知 |
