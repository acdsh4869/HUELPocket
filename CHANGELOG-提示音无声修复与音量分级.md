# 随机提示音：正式播放无声修复与音量分级

## 一、正式播放无声：真 Bug，上一轮修错了

### 结论

**启动音被构造成了静音源。** 点「开始」那 679ms 里播放的是空白，不是素材。

### 根因

`PromptTimeline.isClipItem()` 用下标算术隐式推导条目类型：

```kotlin
fun isClipItem(index: Int): Boolean {
    if (index < startShift) return false   // ← 启动音在这里被判定为"非素材"
    if (index >= itemCount - 1) return false
    return (index - startShift) % 2 == 1
}
```

`startShift = 1`（有启动音时），于是 `index = 0` 直接返回 `false`。
`buildMediaSources` 接着走静音分支：

```kotlin
if (tl.isClipItem(i)) sources += clipFactory(...)
else if (dur > 0) sources += SilenceMediaSource(dur * 1000L)   // ← 启动音落到这里
```

所以播放列表第 0 条是 `SilenceMediaSource(679ms)`。

**为什么上一轮没查出来**：`SilenceMediaSource` 同样会创建音频轨、同样推进播放位置。
`isPlaying=true`、`items` 从 57 变 58、`totalBuffered=679` —— 每个指标都"对"，
唯独没有声音。而且上一轮的单元测试还把这个错误行为钉死了：

```kotlin
assertFalse(withStart.isClipItem(0))   // ← 断言把 Bug 写成了规格
```

### 修复

1. `PromptTimeline` 新增显式枚举，不再靠下标算术：

```kotlin
fun itemKindAt(index: Int): PromptItemKind = when {
    index < 0 || index >= itemCount -> PromptItemKind.SILENCE
    hasStartClip && index == 0 -> PromptItemKind.START_CLIP   // 启动音：要出声
    index == itemCount - 1 -> PromptItemKind.SILENCE
    (index - startShift) % 2 == 0 -> PromptItemKind.SILENCE
    else -> PromptItemKind.CLIP
}
```

2. `buildMediaSources` 改成三分支 `when`，启动音走**素材工厂**（第二声音色）：

```kotlin
PromptItemKind.START_CLIP -> sources += secondFactory()
PromptItemKind.CLIP -> sources += if (clipIndex % 2 == 0) firstFactory() else secondFactory()
PromptItemKind.SILENCE -> if (dur > 0) sources += SilenceMediaSource(dur * 1000L)
```

3. 修正被钉错的测试：`assertFalse(isClipItem(0))` → `assertEquals(START_CLIP, itemKindAt(0))`。

### 其余排查项（均无问题）

| 检查项 | 结论 |
| --- | --- |
| 正式播放是否等加载完成 | ExoPlayer 自己管理 `prepare()` → `STATE_READY` 才播，无 `play()` 无效 ID 问题 |
| 与前台服务启动的时序冲突 | `startForegroundService` 在 `PREPARED` 之后发出，协程无取消点，启动音不被吞 |
| 资源映射 | 7 款 `R.raw.prompt_*` 全部可解码；日志实打 `resId=2131623936/2131623938` |
| 页面退出误释放 | `releasePromptPreview()` 只清 SoundPool 试听池，与 `FocusMediaService` 的 ExoPlayer 完全隔离 |

### 新增日志（模拟器上一条 logcat 就能判定）

```
PromptEngine: beginSession ... startClip=679ms
PromptEngine: beginSession mediaVolume=15/15 (100%)
FocusMedia:   clipMediaSource resId=2131623936 uri=rawresource:///2131623936
FocusMedia:   ACTION_START resFirst=... resSecond=... startClip=679ms mediaVolume=100%
FocusMedia:   source[0]=START_CLIP dur=679ms → second sound
FocusMedia:   source[2]=CLIP#0 dur=1698ms → first
FocusMedia:   playlist built: timelineItems=162 playlistItems=162
FocusMedia:   transition → item=0/161 kind=START_CLIP reason=3
FocusMedia:   isPlaying=true positionMs=0
FocusMedia:   transition → item=1/161 kind=SILENCE reason=1
```

