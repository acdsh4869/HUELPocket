# 随机提示音「两声一组」微休息（task-06）

本轮是**功能改造**，不是 UI 美化。动到了媒体时间轴模型、持久化键、文案、单元测试。

## 结论

`RandomPrompts.offsets()` 从「单个时间点」改成「成对展开」，`PromptTimeline` **一行没动**就表达出了
10 秒微休息。音源本轮固定为「低音单铃 → 清亮 Chime」，不给用户选 —— 设置页反而比改之前更短
（10 行 RadioButton 变成 1 行说明 + 2 个试听按钮）。

单测 **275 个全过**（273 → 275，净 +2）。模拟器实测：`offsets=[60, 70, 130, 140]`，
第一声起点 wall≈60.2s、第二声起点 wall≈70.3s，**间隔 10.1 秒**，两个不同素材各自命中。

## 需求定义

| 项 | 定义 |
|---|---|
| 一组 | 两声：第一声低沉（提示歇一下）→ 第二声清亮（提示继续） |
| 组内间隔 | 固定 10 秒（`MICRO_BREAK_SECONDS`） |
| 组间间隔 | 沿用原有的随机区间 3–8 分钟（可调 1–240） |
| 音源 | 本轮固定，不给用户选 |
| 语义 | 两声都只是「歇一下 / 继续」的提示，**不进入真正的休息段**，专注计时不停 |

## 改动文件

| 文件 | 改动 |
|---|---|
| `focus/RandomPrompts.kt` | `offsets()` 成对展开；新增 `MICRO_BREAK_SECONDS`、`FIXED_FIRST_SOUND`/`FIXED_SECOND_SOUND`；`RandomPromptConfig` + `PromptPlan` 各加 `soundIdSecond` |
| `focus/PromptEngine.kt` | `beginSession()` 与 `restore()` **两处**都读两个音源、拼 `clipDurations` |
| `focus/FocusMediaService.kt` | 新增 `EXTRA_RES_ID_SECOND`；`buildMediaSources` 回调参数改为提示音序号（`i / 2`）；通知文案「响一声」→「响两声」 |
| `data/prefs/FocusPrefsStore.kt` | 新增 `KEY_RP_SOUND_2`，读写双音源 |
| `focus/StandaloneUi.kt` | `soundLabel` 变 `"低音单铃 → 清亮 Chime"` |
| `focus/PromptCopy.kt` | 原理与使用说明按双声重写 |
| `ui/focus/PromptStandaloneScreen.kt` | 删 RadioButton 区块，改只读说明 + 两个试听按钮 |
| `ui/focus/FocusScreen.kt` | 跟随番茄钟的说明补「每次响两声，间隔 10 秒」 |
| `focus/PromptTimeline.kt` | 只改注释（说明 offsets 是展开后的、音源按奇偶取） |
| `docs/design/随机提示音.md` | §一/§三/§5.2/§八 同步 |
| 测试 | `RandomPromptsTest` 两条重写 + 两条新增；`StandaloneUiTest` 一条改断言 |

## 实现要点

### 1. `offsets()` 成对展开

```kotlin
val rnd = Random(seed)
val out = ArrayList<Int>()
var cursor = 0
while (true) {
    val gap = if (hi == lo) lo else lo + rnd.nextInt(hi - lo + 1)
    val first = cursor + gap
    val second = first + microBreakSeconds
    // 第二声连同它自己的音长必须落在专注段结束之前，否则这一组不要
    if (second + promptSeconds > focusSeconds) break
    out += first
    out += second
    cursor = second
}
return out
```

**关键决策：间隔度量基准是「上一组第二声 → 这一组第一声」**，不是「第一声 → 第一声」。
否则 10 秒微休息会吃掉一部分，用户感知的组间隔会比设置值短 10 秒。

**另一个改动：`lastAllowed` 前置判断删掉了**。旧实现 `if (lastAllowed <= 0) return emptyList()`
是必须的（否则会算出负数起点），新实现里第一组的 `second + promptSeconds > focusSeconds` 天然覆盖了这种情况，
保留反而多一处重复判断。

### 2. `PromptTimeline` 一行不动

时间轴条目结构本来就是「静音 → 提示音 → 静音 → 提示音 → …」，
10 秒微休息正好对应「提示音 → 静音（10s−上一条音长）→ 提示音」，模型天然支持。
实测验证：

| wall | `currentPosition` | 说明 |
|---|---|---|
| 59699ms | 59571 | 首段静音（60s）快走完 |
| 60207ms | 0 | 切条目 → **第一声 low_ding** |
| 61228ms | 142 | 切条目 → **10 秒微休息静音** |
| 70279ms | 9194 | 微休息末尾（约 9.26s） |
| 70786ms | 119 | 切条目 → **第二声 chime** |

