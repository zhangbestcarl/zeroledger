# 零账（ZeroLedger）隐私政策

**生效日期：2026-12-08**
**版本：1.0**
**适用版本：ZeroLedger 1.0.0 及后续版本（Android）**

> 应用内「隐私政策」页与本文件内容一致（`app/src/main/java/com/autoledger/zeroledger/ui/PrivacyPolicy.kt`）。
> 修改任一处必须同步另一处。

## 一、总则

零账是一款**本地记账工具**。本政策说明我们如何处理你的信息。核心原则只有一条：
**账目属于你，留在你的手机上。**

零账没有账号体系，不要求你提供手机号、邮箱或任何身份信息；应用**不申请 `INTERNET` 权限**，
在 Android 系统层面无法建立任何网络连接。

## 二、我们处理哪些信息

### 2.1 你主动提供的信息

- 你手动录入的记账内容：金额、时间、收支方向、商户名、类别、备注。
- 你从其他应用通过「分享到零账」发送的文本或图片。
- 你在设置中选择的偏好：通道开关、OCR 开关、超支提醒开关。

### 2.2 经你授权后自动获取的信息

| 来源 | 获取内容 | 前置条件 |
|---|---|---|
| 通知读取 | 支付宝、微信、云闪付、短信应用、8 家银行 App 通知的标题与正文文字 | 你必须在系统设置中手动开启「通知使用权」 |
| 屏幕识别（无障碍） | 上述支付/银行 App 页面上的文字；必要时截取当前屏幕交给离线 OCR | 你必须在系统设置中手动开启无障碍服务（默认关闭） |

**范围限制是代码级的**：通知监听在读取任何内容之前先比对 14 个包名的白名单，不匹配立即返回；
无障碍服务在 `accessibility_service_config.xml` 中以 `android:packageNames` 声明 16 个包名，
系统只在这些应用产生界面事件时才回调。

### 2.3 我们不处理的信息

不读取、不申请、不存储：聊天记录、通讯录、通话记录、短信数据库、相册、位置、剪贴板、
已安装应用列表、设备标识符（IMEI/Android ID/广告 ID）、生物识别信息。

## 三、信息如何存储与保护

- **加密存储**：账目保存在应用私有目录的 SQLCipher 数据库（AES-256 整库加密）。
- **密钥保护**：数据库口令为安装时随机生成的 32 字节，由 Android Keystore 中的
  AES-GCM 密钥加密后保存；该 Keystore 密钥不可导出、不随备份离开设备。
- **沙箱隔离**：应用私有目录对其他应用不可读，访问需 root。
- **不参与备份**：`android:allowBackup="false"`、`fullBackupContent="false"`，
  数据不进入系统云备份，也无法通过 `adb backup` 导出。
- **保留期限**：数据保留至你删除为止。我们不做任何归档、不做冷备份、不留服务器副本
  （因为不存在服务器）。

## 四、信息是否对外提供

**不提供。** 零账不存在数据上传链路：

- 无 `INTERNET` 权限，无法建立网络连接；
- 不集成广告、统计、推送、崩溃上报、支付、社交类 SDK；
- 无账号系统，不存在"同步到云端"的功能。

唯一的数据外流场景是你**主动**导出备份：

- 导出内容使用 AES-256-GCM 加密，密钥由你设置的备份密码经 PBKDF2-HMAC-SHA256
  （210,000 次迭代）派生；
- 备份密码不保存在任何地方，我们无从获取；忘记密码无法恢复；
- 备份文件保存在应用私有目录（最多保留最近 3 份），分享给第三方渠道等同于你把该加密文件交给该渠道。

## 五、权限用途逐条说明

