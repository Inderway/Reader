package com.atoz.reader

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.atoz.reader.ui.ReaderAppRoot
import com.atoz.reader.ui.theme.ReaderTheme
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 书架与目录页都是浅色纸面，固定深色系统栏图标，避免系统深色模式下图标看不清。
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val container = (application as ReaderApp).container
        // 启动路由只读这一次 kv，首帧前决定直接进阅读页还是书架。
        val startupState = runBlocking { container.settingsRepository.readStartupState() }
        // 在任何界面读到文件之前先做崩溃恢复：存在 PREPARED 事务时恢复备份或清理残留临时文件。
        val recoveryMessages = runBlocking(container.dispatchers.io) {
            container.transactionManager.recoverOnStart()
        }
        setContent {
            ReaderTheme {
                ReaderAppRoot(container, startupState, recoveryMessages)
            }
        }
    }
}
