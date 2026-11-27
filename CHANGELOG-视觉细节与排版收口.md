# 视觉细节与排版收口（task-05）

本轮只做视觉收口：无新功能、无新表、无 DB 版本变更（`AppDatabase.version` 仍为 11，`app/schemas/` 下仍只有 `11.json`）。
上一轮「专注数据页合并」已提交为 `5957b91`（施工单写的是「未提交」，与仓库实际不符）。

## 结论

六项 P0 全部修完，四项 P1 全部落地。施工单里有 4 处与代码实际不符，已按实际代码改并在此逐条记录（见 §3）。
单测 **273 个全过、0 失败 0 错误**（本轮未新增用例，纯 UI 改动 + 两个纯函数抽取）。APK 101.9 MB（与上轮持平）。

## 改动文件

| 文件 | 改动 |
|---|---|
| `domain/FocusHeatmap.kt` | `intensity()` 改为 5 档表 `HEAT_ALPHAS` |
| `domain/StudyBoard.kt` | 新增 `DurationParts` + `bigDurationParts()`；`bigDuration()` 保留 |
| `ui/focus/Heatmap.kt` | 抽出 `Modifier.heatCell()` 与 `HeatmapColors`；格子/图例共用 |
| `ui/focus/FocusBoardScreen.kt` | `KpiCell` 改 value/unit 双 Text |
| `ui/today/StudyHeatmapCard.kt` | `BigStat` 同构改造 |
| `ui/nav/AppNav.kt` | 删绝对偏移层改 `drawBehind`；`DOCK_CLEARANCE` 88→112 |
| `ui/schedule/ScheduleScreen.kt` | 4 处 `10.sp` 移除；课程块行高调整 |
| `ui/today/TodayTimelineCard.kt` | 竖线提亮、圆点描边、时间横排 + 两个宽度常量 |
| `ui/life/LifeScreen.kt` | 摘要降字号/降权；箭头 4dp 间距 |
| `ui/card/CardScreen.kt` | `withSession` 未登录不再当错误；`clearSession` 不再误报过期；`EntryIcon` 24dp 画布 |
| `ui/campus/CampusScreen.kt` | `Entry` 改手排 Row（脱离 ListItem）；24dp 画布；箭头调暗 |
| `ui/study/StudyScreen.kt` | `EntryRow` 去掉重复 padding；24dp 画布 |
| `ui/components/GlassCard.kt` | 新增可选 `contentPadding`（默认 `0.dp`，行为不变） |
| `glass-ui/.../GlassButton.kt` | Prominent 字色按底色亮度自适应 |

## 施工单与实际代码的偏差（4 处，均已按实际改）

### 3.1 `GlassButton` Prominent：施工单的前提不成立

施工单 §9.4 写「亮色主题下 accent 是 `#007AFF`，白字只有 ~3.5:1」，据此建议亮色改深字 `0xFF0A0F1A`、暗色维持白字。

实际：`Theme.kt:58` 把 `accentColor = colorScheme.primary` 传给 `GlassTheme`，而 GLASS 预设下
`neutralGlassColorScheme()` 的 `primary` 是 **`#EAEAEA`（深色）/ `#1A1A1A`（亮色）**——是灰白色，不是蓝。
按施工单写死的结果：

- 深色：`#EAEAEA` 叠 78% ≈ `rgb(187,187,188)`，白字 → 实测 **1.92:1**（比改之前更糟，等于没修）
- 亮色：`#1A1A1A` 叠 86% ≈ `rgb(63,63,63)`，深字 → 同样不可读

改为按底色相对亮度选字色：

```kotlin
val onLightBg = bg.luminance() > 0.5f
bg to if (onLightBg) Color(0xFF0A0F1A) else Color(0xFFFFFFFF)
```

实测：深色 **9.99:1**（187 底 / 10,15,26 字）、亮色 **10.53:1**（63 底 / 255 字）。带色预设（紫/蓝/青/绿/琥珀/玫红/石墨）
的 accent 是彩色，落在同一分支里也自动正确，不需要逐预设列白名单。

### 3.2 `ListItem` 没有 `contentPadding` 参数

施工单 §10.2 要求给 `CampusScreen.Entry` 的 `ListItem` 传 `contentPadding`。material3 1.3.1（BOM `2024.12.01`）
的 `ListItem` 无此参数。改为手排 `Row`（`heightIn(min = 48.dp)` + `padding(horizontal = 16.dp, vertical = 10.dp)`），
顺带摆脱 `ListItemDefaults` 的 56dp 最小高度。设置页行高实测 158px → 139px（约 53dp）。

