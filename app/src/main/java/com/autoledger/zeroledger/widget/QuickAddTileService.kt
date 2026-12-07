package com.autoledger.zeroledger.widget

import android.content.Intent
import android.service.quicksettings.TileService
import com.autoledger.zeroledger.MainActivity
import dagger.hilt.android.AndroidEntryPoint

/** 通道3：快捷设置磁贴，下拉通知栏点一下进入快速记账 */
@AndroidEntryPoint
class QuickAddTileService : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_QUICK_ADD, true)
        }
        try {
            startActivityAndCollapse(intent)
        } catch (e: Exception) {
            // 部分 ROM 上该 API 行为不一致，回退到普通启动
            startActivity(intent)
        }
    }
}
