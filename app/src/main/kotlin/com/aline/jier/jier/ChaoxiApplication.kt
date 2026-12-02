package com.aline.jier.jier

import android.app.Application
import org.osmdroid.config.Configuration

class ChaoxiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Configuration.getInstance().userAgentValue = packageName
    }
}
