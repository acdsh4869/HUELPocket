# CHANGELOG — 文案与超链接规范（任务七）

**结论**：三个页面全部按施工单落地 —— 随机提示音设置页新增「原理 + 使用方法」说明卡片、关于页致谢名单重排为 4 条（`baihejiangnan` 改为可点超链接）、免责声明页改为 `LazyColumn` 并换成七条新文案（第六条含可点仓库链接）。**超链接统一走新建的 `LinkText` 组件，屏幕上只出现展示文本，不出现任何 `https://` 字样**。构建通过，单测 **282 个全绿**（新增 7 个）。

---

## 一、需求定义

| 编号 | 需求 | 落点 |
|---|---|---|
| 一 | 「随机提示音」设置页底部加说明卡片（14sp，原理 3 条 + 使用方法 3 步） | `PromptHelpCard.kt`（新建，两处共用） |
| 二 | 「关于」页「开源与致谢」重排为 4 条，`baihejiangnan` 可点 | `AboutScreen.kt` |
| 三 | 「用户须知与免责声明」换七条新文案，`LazyColumn` 可滚动，第六条 ① 处加链接 | `FirstRunNotice.kt` |

UI 规范：HarmonyOS Sans、主题色链接、大标题 18sp 加粗 / 正文 14sp / 辅助 12sp / 行高 1.5–1.6 倍、深色模式可用。

超链接规范：**必须用 `ClickableText`**；**只显示指定展示文本并渲染为主题色**；**绝不把原网址打印在屏幕上**；点击跳转到指定 URL。

---

## 二、改动文件

| 文件 | 改动 |
|---|---|
| `ui/components/LinkText.kt` | **新建**。`LinkSpan(text, url)` + `LinkText(segments, …)`，`ClickableText` + `buildAnnotatedString`，链接片段加 `SpanStyle(color=linkColor, textDecoration=Underline)`，点击按 offset 反查区间 `uriHandler.openUri` |
| `ui/components/PromptHelpCard.kt` | **新建**。「原理 / 使用方法」卡片，两处入口共用一份，避免文案漂移 |
| `focus/PromptCopy.kt` | **重写**。`PROMPT_PRINCIPLES`（3 条 `PromptPrinciple(name, detail)`）+ `PROMPT_USAGE_TEXT`（3 步 `List<String>`）；删除 `PROMPT_WHY_TEXT` / `PROMPT_SOURCE_TEXT` / `PROMPT_SOURCE_LINKS` |
| `ui/focus/PromptStandaloneScreen.kt` | 折叠式 `TextButton` + `AnimatedVisibility` 区块 → 直接渲染 `PromptHelpCard()`；删除 `helpOpen` 相关 5 行 |
| `ui/focus/FocusScreen.kt` | 番茄钟设置弹窗内同样改用 `PROMPT_PRINCIPLES` / `PROMPT_USAGE_TEXT` 渲染（保留折叠交互）；新增 `buildAnnotatedString` / `SpanStyle` / `FontWeight` / `withStyle` 导入 |
| `ui/about/AboutScreen.kt` | 「开源与致谢」重写为 4 段 `CreditParagraph` + 分隔线 + 仓库链接；`LinkRow` 删除，`Bullet` 保留给其他卡片；移除 `uriHandler` / `PROMPT_SOURCE_LINKS` 引用 |
| `ui/about/FirstRunNotice.kt` | **重写**。`Column + verticalScroll` → `LazyColumn`；七条文案抽成 `NOTICE_CLAUSES` 数据；`NoticeTitleStyle` 16sp SemiBold / 24sp 行高；正文 14sp + 21sp 行高；第六条含 `LinkSpan` |
| `app/src/test/java/…/focus/PromptCopyTest.kt` | **新建**。7 条断言：原理顺序、说明非空、三步、默认 3–8 分钟、试听、音频保障运行中、无废弃措辞 |

---

## 三、实现要点

### 3.1 链接组件：URL 永不上屏

```kotlin
data class LinkSpan(val text: String, val url: String)
```

