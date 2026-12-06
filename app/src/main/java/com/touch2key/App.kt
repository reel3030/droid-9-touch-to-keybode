package com.touch2key

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Load config into memory cache early.
        Prefs.loadConfig(this)
    }
}
