# 上架声明文案（可直接粘贴到 Play Console / 国内商店后台）

本文件是**提交表单时用的答复稿**，不是给用户看的条款。用户可见版本见
`docs/PRIVACY_POLICY.md` 与应用内「隐私政策」页。

---

## 一、Google Play：Accessibility API 声明

> Play 会就 `AccessibilityService` 的使用单独发问卷。以下为逐题作答（英文为提交用原文）。

**Q1. Describe how your app uses the Accessibility API.**

> ZeroLedger is an offline expense tracker. When the user explicitly enables our
> AccessibilityService (it is **off by default**), it reads on-screen text on a fixed allowlist of
> payment and banking apps (`android:packageNames` in `accessibility_service_config.xml`, 16
> packages) to recover the transaction amount when the corresponding payment notification is
> collapsed or does not contain an amount. The text is parsed locally by an on-device rule engine
> and stored in an AES-256 encrypted local database.
>
> The service performs **no** clicks, gestures, key injection or app automation: it does not
> declare `canPerformGestures`, does not request `flagRequestFilterKeyEvents`, and never dispatches
> accessibility actions. It reads text only, and only after the user opts in.

**Q2. Is this use required for accessibility purposes (assistive technology for users with disabilities)?**

> No. This is a convenience feature for sighted users; it is not an assistive technology and is not
> marketed as one. The app remains fully usable without it: with the service disabled, users can
> add transactions manually, and any transaction whose amount cannot be read is placed in a
> "pending confirmation" list rather than guessed.

**Q3. Could this functionality be achieved another way?**

> Yes, and it already is. The primary capture path is the **notification listener**, which covers
> the same apps with far lower power consumption. The Accessibility path only fills the gap when a
> notification carries no amount (e.g. "支付成功" without a figure). Users can also paste payment
> text or add transactions manually. Because the feature is optional, the Accessibility component
> is **disabled at install time in the Google Play build** (`accessibilityEnabled = false` for the
> `play` flavor) and can only be enabled from our settings screen.

**Q4. Video demonstration**

> 【录制要点】1) 设置页展示"屏幕识别（备用）"为关闭状态 → 2) 点开系统无障碍页启用 →
> 3) 在支付宝付款成功页触发一次识别，界面出现"待确认 → 确认" → 4) 回到设置页关闭服务。
> 全程不出现点击/自动操作他应用的动作。时长 30~60 秒，英文标注。

**风险提示**：Play 对非辅助用途的无障碍 API 审核较严，存在被拒可能。若被拒，
建议的降级方案是仅在 `play` flavor 中彻底移除无障碍组件（保留通知读取），
`cn` 渠道继续保留——构建配置已支持这种拆分（`manifestPlaceholders.accessibilityEnabled`）。

---

## 二、通知使用权（Notification Access）用途说明

> 用于 Play 数据安全表单的"其他"说明、以及国内商店的权限说明弹窗：

> 零账使用通知使用权读取**支付与银行类应用**的付款通知，自动记一笔账。
> 读取范围由代码内白名单限定为 14 个包名（支付宝、微信、云闪付、3 个短信应用、8 家银行 App），
> 不在白名单内的通知在解析前即被丢弃，不读取内容、不存储。
> 不读取聊天记录、验证码用途之外的个人信息；通知文字仅在命中"金额+支付"关键词时入库。
> 该权限需用户在系统设置中手动授予，可随时撤销。撤销后应用仍可正常手动记账。

补充说明（审核可能追问"为什么需要短信应用"）：
短信应用在白名单内是因为**银行扣款短信**是最可靠的账目来源之一；短信通知文本在内存中
经过关键词筛选，不匹配即丢弃，不做任何留存。

---

## 三、Google Play 数据安全表单（Data safety）逐项答案

Play 对"收集（collect）"的定义是**数据离开设备传输出去**。本应用无 `INTERNET` 权限，
不具备任何传输能力，因此以下按此填报：

| 表单项 | 填报 |
|---|---|
| Does your app collect or share any of the required user data types? | **No** |
| 说明（可选，建议填写以降低审核疑问） | App declares no INTERNET permission; all data stays in an AES-256 encrypted local database. Optional backup export is encrypted with a user-chosen passphrase. |
| Is all of the user data collected by your app encrypted in transit? | N/A（无传输）→ 若无 N/A 选项，选 **Yes** 并在说明中写明无网络能力 |
| Do you provide a way for users to request that their data is deleted? | **Yes** — 应用内「一键销毁全部数据」，并可在设置页清理导出文件 |
| Data deletion request URL | 可不填；若必填，指向隐私政策页面或仓库 Issue 地址 |
| Does your app contain ads? | **No** |
| Is your app directed at children? | **No** |
| 是否使用广告 ID / 设备标识符 | **No**（未声明 `AD_ID` 权限，未集成任何广告或归因 SDK） |
| 是否使用加密 | 是（静态数据 AES-256；传输不适用） |

---

## 四、国内 Android 商店（华为 / 小米 / 应用宝等）要点

1. **隐私政策链接**：必须可公开访问。把 `docs/PRIVACY_POLICY.md` 发布到仓库 Pages 或
   自有站点，填到后台"隐私政策地址"。
2. **首次启动同意**：已实现——同意页在隐私闸门之前，未勾选不可进入主界面，
   且同意前**不订阅任何数据库流、不采集任何数据**。
3. **拒绝后的可用性**：拒绝隐私政策时应用直接退出，不进入"降级模式"（符合国内监管口径）。
4. **权限逐项说明**：应用内「隐私政策 → 四、权限用途逐条说明」已逐条列出用途与拒绝影响，
   商店要求"申请前告知"时可直接引用。
5. **第三方 SDK 目录**：按 `docs/PRIVACY_POLICY.md` 第七节填报（仅 3 类，全部离线）。
6. **敏感权限说明**：通知使用权与无障碍服务需在后台"权限说明"里单独填写用途，
   文案见本文件第二、一节。
7. **未成年人**：按"不面向未成年人"填报。

---

## 五、必须补齐的占位内容

以下占位符出现在 `docs/PRIVACY_POLICY.md`，提交前必须替换：

- 【填写：开发者/主体名称】
- 【填写：联系邮箱】
- 【填写：仓库地址，或删除本行】

应用内政策页（`PrivacyPolicy.kt`）第十节写的是"通过应用商店页面提供的开发者联系方式"，
不硬编码邮箱，因此无需改动；但这条要求后台联系方式必须真实可填。

> 缺失联系方式是隐私政策被商店直接驳回的最常见原因之一。
