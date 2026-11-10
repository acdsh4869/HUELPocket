# PayAct「未知设备」根因分析报告

> 阶段 A（baksmali 反编译）+ 阶段 E0（真机对照实验）
> 时间：2026-10-31 21:55
> 目标：`com.qiekj.user` 1.137.0（versionCode 224，与手机端一致）
> 分析对象：`D:\pocket\pangguai\base.apk` → `classes5.dex`（9621 个 smali）

---

## 0. 结论摘要（先看这三条）

1. **「未知设备」不是本地文案，是服务端下发的 `faultDesc`**
   调用链：`PayAct` → `PayModeVm.healthCheck()` → `ApiService.deviceCheck(mapOf("goodsId" to ...))` → `POST trade/check_device_status` → 返回 `HealthCheckBean{health, faultDesc}`；`health=false` 时 `PayAct.showPopup(faultDesc)` → `DeviceFaultPopup`。
   所以整包搜不到「未知设备」这四个字（dex/resources/assets/UTF-16/GBK 全部 0 命中）。

2. **触发条件是「支付请求参数不全」，不是「订单不存在」**
   官方 `PayAct.Companion.start()` 传 **8 个 extras**：`shopId / goodsId / orderId / orderNo / attach(Boolean) / dTime(Long) / payMoney / categoryCode`。
   我们只传了 `orderNo / orderId / payMoney` 三个 → 收银台能渲染（它只读 extras 显示金额），但**点「去支付」时支付请求缺少 shopId/goodsId/categoryCode，被判无效**，服务端回 `faultDesc="未知设备"`。

3. **「怎么试都是老问题」是 singleTask + 没有 onNewIntent 造成的**
   `PayAct` 在 manifest 里 `launchMode=2`（singleTask），而 `PayAct.smali` **没有 `onNewIntent` 方法**。实例一旦存在，后续 Intent 只被投递、extras 永不重读，界面停在上一次的错误态。

---

## 1. 官方契约（反编译证据）

### 1.1 唯一入口

官方 App 内部全部通过 `PayAct.Companion.start()`（classes5 内 2 个调用点：`AttachOrderDetailAct`、`OrderDetailsAct`）：

```smali
.method public final start(
    Landroid/app/Activity;  # act
    Ljava/lang/String;     # shopId
    Ljava/lang/String;     # goodsId
    Ljava/lang/String;     # orderId
    Ljava/lang/String;     # orderNo
    Z                      # attach
    J                      # dTime
    Ljava/lang/String;     # payMoney
    Ljava/lang/String;     # categoryCode
)V
```

Intent 构造（`PayAct$Companion.smali` 72–81 行）：

```smali
new-instance v13, Landroid/content/Intent;              # Intent(Context, PayAct.class)
invoke-virtual {v13, v7,  v1}, Intent;->putExtra(String,String)   # shopId
invoke-virtual {v13, v8,  v2}, ...                                # goodsId
invoke-virtual {v13, v9,  v3}, ...                                # orderId
invoke-virtual {v13, v10, v4}, ...                                # orderNo
const-string v1, "attach" → putExtra(String, Z)                   # Boolean
const-string v1, "dTime"  → putExtra(String, J)                   # Long
...                        → putExtra(String, String)             # payMoney / categoryCode
invoke-virtual {v0, v13}, Landroid/app/Activity;->startActivity(Landroid/content/Intent;)V
```

**没有 `addFlags`**，之后只调用 `overridePendingTransition`。

### 1.2 PayAct 如何读取

构造函数里用 8 个懒加载委托：

| key | delegate | 读取方式 |
|---|---|---|
| shopId | `PayAct$special$$inlined$intent$1` | getStringExtra |
| goodsId | `...$intent$2` | getStringExtra |
| orderId | `...$intent$3` | getStringExtra |
| orderNo | `...$intent$4` | getStringExtra |
| attach | `...$intent$5` | getBooleanExtra |
| payMoney | `...$intent$6` | getStringExtra |
| dTime | `...$intent$7` | getLongExtra |
| categoryCode | `...$intent$8` | getStringExtra |

