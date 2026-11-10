# PayAct 白盒分析报告（阶段一）

- 时间：2026-10-31 21:20
- 目标 APK：`D:\pocket\pangguai\base.apk`（`com.qiekj.user` 1.137.0，versionCode 224，226 MB）
- 手机端实际版本：`1.137.0`（`lastUpdateTime=2026-08-24`）→ **与分析的 APK 一致**
- 结论状态：**根因已收敛到「PayAct 单实例复用」，但「未知设备」视图的触发条件未定位**

---

## 1. 工具与环境（与计划的偏差）

| 计划 | 实际 | 原因 |
|---|---|---|
| jadx 反编译 | **未完成** | 本机 `D:\pocket\jadx.zip` 是截断包（无 central directory）；重新从 GitHub 下载 116 MB，实测 30 KB/s，300 秒只下到 8.9 MB，不可用 |
| 替代手段 | `aapt2 dump resources/strings/xmltree` + 直接对 16 个 dex 做字节检索（UTF-8 / UTF-16LE / GBK） | 无需反编译即可回答「字符串在不在包内」「PayAct 的 manifest 属性」 |

若必须拿到反编译源码（用于第 5 项「官方内部调用点」），需要：
- 国内镜像下载 jadx，或
- 直接提供一个可用的 jadx 目录（`bin/jadx.bat` + `lib/*.jar`）

APK 若需重新从手机拉取：

```bash
adb shell pm path com.qiekj.user
# 输出形如 package:/data/app/~~xxx/com.qiekj.user-yyy/base.apk
adb pull /data/app/~~xxx/com.qiekj.user-yyy/base.apk D:\pocket\pangguai\base.apk
```

---

## 2. 「未知设备」的定位结果：**不在 APK 内**

| 检索范围 | 结果 |
|---|---|
| `aapt2 dump resources` | 无 `未知设备` |
| `aapt2 dump strings` | 无 |
| 16 个 dex（UTF-8） | **0 命中** |
| 全部 assets / res / lib（UTF-8） | 0 命中 |
| dex（UTF-16LE、GBK） | 0 命中 |
| 是否加固（jiagu/dexhelper/bangcle 等） | **未加固**，dex 正常 |
| 是否 Flutter / RN / uni-app | 否，纯原生 |

补充：`未知`、`设备` 两个词单独存在（分别出现在 9 / 8 个 dex 里），但**没有**「未知设备」这个完整词条。

**推论**：该文案不是本地资源，也不是本地硬编码。两种可能：
1. 由服务端下发（接口 `msg` / `deviceErrorMsg`）后渲染；
2. 是远程 H5 页面（WebView 加载），文案在服务端。

这直接导致计划中的「定位资源名 → 反查引用代码」**此路不通**，需要改走「抓当前页面的 URL / 抓接口返回」两条路（见第 6 节）。

---

## 3. PayAct 的 manifest 配置

```xml
<activity
    android:name="com.qiekj.user.ui.activity.pay.PayAct"
    android:exported="true"
    android:launchMode="2"          <!-- singleTask -->
    <!-- 未声明 taskAffinity，默认取包名 com.qiekj.user -->
/>
```

要点：
- `exported=true` → 我们可以直接拉起（已验证）
- **`launchMode=singleTask`** → 已有实例时不会新建，而是复用并投递 `onNewIntent`
- 没有自定义 `taskAffinity` → 与我们 App 的任务栈隔离靠 `FLAG_ACTIVITY_NEW_TASK`

---

## 4. 真机实验（今天 21:15–21:19，均为只读性质，无真实支付）

| # | 操作 | 结果 | 说明 |
|---|---|---|---|
| A | `am start PayAct`（**无任何 extras**） | 正常显示收银台，`合计 ¥` 为空 | 不报未知设备 |
| B | `am start PayAct --es orderNo <真订单>`（**不带 payMoney**） | 正常显示收银台，金额为空，倒计时 00:26 | 不报未知设备 |
| C | `am start PayAct --es orderNo 0000… --es payMoney 9.99`（**假订单号**） | 正常显示收银台，`合计 ¥9.99`，支付宝默认选中 | **PayAct 不校验订单是否存在** |
| D | 在 B 的实例仍在前台时，再次 `am start` 带全参数 | 系统提示 `Warning: Activity not started, intent has been delivered to currently running top-most instance.`，**金额仍是空** | **singleTask 复用坐实：新 extras 被忽略** |

结论：
1. 「未知设备」**不是**因为缺 `orderNo` / 缺 `payMoney` / 订单不存在；
2. PayAct 会**无条件**渲染收银台，只依赖传入的 extras；
3. 一旦 PayAct 实例已存在，后续拉起**不会更新界面状态**；
4. 因此「未知设备」只能是 **PayAct 内部进入过的某个错误视图**，被 singleTask 复用后一直停留 —— 用户看到的就是"怎么试都是老问题"。

---

## 5. 与我们代码的差异对照

`app/src/main/java/com/huelpocket/app/ui/life/PangguaiDeviceScreen.kt` → `openOfficialCashier()`

| 项 | 官方（PayAct 自身契约） | 我们的实现 | 差异 |
|---|---|---|---|
| component | `com.qiekj.user/.ui.activity.pay.PayAct` | 同 | 无 |
| action | 未设置 | 未设置 | 无 |
| extra `orderNo` | String | String | 无 |
| extra `payMoney` | String（两位小数） | String（`%.2f` + Locale.CHINA） | 无 |
| extra `orderId` | 非必需 | 额外传了同值 | 无害（实测不报错） |
| flags | 官方由内部调用，未取到（需 jadx） | `FLAG_ACTIVITY_NEW_TASK` | **待补**：官方调用点是否带 `SINGLE_TOP` / `CLEAR_TOP` 未知 |
| 前置状态 | 官方从自己的流程进入，通常没有残留实例 | 可能残留上一次实例 | **关键差异** |

**未完成**：计划第 5 项「官方 App 内部所有拉起 PayAct 的调用点（action/extras 类型/来源/flags）」需要反编译，当前 jadx 不可用，暂缺。

---

## 6. 下一步（阶段二/三 需要的数据）

要定位「未知设备」视图的触发条件，只有两条可行路径：

1. **抓页面来源**：复现时立刻执行
   ```bash
   adb shell dumpsys activity activities | grep -iE "payact|webview|h5"
   adb shell dumpsys window | grep mCurrentFocus
   ```
   若出现 `WebViewAct` / `ZYWebViewAct` 之类，说明是远程 H5 页；再抓 WebView 的 URL 即可定位服务端文案。
2. **抓接口返回**：复现瞬间用我们 App 的 token 调 `order/detail`、`pay/unify/prePay`，看 `msg` 里是否出现「未知设备」字样。

同时阶段三的三组对照实验仍然有效，但**优先级降低**：因为 D 实验已经证明「复用」是主要嫌疑，实验应聚焦「复用是否存在」而不是「时序」。

建议调整后的实验（等你确认再执行）：
- E1：每次拉起前先 `am force-stop com.qiekj.user`，连续 5 次从 App 内付款，记录失败次数
- E2：不 force-stop，连续 5 次，记录失败次数（预期失败率显著更高）
- E3：失败发生时立刻 `dumpsys` 抓前台 Activity，判断是 PayAct 还是 WebView

---

## 7. 阶段一结论（一句话）

「未知设备」不是参数问题、也不是订单问题，而是 **PayAct（singleTask）内部错误视图被复用**；文案来自服务端，因此下一步必须抓页面来源或接口返回，而不是继续猜 extras。
