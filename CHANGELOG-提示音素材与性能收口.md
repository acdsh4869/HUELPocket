# 提示音素材与音色选择 + 交互性能收口（task-09）

本轮跨三类工作：**随机提示音页的素材替换与音色自选**、**导航与统计的性能收口**、
**跨天日期刷新的缺陷修复**。动到了持久化键、媒体试听链路、NavHost 过渡与 Compose 订阅边界。

单测 **298 个全过**（286 → 298，净 +12）。

---

## 一、修复

### 冷启动后提示音页输入框吞掉已存值

**现象**：在页面里把「微休息」改成 25，退出、杀进程、重进 —— 显示回 10。

**根因**：`DataStore` 是异步的，首帧拿到的是 `FocusUiState()` 的默认值（90/3/8/10）。
输入框用无 key 的 `remember { mutableStateOf(rp.restSeconds.toString()) }`，
默认值被锁死，真实值到达后不会刷新。

**修法**：草稿 / 脏标记 / 落盘值三态分离。

| 用户动作 | 行为 |
|---|---|
| 没动过这个框 | 跟随外部真值（修掉吞值） |
| 动过 | 外部不再覆盖，保护草稿 |

脏标记同样用 `rememberSaveable`，进程被系统回收后重建仍能保护。
`od` 核对 DataStore 确认落盘正确（`rp_rest_seconds = 0x19` = 25），
force-stop 冷启动后界面显示 25。

### 输入保存规则与音色保存规则不一致

改音色是立即落盘的，改数字却要等点「开始」——同一页面两套规则，用户会困惑。

统一为**防抖自动落盘**（400ms）：连续删改数字时不写盘，停手就存。

关键点：新增 `setPromptInputs` 而**不复用** `setRandomPrompts`。
后者会写 `enabled`，用户调个数字就把提示音悄悄打开了 —— 那是「故意打断」，
不能替用户决定。空输入、`hi < lo`、微休息越界都不落盘，等用户填完。

### 二级页退场期间的幽灵点击

NavHost 二级页淡出过渡期间，退场页仍在组合树中且绘制在上层，继续接收触摸。
实测：设紫 → 返回 → 立刻点 y=1057，会命中早已看不见的主题页「蓝」行，主题被改掉。

新增 `ResumedGate.kt` 的 `rememberIsResumed()`，只给**有副作用的点击**加门禁
（主题页的配色行与深色模式芯片、提示音页的「开始」按钮）。纯导航点击不加，避免误伤。

验证：延迟 0.05/0.1/0.2/0.4/0.7/1.0s 点击全部保持 PURPLE。

### 跨零点后首页仍停在昨天

`StudyHeatmapCard` 用 `remember { LocalDate.now() }`（无 key），
进程不重启就永远停在首次组合那天 —— 过了零点，「今天」的格子、连续打卡天数全指着昨天。

新增 `TodayTicker.kt` 的 `rememberToday()`：精确睡到下一个零点（不轮询，
否则一天空转 86400 次），醒来更新日期再睡。`+1000ms` 余量避开边界抖动，
下限 1s 兜底防系统时间回调导致忙等。

顺带发现「今天」时间轴卡片是同类问题：`TodayTimelineViewModel` 只在 `ON_RESUME` 时
reload，App 一直开着熬夜过零点就不刷新。已加 `LaunchedEffect(today) { reload() }`。

实测（root 改系统时间到 23:59:30）：跨零点后热力图连续天数「3 天」→「—」，
「今天」卡片 **11/28 周六 → 11/29 周日**，「现在」红线移到 00:00。

> 踩坑：第一版写成 `val today = rememberToday()` 再 `LaunchedEffect(today)` ——
> `today` 是 `State` 对象，同一实例永远相等，effect 只跑一次。必须 `by` 解包成 `LocalDate`。

### 热力图在「灰玻璃」主题下显示一片青绿

`Heatmap.kt` 有一份写死的青色兜底 `FALLBACK_OVERLAY = Color(0xFF00838F)`，
理由是「灰阶主题下灰叠灰读不出强度」。实测是误判：

- GLASS 浅色：#1A1A1A 以 0.2/0.4/0.7/1.0 叠在浅灰底上 → `#CCCDCE → #9FA0A2 → #5D5E60 → #1A1A1A`
- GLASS 深色：#EAEAEA 叠在深底上 → `#3F3F41 → #EAEAEA`

五档亮度差清晰。而写死青色反而让默认主题的热力图变成一片青绿，
也让「切换主题热力图跟着变」直接失效。已删除兜底逻辑，
`HeatmapColors.base/overlay` 均取 `colorScheme.primary`。

---

## 二、性能优化

### 试听改 SoundPool（点下拉不再掉帧）

**根因**：试听素材只有 0.25–1.65 秒，而 `ExoPlayer.Builder().build()` + `prepare()`
要建渲染器、解封装、准备解码器 —— 几十毫秒同步开销，还放在 `Dispatchers.Main` 上，
而触发点正是「下拉选中音色就立即试听」。

