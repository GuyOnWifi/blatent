package com.blatant.latent

import android.app.Application
import com.blatant.latent.data.Prefs
import com.blatant.latent.data.local.AppDatabase

class LatentApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppDatabase.instance = AppDatabase.get(this)
        Prefs.init(this)
    }
}