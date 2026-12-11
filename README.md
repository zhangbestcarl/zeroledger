# 零账 ZeroLedger

零录入自动记账 Android App。付款后自动识别金额/商户/时间/渠道/类别，数据仅存本机加密数据库。

> **重要决策变更（已获用户确认）**
> 原设计要求「严禁 INTERNET 权限、零联网」。新增 19.9 元高级版后，用户明确选择「全联网 IAP」。
> 因此 INTERNET 权限为**正式豁免**，仅用于 play flavor 的 Play Billing 与 cn flavor 的授权码校验；
> 记账主链路（采集、解析、入库、导出）全部离线可用，飞行模式下功能不受影响。

---

## 一、构建与下载

本机无 JDK / Android SDK / Gradle，**无法在此机器上直接编译**。构建走 GitHub Actions：

1. 把 `ZeroLedger/` 目录推送到一个 GitHub 仓库。
2. 在 Actions 页手动触发 `Build ZeroLedger APK`（或 push 自动触发）。
3. 构建完成后，在 run 页面底部 Artifacts 下载 `zeroledger-apks`，内含：
   - `app-play-debug.apk`（Google Play 渠道）
   - `app-cn-debug.apk`（国内渠道，默认开启无障碍组件）

CI 会自动生成 Gradle wrapper、安装 Android 16 SDK、跑单元测试、校验权限白名单，并用 aapt2 dump 最终 APK。

**签名说明**：release 构建**不再回退 debug 签名**——缺签名材料会在 `preReleaseBuild` 阶段直接失败并列出缺项（标准 debug keystore 口令公开，同证书同包名可覆盖安装并继承数据目录，属真实降级风险）。生成密钥与配置 Secrets 见 [`docs/RELEASE_SIGNING.md`](docs/RELEASE_SIGNING.md)。CI 产出的 `*-debug.apk` 仅用于安装验证。

---

## 二、功能地图

全部功能免费开放，无内购、无订阅、无联网。

| 模块 | 状态 |
|---|---|
| 通知监听自动识别收支 | ✅ |
| 无障碍节点树 + OCR 兜底（play 版默认关闭，可在设置页开启） | ✅ |
| 手动补记（磁贴 / 小组件 / 分享文本 / 分享截图） | ✅ |
| **截图识别 → 可编辑草稿 → 确认入账（v1.1.1 修复：识别到内容却补记不进账）** | ✅ |
| **账单文件导入（支付宝、微信；CSV 与 XLSX；GBK 自动识别）** | ✅ |
| **收支分析（月度切换、类别构成、每日趋势、商户排行）** | ✅ |
| 待确认队列、去重、审计日志 | ✅ |
| 加密备份导出（AES-256-GCM，密码自持）+ 自动清理旧备份 | ✅ |
| **从加密备份恢复（.zlb，v1.1.2）——换机/重装的迁移闭环** | ✅ |
| 月度/年度支出限额与超出提醒 | ✅ |
| 目标攒钱计划 | ✅ |

---

## 三、截图补记的数据流（v1.1.1）

截图识别**不再依赖规则引擎**，改为「预填 + 人工确认」：

```
分享截图 / 相册选图 → ML Kit 离线 OCR → ScreenshotOcr.draft()（纯文本 → 草稿）
    → ScreenshotDraftDialog（金额/商户/类别/收支/渠道 全可改）
    → 用户点「保存入账」 → manualAdd（置信度 1.0，直接 CONFIRMED）
```

为什么要绕开规则引擎：`RuleSet` 要求「渠道锚点 + 强金额」，弱金额只在锚点**之后** 12 字内取数；
支付成功页的 OCR 顺序常常是「¥25.00 / 支付成功」，金额在锚点之前，于是解析返回 null，
`ingest` 把整段文本写进 `candidates` 表——而这张表没有界面入口。用户看到的就是
「内容识别出来了，但补记不进账」。

草稿抽取规则（`data/parser/ScreenshotOcr.kt`，7 条回归测试在 `ScreenshotOcrTest.kt`）：

