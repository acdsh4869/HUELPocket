# 随机提示常驻通知：从说明书改成计时

## 问题

通知栏那张常驻通知原本写的是：

```
随机提示运行中
到点会响两声；暂停或停止会同步停音
```

这是一句**说明书**。用户看过一遍就再也不会读第二遍，之后每次下拉通知栏，
它都占着两行位置却不提供任何当下有用的信息 —— 而「这段已经专注了多久」
是每次下拉都想确认的事，原来必须点进 App 才看得到。

## 改法

### 等待阶段：系统原生走表

```kotlin
setUsesChronometer(true)
setWhen(nowMs - elapsedMs)
```

秒数由 SystemUI 自己按 `when` 推算绘制，通知只发一次。这比每秒 `notify()`
好两处：通知栏不会每秒抖一下，也不白白唤醒进程。

### 微休息阶段：秒级倒数

第一声响起后切标题为「微休息中」，正文 `闭眼休息 · 约 N 秒后继续`，
每秒重发一次让倒数真的在走；第二声响起后自动切回走表。

### 刻意不显示「下一条提示还有多久」

随机提示的间隔是随机的。把倒计时摆到通知栏上，用户就会盯着它等 ——
那正好毁掉「随机打断、别惦记它」的设计意图。等待阶段只给一个
**只会往上走**的已专注时长。

## 四个状态

| 时机 | 标题 | 正文 | 走表 |
| --- | --- | --- | --- |
| 等待 | 随机提示运行中 | 已专注 | ✅ 系统走表 |
| 微休息 | 微休息中 | 闭眼休息 · 约 N 秒后继续 | ✗ 秒级倒数 |
| 暂停 | 随机提示已暂停 | 已专注 04:29 · 计时已停 | ✗ 冻结 |
| 恢复 | 随机提示运行中 | 已专注 | ✅ 从冻结值继续 |

## 关键实现点

### 1. 墙钟基准，不从播放器位置反算

```kotlin
chronoBaseMs = System.currentTimeMillis() - startElapsedMs
```

播放位置会被 seek 校正、会被 0 时长条目换算打偏，而这个基准只随暂停/恢复平移，
永远等于真实专注时长。

### 2. 暂停不计入专注

恢复时把基准往后平移暂停时长：

```kotlin
if (pausedAtMs > 0L) {
    chronoBaseMs += (System.currentTimeMillis() - pausedAtMs).coerceAtLeast(0L)
    pausedAtMs = 0L
}
```

口径与 `focus_sessions` 一致：暂停期间去接水不算专注。

### 3. 微休息窗口的边界用「素材结束」算起点

```kotlin
fun microBreakRemainingMs(elapsedMs: Long): Long? {
    while (i + 1 < offsetsMs.size) {
        val start = offsetsMs[i] + clipDurationsMs[i]   // ← 第一声播完才算微休息开始
        val end = offsetsMs[i + 1]
        if (end > start && elapsedMs >= start && elapsedMs < end) return end - elapsedMs
        i += 2
    }
    return null
}
```

用第一声的**起点**算会让「微休息中」在第一声还在响的时候就出现，
用户会提前闭眼。所以必须加 `clipDurationsMs[i]`。

### 4. 只有微休息需要每秒刷

等待阶段是 SystemUI 自己在走表，不需要任何刷新。微休息期间才
`postDelayed(1000)` 重发通知，窗口结束后靠播放器的 `onMediaItemTransition`
回调切回走表 —— 不在后台空转轮询。

### 5. 倒计时向上取整

```kotlin
val secs = ((microBreakRemainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
```

9400ms 显示「约 10 秒」而不是 9 秒 —— 否则用户会觉得自己被提前了。

## 静默保证

```kotlin
.setSilent(true)
.setOnlyAlertOnce(true)
```

实测 `dumpsys notification`：

```
sound=null  vibrate=null
flags=ONGOING_EVENT|ONLY_ALERT_ONCE|NO_CLEAR|FOREGROUND_SERVICE
groupKey=silent
```

通道是 `CHANNEL_TIMER`（`IMPORTANCE_LOW`、`enableVibration(false)`），
更新内容不响铃、不震动、不弹横幅。

## 验证

**单测 333 通过 / 0 失败**（新增 `PromptNotifContentTest` 6 条 + `MicroBreakWindowTest` 9 条）

**模拟器实测**（间隔临时调 1–2 分钟、微休息 10 秒）：

| 状态 | dumpsys 实测 |
| --- | --- |
| 等待 | title=随机提示运行中, text=已专注, when=1795877655644 |
| 微休息 | title=微休息中, text=闭眼休息 · 约 8 秒后继续 → 2 秒后 约 6 秒后继续 |
| 暂停 | title=随机提示已暂停, text=已专注 04:29 · 计时已停（3 秒后数值不变）|
| 恢复 | 回到 title=随机提示运行中, when 被平移（暂停的 30 秒不计入）|

通知栏截图确认：等待阶段显示 `口袋财大 · 04:07`（系统走表），归入 Silent 分组。

## 附：一个测试写错的地方

`timelineIndexAt(playlistIndexAt(i)) == i` 这个往返断言对**零长静音条目**不成立 ——
它本来就不占播放列表槽位，和后面的素材共用同一个下标。改成只对有独立槽位的条目验证往返。
