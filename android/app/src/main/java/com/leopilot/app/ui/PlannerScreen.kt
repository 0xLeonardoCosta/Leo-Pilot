package com.leopilot.app.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.GeolocationPermissions
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewModelScope
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Endereço do planejador (o mesmo site). */
/** Abre o planejador já na janela de novo voo. */
const val NEW_MISSION = "__new__"

const val PLANNER_URL = "https://0xleonardocosta.github.io/Leo-Pilot/"
private const val PLANNER_HOST = "0xleonardocosta.github.io"

/**
 * Planejador de missões dentro do app: o mesmo planejador do site, com o Google Drive do app.
 * Tudo o que o site faz (criar, editar, renomear, duplicar, excluir, exportar) funciona aqui;
 * as missões salvas ficam no celular na hora e vão ao Drive.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PlannerScreen(vm: AppViewModel, openMissionId: String?, onExit: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var fileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    // o trabalho da ponte (envio ao Drive) continua mesmo depois de sair da tela
    val alive = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { alive.set(false); webView?.destroy() } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        fileCallback?.onReceiveValue(uri?.let { arrayOf(it) } ?: emptyArray())
        fileCallback = null
    }

    // Voltar: dentro de uma missão, volta para a lista do planejador; na lista, salva o que falta e sai
    fun exit() {
        val w = webView ?: return onExit()
        w.evaluateJavascript("(window.__lp && window.__lp.flush) ? window.__lp.flush() : null") { }
        Handler(Looper.getMainLooper()).postDelayed({ onExit() }, 600)
    }
    BackHandler {
        val w = webView
        if (w == null) onExit()
        else w.evaluateJavascript("(window.__lp && window.__lp.back) ? window.__lp.back() : false") { r -> if (r != "true") exit() }
    }

    // fundo branco como o painel do planejador: a faixa do notch fica limpa (sem o céu do app)
    Box(Modifier.fillMaxSize().background(Aero.Surface)) {
        Box(Modifier.fillMaxSize().safeArea()) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                WebView(ctx).apply {
                    // sem isso o WebView mede a página com altura 0 (vh = 0): mapa e lista somem
                    layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.setGeolocationEnabled(true)
                    settings.mediaPlaybackRequiresUserGesture = true
                    settings.allowFileAccess = false
                    // sem internet: usa a cópia do planejador guardada da última vez
                    settings.cacheMode = if (online(ctx)) WebSettings.LOAD_DEFAULT else WebSettings.LOAD_CACHE_ELSE_NETWORK
                    PlannerBridge(this, vm, activity, alive) { exit() }.attach()
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                            val u = req.url
                            if (u.scheme == "https" && u.host == PLANNER_HOST) return false
                            // links externos (ajuda do Google, mapas) abrem no navegador
                            runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, u)) }
                            return true
                        }
                        override fun onPageFinished(view: WebView, url: String?) {
                            loading = false
                            when (openMissionId) {
                                null -> {}
                                NEW_MISSION -> view.evaluateJavascript("setTimeout(() => window.__lp && window.__lp.newMission(), 300)", null)
                                else -> view.evaluateJavascript("setTimeout(() => window.__lp && window.__lp.open(${JSONObject.quote(openMissionId)}), 300)", null)
                            }
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                            if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR)
                                android.util.Log.w("LeoPilotPlanner", "${m.message()} (${m.sourceId()}:${m.lineNumber()})")
                            return false
                        }
                        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback) {
                            callback.invoke(origin, Uri.parse(origin ?: "").host == PLANNER_HOST, false)
                        }
                        override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                            fileCallback?.onReceiveValue(null)
                            fileCallback = cb
                            picker.launch("*/*") // KML / GeoJSON
                            return true
                        }
                    }
                    setBackgroundColor(if (Aero.dark) 0xFF121A24.toInt() else android.graphics.Color.WHITE)
                    loadUrl("$PLANNER_URL?app=android&tema=${if (Aero.dark) "escuro" else "claro"}")
                    webView = this
                }
            })
            if (loading) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Aero.AquaDark)
                Spacer(Modifier.height(10.dp))
                Text("Abrindo o planejador…", color = Aero.Ink)
            }
        }
    }
}

private fun online(ctx: Context): Boolean {
    val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

/**
 * Ponte JavaScript ↔ app. O Android só cria o objeto LeoPilotNative em páginas do endereço do
 * planejador e informa a origem de cada mensagem; mensagens de iframes são ignoradas.
 * Pedido: {id, method, args}. Resposta: {id, ok, payload}.
 */
private class PlannerBridge(
    private val web: WebView,
    private val vm: AppViewModel,
    private val activity: Activity?,
    private val alive: java.util.concurrent.atomic.AtomicBoolean,
    private val onExit: () -> Unit,
) {
    fun attach() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            vm.toast("Atualize o \"Android System WebView\" na Play Store para usar o planejador no app.")
            return
        }
        WebViewCompat.addWebMessageListener(web, "LeoPilotNative", setOf("https://$PLANNER_HOST")) { _, message, _, isMainFrame, reply ->
            val req = runCatching { JSONObject(message.data ?: "") }.getOrNull()
            if (isMainFrame && req != null) handle(req, reply)
        }
    }

    private fun handle(req: JSONObject, to: JavaScriptReplyProxy) {
        val id = req.optInt("id")
        val args = req.optJSONArray("args") ?: JSONArray()
        vm.viewModelScope.launch(Dispatchers.Main) {
            fun reply(ok: Boolean, payload: String) {
                if (alive.get()) to.postMessage(JSONObject().put("id", id).put("ok", ok).put("payload", payload).toString())
            }
            runCatching {
                when (val method = req.optString("method")) {
                    "exit" -> { onExit(); "null" }
                    "list" -> vm.plannerList(activity)
                    "download" -> vm.plannerDownload(activity, args.getString(0))
                    "save" -> JSONObject().put("id", vm.plannerSave(activity, args.getString(0), if (args.isNull(1)) null else args.getString(1))).toString()
                    "delete" -> { vm.plannerDelete(activity, args.getString(0)); "null" }
                    "saveFile" -> JSONObject().put("name", saveToDownloads(web.context, args.getString(0), args.getString(1), args.optString(2, "text/plain"))).toString()
                    else -> throw IllegalArgumentException("Função desconhecida: $method")
                }
            }.onSuccess { reply(true, it) }
                .onFailure { reply(false, it.message ?: it.toString()) }
        }
    }
}

/** Grava em Downloads/LeoPilot (exportações do planejador). Retorna o caminho mostrado ao usuário. */
private suspend fun saveToDownloads(ctx: Context, name: String, text: String, mime: String): String = withContext(Dispatchers.IO) {
    val clean = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, clean)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/LeoPilot")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Não foi possível criar o arquivo")
        ctx.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
        "Downloads/LeoPilot/$clean"
    } else {
        val dir = File(ctx.getExternalFilesDir(null), "exportados").apply { mkdirs() }
        File(dir, clean).writeText(text)
        File(dir, clean).absolutePath
    }
}
