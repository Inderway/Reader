package com.atoz.reader

import android.app.Application
import com.atoz.reader.core.AppContainer

class ReaderApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
