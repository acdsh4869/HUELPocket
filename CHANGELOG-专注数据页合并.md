# CHANGELOG — 专注数据页合并

施工单：`D:\dshwork\专注数据页合并-提示词.md`（841 行）
基线：`fe69484`（feat(typography): 全局替换 HarmonyOS Sans + 五级字号层级）
完成日期：2025-11-27

---

## 1. 一句话结论

把并存的「学习统计」（`FocusStatsScreen`）与「专注数据」（`FocusBoardScreen`）两个页面合并成一个
「专注数据」页，删掉 274 行重复实现、一份私有图例、一条重复路由；新页面改成整页 `LazyColumn`，
补上 KPI 2×2、点热力格看当天明细、时段分布、科目 Top 12、可筛选明细列表。

两页此前共用 `FocusStatsViewModel.records`、`FocusStats.summarize()`、`FocusHeatmap(...)`、
`FocusStats.byTag()`，只是各写了一遍排版，还各带一份**色阶不同**的 `HeatmapLegend`。
并存意味着每次口径调整都要改两处，迟早漂移出对不上的数字。

---

## 2. 文件改动清单

| 文件 | 动作 | 说明 |
|---|---|---|
| `app/src/main/java/com/huelpocket/app/ui/focus/FocusStatsScreen.kt` | **删除** | 274 行，旧的「学习统计」页 |
| `app/src/main/java/com/huelpocket/app/ui/focus/FocusBoardScreen.kt` | **重写** | 353 → 约 470 行，整页 `LazyColumn` |
| `app/src/main/java/com/huelpocket/app/ui/focus/DayDetailSheet.kt` | **新增** | 当天明细抽屉 |
| `app/src/main/java/com/huelpocket/app/ui/focus/FocusBoardFormat.kt` | **新增** | `internal fun clockOf(epochMs)` |
| `app/src/main/java/com/huelpocket/app/domain/FocusStats.kt` | 追加 | `activeDays` / `activeDailyAverage` / `recordsOnDay` |
| `app/src/main/java/com/huelpocket/app/domain/StudyBoard.kt` | 追加 | 顶层 `enum class RecordKind` + `StudyBoard.recordKind()` |
| `app/src/main/java/com/huelpocket/app/ui/nav/AppNav.kt` | 修改 | 删 `ROUTE_FOCUS_STATS`，`ROUTE_STUDY_BOARD` → `ROUTE_FOCUS_BOARD` |
| `app/src/main/java/com/huelpocket/app/ui/focus/FocusScreen.kt` | 修改 | Insights 图标 `contentDescription` 改「专注数据」 |
| `app/src/test/java/com/huelpocket/app/domain/FocusStatsTest.kt` | 追加 | 3 个用例 |
| `app/src/test/java/com/huelpocket/app/domain/StudyBoardTest.kt` | 追加 | 2 个用例 |

**没有动**：`PromptEngine` / `PomodoroEngine` / `FocusRepository` / `AppDatabase` / `Heatmap.kt` /
`glass-ui` / `AppDatabase.version`（仍为 11）/ `app/schemas/`（仍只有 `11.json`）。

---

## 3. 施工单与实际的差异

### 3.1 `RecordKind` 的作用域自相矛盾（施工单内部矛盾）

施工单 §5.3 把枚举定义成**顶层**：

```kotlin
enum class RecordKind(val label: String) {
    POMODORO("番茄钟"),
    PROMPT("随机提示音"),
}
```

但 §5.8 的代码写 `StudyBoard.RecordKind.POMODORO`，§8.2 的测试也写
`StudyBoard.RecordKind.PROMPT` —— 那是把它当成 `StudyBoard` 的嵌套成员。

**处理**：按 §5.3 的顶层定义实现，把 §5.8 / §8.2 里的 `StudyBoard.RecordKind` 改成 `RecordKind`。
理由：§5.3 是定义处，§5.8/§8.2 是使用处；改使用处比改定义处风险小，且顶层枚举让
`import com.huelpocket.app.domain.RecordKind` 更短。若后续想改成嵌套，两处使用点都要跟着改。