`grep onNewIntent PayAct.smali` → **无结果**。

### 1.3 manifest

```xml
<activity android:name="com.qiekj.user.ui.activity.pay.PayAct"
          android:exported="true"
          android:launchMode="2" />   <!-- singleTask，未声明 taskAffinity -->
```

---

## 2. 「未知设备」的完整链路

```
PayAct 观察 PayModeVm.healthCheckData
  └ PayModeVm.healthCheck()
      └ ApiService.deviceCheck( mapOf("goodsId" to <Intent extra>) )
          └ POST trade/check_device_status
              └ HealthCheckBean { health:Boolean, faultDesc:String, msgId:String }

health == false
  └ PayAct.createObserver$lambda$19()
      └ getFaultDesc() → showPopup(faultDesc)
          └ new DeviceFaultPopup(activity, faultDesc) → XPopup
```

弹窗布局：`res/layout/popup_device_fault.xml`，内含「重新扫码」与兜底文案「设备连接超时，请更换设备使用」；**标题文字用的是传入的 `faultDesc`**，即服务端内容。

另一处兜底：`PayAct` 内硬编码 `设备连接超时，请更换设备使用`（`syncNum` 递减到 0 时触发），与本次问题无关但共用同一个弹窗。

---

## 3. E0 真机实验（决定性）

### 3.1 环境

- 机器：17 号（`goodsId=1100472264`，`shopId=202210041319240000015642885391`，`orgId=200067443`，`categoryCode=00`，当时 `remainTime=0` 空闲）
- 订单：`0120261031192537092513`（快洗 ¥2.50）、`0120261031191657563899`（桶自洁 ¥0.00）

### 3.2 变量隔离（每轮先 `force-stop com.qiekj.user`，3 秒后取 `mCurrentFocus`）

| 组合 | 结果 |
|---|---|
| `orderNo + payMoney + goodsId` | PayAct 停留 ✅ |
| `orderNo + payMoney + shopId` | PayAct 停留 ✅ |
| `orderNo + payMoney + goodsId + shopId + categoryCode + attach` | PayAct 停留 ✅ |
| 上面再加 `--el dTime 0` | **PayAct 立刻 finish，回到桌面** ❌ |
| 最初三轮「全套 + dTime 0」 | 三轮全部回到桌面 ❌ |

**结论：`dTime` 传 0 会让 PayAct 立即退出**；正确做法是**不传 dTime**（缺省不传 = 正常）。

### 3.3 端到端验证（全套 extras，无 dTime）

用 0 元桶自洁订单 `0120261031191657563899`：

```
拉起 → 收银台「余额支付 · 合计 ¥0.00」
点「去支付」→ 跳转 com.qiekj.user.ui.activity.scan.DeviceStartupAct
            → 页面显示：使用中 · 剩余时间 5:54 · 17号 · 桶自洁 ¥0.00 · 订单编号 0120261031191657563899
```

**机器真的启动了，全程没有「未知设备」。**

### 3.4 顺带暴露的第二个 bug

回到我们的 App，「我的洗衣机」显示：

```
17 · 桶自洁 · 本地计时 5 分钟 · 已结束
```

原因：我把订单 `createTime`（19:16）当成计时起点，而这单 21:43 才付款，算出来早已结束。计时起点应改为「首次观测到该订单处于进行中的时刻」。

---

## 4. 根因定论