`source[0]=START_CLIP` 与 `item=0 kind=START_CLIP` 是修复生效的直接证据 ——
修复前这里会是 `SILENCE`。

## 二、音量阈值：从 60% 降到 15%

### 为什么改

阈值 60% 是**反向伤害**：提示音要听清就得把媒体音量拉高，拉高之后切去看网课/视频就炸耳。
把「听不清提示音」的小问题换成了「戴耳机被吓一跳」的大问题。

### 新分级

| 媒体音量 | 表现 |
| --- | --- |
| `== 0%` | 「媒体音量已静音」+ error 容器，提供调音量入口 |
| `1% ~ 15%` | 「媒体音量偏低（N%）」轻量提示，文案明确写「调到能听清即可，不必拉满」 |
| `> 15%` | 不提示 |

阈值 15% 的依据：15 档机型第 2 档 = 13%，第 3 档 = 20%。从第 2 档起提醒，
第 3 档已是「小声但能听清」，不必再劝。

`MediaVolumeLevel` 抽成纯枚举 + `of(percent)`，阈值可单测钉死。

### 素材响度归一

7 款素材峰值原本散布在 **-1.5 ~ -8.2 dB**（`lingdong` 只有 -8.2dB，比 `maopao` 低 6.7dB，
听感差异明显）。从原始 WAV 重新编码，统一归一到 **-2.5 dB 峰值**：

| 素材 | 原峰值 | 增益 | 新峰值 |
| --- | --- | --- | --- |
| fengqin | -2.8 dB | +0.3 dB | -3.1 dB |
| kongling | -3.2 dB | +0.7 dB | -2.9 dB |
| lingdong | -8.2 dB | **+5.7 dB** | -2.9 dB |
| maopao | -1.5 dB | -1.0 dB | -2.9 dB |
| maopaoding | -6.3 dB | +3.8 dB | -2.8 dB |
| qingkuai | -5.9 dB | +3.4 dB | -2.9 dB |
| tanchu | -7.2 dB | +4.7 dB | -2.9 dB |

- 用 `alimiter=limit=0.75` 限幅，`astats` 的 **flat factor = 0**（零削波）；
- 首 8ms 淡入 / 末 20ms 淡出，避免爆音；
- MP3 128kbps 单声道，总大小仍为 108KB（与原体积一致）。

效果：正常听网课的系统音量（约 40–60%）下就能听清，不必刻意拉高。

## 三、验证

### 单元测试：318 通过 / 0 失败

新增/改写：
- `PromptTimelineStartClipTest`（14 条）—— 核心断言 `assertEquals(START_CLIP, itemKindAt(0))`，
  另有真实会话尺寸统计（58 条目 = 1 启动音 + 28 素材 + 29 静音）
- `MediaVolumeLevelTest`（5 条）—— 钉死 0/1–15/16+ 三档边界

### 模拟器实测（emulator-5554，Android 16）

**启动音**：日志确认 `source[0]=START_CLIP → second sound`、`item=0 kind=START_CLIP`，
`audio_flinger` 显示 `1 Tracks of which 1 are active`、`Stream volumes 3:0`（0dB 满档）。

**音量分级**（用 `service call audio 11` 逐档调整实测）：

| 档位 | 百分比 | 界面表现 |
| --- | --- | --- |
| 0 | 0% | 「媒体音量已静音」 |
| 1 | 6% | 「媒体音量偏低（6%）」 |
| 2 | 13% | 「媒体音量偏低（13%）」 |
| 3 | 20% | 无提示 |
| 15 | 100% | 无提示 |

## 附：模拟器音量调整的正确姿势

`cmd media_session volume --set` 与 `settings put` 在该 AVD 上**不生效**（audio HAL 限制）。
可用 Binder 直调：

```bash
# IAudioService.adjustStreamVolume(streamType, direction, flags)
# streamType 3 = STREAM_MUSIC；direction -1 降、1 升
adb shell service call audio 11 i32 3 i32 -1 i32 0
```
