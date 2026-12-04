package com.mlmvpn.lite

import android.app.Application

class MlmApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // engine log gets a fresh page per process start
        XrayEngine.stop()
    }
}