`text` 是**展示文本**，`url` 是**跳转目标**，两者解耦 —— 所以可以显示 `baihejiangnan` 而跳到 `https://github.com/baihejiangnan`，也可以显示 `acdsh4869/HUELPocket` 而跳到 `https://github.com/acdsh4869/HUELPocket`。

`buildAnnotatedString` 里只 `append(seg.text)`，**`seg.url` 从头到尾不进入字符串**。点击时按字符 offset 反查 `linkRanges`：

```kotlin
linkRanges.firstOrNull { offset in it.first }?.let { uriHandler.openUri(it.second) }
```

命中非链接字符不响应，避免整段变成一个大按钮。

**下划线是必需的第二重线索**：GLASS 预设的 `primary` 是近白色（深色 `#EAEAEA`）或近黑色（浅色 `#1A1A1A`），无色相。只靠颜色在灰玻璃主题下和正文区分不开，所以链接同时带 `TextDecoration.Underline`；换成 TEAL / BLUE 等彩色预设时颜色自己就足够醒目，下划线退化为冗余提示。

### 3.2 说明卡片为什么抽成组件

`PromptStandaloneScreen`（独立提示音页）和 `FocusScreen`（番茄钟设置弹窗）都要展示同一份「原理 + 使用方法」。复制两遍的话，下次改文案必然只改一处。`PromptHelpCard` 只被独立页直接使用（常驻展示），`FocusScreen` 因为弹窗空间有限保留了折叠交互，但文案常量同源。

### 3.3 免责声明为什么用 LazyColumn

七条条款在 14sp + 1.5 倍行高下远超一屏。`Column + verticalScroll` 会一次性组合全部内容；条款以后还会增补，惰性列表更稳妥。

条款正文抽成 `NOTICE_CLAUSES: List<NoticeClause>` 数据，`NoticeClause.body` 是 `List<Any>`（`String` 纯文本 / `LinkSpan` 可点片段），渲染统一走 `LinkText` —— 纯文本时它等价于一个普通 `Text`，所以七条共用一条渲染路径。

### 3.4 标题 16sp 而非套用 `titleSmall`

施工单要求「条款标题 16sp 加粗」，而 `titleSmall` 是 15sp。正文 14sp 与 15sp 只差 1sp，视觉上会糊成一片；16sp 才有明确一级差。因此手写 `NoticeTitleStyle`（16sp / SemiBold / 24sp 行高），行高按 1.5× 手算，与全局口径一致。

---

## 四、施工单与实际代码的偏差

| # | 施工单说法 | 实际情况 | 处理 |
|---|---|---|---|
| 1 | 免责声明是独立页面 | 实际实现在 `ui/about/FirstRunNotice.kt`，含 `FirstRunNoticePrefs` 持久化 + `viewOnly` 双模式（首启强制勾选 / 关于页只读） | 保留双模式与 `MainActivity` 调用签名不变，只替换正文并改 `LazyColumn` |
| 2 | 「渲染为主题色」 | **GLASS（默认）预设下 `primary` 是近白 `#EAEAEA` / 近黑 `#1A1A1A`，无色相**。截图像素验证：链接与正文最暗像素同为 `rgb(26,26,26)` | 代码正确（切 TEAL 实测链接变 `rgb(0,105,114)` 青蓝色）；GLASS 下靠下划线区分。**详见 §六 待决** |
| 3 | 旧常量 `PROMPT_WHY_TEXT` / `PROMPT_SOURCE_TEXT` / `PROMPT_SOURCE_LINKS` | 删除后 `FocusScreen.kt` / `PromptStandaloneScreen.kt` 各有 import 残留，首次构建 4 个 `Unresolved reference` | 一并清理 import；`PROMPT_SOURCE_LINKS` 在「关于」页原有「来源一/来源二」按钮随之移除（施工单要求致谢只留 4 条） |
| 4 | 致谢要求 4 条 | 原「开源与致谢」还有 Media3 / ExoPlayer 一条 | 按施工单只留 4 条，Media3 那条移除 |

---

## 五、验收