### 3.2 行号漂移

施工单行号基于 `a694343` 加三轮改动。实际仓库（`fe69484`）行号有偏移，已按实际代码处理，
未强行对齐施工单数字。关键锚点仍然有效：

- `Heatmap.kt:151` 的 public `HeatmapLegend` —— 实际就是 151 行，未漂移。
- `FocusBoardScreen.kt` 的私有 `HeatmapLegend` 在 164 行（施工单写 151 附近）。
- `AppNav.kt` 的 `ROUTE_FOCUS_STATS` 在 251 行（施工单一致）。

### 3.3 施工单未提及的两个新文件

§5.9 明确要求 `clockOf` 提到 `FocusBoardFormat.kt`，但施工单的"文件清单"章节（§12）只列了
`DayDetailSheet.kt` 一个新增文件。实际新增 2 个（`DayDetailSheet.kt` + `FocusBoardFormat.kt`）。

---

## 4. 实现要点

### 4.1 `FocusStats` 三个新纯函数

```kotlin
fun activeDays(secondsByDay: Map<LocalDate, Int>): Int =
    secondsByDay.count { it.value > 0 }

fun activeDailyAverage(totalSeconds: Int, activeDays: Int): Int =
    if (activeDays <= 0 || totalSeconds <= 0) 0 else totalSeconds / activeDays

fun recordsOnDay(records: List<FocusRecord>, day: LocalDate, zone: ZoneId = zone()): List<FocusRecord> =
    focusRecords(records)
        .filter { dayKey(it.startedAt, zone) == day }
        .sortedBy { it.startedAt }
```

- **`activeDays` 只数 `value > 0` 的天**：`secondsByDay` 里可能出现 key 存在但值为 0 的条目
  （`FocusStats.secondsByDay` 的写法允许），这种不算活跃。
- **`activeDailyAverage` 分母是活跃天数，不是日历天数**：断更一周回来的人，若除以日历天数，
  日均会被稀释到极低，看着像"我这学期啥也没干"，直接劝退。分母为 0 返回 0（UI 显示 `—`），
  不抛异常 —— 新用户第一次进来就是空数据。
- **`recordsOnDay` 走 `focusRecords()` 先过滤**：休息段（`SHORT_BREAK` / `LONG_BREAK`）不进明细。

### 4.2 `StudyBoard.recordKind` 不 import `PromptEngine`

```kotlin
fun recordKind(record: FocusRecord, promptContextRef: String): RecordKind =
    if (promptContextRef.isNotBlank() && record.contextRef == promptContextRef) {
        RecordKind.PROMPT
    } else {
        RecordKind.POMODORO
    }
```

`domain` 包不能 import `com.huelpocket.app.focus.*`（会形成反向依赖），所以常量值由 UI 层
（`FocusBoardScreen` / `DayDetailSheet`）传 `PromptEngine.CONTEXT_REF_PROMPT` 进来。
`promptContextRef.isNotBlank()` 的守卫是为了：万一有人传了空串，不能让所有 `contextRef=""` 的
番茄钟记录全被误判成提示音。

### 4.3 `today` 用 `FocusStats.dayKey()` 而不是 `LocalDate.now()`

旧 `FocusBoardScreen` 用的是 `LocalDate.now()`，而统计口径是**凌晨 4 点**分界
（`FocusStats.DAY_START_HOUR = 4`）。结果凌晨 0–4 点之间，热力图的"今天"格子和 KPI 的"今天"
会指向不同的一天。新版统一用：

```kotlin
val today = remember { FocusStats.dayKey(System.currentTimeMillis()) }
```

### 4.4 KPI 四项 2×2 而非一行四个

360dp 屏宽 − 32dp 页面内边距 − 32dp 卡片内边距 = 296dp，一行四个则每列 74dp，
「128 个」在 17sp 下会截断。2×2 每列 148dp，安全。

