package com.autoledger.zeroledger

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.autoledger.zeroledger.ui.AppNavigation
import com.autoledger.zeroledger.ui.theme.ZeroLedgerTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 通道3：从其他 App 分享文本进来，复用同一解析引擎
        val sharedText = if (Intent.ACTION_SEND == intent?.action) {
            intent.getStringExtra(Intent.EXTRA_TEXT)
        } else null
        setContent {
            ZeroLedgerTheme {
                AppNavigation(initialShareText = sharedText)
            }
        }
    }
}
