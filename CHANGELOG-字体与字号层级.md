# 全局字体替换（HarmonyOS Sans）+ 字号层级规范

分支：`feature/harmony-typography`（基线提交 `66673a0`，起点 `a694343`）

---

## 一、改动清单（逐文件）

### 新增

| 文件 | 内容 |
|---|---|
| `app/src/main/res/font/harmonyos_sans_regular.ttf` | HarmonyOS Sans SC Regular，8261128 字节，SHA256 与压缩包内原件一致 |
| `app/src/main/res/font/harmonyos_sans_medium.ttf` | HarmonyOS Sans SC Medium，8227312 字节，同上 |
| `app/src/main/res/font/harmonyos_sans_bold.ttf` | HarmonyOS Sans SC Bold，8158996 字节，同上 |
| `app/src/main/assets/licenses/HarmonyOS_Sans_LICENSE.txt` | 协议原文，32768 字节，取自压缩包内 `LICENSE.txt`，未改动 |
| `app/src/main/java/com/huelpocket/app/ui/theme/AppTypography.kt` | `HarmonySans` FontFamily + `AppTypography`（Material3 全 15 槽位）+ `AppGlassTypography`（glass-ui 4 槽位） |
| `docs/screenshots/font/` | 亮色/深色各 7 页截图 14 张 + `countdown-tnum-5s.mp4` |

### 修改

| 文件 | 改了什么 |
|---|---|
| `glass-ui/.../GlassTypography.kt` | 构造器 `internal` → `public`；`DefaultGlassTypography` 四档按新规范下调（28→24 / 17→17 / 15→14 / 12→13sp，字重 Bold/SemiBold/Medium → Medium/Normal） |
| `glass-ui/.../GlassTheme.kt` | 新增 `typography: GlassTypography = DefaultGlassTypography` 参数；新增 `LocalGlassTypography`；`GlassTheme.typography` 从硬取 `DefaultGlassTypography` 改为读 CompositionLocal |
| `app/.../ui/theme/Theme.kt` | `MaterialTheme(typography = AppTypography)`；`GlassTheme(typography = AppGlassTypography)`；补 `CompositionLocalProvider(LocalTextStyle provides AppTypography.bodyLarge)`；`neutralGlassColorScheme(dark)` 三个色值柔化 |
| `app/.../ui/schedule/ScheduleScreen.kt` | 7 处硬编码字号：`fontSize 8→10sp`，`lineHeight 9→13sp`、`11→14sp` |
| `app/.../ui/focus/FocusScreen.kt` | 删掉倒计时上的 `fontWeight = FontWeight.SemiBold` 覆盖 + 随之无用的 import |
| `app/.../ui/focus/PromptRunningScreen.kt` | 同上 |
| `app/.../ui/about/AboutScreen.kt` | 「开源与致谢」插入 HarmonyOS Sans 声明 Bullet + 链接行 |
| `app/src/main/res/values/themes.xml` | 加 `<item name="android:fontFamily">@font/harmonyos_sans_regular</item>` |
| `app/src/main/res/values-night/themes.xml` | 同上 |

---

## 二、字号对照表（五级需求 → 槽位 → 实际值）

| 用户需求 | Typography 槽位 | 字号 | 字重 | 行高 | 实测（420dpi 截图反推） |
|---|---|---|---|---|---|
| ① 页面大标题 | `titleLarge` | 24sp | Medium | 32sp | 24.0sp ✓ |
| ② 卡片标题 | `titleMedium` | 17sp | Medium | 23sp | 17.1sp ✓ |
| ② 次级标题 | `titleSmall` | 15sp | Medium | 21sp | — |
| ③ 正文（主） | `bodyMedium` | 14sp | Regular | 21sp | 14.1sp ✓ |
| ③ 正文（宽松） | `bodyLarge` | 15sp | Regular | 22sp | — |
| ③ 正文（小） | `bodySmall` | 13sp | Regular | 19sp | — |
| ④ 辅助说明 | `labelSmall` | 12sp | Regular | 17sp | 12.2sp ✓ |
| ④ 辅助（中） | `labelMedium` | 13sp | Medium | 18sp | — |
| ④ 按钮文字 | `labelLarge` | 15sp | Medium | 20sp | — |
| ⑤ 超大数字 | `displayLarge` | 60sp | Bold + tnum | 72sp | — |
| ⑤ 大数字 | `displayMedium` | 56sp | Bold + tnum | 68sp | 全屏倒计时在用 |
| ⑤ 大数字 | `displaySmall` | 52sp | Bold + tnum | 62sp | 番茄钟在用 |
| ⑤ 中数字 | `headlineMedium` | 48sp | Bold + tnum | 58sp | 首页今日时长 |
| ⑤ 中数字 | `headlineSmall` | 30sp | Bold + tnum | 38sp | 学情卡数字 |
| 顶栏备用 | `headlineLarge` | 28sp | Medium | 38sp | — |

