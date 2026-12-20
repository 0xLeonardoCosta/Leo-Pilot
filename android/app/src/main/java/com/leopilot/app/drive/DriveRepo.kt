package com.leopilot.app.drive

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DriveFile(val id: String, val name: String, val modifiedTime: String, val missionId: String?)

/**
 * Pasta "Leo Pilot" no Google Drive, a mesma usada pelo planejador web.
 * Escopo drive.file: o app só enxerga os arquivos criados pelo projeto Leo Pilot (site + app).
 */
class DriveRepo(private val context: Context) {
    private var token: String? = null
    private var tokenAt = 0L
    private var folderId: String? = null

    val signedIn get() = token != null

    private val request = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file")))
        .build()

    sealed class AuthOutcome {
        object Ok : AuthOutcome()
        class NeedsConsent(val intentSender: IntentSender) : AuthOutcome()
    }

    /** Pede autorização; se o Google precisar mostrar a tela de consentimento, devolve o IntentSender. */
    suspend fun authorize(activity: Activity): AuthOutcome = suspendCancellableCoroutine { c ->
        Identity.getAuthorizationClient(activity).authorize(request)
            .addOnSuccessListener { r: AuthorizationResult ->
                if (r.hasResolution()) c.resume(AuthOutcome.NeedsConsent(r.pendingIntent!!.intentSender))
                else { setToken(r.accessToken); c.resume(AuthOutcome.Ok) }
            }
            .addOnFailureListener { e -> c.resumeWithException(e) }
    }