四项：`累计专注` / `本周专注` / `连续天数` / `累计番茄`。
旧的「今天 / 本月 / 本年」降级成明细列表的筛选器。

### 4.5 「连续天数」为 0 时显示 `—`

```kotlin
KpiCell("连续天数", if (streak <= 0) "—" else "$streak 天", Modifier.weight(1f))
```

写「0 天」看着像被批评。空数据时脚注也换成引导语：
「还没有专注记录，从首页的专注卡开始一段吧」。

### 4.6 只保留一份 `HeatmapLegend`

删掉 `FocusBoardScreen.kt` 里的私有版（`cell = 10.dp` 固定尺寸，且用裸 `intensity(tier)`），
改用 `Heatmap.kt:151` 的 public 版 —— 它按 `labelSmall` 字号算格子大小（跟随字号层级），
且叠了 `+0.2f` 让最浅一档在深色背景上也看得见。

### 4.7 `Bar` 的 `0.02f` 下限

```kotlin
.fillMaxWidth(ratio.coerceIn(0.02f, 1f))
```

学了一点点也要能看见。去掉下限会让 1 分钟的记录在 10 小时的科目排名里完全消失。

### 4.8 类型标签规则

| 记录 | 标签 |
|---|---|
| `contextRef == "prompt_standalone"` | 随机提示音 |
| 番茄钟 + `completed = true` | 番茄钟 |
| 番茄钟 + `completed = false` | 番茄钟 · 中断 |

**随机提示音永远不标「中断」**，即使 `completed = false`。随机提示音本来就不是番茄，
标「中断」会让用户以为自己搞砸了。这条规则与 `TodayTimelineCard.kt:205-223` 一致。

### 4.9 `remember` 必须在 `LazyColumn` 外面

`LazyColumn` 的 content 参数是 `LazyListScope.() -> Unit`，**不是** `@Composable` 作用域，
里面调 `remember` 编译不过。所以 `rows` / `visible` 两个派生列表在 `LazyColumn` 之前算好：

```kotlin
val rows = remember(records, filterIndex, today, now) { filteredRecords(...) }
val visible = remember(rows, visibleCount) { rows.take(visibleCount) }
```

### 4.10 分页：默认 100 条，点一次 +100

`PAGE_SIZE = 100`。底部按钮文案带剩余条数：「显示更多（还有 50 条）」。
没改成固定条数 —— 用户明确要能看到全部历史（施工单 §10.14）。

---

## 5. 验收结果（施工单 §9 全 22 项）