| 情况 | 处理 |
|---|---|
| 金额在关键词之前 | 带 `¥/￥/元` 的强匹配一律先收集，不限位置 |
| OCR 吞掉货币符号 | 强匹配为空时退化为「小数形态」弱匹配 |
| 页面同时有余额/已优惠 | 金额前 8 字内出现「余额/优惠/立减…」则剔除该候选 |
| 多个候选 | 按「金额关键词邻近度 → 数值大小」排序 |
| 「收款方 星巴克」 | 判**支出**：收款方是我付钱的对象，不能按「收款」判收入 |
| 完全没有金额 | 仍弹表单，金额留空并要求手填，保存按钮置灰 |
| 识别不到文字 | 明确提示 + 一键转到「手动记一笔」 |

写操作反馈统一走 Snackbar（`vm.message` 此前只 emit、界面无人接收，也是「点了没反应」的一部分）。

---

## 四、三通道与线程模型

```
通道1 NotificationListenerService（主线程）→ 包名白名单 → 关键词快筛 → IngestPipeline
通道2 AccessibilityService（主线程）→ 包名白名单 → 关键词快筛 → 节点树(depth≤30) → OCR(仅缺金额时, API34+) → IngestPipeline
通道3 Tile / Widget / 分享 / 常驻通知 → IngestPipeline

IngestPipeline（Default→IO）：BigDecimal 解析 → 置信度 → sha256 指纹 → 邻近窗口查重 → Room 事务(写交易+审计) → <0.6 进待确认
```

无障碍服务**只读不注入**：未声明 `canPerformGestures`，无 `dispatchGesture` / `performAction`。银行 App 的 FLAG_SECURE 窗口截图失败时，落候选队列并进入待确认，绝不猜测金额。

---

## 五、里程碑验收自测清单

### M1 工程骨架 + 数据层 + 四屏
- [ ] CI 成功产出两个 flavor 的 APK
- [ ] 冷启动后四屏可切换，底部导航正常
- [ ] 手动记一笔 1,234.56 元，流水页显示精确金额
- [ ] 飞行模式下手动记账可用
  ```
  adb shell cmd connectivity airplane-mode enable
  adb install -r app-play-debug.apk
  ```
- [ ] 相册选一张支付宝「支付成功」截图 → 表单预填金额与商户 → 保存后流水页出现该笔（v1.1.1 回归点）

### M2 通知监听 + 解析引擎
- [ ] 授权通知监听后，支付宝付款通知 2 秒内入库
  ```
  adb shell cmd notification allow_listener com.autoledger.zeroledger.play/com.autoledger.zeroledger.capture.LedgerNotificationListenerService
  adb shell dumpsys notification --noredact | grep -i listener
  ```
- [ ] 单元测试全绿：`./gradlew testPlayDebugUnitTest`
- [ ] 「尾号1234」不被误判为金额
- [ ] 低置信度记录显示红点并进入待确认

### M3 无障碍 + 去重合并
- [ ] 开启无障碍后，微信支付结果页 3 秒内入库
  ```
  adb shell settings put secure enabled_accessibility_services com.autoledger.zeroledger.play/com.autoledger.zeroledger.capture.LedgerAccessibilityService
  adb shell settings put secure accessibility_enabled 1
  ```
- [ ] 同一笔交易被两个通道捕获，数据库只有一条，sources 含两个通道
- [ ] 银行 App（FLAG_SECURE）不崩溃，落入待确认
- [ ] 单次节点遍历日志 < 15ms：`adb logcat -s A11yCapture`

### M4 对账 / 导出 / 双 flavor / 上架
- [ ] 导出 CSV 用 Excel 打开中文不乱码（UTF-8 BOM）
- [ ] 导入支付宝/微信账单 CSV 能识别差异三类
- [ ] 功耗自检页展示近 7 天数据
- [ ] 权限白名单断言通过：
  ```
  python3 scripts/check_permissions.py app/build/intermediates/merged_manifest/playDebug/AndroidManifest.xml
  aapt2 dump badging app-play-debug.apk | grep uses-permission
  ```
- [ ] play flavor 未授予无障碍时，全部核心功能可用

---

## 六、需要你手动完成的系统操作

