package com.leopilot.app.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.leopilot.app.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro de falhas: grava toda exceção não tratada (em qualquer processo do app, inclusive os do SDK da DJI)
 * e, na abertura seguinte, junta isso com o motivo de saída que o próprio Android guarda
 * (inclusive falhas nativas e travamentos), para mostrar na tela e enviar ao desenvolvedor.
 */
object CrashReport {
    private fun dir(c: Context) = File(c.filesDir, "crash").apply { mkdirs() }
    private val fmt get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun install(context: Context, process: String) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                File(dir(context), "crash_${System.currentTimeMillis()}.txt").writeText(
                    "Falha Java em ${fmt.format(Date())}\nProcesso: $process\nThread: ${thread.name}\n${header()}\n\n$sw"
                )
            }
            prev?.uncaughtException(thread, e)
        }
    }

    private fun header() = "App ${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    /** Falhas novas desde a última leitura (arquivos + histórico do Android). Vazio se nada aconteceu. */
    fun collectNew(context: Context): String? {
        val sp = context.getSharedPreferences("leopilot", Context.MODE_PRIVATE)
        val since = sp.getLong("crashSeen", 0L)
        val parts = mutableListOf<String>()
        dir(context).listFiles()?.sortedBy { it.name }?.forEach { f ->
            if (f.lastModified() > since) parts += f.readText().take(12000)
        }
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.getHistoricalProcessExitReasons(context.packageName, 0, 10)
                .filter { it.timestamp > since && it.reason in setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE) }
                .forEach { x ->
                    val kind = when (x.reason) {
                        ApplicationExitInfo.REASON_CRASH -> "Falha Java"
                        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Falha nativa (biblioteca C/C++)"
                        ApplicationExitInfo.REASON_ANR -> "Travamento (ANR)"
                        else -> "Falha na inicialização"
                    }
                    val trace = runCatching { x.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                    parts += "$kind em ${fmt.format(Date(x.timestamp))}\nProcesso: ${x.processName}\n${header()}\nDescrição: ${x.description}\n" +
                        (trace?.let { "\n" + it.take(15000) } ?: "")
                }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n\n==========\n\n")
    }

    fun markSeen(context: Context) {
        context.getSharedPreferences("leopilot", Context.MODE_PRIVATE).edit().putLong("crashSeen", System.currentTimeMillis()).apply()
        dir(context).listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 7L * 86400_000 }?.forEach { it.delete() }
    }
}