| # | 项目 | 结果 |
|---|---|---|
| 1 | `grep FocusStatsScreen` 0 命中 | ✅ 0 |
| 2 | `grep ROUTE_FOCUS_STATS` 0 命中 | ✅ 0 |
| 3 | `grep "private fun HeatmapLegend"` 0 命中 | ✅ 0 |
| 4 | `grep verticalScroll` in FocusBoardScreen 0 命中 | ✅ 0 |
| 5 | `AppDatabase.version` = 11，无 `12.json` | ✅ 11 / 仅 `11.json` |
| 6 | `assembleDebug` BUILD SUCCESSFUL | ✅ |
| 7 | `testDebugUnitTest` 全部通过 | ✅ **273 tests, 0 failures, 0 errors**（原 268 + 新增 5） |
| 8 | 首页「学情热力图」卡片 → 专注数据页 | ✅ 截图 m02 |
| 9 | 番茄钟页 Insights → 同一页面，数字一致 | ✅ 截图 m13，与 m02 完全相同 |
| 10 | KPI 四项 2×2；空数据「连续天数」显示 `—` | ✅ 截图 m22 |
| 11 | 脚注「活跃日均 X · 共 N 天有记录」 | ✅ 截图 m02 / m22 |
| 12 | 热力图近 3 个月 / 近 1 年切换，切换后点格子仍能弹抽屉 | ✅ 截图 m08 / m09 |
| 13 | 点格子 → 抽屉显示日期+星期、「共 N 段 · X 分钟」、逐条明细 | ✅ 截图 m06（6 段 · 31 分钟） |
| 14 | 点无记录格子 → 「这天没有专注记录」，不崩 | ✅ 截图 m05 / m23 |
| 15 | 时段分布三条按比例 + 「你最常在晚上专注」 | ✅ 截图 m02 |
| 16 | 科目排行最多 12 行 + 「还有 N 个科目」 | ✅ 代码 `take(12)` + `restCount`；实测 2 个科目无剩余行 |
| 17 | 明细默认 100 条，底部「显示更多（还有 N 条）」，点一次 +100 | ✅ 截图 m24（150 条 → 显示 100 + 「还有 50 条」），点击后 150 条全显示、按钮消失 |
| 18 | 提示音标「随机提示音」不带中断；被打断番茄标「番茄钟 · 中断」 | ✅ 截图 m03 |
| 19 | 筛选器切「今天」只剩今天，切「全部」恢复 | ✅ 截图 m04 |
| 20 | 滚到底部最后一条不被 Dock 遮挡 | ✅ 截图 m14 |
| 21 | 深色模式下热力格/图例/进度条跟主题，无纯白/纯黑块 | ✅ 截图 m02（深色）与 m21（浅色灰阶） |
| 22 | 冷启动后第一次进页面不闪退、不白屏 | ✅ 多次 `am force-stop` + 冷启动，无异常 |

**测试数据说明**：验收期间为测 §9.17 插入过 150 条 `分页测试` 记录，测完已删除，
数据库恢复到原始 7 条 / 2171 秒 / 2 条 completed / 1 天有记录。

---

## 6. 验收中发现的一个既有缺陷（未修，记录在案）

### 热力图切换周数后，横向滚动位置不重置

**现象**：在「近 3 个月」视图下（13 周，滚动到最右），切到「近 1 年」（53 周）后，
视图仍停在旧的滚动偏移处 —— 显示的是 **12 月 / 1 月 / 2 月 / 3 月**（约第 40 周），
而不是最近的 9–11 月。用户会以为数据错了。

**根因**：`Heatmap.kt:57` 的

```kotlin
val listState = rememberLazyListState(
    initialFirstVisibleItemIndex = (grid.size - 5).coerceAtLeast(0),
)
```

`rememberLazyListState` 没有以 `weeks` 为 key，`grid` 变化时 state 被复用，
`initialFirstVisibleItemIndex` 只在首次组合时生效。

**为什么没修**：`Heatmap.kt` 本轮未改动（`git status` 干净），旧版 `FocusBoardScreen`
同样传 `weeks`、同样有这个行为 —— 这是**既有缺陷**，不是本次合并引入的。
施工单 §10 未授权改 `Heatmap.kt`，且 §9.12 的验收条件是"能切换、切换后点格子仍能弹抽屉"，
这两条都满足。

**建议修法**（留给后续任务）：

```kotlin
val listState = rememberLazyListState(
    initialFirstVisibleItemIndex = (grid.size - 5).coerceAtLeast(0),
)
LaunchedEffect(weeks) {
    listState.scrollToItem((grid.size - 5).coerceAtLeast(0))
}
```

或直接 `val listState = key(weeks) { rememberLazyListState(...) }`。

---

## 7. 施工单禁止事项核对（§10 全 14 条）

