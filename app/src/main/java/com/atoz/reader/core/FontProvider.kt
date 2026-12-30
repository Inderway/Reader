package com.atoz.reader.core

import android.content.Context
import android.graphics.Typeface

class FontProvider(context: Context) {
    private val appContext = context.applicationContext

    private data class LoadedFont(val typeface: Typeface, val id: String)

    // 字体文件约 8MB，进程内只解析一次；失败时退回系统 serif，避免阅读界面无法启动。
    private val loaded: LoadedFont by lazy {
        runCatching {
            LoadedFont(Typeface.createFromAsset(appContext.assets, READING_FONT_ASSET), READING_FONT_ID)
        }.getOrElse {
            LoadedFont(Typeface.SERIF, FALLBACK_FONT_ID)
        }
    }

    val readingTypeface: Typeface get() = loaded.typeface
    val readingFontId: String get() = loaded.id

    companion object {
        const val READING_FONT_ASSET = "fonts/SourceHanSansCN-Medium.otf"
        const val READING_FONT_ID = "SourceHanSansCN-Medium"
        private const val FALLBACK_FONT_ID = "serif"
    }
}