| # | 根因 | 证据 | 影响 |
|---|---|---|---|
| 1 | **extras 不全**：缺 `shopId`、`goodsId`、`categoryCode`（`attach`/`dTime` 可缺省，但 `dTime` 不能传 0） | 反编译契约 + E0 变量隔离 + 0 元单端到端成功 | 点「去支付」时支付请求无效 → 服务端 `faultDesc="未知设备"` |
| 2 | **singleTask 复用 + 无 `onNewIntent`** | manifest `launchMode=2`；`PayAct.smali` 无 `onNewIntent`；实测第二次拉起金额不更新 | 一旦进过错误态，后续拉起都不刷新，表现为「怎么试都是老问题」 |
| 3 | 计时基准错（附加问题） | 21:43 付款后显示「已结束」 | 倒计时显示错误 |

---

## 5. 当前代码状态（重要：**未构建、未装机**）

按你的指令已停止动手，只做了源码修改，**没有生成新 APK、也没有安装**：

- 源码已改（`PangguaiDeviceScreen.kt` / `PangguaiClient.kt` / `PangguaiMine.kt` / `LifeScreen.kt`）：
  1. `MachineDetail` 增加 `shopId`、`categoryCode` 解析
  2. `openOfficialCashier()` 改为传 8 个 extras（`goodsId` 用 String，`attach=false`，**不传 dTime**）
  3. 新增 `dumpCashierIntent()`：把 component / flags / 每个 extra 的 key+类型+值 / orderNo / 时间戳写入
     `/sdcard/Android/data/com.huelpocket.app/files/cashier_intent.txt`
  4. 付款后不再立刻切回生活页（避免把 PayAct 晾在后台）
  5. 计时起点改为「首次观测到进行中的时刻」
- `app/build.gradle.kts` 已改 `versionCode = 69`
- **但 `app-release.apk` 仍是 19:41 的旧包（0.14.5），手机里仍是 0.14.3**

> 也就是说：现在手机上的行为仍是旧的，本次修复**尚未生效**。

---

## 6. 尚未完成（下一步清单）

1. **构建 + 装机 + 核对 versionName**（JAVA_HOME 必须用正斜杠，否则静默失败装旧包——这个坑今天踩过两次）
2. **连测 10 次回归**：同一台空闲机器连续付款 10 次，要求零「未知设备」、零残留死页
3. **`FLAG_ACTIVITY_CLEAR_TASK` 重测**：历史「更糟」结论来自旧包年代，需用新构建重测一次（理论上配合正确 extras 后可能不再需要）
4. **`dTime` 语义确认**：官方 smali 里我读到 `const-wide/16 v1, 0x0`，但实测传 0 会立刻退出；说明寄存器对应关系读错了，需要再核一遍官方到底传什么（当前策略是不传）
5. **未支付订单清理**：测试期间账号里累积了多笔未支付订单（0 元桶自洁若干 + 2.5 元快洗数笔），需去胖乖「我的订单」取消
6. **计时精度**：目前是「首次观测到进行中 + 模式分钟数」，与机器面板可能差十几秒（轮询间隔导致）

---

## 7. 复现与验证命令（供后续使用）

```bash
# 全套 extras 拉起（不传 dTime）
adb shell am force-stop com.qiekj.user
adb shell am start -n com.qiekj.user/com.qiekj.user.ui.activity.pay.PayAct \
  --es shopId '202210041319240000015642885391' \
  --es goodsId '1100472264' \
  --es orderId '<订单号>' --es orderNo '<订单号>' \
  --ez attach false --es payMoney '0.00' --es categoryCode '00'

# 取证三件套
adb shell dumpsys window | grep mCurrentFocus
adb shell dumpsys activity activities | grep -iE "payact|webview"
adb shell screencap -p /sdcard/err.png && adb pull /sdcard/err.png

# 我们发出的 Intent（装机后）
adb pull /sdcard/Android/data/com.huelpocket.app/files/cashier_intent.txt
```

---

## 8. 一句话总结

「未知设备」= **少传 3 个 extras 导致支付请求无效 + singleTask 复用把错误态锁死**；官方契约已反编译拿到（8 个 extras、无 flags、无 `onNewIntent`），端到端用 0 元单验证通过（机器真的启动、倒计时 5:54），修复代码已写好但**尚未构建装机**。