### 3.3 `GlassCard` 的「32dp 叠加」不存在

施工单 §10.2 说「卡片 16 + 行 16 = 32dp」。实际 `ui/components/GlassCard.kt` 原本**硬编码**
`contentPadding = PaddingValues(0.dp)`，叠加后只有行的 16dp。给封装加可选 `contentPadding`（默认 `0.dp`，
其余调用点行为不变）后才真正可控。

### 3.4 `StudyScreen` 卡片没有 `contentPadding` 入口

同上：三张卡片原本走 `GlassCard` 封装（固定 0 padding），`EntryRow` 的 `padding(16.dp)` 是唯一留白。
改为 `GlassCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp))` +
`EntryRow(Modifier.padding(vertical = 6.dp))`，纵向 16→12dp，横向不重复。

## 实现要点（10 条）

1. **色阶**：`HEAT_ALPHAS = floatArrayOf(0f, 0.2f, 0.4f, 0.7f, 1f)`，`intensity()` 只做
   `HEAT_ALPHAS[tier.coerceIn(0, lastIndex)]`。旧实现 `intensity()` 本身是 0.25/0.45/0.7/1，UI 再 `+0.2f`，
   实际 45/65/90/100。图例实测 5 档 = 22/65/107/171/234（底色 22），比例 0/20/40/70/100% ✓
2. **格子与图例同源**：新增 `private object HeatmapColors`（`@Composable @ReadOnlyComposable` getter），
   `Modifier.heatCell(tier, baseColor, overlayColor, shape)` 只此一份。图例实测与格子完全一致。
3. **KPI 双 Text**：`Row` + 两个 `Text` 各自 `Modifier.alignByBaseline()`；数字 `maxLines=1 + softWrap=false`，
   单位 `labelMedium`。`AnnotatedString` 方案按施工单 §0.4 明确放弃（小字号 span 顶对齐会飘、且丢 tnum）。
   uiautomator 验证：`36` [126,1310][216,1402] 与 `分钟` [221,1351][291,1391] 基线对齐，`—` 不带单位。
4. **底部导航圆**：`Row(Modifier.fillMaxSize())` + `Destination.entries.forEach` + `weight(1f)`，
   每格内 `Box.size(40.dp).clip(CircleShape).drawBehind { … }` 画 `selection` 圆 + 1.5dp `selectionStroke` 环
   （半径减 `1.5.dp.toPx()/2f`，否则描边一半被 `clip` 切掉）。**`drawBehind` 不是 `@Composable` 上下文**，
   两个颜色必须在外层先取成局部量，否则 `@Composable invocations can only happen from the context of a @Composable function`。
5. **圆几何实测**：5 格均宽 243px；首个 tab 圆 x=[122,226] 宽 105px、圆心 174.0（格中心 174.5）；
   最右 tab 圆 x=[853,957] 宽 105px、圆心 905.0（格中心 905.0）。无裁边、无半胶囊。
6. **`DOCK_CLEARANCE`**：56 + 8×2 + 手势条 24–34 + 16 呼吸 → 112dp。滚到底实测最后一行 y2=2021，
   dock 顶 2169，间隙 148px（约 56dp）✓
