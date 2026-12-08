package com.autoledger.zeroledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 应用内整页隐私政策。
 *
 * 与首次启动的同意页分开：同意页是"要求你确认的几个要点"，这里是完整条款。
 * 内容全部对着代码核对过（权限清单、采集范围、加密方式、导出行为），
 * 不写"可能收集"这类含糊表述——含糊的条款在应用商店审核和事后举证时都不顶用。
 */
private data class PolicySection(val title: String, val body: String)

private const val POLICY_VERSION = "1.0"
private const val POLICY_DATE = "2026-12-08"

private val SECTIONS: List<PolicySection> = listOf(
    PolicySection(
        "一句话说明",
        "零账是本机记账工具：账目只存在你自己的手机里，应用没有任何联网能力，" +
            "没有账号、广告、统计和崩溃上报。"
    ),
    PolicySection(
        "一、我们读取什么",
        "仅在你主动开启对应开关后读取，且只读文字、不点击、不滑动、不代替你操作任何应用。\n\n" +
            "· 通知读取（可选）：只接收支付宝、微信、云闪付、短信应用和 8 家银行 App 的通知，" +
            "提取标题/正文里的金额与商户。其他应用的通知在代码第一行就被丢弃，不解析、不入库。\n" +
            "· 屏幕识别（可选，默认关闭）：只在上述支付/银行 App 的页面上读取屏幕文字，" +
            "用于通知被折叠、读不到金额时兜底。截图仅在本机内存中交给离线 OCR，用完立即释放，不保存、不上传。\n" +
            "· 手动录入与分享：你自己输入，或从其他应用点「分享到零账」的文本/图片。"
    ),
    PolicySection(
        "二、我们不读取、也不做的事",
        "· 不读取聊天记录、通讯录、通话记录、相册、位置、剪贴板。\n" +
            "· 不申请 READ_SMS / READ_CALL_LOG / READ_CONTACTS / 位置 / 读取已安装应用列表等权限。\n" +
            "· 不申请 INTERNET 权限——没有它，应用在系统层面就无法建立任何网络连接。\n" +
            "· 不上传、不出售、不共享你的账目；不接入广告、统计、崩溃收集类 SDK。\n" +
            "· 没有账号体系，不需要手机号、邮箱或实名信息。"
    ),
    PolicySection(
        "三、数据存在哪里、怎么保护",
        "· 账目保存在应用私有目录的 SQLCipher 加密数据库（AES-256）中，整库加密，不是只加密个别字段。\n" +
            "· 数据库口令是安装时随机生成的 32 字节，由 Android Keystore 里的密钥包裹后保存；" +
            "该 Keystore 密钥不可导出、不随备份离开本机。因此即使拿到库文件也打不开。\n" +
            "· 应用私有目录对其他应用不可读（Android 沙箱），需要 root 才能触碰。\n" +
            "· 已关闭系统云备份与 adb 备份（allowBackup=false）：数据不会进 Google 云备份，也不会被 adb 导出。\n" +
            "· 代价是：卸载应用或换机时数据不会自动保留，需要你先导出备份。"
    ),
    PolicySection(
        "四、权限用途逐条说明",
        "① 通知使用权（系统设置里手动开启）\n" +
            "   用途：识别付款通知自动记账。不开启时应用只能手动记账，其他功能不受影响。\n\n" +
            "② 无障碍服务（系统设置里手动开启，默认关闭）\n" +
            "   用途：支付页文字识别兜底。仅接收白名单内 16 个应用的页面事件；" +
            "不执行点击/手势（未声明 canPerformGestures），不监听按键。\n\n" +
            "③ 通知（POST_NOTIFICATIONS）\n" +
            "   用途：超支提醒、待确认提醒。全部为本机生成，不经任何服务器推送。\n\n" +
            "④ 开机启动（RECEIVE_BOOT_COMPLETED）\n" +
            "   用途：重启后重新排定每日统计任务。不驻留后台进程。\n\n" +
            "⑤ WAKE_LOCK / FOREGROUND_SERVICE / ACCESS_NETWORK_STATE\n" +
            "   来源：Android 官方 WorkManager 组件自动声明。本应用没有网络任务，" +
            "这三项只用于保证定时任务能在息屏时跑完。"
    ),
    PolicySection(
        "五、数据会不会离开手机",
        "只有一种情况会：你自己点「导出加密备份」。\n\n" +
            "· 导出内容使用 AES-256-GCM 加密，密钥由你设置的备份密码经 PBKDF2 派生，密码只在你手上，我们不保存也无从获取。\n" +
            "· 忘记备份密码无法恢复，这是加密的必然结果。\n" +
            "· 备份文件保存在应用私有目录，最多保留最近 3 份，也可随时在设置页一键清理。\n" +
            "· 你把它分享到网盘/聊天工具，就等同于把加密文件交给了那个渠道——密码强度决定它的安全性。"
    ),
    PolicySection(
        "六、你的删除权",
        "· 设置页「一键销毁全部数据」：删除本机全部账目、待确认记录、规则覆盖与统计留存。\n" +
            "· 设置页「清理导出文件」：删除私有目录里的全部备份文件。\n" +
            "· 关闭采集通道：通知读取/屏幕识别可随时在系统设置里关掉，关掉即不再读取。\n" +
            "· 卸载应用：应用私有目录随卸载被系统清除。\n" +
            "以上操作都是即时、彻底、不可撤销的，我们不保留任何副本（因为本来就没有副本）。"
    ),
    PolicySection(
        "七、第三方组件",
        "应用使用了以下开源/官方组件，均为本机运行，不对外传输数据：\n" +
            "· AndroidX / Jetpack Compose / Hilt / Room —— 界面与数据框架。\n" +
            "· SQLCipher for Android（Zetetic）—— 数据库加密。\n" +
            "· ML Kit 文字识别（bundled 版）—— 离线 OCR，模型随安装包分发，不调用云端接口。\n" +
            "除此之外没有广告、统计、推送、支付、社交类 SDK。"
    ),
    PolicySection(
        "八、未成年人",
        "本应用不面向未成年人定向提供服务，也不收集年龄、身份等信息。" +
            "若未成年人在监护人指导下使用，账目数据同样只保存在本机。"
    ),
    PolicySection(
        "九、政策更新",
        "版本 $POLICY_VERSION（生效日期 $POLICY_DATE）。\n" +
            "若后续版本新增权限或改变数据处理方式，会在升级时重新征求同意，" +
            "并同步更新本页与应用商店的隐私政策。历史版本可在项目仓库中查阅。"
    ),
    PolicySection(
        "十、联系方式",
        "开发者：零账（个人开发者）\n" +
            "隐私相关问询与数据问题反馈：通过应用商店页面提供的开发者联系方式，或项目仓库的 Issue 提交。\n" +
            "我们会在 15 个工作日内回复。"
    )
)

@Composable
fun PrivacyPolicyScreen(onBack: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) { Text("返回") }
                Spacer(Modifier.weight(1f))
                Text(
                    "版本 $POLICY_VERSION · $POLICY_DATE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.padding(horizontal = 6.dp))
            }
            ThinDivider()
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text("零账 隐私政策", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    "本政策说明零账（ZeroLedger）如何处理你的信息。核心原则只有一条：" +
                        "账目属于你，留在你的手机上。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                SECTIONS.forEach { section ->
                    PolicyCard(section)
                    Spacer(Modifier.height(10.dp))
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun PolicyCard(section: PolicySection) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Column {
            Text(section.title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                section.body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ThinDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
}

/**
 * 全屏承载隐私政策。
 * 用 Dialog + usePlatformDefaultWidth=false 而不是普通弹窗：
 * 政策正文长，普通 AlertDialog 的宽度会把行压得很碎，而且会被底部导航栏截断。
 */
@Composable
fun PrivacyPolicyDialog(onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        PrivacyPolicyScreen(onBack = onDismiss)
    }
}