### 3. 三个最易漏的点（施工单标红，逐个核对过）

**a. 两处 Intent 组装。** `beginSession()` 和 `restore()` 都要传 `EXTRA_RES_ID_SECOND`。
只改一处的结果：进程被杀后恢复，静默退化成「全程只响第一声」——而且不报错，最难查。

为此 `PromptPlan` 也加了 `soundIdSecond` 字段：`restore()` 只读 `PromptPlan`、不读 config，
少这个字段同样会退化。

**b. `buildMediaSources` 的 `i / 2`。** 回调参数必须是**提示音序号**（0 起）而非时间轴条目序号：

```kotlin
for (i in 0 until tl.itemCount) {
    if (i % 2 == 0) { … 静音 … } else { sources += clipFactory(i / 2) }
}
```

用 `i` 会得到「条目 1 → 第二声、条目 3 → 第二声…」，全组都响第二声。

**c. 第二声缺失不兜底成第一声。** `FocusMediaService` 的参数校验从
`resId <= 0` 变成 `resId <= 0 || resIdSecond <= 0`。兜底成第一声会把配置错误藏成「静默的单声」，
不如直接 `reportFailure("启动参数不完整")`。

### 4. 音源固定，但保留五款素材

`FocusPromptSound` 五款一个没删，`DEFAULT` 仍是 `DING_DONG`（这个默认值现在只用于
`preview()` 的兜底参数，不再是配置默认）。配置默认改成 `LOW_DING` + `CHIME`。

`RandomPrompts.FIXED_FIRST_SOUND` / `FIXED_SECOND_SOUND` 两个常量集中一处，
UI 和 config 默认值都从这里取 —— 后期放开选择时只改这两行 + 恢复 UI。

## 施工单与实际代码的偏差

**没有偏差。** 施工单 997 行里引用的行号、字段名、函数签名逐一核对过，全部准确。
这是四轮任务里第一份完全对得上代码的施工单。

## §验收（实测）

| # | 项 | 结果 |
|---|---|---|
| 1 | `offsets()` 返回偶数个元素 | ✅ `[60, 70, 130, 140]` |
| 2 | 组内间隔恰为 10 秒 | ✅ `70-60=10`、`140-130=10` |
| 3 | 组间间隔落在 min..max | ✅ `130-70=60`（配置 1–1 分钟） |
| 4 | 两声用不同素材 | ✅ `low_ding/744ms` → `chime/366ms` |
| 5 | 实测两声响间隔 ≈10 秒 | ✅ 60.2s → 70.3s = **10.1 秒** |
| 6 | 最后一声不越过专注结束 | ✅ 单测 `最后一声连同音长不越过专注结束` |
| 7 | 恢复后仍是双声 | ✅ 两处 Intent + `PromptPlan.soundIdSecond` 都改了 |
| 8 | 设置页不再有逐声选择 | ✅ uiautomator 0 个 RadioButton |
| 9 | 试听能分别听到两声 | ✅ 「试听第一声」/「试听第二声」两个按钮 |
| 10 | 休息段仍绝不响 | ✅ `PromptEngine.kt:212` 分支未动 |
| 11 | 单测全过 | ✅ 275/275 |

## 已知遗留

1. **`consumeDue` 的兜底补响只补一条**。一组两声都过期时，闹钟兜底只响一声（最近那条）。
   这是有意保留的：兜底本就是「补一次」，补一串会变成骚扰。
2. **微休息期间用户感受不到「正在歇」**。10 秒里没有 UI 提示（施工单也没要求）。
   如果将来想让用户知道，需要在 `PromptMiniBar` 加一个 10 秒的短暂状态。
3. **`MICRO_BREAK_SECONDS` 不可配置**。固定 10 秒，和施工单一致。
4. **`FocusPromptSound.DEFAULT` 仍是 `DING_DONG`**，与配置默认值（`LOW_DING`）不一致。
   这是有意为之：`DEFAULT` 只服务 `preview()` 的兜底参数，改它会影响「试听时没指定音源」的语义。

## 环境坑

| 症状 | 原因 | 处置 |
|---|---|---|
| `logcat` 里 `positionMs` 一直 0 | `onIsPlayingChanged`/`onPlaybackStateChanged` 只在**状态变化**时打日志，不会周期性输出 | 临时加 500ms 轮询诊断日志，实测完**立刻删除**并重新构建验证 |
| `uiautomator dump` 偶发拉不到文件 | dump 与 pull 之间没有同步 | 分成两条命令、中间加 `sleep` |
| 重装后输入框回到默认值 | `remember` 状态随进程重启丢失 | 每次实测前重新填一遍时长/间隔 |

其余同前几轮：JDK 21、`keystore.properties` 用完即删、中文 `adb shell input text` 会 NPE。