7. **时间轴**：竖线 `outlineVariant`(#2A2A31) → `outline.copy(alpha=0.55f)`（实测 rgb 86,88,98）；
   圆点 8/10 → 9/11dp 并加 1.5dp 背景色描边。**课表网格分隔线仍用 `outlineVariant`，未动**（`git diff` 该行 0 命中）。
8. **时间横排**：`TIME_COL_WIDTH = 84.dp` / `TIME_GUTTER = 32.dp`，en dash（U+2013）连接。
   实测 `19:00–19:10` 宽 185px（约 70dp）单行不折。`NowRow` 同步，`现在` 前留同样 32dp。
9. **「未登录」三次重复**：除施工单点名的两处（分组摘要 24sp + 胖乖账号行），还有第三处——
   `CardViewModel.withSession()` 在无 session 时 `return Failed("未登录")`，被 `state.message` 渲染成整行错误串。
   改为返回 `Unauthorized` + `refresh()` 前置判空（不写 message），并修 `clearSession()` 把 `needsRelogin`
   错置 `true` 导致「从未登录」显示成「登录已过期」。现在全页「未登录」只出现 1 次 ✓
10. **图标画布**：`CampusScreen.Entry` / `CardScreen.EntryIcon` / `StudyScreen.EntryRow` 统一
    24dp 画布 + 20dp 墨迹。Material 图标是填充路径，「统一线宽」不可实现（施工单 §10.1 也承认），
    这里只统一画布，让不同图标的视觉重心对齐。

## §12 总验收（22 项）

| # | 项 | 结果 |
|---|---|---|
| 1 | 4 档色阶肉眼可分 | ✅ 图例实测 22/65/107/171/234，每档 Δ≈43 灰度 |
| 2 | 图例与格子同档颜色完全一致 | ✅ 同一 `heatCell()` + 同一 `HeatmapColors` |
| 3 | 点任一天弹底部抽屉，列时间/科目/时长/类型 | ✅（上轮已做，本轮未动） |
| 4 | 近3月/近1年切换色阶一致 | ✅ 同一 `heatCell()` 路径 |
| 5 | KPI 2×2 四格单行不换行 | ✅ `36`/`0`/`—`/`2` 全部单行，`—` 无单位 |
| 6 | 单位小字号跟基线 | ✅ [221,1351] vs 数字 [126,1310] 基线对齐 |
| 7 | 底部导航选中背景是正圆、不畸变 | ✅ 105px 直径、圆心误差 ≤0.5px |
| 8 | 最右 tab 也不被裁 | ✅ 圆心 905.0 = 格中心 905.0 |
| 9 | 底部最后一行不被 dock 压住 | ✅ 首页/课表页滚到底均有 ≥56dp 间隙 |
| 10 | 无 10sp/11sp 硬编码 | ✅ `grep` 0 命中 |
| 11 | 课程块文字不溢出 | ⚠️ 需真机教务登录后核对（模拟器无课表数据） |
| 12 | 时间轴连线肉眼可见 | ✅ rgb 86,88,98（旧 #2A2A31） |
| 13 | 圆点与连线不粘成一条 | ✅ 1.5dp 背景色描边 |
| 14 | 时间单行 `19:24–19:25` | ✅ 185px 单行 |
| 15 | 一卡通「未登录」只出现一次 | ✅ 修了三处来源 |
| 16 | 摘要不再 24sp 抢戏 | ✅ `titleSmall` 15sp，无 `SemiBold` |
| 17 | Prominent 按钮两主题都清晰 | ✅ 深 9.99:1 / 亮 10.53:1 |
| 18 | `▶/▾` 与 `›` 不顶边 | ✅ 右边界均 42px（约 16dp） |
| 19 | 设置页图标 24dp 画布 | ✅ 行高 158→139px |
| 20 | 设置页箭头更淡 | ✅ `onSurfaceVariant` @45%、20dp |
| 21 | DB 版本仍 11、无新表 | ✅ `version = 11`，`schemas/` 仅 `11.json` |
| 22 | 单测全过 | ✅ 273/273 |

## 已知遗留（本轮未修）

1. **时间轴「只显示开始时间」方案未采纳**（施工单 §8.4 备选）。`84.dp` 横排在 1080px 宽度下实测 185px 单行不折；
   若将来出现更窄机型（≤360dp）需回退该方案，把结束时间挪到右侧副标题。
2. **图标「统一线宽」未做**。需整组换 `Icons.Outlined.*`，属图标体系改造，超出本轮「收口」范围。
3. **热力图 `LazyRow` 滚动位置**（上轮记录的既存缺陷，`Heatmap.kt` 本轮仅动色阶相关代码，
   滚动逻辑 `rememberLazyListState(initialFirstVisibleItemIndex = grid.size - 5)` 未改）。
4. **`GlassColors` 一个值都没动**（`git diff` 0 行），包括上轮记录的 `DarkGlassColors.textPrimary = #F5F6FA`
   —— 那需要单独的对比度审计授权。

## 环境坑（本轮新踩 2 个）

| 症状 | 原因 | 处置 |
|---|---|---|
| `sed -i '/^$/{ /./!d }'` 删光全文件空行 | 想删一行空行，正则匹配了所有空行 | **别用 sed 删空行**；改 import 用 `sed -i 'Na …'` 或 node 精确替换 |
| 替换 Compose 大块时 `Expecting '}'` | 手写替换片段漏了闭合 `GlassSurface { … }` 的 `}` | 替换前后各留一个锚点行做校验；`git checkout -- <file>` 重做比手修快 |

其余同 §15：JDK 21（JDK 25 报 `Unsupported class file major version`）、`keystore.properties` 用完即删、
`uiautomator dump` + `bounds` 定位（不要从截图猜坐标）、中文 `adb shell input text` 会 NPE。