| # | 禁止项 | 结果 |
|---|---|---|
| 1 | 新建 Room 表 / 加字段 / 改 version / 加迁移 | ✅ 未动 `AppDatabase`，`git diff app/schemas/` 为空 |
| 2 | `LazyColumn` 里嵌套 `verticalScroll` 或另一个纵向 `LazyColumn` | ✅ `grep verticalScroll` = 0 |
| 3 | 保留 `FocusStatsScreen.kt`（含空壳转发） | ✅ 文件已删除，`grep` = 0 |
| 4 | 保留两份 `HeatmapLegend` / 去掉 `+0.2f` | ✅ 仅剩 public 版，`+0.2f` 未动 |
| 5 | 把 `CONTEXT_REF_PROMPT` 字符串值复制到 `domain` | ✅ `grep prompt_standalone` in domain = 0 |
| 6 | `domain` 包 import `com.huelpocket.app.focus.*` | ✅ 0 |
| 7 | 改 `FocusHeatmap.streak()` 语义 | ✅ 未动 |
| 8 | 「活跃日均」改成除以日历天数 | ✅ 除以 `activeDays` |
| 9 | 硬编码颜色 | ✅ `grep "Color(0x"` 三个新/改文件 = 0 |
| 10 | 硬编码字号/字重覆盖 typography | ✅ 无 `fontSize = ..sp`；`FontWeight.SemiBold` 用在 `headlineSmall` 是施工单 §5.4 原文要求（`AppTypography` 已把 Medium 字形绑到 SemiBold） |
| 11 | 改 `FocusRepository.DEFAULT_TAGS` | ✅ 未动 |
| 12 | 改 `PromptEngine` / `PomodoroEngine` / `FocusRepository` | ✅ `git diff` 这三个目录为空 |
| 13 | 提交 `keystore.properties` 等 | ✅ 构建后已删除 |
| 14 | 把「显示更多」改成固定条数 | ✅ 保留，`PAGE_SIZE = 100` 增量累加 |

---

## 8. 施工单 §11 环境坑（复用前几轮）

1. **JDK 21 必需**。`JAVA_HOME=D:/dev/jdk21`。Gradle 8.9 不支持 JDK 25。
2. **`release 构建缺少签名` 陷阱**：`app/build.gradle.kts:78` 在**配置阶段**就抛
   `GradleException`，即使只跑 `:app:testDebugUnitTest` 也会失败。绕法：临时创建
   `keystore.properties`（指向 `~/.android/debug.keystore`），构建后**立即删除**。
3. adb 在 Git Bash 下需 `export MSYS_NO_PATHCONV=1`，否则 `/sdcard/...` 会被改写成
   Windows 路径。
4. `adb shell input text` 不支持中文（`InputShellCommand.sendText` NPE），
   坐标点击需先用 `uiautomator dump` 拿真实 `bounds`，别靠截图目测 ——
   本轮两次点错入口（进了「课表设置」）都是目测坐标造成的。

---

## 9. 未覆盖 / 留给后续

1. **热力图切换周数不重置滚动位置**（§6）—— 既有缺陷，建议单独修 `Heatmap.kt`。
2. **`FocusStatsScreen` 删除后的视觉回归**：旧页有「番茄数 / 专注时长」双列的卡片，
   新页用 KPI 2×2 + 明细标签替代。功能等价，但布局变了，需真机确认用户接受。
3. **`科目排名` 空数据时整卡隐藏**（`if (totals.isEmpty()) return`）：施工单未明确要求，
   这是实现时的选择 —— 空排行显示一个只有标题的卡片更怪。
4. **`DayDetailSheet` 的 `weekday` 用 `Locale.CHINA` 的 `SHORT`**：显示「周五」。
   若将来做多语言，这里要跟着改。
5. **`FocusBoardScreen` 里 `KpiCell` 用 `headlineSmall` + `FontWeight.SemiBold`**：
   施工单 §5.4 原文如此。字体改造已把 Medium 字形注册到 `SemiBold`，所以渲染出来是
   Medium 字重，不会掉到 Bold —— 但这是个隐性耦合，将来若有人清理 `SemiBold` 要留意。
6. **首页 `StudyHeatmapCard` 的 KPI 仍是一行三个**（累计/本周/连续），字号大导致
   「31 分钟」折成两行。本轮未动首页卡片（不在施工单范围），但与详情页 KPI 的
   2×2 布局不一致，建议后续统一。
