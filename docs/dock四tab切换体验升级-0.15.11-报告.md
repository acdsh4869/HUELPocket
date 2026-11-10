# 底部 dock 四 Tab 切换体验升级报告

版本：`0.15.11 (versionCode 80)`  
验收设备：vivo，1260×2800，Android release 包  
最终安装核对：`versionCode=80`、`versionName=0.15.11`

## 1. 实现范围

本轮功能改动只在 `app/src/main/java/com/huelpocket/app/ui/nav/AppNav.kt`；`app/build.gradle.kts` 仅按发版要求更新版本号。

- 四个 tab 的 composable 增加方向性过渡，统一为 `240ms + FastOutSlowInEasing`。
- 新页滑入距离为屏宽 25%，旧页滑出距离为屏宽 10%，同时轻淡入/淡出。
- 仅当过渡两端都是四个 tab 时启用；任一端为二级页时返回 `null`，继续走 NavHost 默认过渡。
- dock 改为单个 40dp 选中胶囊，`animateDpAsState + tween(220)` 滑动，无弹簧、无过弹。
- 图标 tint 使用 `animateColorAsState + tween(220)`；颜色只取 `selection/accent/textSecondary`。
- 未加缩放、模糊或新依赖；未改 `HorizontalPager`（原实现也未使用）、`switchTab`、BackHandler、红点、clickable、`DOCK_CLEARANCE` 和 WebView 布局。

## 2. 真机验收

### Tab 连切与方向

执行顺序：生活 → 学习 → 设置 → 总览 → 生活 → 设置 → 学习 → 总览 → 设置 → 生活 → 学习 → 总览，共 12 次。

- 最终能回到完整「总览」单页，四个 dock 入口均正常。
- 补拍「总览 → 设置」与「设置 → 总览」中间帧：正向旧页向左退，反向运动方向反转。
- 中间帧存在正常的短暂双页过渡；稳定后无双页卡死、白屏、双胶囊或胶囊残影。
- 录屏：`docs/anim/after-0.15.11-tabs.mp4`。
- 中间帧：`mid-forward-0.15.11.png`、`mid-reverse-0.15.11.png`。

### 二级页过渡

- 代码路径保持原行为：tab 与二级页之间不套用新增滑动，仍由 NavHost 默认 `fadeIn/fadeOut` 处理。
- 已执行「设置 → 外观 → 返回 → 生活」，并保存改后录屏 `after-0.15.11-subpage.mp4`。
- 改前基线仍为 `baseline-0.15.9-subpage.mp4`。本轮未引入新的二级页过渡参数。

### Tab 状态保持

- 在学习 tab 打开「预约座位」内部界面，切到生活再切回学习，仍停留在「预约座位」，标题、返回入口及 dock 均正常。
- 学习根页当前内容不足一屏，上滑前后坐标完全一致，因此「学习页滚动位置」在此数据状态下无可滚动位移可测；以内部界面状态恢复作为本轮实测项。
- 生活 tab 内保留的洗衣设备页也能随 tab 状态恢复；未进行洗衣或支付操作。

### 黑白双模式

- 在「配色与深色模式」手动锁定「始终深色」，完成 tab 连切及外观页进出；随后切回「始终浅色」并再次检查。
- 深色选中胶囊、图标及文字清晰；切回浅色后无深色残留、颜色错乱或突兀残影。
- 浅色胶囊仍使用原 `selection` token，未改透明度或引入硬编码颜色。
- 截图：`dark-0.15.11-mine.png`、`light-0.15.11-mine.png`；深色录屏：`after-0.15.11-dark.mp4`。

### 壁纸层

壁纸层仍在 NavHost 外部，本轮代码未触碰。当前设备未设置自定义课表壁纸，因此只完成代码路径核对，未声称完成自定义壁纸的像素级验收。

## 3. gfxinfo framestats 对照

同一设备、同一 12 次乱序连切，均开启 20 秒 screenrecord；先临时构建并安装保存的改前 `AppNav.kt` 基线包，采完后恢复最终源码、重新构建并装回最终包。

| 指标 | 改前基线 | 0.15.11 最终复测 |
|---|---:|---:|
| Total frames | 222 | 157 |
| Janky frames | 18（8.11%） | 13（8.28%） |
| P50 | 14ms | 13ms |
| P90 | 26ms | 26ms |
| P95 | 31ms | 34ms |
| P99 | 65ms | 117ms |

最终包较早一次同口径采样为 183 帧、11 帧 janky（6.01%），说明极端连切下存在运行间波动。结论仅为：本轮未出现功能性卡死，帧耗时大致处于基线同量级；不能宣称零掉帧，也不能宣称已有稳定的性能提升。P99 长尾仍需更大样本才能归因，screenrecord、UIAutomator 和极端无间隔输入均计入本次采样。

原始数据：

- `docs/anim/framestats-baseline-tabs.txt`
- `docs/anim/framestats-0.15.11-tabs.txt`
- `docs/anim/baseline-tabs.mp4`

## 4. GlassNavigationBar 是否统一

本轮不统一，保留两个实现：

1. `GlassNavigationBar.kt` 在 app 源码中没有调用点；它是带文字标签、64dp 高度、液滴拉伸和 spring 曲线的公共组件。
2. 当前 dock 是无文字、56dp 高度、40dp 圆形指示器，需求明确为 220ms tween 且无过弹。
3. 直接替换会改变布局、语义与运动曲线，超出本轮范围。两者已经共用 GlassTheme 颜色体系，无需为了「统一」再改 glass-ui。

## 5. 交付物

- 最终 APK：`app/build/outputs/apk/release/app-release.apk`
- 全量 diff：`docs/anim/AppNav-0.15.11.diff`（已排除 CRLF/LF 换行符噪声）
- 本报告：`docs/dock四tab切换体验升级-0.15.11-报告.md`

基线构建只用于测量；最终源码已与改后备份逐字节比对一致，设备最终装回 `0.15.11 (vc80)`。
