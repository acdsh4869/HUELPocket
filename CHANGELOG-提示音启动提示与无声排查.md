# 随机提示音：无声排查与启动提示音

## 排查结论

用户反馈「随机提示音没有声音」。逐项验证后确认：**不是代码 Bug，是媒体音量过低**。

| 检查项 | 结论 | 证据 |
| --- | --- | --- |
| SoundPool 等 load 完成再 play | 正常 | `suspendCancellableCoroutine` 等回调，`obtained != 0` 才播 |
| 7 款素材的资源映射 | 完整 | ffprobe 全部可解析，0.25–1.65s |
| AudioAttributes | 一致 | 试听与正式播放都是 `USAGE_MEDIA` + `CONTENT_TYPE_SONIFICATION` |
| 音量参数 | 满幅 | `PREVIEW_VOLUME = 1.0f` |
| Mutex / DisposableEffect | 未误释放 | `releasePreview()` 只清试听池，与正式服务隔离 |
| 正式播放器 | 真的在播 | `isPlaying=true`、`items=57`、`state=READY` |
| 素材峰值电平 | 正常 | volumedetect 峰值 -2.4 ~ -7.6 dB |
| 音频焦点 | 未被 duck | `dumpsys audio` 显示 `gain: GAIN` |

真正原因：`dumpsys media.audio_flinger` 显示 `Stream volumes in dB: 3:-33`
（STREAM_MUSIC = -33dB ≈ 线性 2.2%），档位仅 5/15。素材峰值叠在 2% 上，
最终输出约 -35 ~ -40 dB，手机扬声器几乎听不见 —— 「空灵」「风琴」这类长音尤其明显。

实测音量映射（15 档）：

| 档位 | 增益 | 线性幅度 |
| --- | --- | --- |
| 0 | -inf | 0 |
| 3 | -40 dB | ~1% |
| 5 | -33 dB | ~2.2% |
| 8 | -21 dB | ~8.9% |
| 11 | -11 dB | ~28% |
| 15 | 0 dB | 100% |

这是**产品缺陷**：App 没告诉用户媒体音量过低，用户只能得到「功能坏了」的结论。

## 修复

### 1. 点「开始」立即响一声

`PromptTimeline` 新增 `startClipMs`：启动音塞在时间轴**最前面**、占满第一段静音的一部分。

- 不占用 `offsetsMs` 的位置，原有提示音的绝对时刻**不发生位移**；
- 构造时校验 `startClipMs <= offsetsMs[0]`，压到第一个提示音就直接抛异常；
- 只在 `owner == STANDALONE && elapsedMs == 0L` 时插入 —— 从磁盘恢复（进程重建/开机）
  不会重放，否则用户会莫名听到一声。

音色取**第二声**（清亮，不像「该休息了」的提示）。实测日志：

```
offsets=[368, 408, 673, ...] first=fengqin/1698ms second=lingdong/679ms startClip=679ms
FocusMedia: state=3 positionMs=0 totalBuffered=679 items=58
```

`items` 从 57 变 58、`totalBuffered` 正好等于启动音时长，确认启动音是播放列表第一条。

### 2. 媒体音量过低时主动提示

新增 `LowMediaVolumeHint`，低于 60%（15 档下约第 9 档）显示：

> 媒体音量仅 33%
> 提示音很轻，这个音量下可能几乎听不见。请按音量键调高「媒体」音量，或点下方试听确认。

用 `VOLUME_CHANGED_ACTION` 广播订阅而不是轮询：按音量键时界面立刻响应。
只关心 `STREAM_MUSIC`，调铃声/通知音量不会让提示跳动。

> `AudioManager.VOLUME_CHANGED_ACTION` 与 `EXTRA_VOLUME_STREAM_TYPE` 在 SDK 里是 @hide 的，
> 编译期拿不到，所以用字面量（值取自 AOSP，多年未变）。

### 3. 排查日志

`beginSession` 与 `preview()` 都会记录媒体音量档位与百分比，低于阈值时打 warn。
下次再遇「没声音」时，一条 logcat 就能分清是代码没播还是音量太小。

## 顺带修掉的一个真 Bug

启动音正好占满第一段静音时（`startClipMs == offsetsMs[0]`），时间轴里会出现一条
**0 时长静音条目**。`buildMediaSources` 会跳过它（`SilenceMediaSource(0)` 只会卡住播放器），
于是**播放列表下标与时间轴下标错位** —— `seekToElapsed` 会把恢复位置算偏，
表现为「恢复后提示音提前或推迟响」。

新增 `PromptTimeline.playlistIndexAt()` 做换算，`seekToElapsed` 改用它。

## 验证

- 单测：**311 通过 / 0 失败**（新增 `PromptTimelineStartClipTest` 13 条）。
- 模拟器实测：
  - 试听：`1 Tracks of which 1 are active`，出声；
  - 点开始：`items=58`、`totalBuffered=679`、`startClip=679ms`，启动音在播放列表首位；
  - 音量提示：15/15 不显示 → 降到 4/15 立刻显示「媒体音量仅 26%」→ 调回 15/15 消失。
- 真机（vivo PD2307）本轮未在线，实测走模拟器。

## 文案

`PROMPT_USAGE_TEXT` 第 2 步改为「点「开始」后先有一声启动提示，确认会话已启动；
之后按随机间隔两声一组：第一声闭眼放松，微休息结束后第二声再继续当前任务。」
