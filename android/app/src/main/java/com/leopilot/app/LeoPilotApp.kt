package com.leopilot.app

import android.app.Application
import android.content.Context
import android.os.Build
import com.cySdkyc.clx.Helper
import com.leopilot.app.drone.Drone
import com.leopilot.app.ui.initMaps
import com.leopilot.app.util.Alarm

class LeoPilotApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // Exigido pelo DJI MSDK v5: carrega as classes do SDK antes de tudo
        Helper.install(this)
    }

    override fun onCreate() {
        super.onCreate()
        // O SDK da DJI abre processos auxiliares; só o processo principal inicializa o app
        val main = if (Build.VERSION.SDK_INT >= 28) getProcessName() == packageName else true
        if (!main) return
        Alarm.init(this)
        initMaps(this)
        Drone.init(this)
    }
}