    fun handleConsentResult(activity: Activity, data: Intent?): Boolean {
        val r = runCatching { Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data) }.getOrNull() ?: return false
        setToken(r.accessToken)
        return token != null
    }

    private fun setToken(t: String?) { token = t; tokenAt = System.currentTimeMillis() }

    /** Executa `block`; se o Drive responder 401 (login vencido), descarta o token, renova e tenta de novo. */
    private suspend fun <T> withAuth(activity: Activity?, block: suspend () -> T): T {
        ensureToken(activity)
        return try { block() } catch (e: IllegalStateException) {
            if (e.message?.contains("HTTP 401") != true) throw e
            val old = token
            token = null
            // limpa o token vencido do cache do Google Play, para o próximo pedido vir novo
            if (old != null) withContext(Dispatchers.IO) { runCatching { com.google.android.gms.auth.GoogleAuthUtil.clearToken(context, old) } }
            ensureToken(activity)
            block()
        }
    }

    private suspend fun ensureToken(activity: Activity?) {
        if (token != null && System.currentTimeMillis() - tokenAt < 40 * 60 * 1000) return
        // renovação silenciosa (já autorizado antes): funciona sem tela aberta
        val r = suspendCancellableCoroutine<AuthorizationResult> { c ->
            Identity.getAuthorizationClient(activity ?: context).authorize(request)
                .addOnSuccessListener { c.resume(it) }.addOnFailureListener { c.resumeWithException(it) }
        }
        if (r.hasResolution()) throw IllegalStateException("Autorize o Google Drive na tela inicial do app.")
        setToken(r.accessToken)
    }

    // ---------------------------------------------------------------- REST

    private suspend fun http(method: String, url: String, body: ByteArray? = null, contentType: String? = null): String = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = if (method == "PATCH") "POST" else method
        if (method == "PATCH") conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.connectTimeout = 15000; conn.readTimeout = 60000
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", contentType ?: "application/json")
            conn.outputStream.use { it.write(body) }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw IllegalStateException("Google Drive HTTP $code: ${text.take(300)}")
        text
    }

    private fun q(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun folder(): String {
        folderId?.let { return it }
        val r = JSONObject(http("GET", "$API/files?q=${q("name='Leo Pilot' and mimeType='application/vnd.google-apps.folder' and trashed=false")}&fields=files(id)"))
        val files = r.getJSONArray("files")
        val id = if (files.length() > 0) files.getJSONObject(0).getString("id") else
            JSONObject(http("POST", "$API/files", JSONObject().put("name", "Leo Pilot").put("mimeType", "application/vnd.google-apps.folder").toString().toByteArray())).getString("id")
        folderId = id
        return id
    }

    suspend fun listMissions(activity: Activity?): List<DriveFile> = withAuth(activity) {
        val f = folder()
        val r = JSONObject(http("GET", "$API/files?q=${q("'$f' in parents and trashed=false and name contains '.leopilot.json'")}&fields=${q("files(id,name,modifiedTime,appProperties)")}&orderBy=modifiedTime%20desc&pageSize=200"))
        val a = r.getJSONArray("files")
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            DriveFile(o.getString("id"), o.getString("name"), o.optString("modifiedTime"), o.optJSONObject("appProperties")?.optString("missionId"))
        }
    }

    suspend fun download(activity: Activity?, fileId: String): String = withAuth(activity) { http("GET", "$API/files/$fileId?alt=media") }

    /** Substitui o conteúdo de um arquivo existente. */
    suspend fun update(activity: Activity?, fileId: String, content: String, mime: String = "application/json") {
        withAuth(activity) { http("PATCH", "$UPLOAD/files/$fileId?uploadType=media", content.toByteArray(), mime) }
    }

    suspend fun putLocalFile(activity: Activity?, file: File, mime: String) = putFile(activity, file.name, file.readText(), mime)

    /** Cria ou substitui (pelo nome) um arquivo na pasta Leo Pilot. */
    suspend fun putFile(activity: Activity?, name: String, content: String, mime: String): Unit = withAuth(activity) { putFileNow(name, content, mime) }

    private suspend fun putFileNow(name: String, content: String, mime: String) {
        val f = folder()
        val r = JSONObject(http("GET", "$API/files?q=${q("'$f' in parents and trashed=false and name='${name.replace("'", "\\'")}'")}&fields=files(id)"))
        val files = r.getJSONArray("files")
        if (files.length() > 0) {
            http("PATCH", "$UPLOAD/files/${files.getJSONObject(0).getString("id")}?uploadType=media", content.toByteArray(), mime)
        } else {
            val boundary = "leopilot${System.nanoTime()}"
            val meta = JSONObject().put("name", name).put("mimeType", mime).put("parents", org.json.JSONArray().put(f))
            val body = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: $mime\r\n\r\n$content\r\n--$boundary--"
            http("POST", "$UPLOAD/files?uploadType=multipart", body.toByteArray(), "multipart/related; boundary=$boundary")
        }
    }

    // ---------------------------------------------------------------- planejador dentro do app

    /** Lista das missões no formato que o planejador web espera (id, name, modifiedTime, appProperties). */
    suspend fun listMissionsJson(activity: Activity?): String = withAuth(activity) {
        val f = folder()
        JSONObject(http("GET", "$API/files?q=${q("'$f' in parents and trashed=false and name contains '.leopilot.json'")}&fields=${q("files(id,name,modifiedTime,appProperties)")}&orderBy=modifiedTime%20desc&pageSize=200"))
            .getJSONArray("files").toString()
    }

    /** Cria ou atualiza o arquivo de uma missão (nome e appProperties como o site faz). Retorna o id. */
    suspend fun saveMissionDoc(activity: Activity?, doc: JSONObject, existingId: String?): String = withAuth(activity) {
        val f = folder()
        val meta = JSONObject().put("name", "${doc.optString("name", "missao")}.leopilot.json").put("mimeType", "application/json")
            .put("appProperties", JSONObject().put("missionId", doc.optString("id")).put("type", doc.optString("type")))
        if (existingId == null) meta.put("parents", org.json.JSONArray().put(f))
        val boundary = "leopilot${System.nanoTime()}"
        val body = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: application/json\r\n\r\n$doc\r\n--$boundary--"
        val url = if (existingId != null) "$UPLOAD/files/$existingId?uploadType=multipart" else "$UPLOAD/files?uploadType=multipart"
        JSONObject(http(if (existingId != null) "PATCH" else "POST", url, body.toByteArray(), "multipart/related; boundary=$boundary")).getString("id")
    }

    /** Conteúdo de um arquivo da pasta pelo nome (null se não existir). */
    suspend fun readFile(activity: Activity?, name: String): String? = withAuth(activity) {
        val f = folder()
        val a = JSONObject(http("GET", "$API/files?q=${q("'$f' in parents and trashed=false and name='${name.replace("'", "\\'")}'")}&fields=files(id)")).getJSONArray("files")
        if (a.length() == 0) null else http("GET", "$API/files/${a.getJSONObject(0).getString("id")}?alt=media")
    }

    /** Manda para a lixeira do Drive (recuperável por 30 dias). */
    suspend fun trash(activity: Activity?, fileId: String) {
        withAuth(activity) { http("PATCH", "$API/files/$fileId", JSONObject().put("trashed", true).toString().toByteArray()) }
    }

    companion object {
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
    }
}

/** Cópia local das missões (para usar sem internet no campo). */
class MissionStore(context: Context) {
    private val dir = File(context.filesDir, "missions").apply { mkdirs() }
    val progressDir: File = File(context.filesDir, "progress").apply { mkdirs() }

    fun save(missionId: String, json: String, driveFileId: String?) {
        File(dir, "$missionId.json").writeText(json)
        if (driveFileId != null) File(dir, "$missionId.drive").writeText(driveFileId)
    }

    fun driveId(missionId: String): String? = File(dir, "$missionId.drive").takeIf { it.exists() }?.readText()

    fun list(): List<String> = dir.listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() }?.map { it.readText() } ?: emptyList()

    fun delete(missionId: String) { File(dir, "$missionId.json").delete(); File(dir, "$missionId.drive").delete() }

    /** Id da missão local ligada a um arquivo do Drive. */
    fun missionIdForDrive(fileId: String): String? =
        dir.listFiles { f -> f.name.endsWith(".drive") }?.firstOrNull { it.readText() == fileId }?.name?.removeSuffix(".drive")
}