1. **授权通知监听**：设置 → 通知 → 通知使用权 → 开启零账。
2. **授权无障碍**（可选/实验）：设置 → 无障碍 → 已下载的服务 → 零账。play flavor 需先在设置页动态启用组件。
3. **Play 控制台配置商品**：创建一次性商品 ID `premium_lifetime`，价格 ¥19.90。
4. **签名**：配置正式 keystore（见第一节）。
5. **国内授权服务**：部署 `LICENSE_ENDPOINT` 并替换地址。

---

## 七、Google Play Accessibility API 声明文案

> 本应用使用 AccessibilityService 读取支付宝、微信及银行 App 支付结果页面上的文字，用于自动识别交易金额、商户与时间并记账。
> 该服务**不执行点击、手势注入或任何自动化操作**，不代用户操作设备；不读取白名单应用之外的任何界面内容。
> 所有采集到的信息仅保存在本机加密数据库中，**不上传、不共享给第三方**。
> 核心记账功能在该权限未授予时可通过通知监听与手动入口完整使用，该权限不是使用应用的前提条件。

## 八、隐私政策要点

不收集、不上传、不共享。数据位置：本机 `ledger.db`（SQLCipher 加密，密钥由 Android Keystore 包裹）。联网仅发生在用户主动购买/激活高级版时。一键删除入口：设置 → 一键销毁全部数据。

---

## 九、换机与升级：数据怎么迁移

### 先说清一个前提：为什么升级会丢数据

- `android:allowBackup="false"` + `fullBackupContent="false"`：**没有系统云备份可依赖**（隐私换来的代价）。
- debug 包的签名由 CI runner 现场生成的 `debug.keystore` 决定，**每次构建的密钥都不同**。
  系统因此拒绝覆盖安装（`INSTALL_FAILED_UPDATE_INCOMPATIBLE`），只能先卸载；卸载会连同
  `/data/data/<包名>/` 里的加密库一起删掉。
- 导出文件默认落在应用私有目录 `files/exports/`（`ExportResult` 的 `FileProvider` 分享出去的那个），
  **只点「导出」不分享到外部，卸载后同样会消失**。

### 唯一可靠的迁移路径（v1.1.2 起闭环）

| 步骤 | 在哪个版本上做 | 操作 |
|---|---|---|
| 1 | **旧版** | 设置 → 导出加密备份（.zlb）→ 在系统分享面板里存到「文件 / 微信收藏 / 云盘」。**必须分享出去**，留在应用私有目录等于没备份。 |
| 2 | 装新版 | 若提示签名冲突，先卸载旧版（数据已在上一步导出）。 |
| 3 | **新版** | 设置 → 从备份恢复（.zlb）→ 选那份文件 → 输入导出时设的密码 → 提示「新增 N 笔」。 |

- 重复恢复是安全的：恢复走与账单导入同一条写入路径（`LedgerRepository.importParsed`），
  按「金额 + 时间 + 商户 + 渠道」指纹去重，重复的计入「已有」而不是再插一份。
- 恢复到哪个包就只影响哪个包：`play` 与 `cn` 是两个 applicationId，沙箱互不相通，跨 flavor 迁移也要走这条路径。
- 密码是 PBKDF2-HMAC-SHA256（210 000 次）+ AES-256-GCM，**忘记密码无解**——头部不含任何明文账目信息，这是设计取舍。

### 只有明文 CSV、没有 App 的兜底路径

在电脑上解密（脚本与 App 的容器格式严格一致）：

```bash
python scripts/decrypt_backup.py 备份文件.zlb            # 交互输入密码
python scripts/decrypt_backup.py 备份文件.zlb -o 账目.csv  # 或直接指定输出
```

得到的 CSV 可直接在 App 的「对账 → 导入历史账单」里导入（v1.1.2 起表头识别支持
`时间 / 方向 / 金额(元) / 商户`，方向不会再被全判成支出）。差异：类别会按商户重新推断，
而不是保留原值——想要原样请用 App 内的「从备份恢复」。

### 彻底避免以后再卸载

把 CI 的 debug 签名固定下来（提交一份固定 debug keystore，或改用私有 release keystore 签名），
之后覆盖安装即可保留数据。二者的安全取舍见 `docs/RELEASE_SIGNING.md`。
