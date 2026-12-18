package com.leopilot.app

import android.app.Application
import android.content.Context
import android.os.Build
import com.cySdkyc.clx.Helper
import com.leopilot.app.drone.Drone
import com.leopilot.app.ui.initMaps
import com.leopilot.app.util.CrashReport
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
        val process = if (Build.VERSION.SDK_INT >= 28) getProcessName() else packageName
        CrashReport.install(this, process) // em todos os processos, inclusive os do SDK da DJI
        if (process != packageName) return
        Alarm.init(this)
        runCatching { initMaps(this) }
        // Uma falha ao iniciar o SDK da DJI não pode derrubar o app (ex.: sem internet na 1ª abertura)
        runCatching { Drone.init(this) }.onFailure { android.util.Log.e("LeoPilot", "SDK DJI", it) }
    }
}
