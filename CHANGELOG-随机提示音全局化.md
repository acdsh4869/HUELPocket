# CHANGELOG：随机提示音全局状态化

## 1. 独立随机提示音会话从「只有设置页知道」变成全 App 可感知

改动前：点「开始」后只有那个表单页显示状态，退出即失联 —— 用户不知道还剩多久、下一条提示何时来，也没法暂停。

改动后三处可见：

- **全屏倒计时页** `ui/focus/PromptRunningScreen.kt`：环形进度 + 大数字剩余时间 + 下一条提示倒计时 + 暂停/继续/停止。
- **迷你悬浮条** `ui/focus/PromptMiniBar.kt`：会话在跑时贴在 dock 上方的一颗胶囊（倒计时 + 暂停 + 停止 + 点开全屏页），
  随 dock 一起出现在四个 tab 页；二级页（表单、番茄钟、登录等）本来就没有 dock，也就不放迷你条。
- **主页专注卡运行态**：`TodayScreen` 的专注卡在有会话时把「番茄钟 / 随机提示音」两个入口换成剩余时间 + 暂停/停止。

三处读的都是同一个 `StateFlow`，所以任意一处操作，另外两处立刻同步。

## 2. 为什么把快照字段改成 StateFlow + 加 ticker

这是本次最核心的改动，理由分两层：

**（一）普通字段没法被订阅。** 原来引擎里 `standalone` 是一个 `@Volatile` 普通字段，`FocusViewModel.standalonePrompt` 是个永远不会更新的 `MutableStateFlow(null)` 占位。Compose 只认 Flow/Snapshot 的变化，读普通字段拿不到重绘信号 —— 于是"退出页面就失去掌控感"不是 UI 没写，而是**状态根本传不出来**。改成 `MutableStateFlow<StandaloneSnapshot?>` 后，写入即广播。

**（二）只有 Flow 还不够，得有东西定期推进它。** 剩余时间是从墙钟（`startedAt` + `pausedTotalMs`）算出来的**派生值**，它自己不会变 —— 没人推动，订阅者就永远停在第一次 emit 的那个数字上。番茄钟那边一直有个 `PomodoroEngine` 的 500ms ticker 在跑，独立会话没有，所以补了一个 1 秒的 `standaloneTicker`（`PromptEngine.startStandaloneTicker()`）。它做三件事：

1. 推进随机计划的游标（`onTick` 消费到点的提示，之前独立会话**根本没人调 onTick**，媒体链路和兜底闹钟都正常但计划游标不动）；
2. 重算并 emit 界面态；
3. 时长走完自动收尾。

1 秒而不是 500ms：这里只需要秒级精度，没必要和番茄钟一样密。

## 3. 界面态与保障状态分开，不合并成一个枚举

`StandaloneUi`（会话走到哪了：剩余/进度/下一条/暂停）与 `PromptGuard`（音频链路现在什么状况：准备中/运行中/暂停/降级/出错/停止）是两件事。合并会丢信息 —— 例如「暂停中」既要说暂停了，也要说还剩多少。

`StandaloneUi` 是纯数据 + 纯函数（`StandaloneUiFactory.of`），不依赖 Android，所以能直接单测（`StandaloneUiTest`，10 个用例：时间格式化、暂停不推进、恢复后扣掉暂停时长、下一条提示不为负、别的会话的计划不参与计算等）。

`guard` 字段的真实值由引擎在 emit 时用播放器的实际状态覆盖 —— 引擎自己只知道"我下了什么指令"，真相在 `PromptRuntime`（播放器回调），所以 `init` 里加了桥接。

## 4. 会话快照落盘，进程被杀后能接回来

新增 `PromptPlanStore.saveStandalone/loadStandalone/clearStandalone`（与计划共用 DataStore 文件，键独立）。`HUELPocketApp` 启动时除了 `pomodoroEngine.restore()` 也调 `promptEngine.restore()`。

恢复逻辑刻意保守，宁可当成没跑过也不复活一段假会话：

- 已经走过总时长的 → 清掉；
- 计划丢了或 sessionId 对不上（只剩倒计时、不会响）→ 清掉；
- 会话没能真正起来（这段放不下任何提示 / 素材时长读取失败）→ `abandonStandalone()`，不留空转的倒计时。

## 5. 底部余量改成 CompositionLocal，迷你条不再压住内容

原来 8 个页面各自 `padding(bottom = DOCK_CLEARANCE)`，是个编译期常量。迷你条一出现（+48dp），最后一张卡片就被压住。

新增 `LocalDockClearance`（`staticCompositionLocalOf`，默认 `DOCK_CLEARANCE`），由 `AppNav` 按「迷你条是否可见」提供 `DOCK_CLEARANCE` 或 `DOCK_CLEARANCE + 48dp`。7 个页面 + 「今天」页改为读它。

## 6. 提示音响一下，四周淡光一次

引擎新增 `beats: SharedFlow<Int>`，每消费一条提示 emit 一次；`AppNav` 收到后把一圈 3dp 的 `primary` 描边透明度从 0 淡入到 0.45 再回落（600ms tween）。这一层不加 `clickable`，纯粹视觉反馈，不拦任何交互。

未改动：配色系统、视觉风格、依赖清单。新增的颜色引用全部走 `MaterialTheme.colorScheme` 或 `GlassTheme.colors`。
