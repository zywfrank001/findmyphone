package com.findmyphone

import android.app.Application

class FindMyPhoneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Ringer.createChannel(this)
        Ringer.restoreVolumeIfNeeded(this)
    }
}