改用 SoundPool：加载时解码一次，播放只是提交已解码 PCM，不阻塞主线程。

| 场景 | 改前 | 改后 |
|---|---|---|
| 首次试听（含解码） | — | 14.49% janky / 99th 150ms |
| 第二次（已缓存） | — | **3.23% / 99th 46ms** |
| 滚动 | 1.92% / 99th 27ms | **0.95% / 99th 26ms** |

并发处理：`Mutex` 串行化（下拉快速连点会并发进来，否则同一 soundId 被 `play()`
两次叠成双声）；`suspendCancellableCoroutine` 等 load 完成回调（宁可不响也不播半成品）；
`maxStreams = 1`；`DisposableEffect { onDispose { releasePreview() } }` 离开页面释放。

**决定**：保持按需加载，不做进页预加载全量 7 个素材 —— 首次那 150ms 是 MP3 解码本身，
预加载会把 ~1s CPU 无条件摊在进页时，收益不抵成本。

### 提示音页订阅范围收敛

原来订阅整份 `vm.state` —— 5 路 `combine`（含 400 天全量统计、标签查询、课表课程名查询），
而这一页只用到 `randomPrompts` 与 `randomPromptsNoticeSeen` 两个字段。
番茄钟每 500ms tick 一次，一个静止的设置页也跟着重组、重算。

新增 `PromptForm` + `promptFormFlow`，只含本次时长 / 随机提示配置 / 注意事项已读。
顺带抽出 `toRandomPromptConfig()`，让 `flow` 与 `promptFormFlow` 共用同一解析口径 ——
分开写两份迟早有一处忘加默认值，「设置页显示 10 秒、引擎按别的值跑」的漂移就回来了。

### 顶层导航每秒重组整个骨架

`AppNav` 在 composable 作用域直接读 `promptVm.ui`（整份 `StandaloneUi`，每秒随心跳刷新），
会话运行期间整个导航骨架每秒重组一次，连带 `CompositionLocalProvider`、`NavHost` 重新执行 ——
只为了算一个 `active`。

改为 `map { it.active }.distinctUntilChanged()`，并把完整状态的读取挪进独立的
`PromptMiniBarSlot`。现在重组范围只有 slot 自己 + `PromptMiniBar`。

### 统计计算切离主线程

`FocusStats.summarize` / `inRange` 每次要遍历 400 天记录，原本和 `engine.state` 写在
同一个 `combine` 里，于是番茄钟 500ms 的 tick 会顺带重算全部历史统计。

拆出 `statsFlow`：只依赖记录，加 `distinctUntilChanged()`（DB 偶尔会因无关写操作
重新发射同一个列表）与 `flowOn(Dispatchers.Default)`。tick 现在只重建一个 data class。

### 二级页过渡 700ms → 280ms

之前没显式声明，NavHost 用默认 `fadeIn/fadeOut` **700ms** —— 真机上就是
「点进去要等一下」「退出也要等一下」，而 tab 切换特意调到 240ms，对比之下拖沓感明显。

在 NavHost 层统一声明（二级页十几个，逐个写必漏；`tabEnter()` 在「任一端不是 tab」
时返回 null，正好回退到这里，一处定义同时覆盖进出两个方向）：

- 入场：280ms 淡入 + 上浮屏高 4%（让「进入了新页面」有方向感）
- 出场：280ms 纯淡出，不位移（带位移会让人觉得页面在「跑」，反而更慢）

### 提示音页长内容改懒加载

`Column + verticalScroll` → `LazyColumn`，三张卡 + 帮助卡各成 `item(key=)`。
间距用 `contentPadding + spacedBy` 表达，视觉与原来完全一致。
`PromptHelpCard` 在首屏外，不再提前组合（GlassCard 的 rim 渐变要算 49 段颜色、
阴影要建 `BlurMaskFilter`）。

---

## 三、体验与文案

### 七款提示音素材替换

从参考视频按静音边界逐段提取，统一处理：首尾 8ms/20ms 淡入淡出防爆音、
`loudnorm` 统一到 -18 LUFS、转 128kbps MP3 单声道。共 96.9KB。

| 音色 | 时长 | 音色 | 时长 |
|---|---|---|---|
| 空灵 | 0.68s | 弹出 | 0.91s |
| 灵动 | 0.63s | 轻快 | 0.72s |
| 冒泡 | 0.25s | 风琴 | 1.65s |
| 冒泡叮 | 0.72s | | |

`FocusPromptSound` 保留 `AUDIO_RES` 映射表，换音频只需丢新文件进 `res/raw/` 并改枚举的 `res`，
不用碰 UI 与引擎。旧配置的 legacy id（`ding_dong`/`low_ding`/`message_4`/`chime`/
`computer_chimes`）映射到新素材，未知 id 安全回退默认款。

### 预设搭配组 + 两声自由搭配

