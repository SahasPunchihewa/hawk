package com.sahas.hawk

import android.app.Application
import com.sahas.hawk.data.Downloads
import com.sahas.hawk.data.Engine
import com.sahas.hawk.data.Settings

class HawkApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Settings.init(this)
        Downloads.init(this)
        Engine.init(this)
    }
}