| 权限 | 是否普通权限 | 用途 | 拒绝后的影响 |
|---|---|---|---|
| `POST_NOTIFICATIONS` | 是 | 超支提醒、待确认提醒；全部本机生成 | 收不到提醒，记账功能不受影响 |
| `RECEIVE_BOOT_COMPLETED` | 是 | 开机后重新排定每日统计任务 | 定时统计需等下次手动打开应用 |
| `WAKE_LOCK` / `FOREGROUND_SERVICE` / `ACCESS_NETWORK_STATE` | 是 | 由 Android 官方 WorkManager 自动声明，用于保证定时任务在息屏时完成 | 无（本应用不含网络任务） |
| 通知使用权（`BIND_NOTIFICATION_LISTENER_SERVICE`） | 否，需在系统设置手动开启 | 识别付款通知自动记账 | 只能手动记账 |
| 无障碍服务（`BIND_ACCESSIBILITY_SERVICE`） | 否，需在系统设置手动开启，默认关闭 | 支付页文字识别兜底；只读文字，**不执行点击、手势、按键** | 部分页面读不到金额时会转为"待确认" |

应用不申请 `INTERNET`、`READ_SMS`、`RECEIVE_SMS`、`READ_CALL_LOG`、`READ_CONTACTS`、
`ACCESS_FINE_LOCATION`、`QUERY_ALL_PACKAGES` 等权限。CI 脚本 `scripts/check_permissions.py`
会对合并后的 Manifest 做白名单断言，多声明一个权限即构建失败。

## 六、你的权利

- **访问与导出**：随时在设置页导出全部账目（加密备份）。
- **更正**：任意记录可修改金额、类别、时间、商户。
- **删除**：设置页「一键销毁全部数据」删除本机全部账目与统计留存；
  「清理导出文件」删除全部备份文件；卸载应用时系统清除私有目录。
- **撤回授权**：通知读取与屏幕识别可随时在系统设置中关闭，关闭后立即停止读取。
- **拒绝的后果**：拒绝任何非必需权限，其余功能仍可正常使用，不会降低可用性作为惩罚。

以上操作即时生效且不可撤销，我们不保留副本。

## 七、第三方组件

| 组件 | 用途 | 是否联网 |
|---|---|---|
| AndroidX / Jetpack Compose / Hilt / Room | 界面与数据框架 | 否 |
| SQLCipher for Android（Zetetic） | 数据库加密 | 否 |
| ML Kit 文字识别（bundled 版） | 离线 OCR，模型随安装包分发 | 否 |

除上述组件外无其他第三方 SDK。

## 八、未成年人保护

本应用不面向未成年人定向提供服务，不收集年龄、身份信息。若未成年人在监护人指导下使用，
账目数据同样仅保存在本机。监护人如认为未成年人未经同意使用本应用，可直接卸载，
数据随卸载清除。

## 九、政策变更

政策更新时同步提升版本号与生效日期。若后续版本新增权限或改变数据处理方式，
升级后会在应用内重新征求同意，并同步更新应用商店页面与本文件。
历史版本可在项目仓库的提交记录中查阅。

## 十、联系方式

- 开发者：【填写：开发者/主体名称】
- 隐私问询邮箱：【填写：联系邮箱】
- 项目仓库：【填写：仓库地址，或删除本行】

我们会在收到问询后 15 个工作日内回复。

---

## English Summary (for store review reference)

ZeroLedger is an offline, on-device expense tracker. It declares **no `INTERNET` permission**,
so it cannot transmit any data. Expense records are stored in an AES-256 encrypted SQLCipher
database whose passphrase is generated on-device and wrapped by a non-exportable Android
Keystore key. Android cloud backup and `adb backup` are disabled.

Optional data sources, each requiring explicit user action in system settings:

- **Notification access**: reads notification title/body text only from a hard-coded allowlist of
  14 payment, SMS and banking apps; all other notifications are dropped before any parsing.
- **Accessibility service** (off by default): reads on-screen text on an allowlisted set of
  payment/bank apps to recover amounts missed by notifications. It performs no clicks, gestures,
  or key injection. Screenshots are processed in-memory by bundled (fully offline) ML Kit OCR and
  released immediately; they are never persisted.

Data leaves the device only when the user explicitly exports a backup, which is encrypted with
AES-256-GCM using a user-chosen passphrase (PBKDF2-HMAC-SHA256, 210k iterations). No analytics,
advertising, crash-reporting or payment SDKs are included. Data deletion is immediate and complete
via the in-app "destroy all data" action, or by uninstalling the app.
