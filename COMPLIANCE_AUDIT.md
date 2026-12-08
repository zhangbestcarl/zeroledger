# 零账 ZeroLedger 代码与合规审计

审计时间：2026-12-07　范围：全部 31 个 Kotlin 文件 + Gradle/Manifest/资源/CI

---

## A. 代码自检结果

### A1. 已修复的实质缺陷

| # | 问题 | 影响 | 修复 |
|---|---|---|---|
| 1 | `PremiumViewModel.setBudget` 对 `Flow` 调用 `.value` | **编译失败** | 改为 DAO `find(period,year,month)` 查询 |
| 2 | 设置限额时 `@Upsert` 撞 `unique index(period,year,month)` | 第二次保存限额崩溃 | 先按业务键查已有记录再 upsert |
| 3 | 设置页两个通道开关只写 DataStore，**不申请系统权限、不跳转设置页** | 用户开了开关功能仍不生效，且无任何提示 | 改为 `CaptureChannelCard`：实时读真实授权状态、一步直达系统页、附 ROM 差异引导；首页同步显示状态 |
| 4 | 无障碍 / 通知白名单只有 3 个支付 App + 3 个短信包 | 银行 App 全部识别不到 | 补 8 家银行包名，三处（常量 / manifest / rules.json）同步 |
| 5 | 每次解析都 `Regex(pattern)` 重新编译 | 单次解析耗时超标（目标 <15ms） | 正则预编译 + 无覆盖时复用 `RuleSet` 单例 |
| 6 | 对账报告只显示头部，不显示差异条目 | 用户看不到「缺失/重复/金额不符」 | 点击报告弹出差异明细对话框 |
| 7 | 无隐私政策同意流程 | 违反《个人信息保护法》告知同意要求 | 新增首启 `PrivacyConsentScreen`，未同意不进入主界面 |

### A2. 遗留问题跟踪

| # | 问题 | 状态 | 处理方式 |
|---|---|---|---|
| 1 | `MainViewModel.today` 的日期区间在 ViewModel 创建时固定，跨天不刷新 | ✅ 已修 | 改 `dayRangeFlow` + `flatMapLatest`，到下个本地零点自动重算 |
| 2 | App 已在前台时再次分享不弹解析框 | ✅ 已修 | `onNewIntent` 写入 `StateFlow<LaunchRequest>`，Compose 按 `requestId` 响应 |
| 3 | 长按编辑不支持改金额 | 🟡 部分 | 已支持改金额（识别错误最常见的就是金额）；改发生时间仍未做 |
| 4 | 磁贴/小组件的 `open_quick_add` 未被消费 | ✅ 已修 | 统一为 `MainActivity.EXTRA_QUICK_ADD`，进来直接弹快速记账 |
| 5 | 快速记账类别固定「餐饮」 | ✅ 已修 | 加 8 类类别选择器，与规则表类别对齐 |
| 6 | 权限被系统回收后无主动提示 | ⬜ 未修 | 首页一次性提示，仍待补 |
| 7 | `BudgetAlertWorker` 用 `Long * Float` 算阈值 | ✅ 已修 | 改 BigDecimal；同时修正「用当前月而非预算行自身年月算区间」「多预算共用同一通知 ID 互相覆盖」「每日重复提醒」三个连带缺陷 |

### A3. 编译与构建状态（已在 CI 实测）

`compileSdk 36` + AGP 8.9.2 + Kotlin 2.1.20 + KSP 2.1.20-1.0.31 组合已在 GitHub Actions 上实测通过，
run `47761330691` 全绿（13 个步骤全部 success），产出：

| 产物 | 包名 | 版本 | 大小 |
|---|---|---|---|
| `app-play-debug.apk` | `com.autoledger.zeroledger.play` | 1.0.0-play (code 1) | 83 MB |
| `app-cn-debug.apk` | `com.autoledger.zeroledger.cn` | 1.0.0-cn (code 1) | 83 MB |

