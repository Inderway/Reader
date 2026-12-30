package com.atoz.reader.ui.common

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner

/**
 * 依赖清单里没有 lifecycle-viewmodel-compose，这里直接用 ViewModelProvider 从当前 Activity 取或创建 ViewModel。
 */
@Composable
fun <VM : ViewModel> rememberViewModel(
    clazz: Class<VM>,
    key: String? = null,
    create: () -> VM,
): VM {
    val context = LocalContext.current
    val owner = remember(context) {
        var current: Context = context
        while (current is ContextWrapper && current !is ViewModelStoreOwner) {
            current = current.baseContext
        }
        current as? ViewModelStoreOwner ?: error("Context chain has no ViewModelStoreOwner")
    }
    return remember(owner, key) {
        val factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return create() as T
            }
        }
        val provider = ViewModelProvider(owner, factory)
        if (key == null) provider[clazz] else provider[key, clazz]
    }
}
