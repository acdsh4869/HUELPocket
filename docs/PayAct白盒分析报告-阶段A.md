# PayAct 白盒分析报告（阶段 A：baksmali 反编译）

- 时间：2026-10-31 21:30
- 目标：`D:\pocket\pangguai\base.apk`（`com.qiekj.user` 1.137.0 / versionCode 224）
- 反汇编范围：`classes5.dex`（全包唯一包含 `Lcom/qiekj/user/ui/activity/pay/PayAct;` 的 dex，9621 个 smali）
- 工具：baksmali 2.5.2（阿里云 maven 直下，秒级完成，替代下载失败的 jadx）

依赖与命令（已跑通，可直接复用）：

```bash
# 依赖（全部来自 maven.aliyun.com，共 6 个 jar）
baksmali-2.5.2.jar dexlib2-2.5.2.jar util-2.5.2.jar \
guava-31.1-jre.jar jsr305-3.0.2.jar error_prone_annotations-2.14.0.jar jcommander-1.78.jar

# 反汇编单个 dex（不必整包，classes5 即够）
java -Xmx3g -cp "<上面6个jar用;连接>" org.jf.baksmali.Main d classes5.dex -o smali5
```

---

## 1. 官方拉起 PayAct 的唯一入口（结论：我们传的 extras 严重不全）

`PayAct` 有一个 `Companion.start()`，官方 App 内部全部走它（本次在 classes5 内找到 2 个调用点：`AttachOrderDetailAct`、`OrderDetailsAct`）。

```smali
.method public final start(
    Landroid/app/Activity;   # act
    Ljava/lang/String;      # shopId
    Ljava/lang/String;      # goodsId
    Ljava/lang/String;      # orderId
    Ljava/lang/String;      # orderNo
    Z                       # attach
    J                       # dTime
    Ljava/lang/String;      # payMoney
    Ljava/lang/String;      # categoryCode
)V
```

Intent 构造（`PayAct$Companion.smali` 第 72–81 行）：

```smali
new-instance v13, Landroid/content/Intent;
const-class v15, Lcom/qiekj/user/ui/activity/pay/PayAct;
invoke-direct {v13, v14, v15}, Landroid/content/Intent;-><init>(Landroid/content/Context;Ljava/lang/Class;)V
invoke-virtual {v13, v7,  v1}, Landroid/content/Intent;->putExtra(Ljava/lang/String;Ljava/lang/String;)  # shopId
invoke-virtual {v13, v8,  v2}, ...putExtra(...)   # goodsId
invoke-virtual {v13, v9,  v3}, ...putExtra(...)   # orderId
invoke-virtual {v13, v10, v4}, ...putExtra(...)   # orderNo
const-string v1, "attach"  → putExtra(String, Z)  # attach  布尔
const-string v1, "dTime"   → putExtra(String, J)  # dTime   长整型
...                        → putExtra(String, String)  # payMoney
...                        → putExtra(String, String)  # categoryCode
invoke-virtual {v0, v13}, Landroid/app/Activity;->startActivity(Landroid/content/Intent;)V
# 之后只有 overridePendingTransition，没有任何 addFlags
```

**要点**：官方**不设置任何 flags**；`dTime` 是 `long`；其余 6 个都是 `String`。

## 2. PayAct 怎么读这些 extras（以及复用机制的代码级证据）

构造函数里用 Kotlin 懒加载委托逐个读：

```smali
const-string/jumbo v3, "shopId"      → PayAct$special$$inlined$intent$1
const-string     v3, "goodsId"       → ...$intent$2
const-string     v3, "orderId"       → ...$intent$3
const-string     v3, "orderNo"       → ...$intent$4
const-string     v3, "attach"        → ...$intent$5
const-string     v3, "payMoney"      → ...$intent$6
const-string     v3, "dTime"         → ...$intent$7
const-string     v3, "categoryCode"  → ...$intent$8
```

每个 delegate 内部是 `Intent.getStringExtra(key)` / `getBooleanExtra` / `getLongExtra`。

**关键证据：`PayAct.smali` 里没有 `onNewIntent` 方法**（`grep onNewIntent` 无结果）。
配合 manifest 的 `launchMode=2`（singleTask）：

> 已存在实例时，新的 Intent 被系统投递给同一个实例，但 PayAct **没有重写 onNewIntent**，所以 extras 永远不会被重新读取 —— 界面停留在上一次的状态。

这就是「第一次出问题后，怎么试都是老问题」的机制，**代码级坐实**（阶段一只是真机现象，这次是源码证据）。

## 3. 「未知设备」到底从哪来（链路已完整打通）

```
PayAct 观察 PayModeVm.healthCheckData
   └─ PayModeVm.healthCheck()
        └─ ApiService.deviceCheck( mapOf("goodsId" to goodsId) )     # goodsId 就是 Intent 里的 extra
             └─ POST trade/check_device_status
                  └─ 返回 HealthCheckBean { health: Boolean, faultDesc: String, msgId: String }

health == false
   └─ PayAct.createObserver$lambda$19():
        invoke-virtual {p1}, HealthCheckBean;->getFaultDesc()
        invoke-direct {p0, p1}, PayAct;->showPopup(Ljava/lang/String;)V
             └─ showPopup() → new DeviceFaultPopup(activity, faultDesc) → XPopup 弹出
```