glass-ui 四档（`AppGlassTypography`）与上表对齐：`largeTitle` 24 / `title` 17 / `body` 14 / `caption` 13sp。

---

## 三、APK 体积变化

| | 体积 |
|---|---|
| 改前 | **85.5 MB**（89694353 字节） |
| 改后 | **101.9 MB**（106894385 字节） |
| 差值 | **+16.4 MB** |

三个 ttf 原始合计 23.5 MB，APK 内压缩后 16.4 MB —— 差值全部来自字体，无其他增量。
`unzip -l` 确认包内三个 ttf 字节数与源文件完全一致（未被重采样/子集化）。

> **与文档不符**：施工单 §9.4 写「改前 89.3 MB → 改后约 113 MB」。实测改前是 85.5 MB（上一轮构建产物，含学情热力图改动），差值方向与量级一致，绝对数值以实测为准。

---

## 四、关键决策

### 1. SemiBold(600) 映射到 Medium 字形，而不是批量替换

全项目有 15 处 `fontWeight = SemiBold`。若不给 600 一个真实字重，Compose 会就近取 Bold(700)，标题明显偏粗，与"Medium（中黑）"的要求不符。做法：

```kotlin
Font(R.font.harmonyos_sans_medium, FontWeight.Medium),
Font(R.font.harmonyos_sans_medium, FontWeight.SemiBold),   // 同一份字形兜住 600
Font(R.font.harmonyos_sans_bold, FontWeight.Bold),
```

好处是 15 处调用点一行不动，语义仍是 SemiBold，视觉稳定在 Medium。
**没有**按施工单 §10.12 的反面去全局替换 SemiBold → Medium。

### 2. 补 `LocalTextStyle` 是必需的，不是可选的

Material3 的 `MaterialTheme` 只 provide `LocalTextStyle` 的**默认值**（`bodyLarge` 未定制时是系统默认）。全项目约 175 处 `Text()` 没写 `style`，靠 `LocalTextStyle` 继承。不显式 provide 的话，`GlassSurface` 之外的裸 `Text` 不会变成 HarmonyOS Sans —— 会出现"同一行一半新字一半系统字"的混排。所以在 `MaterialTheme` 与 `GlassTheme` 之间插了一层 `CompositionLocalProvider`。

### 3. 课程格 8sp → 10sp 的例外

`ScheduleScreen.kt` 的 7 处是周视图课程块内的极小字（节次起止时间、教室、教师名）。施工单 §9.12 要求"≥10sp 且不溢出格子"，所以提到 10sp 并把行高压到 13sp（比值 1.3）。这三类信息在 1080px 宽、7 列并排的格子里已是极限，再大必然换行溢出。**这是全项目唯一保留硬编码 sp 的地方**，`grep` 已确认。

### 4. 深色柔化只动 3 个值

严格按 §7 表格：`background` `#000000`→`#0B0B0F`、`onBackground` `#F5F6FA`→`#E7E8ED`、`onSurfaceVariant` `#BCC0CC`→`#A6AAB6`。`primary` / `outline` / `surfaceContainer*` 与亮色全部未动。截图取色验证：背景 `#0B0B0F` ✓、正文最亮像素 `#E7E8ED` ✓、次级灰 `#A6AAB6` ✓。

### 5. 两处倒计时覆盖：直接删掉，而非保留

施工单 §8 说"建议删掉"。删掉后 `displaySmall` / `displayMedium` 自带 Bold，视觉更粗一点点但与槽位定义一致，且减少一层字重解析。已实测 tnum 仍生效（见下）。

---

## 五、验收结果（施工单 §9 逐条）