体积主要来自 ML Kit bundled 中文模型与 4 个 ABI 的 `libsqlcipher.so`（arm64-v8a / armeabi-v7a / x86 / x86_64）。
若只需真机安装，可在 `defaultConfig` 加 `ndk { abiFilters 'arm64-v8a', 'armeabi-v7a' }` 省掉约 11 MB。

最新决策：**取消功能分级，全部功能免费开放**。已移除 Play Billing 与授权码依赖，
Manifest 不再申请 `INTERNET`。后又清理掉两个"声明了但代码从未调用"的权限
（`USE_BIOMETRIC`、`VIBRATE`）——声明不用的权限会让隐私政策无法自证。
当前权限清单：

```
POST_NOTIFICATIONS, RECEIVE_BOOT_COMPLETED,            ← 应用自身声明
WAKE_LOCK, FOREGROUND_SERVICE, ACCESS_NETWORK_STATE     ← WorkManager 注入
```

其中 `WAKE_LOCK` / `FOREGROUND_SERVICE` / `ACCESS_NETWORK_STATE` 由 WorkManager 注入，
`<applicationId>.<flavor>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` 是 AGP 为 targetSdk 33+
动态广播自行生成的签名级权限——都不构成对外索取。
**`INTERNET` / `BILLING` / `AD_ID` / `READ_SMS` / `RECEIVE_SMS` / `READ_CALL_LOG` /
`QUERY_ALL_PACKAGES` 均不存在**，且 `scripts/check_permissions.py` 已把这些从"允许"改为"禁止"，
一旦被依赖重新注入，CI 直接失败。

仍未覆盖的部分：三个采集通道（通知监听 / 无障碍节点树 / OCR 兜底）的实际识别率、功耗
与省电策略需持续真机验证。

### A4. 2026-12-08 加固（签名 / 导出 / 政策）

| # | 事项 | 处置 |
|---|---|---|
| 1 | release 缺 keystore 时静默回退 debug 签名 | 移除回退；新增 `verifyReleaseSigning` 挂在 `preReleaseBuild`，缺项即中断并打印修复指令。标准 debug keystore 口令公开，同证书同包名可覆盖安装并继承数据目录，属真实降级风险 |
| 2 | 无发布密钥 | 提供 `scripts/make_keystore.py`（Python 生成 PKCS12，无需 JDK）+ `docs/RELEASE_SIGNING.md`；预生成一份 RSA 4096 / 25 年的密钥，`keys/` 已加入 `.gitignore` |
| 3 | 导出为明文 CSV | 改为 PBKDF2-HMAC-SHA256(210k) + AES-256-GCM 容器（`.zlb`），密码由用户设置且不保存；私有目录最多保留 3 份并提供「清理导出文件」；附 `scripts/decrypt_backup.py` 供桌面端解密 |
| 4 | 隐私政策只有一句话弹窗 | 新增应用内整页政策（同意页与设置页均可进入），权限逐条说明；另出 `docs/PRIVACY_POLICY.md`（含英文摘要）与 `docs/STORE_COMPLIANCE.md`（无障碍声明、通知使用权说明、数据安全表单答案） |

尚未完成：workflow 里接签名步骤需要在 GitHub 网页上改 `.github/workflows/build.yml`
（本机令牌缺 `workflow` 权限，GitHub 拒绝任何该路径的写入）；可直接粘贴的片段放在
`docs/workflow-signing-snippet.yml`。

---

## B. 监管与合规风险矩阵