| # | 验收项 | 结果 |
|---|---|---|
| 1 | 说明卡片：原理 3 条按序 | ✅ 神经重放 / 变比率强化 / 蔡格尼克效应 |
| 2 | 说明卡片：使用方法 3 步 | ✅ 含默认 3–8 分钟、试听、音频保障运行中 |
| 3 | 说明卡片正文 14sp | ✅ `bodyMedium` |
| 4 | 致谢 4 条 | ✅ ZZUPocket / baihejiangnan / 择恩 / 华为 |
| 5 | `baihejiangnan` 只显示展示文本 | ✅ 屏幕无 `https://` |
| 6 | `baihejiangnan` 可点跳转 | ✅ 点击后 `topResumedActivity=com.android.chrome` |
| 7 | 免责声明 7 条 | ✅ 一~七全部渲染 |
| 8 | 条款标题 16sp 加粗 | ✅ 实测标题高度 49px（16sp）vs 正文 34px（14sp） |
| 9 | 正文 14sp 灰色 | ✅ `bodyMedium` + `onSurfaceVariant` |
| 10 | `LazyColumn` 可滚动 | ✅ swipe 后可见第七条「免责范围」 |
| 11 | 第六条 ① 处链接只显示展示文本 | ✅ 屏幕仅 `acdsh4869/HUELPocket`，无 `https://` |
| 12 | 链接下划线只覆盖链接字符 | ✅ 实测 x=166..400，未覆盖整行 |
| 13 | 切 TEAL 预设链接呈主题青蓝色 | ✅ `rgb(0,105,114)` |
| 14 | 构建 + 单测 | ✅ BUILD SUCCESSFUL，282 个全绿 |

---

## 六、待决：GLASS 预设下「主题色链接」无色相

施工单要求链接「渲染为主题色」。但项目默认主题是 **GLASS（灰玻璃黑白）**，`Theme.kt:96` 里：

```kotlin
val primary = if (dark) Color(0xFFEAEAEA) else Color(0xFF1A1A1A)
```

即默认主题下 `primary` 本身就是灰度色，**没有色相可渲染**。实测截图验证：链接与正文最暗像素同为 `rgb(26,26,26)`。

三个可选方向（**未擅自改动，等确认**）：

| 方案 | 做法 | 代价 |
|---|---|---|
| A | 保持现状（下划线区分） | 符合「用主题色」字面要求；GLASS 下靠下划线可辨识，但视觉上不「青蓝」 |
| B | `LinkText` 默认色改为固定青蓝（如 `#00838F`） | 满足「青蓝主题色」的视觉预期；但违反「主题色」语义，且与用户自选配色脱钩 |
| C | `LinkText` 在 GLASS 预设下回退到固定青蓝，其他预设用 `primary` | 兼顾两者；需给 `LinkText` 传入预设或读 `LocalGlassTheme`，组件多一层耦合 |

> 施工单 UI 规范写「主题色青蓝（Teal）」，但代码默认预设是 GLASS 灰度。如果用户实际一直用青蓝预设，则现状（方案 A）已完全达标。

---

## 七、已知遗留

1. **`FocusScreen` 弹窗内说明仍为折叠式**（施工单只要求独立设置页底部加卡片）。文案常量已同源，如需弹窗内也常驻展示，改 `AnimatedVisibility` 一处即可。
2. **致谢移除 Media3 / ExoPlayer 条目**（施工单只列 4 条）。若仍需保留，可加回第 5 条。
3. **`Bullet` 组件仍被其他卡片使用**（非官方声明 / 数据与隐私等），未删除。
4. **`ClickableText` 已标记 deprecated**，当前 compose-foundation 1.7.x 仍可用，已加 `@Suppress("DEPRECATION")`；后续若升到 1.8+ 需迁到 `LinkAnnotation`。

---

## 八、环境坑

| 坑 | 现象 | 处理 |
|---|---|---|
| `edit` 工具对 `PromptCopy.kt` 匹配失败 | `Could not find edits[0]`，文件有 BOM | 改用 `write` 整文件覆盖 |
| 删常量后残留 import | 4 个 `Unresolved reference` | 用 node 脚本按行正则清理 |
| adb 连续 back 会退出 App | 回退到桌面，需重新导航 | 用 `uiautomator dump` 逐级确认当前页面再操作 |
| `uiautomator dump` + `pull` 竞态 | `ENOENT` | 两条命令分开、中间加 `sleep` |