| # | 项 | 结果 | 证据 |
|---|---|---|---|
| 1 | `assembleDebug` | ✅ BUILD SUCCESSFUL | 26s |
| 2 | `testDebugUnitTest` | ✅ **268 个，0 失败 0 错误**（`--rerun-tasks` 全量重跑确认） | test-results XML 汇总 |
| 3 | 无 `keystore.properties` | ✅ | 已删，`git status` 无残留 |
| 4 | APK 体积记录 | ✅ +16.4 MB，与 ttf 压缩后大小吻合 | 见第三节 |
| 5 | `.sp` 全局搜索无遗漏 | ✅ 除 `AppTypography.kt` 与 `ScheduleScreen.kt` 那 7 处外零命中 | `grep -rnE "[0-9]+(\.[0-9]+)?\.sp\b"` |
| 6 | 装机冷启动无崩溃 | ✅ 安装 Success，`logcat -b crash` 无记录 | — |
| 7 | 逐页截图中英文都是 HarmonyOS Sans | ✅ 12 页（课表日/周、设置、外观、番茄钟、提示音表单、全屏倒计时、专注数据、学习统计、学习、生活、关于） | `docs/screenshots/font/` |
| 8 | 无字体混排 | ✅ `LocalTextStyle` 生效，各页未见同段混用 | 截图目视 |
| 9 | 页面大标题 24sp | ✅ 实测 24.0sp | 「课表」节点高 73px ÷ 1.16 ÷ 2.625 |
| 10 | 卡片标题 16–18sp / 正文 14sp | ✅ 17.1sp / 14.1sp | 「未登录」「登录后可以查看…」 |
| 11 | 辅助说明全部 ≥12sp | ✅ 12.2sp | 「累计专注」 |
| 12 | 课程格 ≥10sp 不溢出 | ⚠️ **未能目视确认** | 周视图课程格需登录教务账号才有数据，当前未登录，只见空态。代码已改到 10sp/13sp 行高，但溢出需真机有课表时复核 |
| 13 | 全屏倒计时数字不抖 | ✅ 宽度恒定 389px（01:45→01:40→01:36 三次采样 bounds 全等） | `countdown-tnum-5s.mp4` |
| 14 | 番茄钟倒计时数字不抖 | ✅ 宽度恒定 364px（24:23→24:20→24:16→24:13→24:10→24:07 六次采样 bounds 全等） | — |
| 15 | 深色背景非纯黑、文字非纯白 | ✅ `#0B0B0F` / `#E7E8ED` | PNG 像素取色 |
| 16 | 深色下无"暗底暗字" | ✅ 各页可读 | 深色 7 页截图 |
| 17 | 关于页能看到声明、链接可点 | ✅ | `09-关于-亮.png` |
| 18 | LICENSE 文件存在且完整 | ✅ 32768 字节，非空，包内与源文件字节一致 | `unzip -p` 比对 |

---

## 六、与施工单不符之处及处理

1. **APK 改前体积**：文档写 89.3 MB，实测 85.5 MB。以实测为准，差值方向一致。
2. **「真机」验收**：施工单 §9.6 指定 vivo `10AE5E0ADL0044M`。本轮该设备未连接（`adb devices` 只有模拟器 `emulator-5554`），全部验收在 AVD `pocket_test`（pixel_6 / android-35 / 420dpi / 1080×2400）上完成。截图与取色结论不受影响，但**真机仍需复测一遍**（尤其 §12 课程格溢出）。
3. **周视图课程格溢出（§9.12）**：未登录教务账号，无课程数据，无法目视确认 10sp 在 7 列并排时是否溢出。已按 10sp/13sp 落地并留待有数据时复核。
4. **修改文件数**：施工单 §11 说「修改 6 个文件」，实际改了 9 个 —— 多出 `values/themes.xml` 与 `values-night/themes.xml`（§5 要求加 `android:fontFamily`，文档正文提了但没计入清单）。
5. **`GlassTypography` 构造器**：文档写 `public class GlassTypography internal constructor(` → 改 `public constructor(`。Kotlin 里 `internal constructor` 与 `public constructor` 的写法都合法，已按文档字面改。

---

## 七、未覆盖的观察项（本轮不动，记录待议）

**glass-ui 的 `GlassColors` 深色文字色未同步柔化。**
`glass-ui/src/main/java/com/huelpocket/glassui/GlassColors.kt:92-94` 的 `DarkGlassColors` 里：

- `textPrimary = Color(0xFFF5F6FA)` —— 与柔化前的 `onBackground` 同值，仍是近纯白
- `textSecondary = Color(0xFFBCC0CC)`
- `textTertiary = Color(0xFF8C909E)`

app 模块有 13 处 `GlassTheme.colors.textPrimary`、29 处 `textSecondary`、32 处 `textTertiary` 在用（glass-ui 内部另有 4 处）。截图取色在深色表单页确实取到了 `#F5F6FA`。

**没改的原因**：施工单 §7 明确「只改这 3 个值」，§10.5 又禁止改表格外色值；`GlassColors` 属于另一个模块的另一套 token，不在本轮授权范围。若要统一，应作为独立一轮：把 `DarkGlassColors` 的 `textPrimary/Secondary/Tertiary` 分别对齐到 `#E7E8ED / #A6AAB6 / #8C909E`，并复查 glass-ui 内部的 4 处用法。

---

## 八、构建命令备查

```bash
export JAVA_HOME="D:/dev/jdk21"
export ANDROID_HOME="D:/dev/android-sdk"
./gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain
```

产物：`app/build/outputs/apk/debug/app-debug.apk`（101.9 MB）