| 风险项 | 等级 | 说明 | 处置 |
|---|---|---|---|
| 工信部 App 备案 | **高（必做）** | 2023 年起国内上架必须完成 App 备案，未备案无法分发 | 用应用商店/云服务商通道提交，需域名与主体资质 |
| 无障碍权限审核 | **高** | 华为/小米/OPPO 对无障碍权限审核严格，纯工具类容易被拒；Google Play 需声明 + 视频演示 | 准备用途说明、演示视频；play 版默认关闭、核心功能不依赖（已实现） |
| 隐私政策与收集清单 | **高** | 必须有可访问的隐私政策 URL、第三方 SDK 清单、权限用途说明 | 已内置同意页；仍需把政策全文放到公网 URL 供商店填写 |
| 银行 App 无障碍风控 | **中高** | 部分银行 App 检测到无障碍服务会提示风险甚至限制功能 | 产品文案明确「仅读支付结果页」；不承诺 100% 银行覆盖 |
| 读取短信通知内容 | **中** | 未申请 READ_SMS，但实质读取短信文案，监管口径可能关注 | 白名单只含短信 App 的通知，不读会话列表；隐私政策单独说明 |
| 支付合规 | **无** | 已取消付费分级与内购，全部功能免费，无支付/授权服务 | 商店配置中不要填写任何内购商品 |
| 金融牌照 | **低** | 仅个人记账，不碰资金、不做代收付，不构成支付业务 | 宣传语避免「理财」「金融服务」等表述 |
| 数据出境 | **无** | 全部本地存储，无服务器 | — |
| 未成年人保护 | **低** | 非社交/游戏类，无充值抽卡 | 商店分级如实填写 |
| 「免费」表述 | **低** | 已全功能免费，但商店文案不应承诺永久不变更 | 统一写「全部功能免费开放，无内购」 |

---

## C. 支付宝 / 微信 是否需要应用授权

**结论：当前实现不需要任何支付宝、微信开放平台的应用授权（AppID / 商户号 / API 权限）。**

原因：

1. 我们**不调用**支付宝或微信的任何接口。数据来源是 Android 系统能力：
   - 通知使用权（`NotificationListenerService`）——用户授权给本 App；
   - 无障碍服务（`AccessibilityService`）——用户授权给本 App；
   - 屏幕截图——系统无障碍能力。
   这三者都与支付宝/微信无关，不需要它们批准。
2. 账单 CSV 是用户自己在支付宝/微信 App 内导出后，手动选择文件导入，全程不经过任何 API。
3. 反过来说，**如果想做「自动同步账单」，就必须走支付宝/微信开放平台**，而账单类接口对个人开发者基本不开放，需要企业资质与签约。当前方案是个人开发者唯一可行的路径。

需要注意的边界：

- 支付宝/微信的用户协议通常禁止「通过非官方渠道批量获取交易数据」。本 App 是**用户在自己设备上、为自己记账**，读取的是用户本人可见的界面内容，属于用户授权的范畴，风险可控；但不要做成「代他人记账」或「批量抓取」。
- 不要在产品中出现「官方合作」「对接支付宝」等误导性表述。
- 银行 App 的界面文字读取属于同类逻辑，但银行风控更敏感（见 B 表）。

---

## D. 上架前必做清单

**资质类**
- [ ] 完成 App 备案（工信部）
- [ ] 申请软件著作权（国内商店多数要求）
- [ ] 准备公网可访问的隐私政策页面
- [ ] 准备用户协议（全功能免费、无退款场景）

**商店配置类**
- [ ] Play Console：不要创建任何内购商品（全功能免费）
- [ ] Play Console：填写 Accessibility API 声明 + 录制演示视频
- [ ] Play Console：数据安全表单（声明本地存储、不收集）
- [ ] 国内商店：无障碍权限用途说明、权限清单

**技术类**
- [ ] CI 首次编译通过（当前未验证）
- [ ] 真机验证：通知监听延迟 ≤2s、无障碍 ≤3s
- [ ] 真机验证：银行 App（FLAG_SECURE）不崩溃、落待确认
- [ ] 真机验证：双通道同笔交易只入库一条
- [ ] 配置正式签名 keystore（环境变量注入，勿入库）
- [ ] 移除全部支付/授权代码后重新跑一遍权限白名单断言

**文案类**
- [ ] 统一使用「全部功能免费开放，无内购、无联网」
- [ ] 隐私政策明确：读什么、不读什么、存哪里、如何删除
- [ ] 避免「理财」「金融服务」「官方合作」等表述