`DeviceFaultPopup` 的布局是 `res/layout/popup_device_fault.xml`，该布局里包含：

- `重新扫码`（按钮）
- `设备连接超时，请更换设备使用`（兜底文案，来自 PayAct 内的 const-string）

而**弹窗标题/正文用的是传进去的 `faultDesc`**，即**服务端下发**。

> 这解释了阶段一的结论「未知设备不在 APK 内」——它不是一个本地字符串，而是 `trade/check_device_status` 返回的 `faultDesc` 字段内容。

**所以「第一次」是这么来的**：PayAct 用我们传入的 `goodsId` 去调 `trade/check_device_status`；如果 `goodsId` 缺失/类型不对/与该订单不匹配，服务端判定「设备不合法」并回 `health=false` + `faultDesc="未知设备"`，PayAct 立刻弹这个框。

## 4. 我们的实现 vs 官方契约（逐项差异）

`app/src/main/java/com/huelpocket/app/ui/life/PangguaiDeviceScreen.kt` → `openOfficialCashier()`

| extra | 官方类型 | 官方是否传 | 我们是否传 | 差异判定 |
|---|---|---|---|---|
| `shopId` | String | ✅ | ❌ | **缺失** |
| `goodsId` | String | ✅ | ⚠️ 传过，但用的是 **Long** | **类型错误**：PayAct 调 `getStringExtra("goodsId")` 会得到 `null` |
| `orderId` | String | ✅ | ✅（同 orderNo） | 无 |
| `orderNo` | String | ✅ | ✅ | 无 |
| `attach` | Boolean | ✅ | ❌ | 缺失（默认 false，普通单可接受） |
| `dTime` | Long | ✅（官方调用点传 `0`，见 `const-wide/16 v1, 0x0`） | ❌ | 缺失（默认 0，等价） |
| `payMoney` | String | ✅ | ✅（`%.2f`） | 无 |
| `categoryCode` | String | ✅（如 `"00"`） | ❌ | **缺失** |
| flags | 无 | — | `FLAG_ACTIVITY_NEW_TASK` | 差异（官方无 flags，从自己的 Activity 直接 start） |

**最可能的直接原因**：`goodsId` 用 `Long` 传 → `getStringExtra` 返回 `null` → `trade/check_device_status` 的 `goodsId` 为空 → 服务端回 `health=false`、`faultDesc="未知设备"` → 弹框；`singleTask` 复用使这个状态一直留着。

（另一处可能：`shopId` 缺失导致后续支付/校验分支异常，但健康检查只用到 `goodsId`。）

## 5. 附带发现（对修复有用）

- 官方 `start()` 后只调用 `overridePendingTransition(0x7f01000d, 0x7f01000e)`，没有任何 flag —— 说明**复用是官方预期行为**，官方从不重复拉起同一个 PayAct。
- `PayAct` 在支付成功/失败路径里大量调用 `finish()`，所以正常流程下实例会被销毁；只有**中途被切走/异常**时才会残留。
- 我们目前「拉起后立刻 `onPaid()` 切回生活页」的做法，会让 PayAct 处于“被切到后台但没 finish”的状态 —— 这正是残留实例的来源。

## 6. 阶段 A 结论

1. **官方契约是 8 个 extras，我们只传了 2 个（还错传了 1 个类型）** —— 这是「未知设备」第一次出现的直接原因；
2. **PayAct 没有 `onNewIntent`** —— 这是它一旦出错就“怎么试都错”的原因；
3. 弹窗文案来自 `trade/check_device_status` 的 `faultDesc` 字段 —— 解释了为什么 APK 里搜不到这四个字。

## 7. 建议的下一步（等你确认）

**先做 E0（比 B/C 更快出结论，零改代码）**：用 adb 传**官方全套 extras**（goodsId 用字符串）连续拉起 3 次，观察是否还弹「未知设备」：

```bash
adb shell am force-stop com.qiekj.user
adb shell am start -n com.qiekj.user/com.qiekj.user.ui.activity.pay.PayAct \
  --es shopId '202210041319240000015642885391' \
  --es goodsId '1100472264' \
  --es orderId '<订单号>' --es orderNo '<订单号>' \
  --ez attach false --el dTime 0 --es payMoney '2.50' --es categoryCode '00'
```

- 3 次全部正常 → 结论成立，阶段 D 的修复就是「补全 extras + goodsId 用字符串」
- 仍出现「未知设备」 → 按 B 协议取证，重点抓 `trade/check_device_status` 的实际返回

> 注：我刚才试过一次（dTime=0、attach=false），PayAct 启动后**立刻退出回到桌面**，没有停留。这个现象需要按 B 协议抓一次（可能是 healthCheck 失败后自动 finish，也可能是 force-stop 后冷启动的时序问题），暂不作为结论。