新增 `PromptPairPreset`：舒缓经典（空灵+弹出，默认）/ 低打扰极简（冒泡+冒泡叮）/
温暖琴音（风琴+灵动）。

高亮状态是**纯推导**的（`PromptPairPreset.of` 算出当前搭配命中哪个预设），
不存「用户点过哪个预设」这种易失状态 —— 手动改任一声自动变成「自定义」，
不会出现「高亮说是经典、实际却是别的音」这种谎话。

两行声部的标签固定 112dp 而非 weight：两行标题长短不同（「第一声（歇一下）」vs
「第二声（继续）」），用 weight 会让下拉框起点错位。定宽后三个控件垂直严格对齐。

> 「自定义」标签放在**最前面**：三个预设胶囊几乎占满一屏宽，放末尾会被
> `horizontalScroll` 推到屏幕外，用户手动改完音色什么反馈也看不到。

### 文案与排版收口

- 「热力图」→「专注足迹」（首页卡片与详情页标题统一，语义更贴「打卡足迹」）
- 首页「专注足迹」图标 `LocalFireDepartment` → `Route`，`tint = colorScheme.primary`
- 时段分布 0 记录时整段换成「暂无专注记录」，不再显示三条空条 + 一句
  「你最常在上午专注」这种自相矛盾的画面
- 「暂停、休息或结束时会自动停音」→ 休息时**不会**停音（第二声还要响），
  改为「暂停或结束时提示会自动停」
- 「状态变为运行中」→ 用引擎实际文案「音频保障运行中」
- 设置页「主题与深色模式」→「主题」（副标题保留）
- 日期短格式 `M/d EEE`（「11/28 周六」）：原「11 月 28 日 星期六」在 1.3× 字号要占
  ~157dp、1.6× 逼近 194dp，加箭头图标就折行；学期状态从标题行下沉为第二行小字
- KPI 数字与单位 `maxLines = 1, softWrap = false`，间距 2dp → 4dp
- 图例 `Arrangement.SpaceBetween` 两端对齐，字号用 `12.dp.toSp()` 锁死
  不随系统 fontScale 缩放（避免 1.6× 时格子涨到 28dp、一屏只剩 4 列）

---

## 改动文件

**新增**

| 文件 | 说明 |
|---|---|
| `focus/PromptPairPreset.kt` | 三个预设搭配组 + 推导式高亮 |
| `ui/components/ResumedGate.kt` | `rememberIsResumed()`，退场页点击门禁 |
| `ui/components/TodayTicker.kt` | `rememberToday()`，跨零点自动推进 |
| `app/src/main/res/raw/prompt_*.mp3` | 七款素材，96.9KB |
| `test/.../prefs/PromptFormTest.kt` | 9 个用例：默认值、越界夹取、素材唯一性、未知 id 回退 |

**修改（按改动量）**

| 文件 | 净增删 |
|---|---|
| `ui/focus/PromptStandaloneScreen.kt` | +443 −171 |
| `focus/PromptEngine.kt` | +121 −31 |
| `ui/nav/AppNav.kt` | +86 −9 |
| `ui/focus/Heatmap.kt` | +83 −18 |
| `data/prefs/FocusPrefsStore.kt` | +80 −7 |
| `ui/focus/FocusViewModel.kt` | +80 −9 |
| `ui/focus/FocusBoardScreen.kt` | +55 −28 |
| `focus/FocusPromptSound.kt` | +54 −9 |
| `ui/today/TodayTimelineCard.kt` | +42 −14 |
| `focus/RandomPrompts.kt` | +28 −12 |
| `ui/today/StudyHeatmapCard.kt` | +16 −6 |
| `ui/today/TodayScreen.kt` | +11 −0 |
| `ui/settings/AppearanceScreen.kt` | +11 −2 |
| `ui/components/PromptHelpCard.kt` | +6 −4 |
| `focus/PromptCopy.kt` | +3 −3 |
| `ui/campus/CampusScreen.kt` | +1 −1 |
| 三个测试文件 | +90 −21 |

---

## 验证

- 单测 **298 全过**（286 → 298）
- 模拟器 `pocket_test`：浅色/深色、1.6× 字号、多主题（灰玻璃/紫/青）、
  预设切换、下拉全 7 项、持久化（杀进程重进）、试听、跨零点
- 帧数据：滚动 0.95% janky、点预设后试听 3.23%、空闲 0 帧（无持续重绘）

## 素材来源与授权

本轮 7 款提示音素材由参考视频整理而来，目前仅限本地测试与个人使用。
若后续对外发布或上架，需替换为可商用素材并逐一核实对应授权。

素材规格：MP3 单声道 128kbps、采样率 44.1kHz、时长 0.25–1.65s、
`loudnorm` 统一至 -18 LUFS、首尾 8ms/20ms 淡入淡出防爆音，合计 96.9KB。

## 已知遗留

- 首次试听仍有 ~150ms 解码停顿（一次性，之后全缓存）。要彻底消掉需进页预加载，
  已确认不做。
