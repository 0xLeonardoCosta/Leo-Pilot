package com.leopilot.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.leopilot.app.model.LatLon
import com.leopilot.app.model.Mission
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay

/** Imagem de satélite da Esri (guardada em cache para uso offline). */
object EsriImagery : OnlineTileSourceBase(
    "EsriWorldImagery", 0, 19, 256, "",
    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/"),
    "Imagens © Esri, Maxar, Earthstar Geographics",
) {
    override fun getTileURLString(index: Long): String =
        baseUrl + MapTileIndex.getZoom(index) + "/" + MapTileIndex.getY(index) + "/" + MapTileIndex.getX(index)
}

/** Mapa de ruas da Esri (também em cache). */
object EsriStreets : OnlineTileSourceBase(
    "EsriWorldStreet", 0, 19, 256, "",
    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/"),
    "Mapa © Esri",
) {
    override fun getTileURLString(index: Long): String =
        baseUrl + MapTileIndex.getZoom(index) + "/" + MapTileIndex.getY(index) + "/" + MapTileIndex.getX(index)
}

private val STAGE_COLORS = intArrayOf(Color.rgb(255, 230, 0), Color.rgb(0, 229, 255), Color.rgb(255, 107, 214), Color.rgb(124, 255, 107), Color.rgb(255, 159, 67))

fun initMaps(context: Context) {
    Configuration.getInstance().apply {
        userAgentValue = context.packageName
        osmdroidBasePath = context.getExternalFilesDir(null) ?: context.filesDir
        osmdroidTileCache = java.io.File(osmdroidBasePath, "tiles")
        tileFileSystemCacheMaxBytes = 2L * 1024 * 1024 * 1024 // 2 GB de cache offline
        tileFileSystemCacheTrimBytes = (1.8 * 1024 * 1024 * 1024).toLong()
        expirationOverrideDuration = 365L * 24 * 3600 * 1000 // não expira: precisa funcionar sem internet
    }
}

class MapHandle(val view: MapView) {
    private var route: List<Polyline> = emptyList()
    private val drone = Marker(view).apply { setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); icon = arrowIcon(view.context); setInfoWindow(null); isFlat = true }
    private val home = Marker(view).apply { setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); icon = circleIcon(view.context, Color.rgb(67, 160, 71), "H"); setInfoWindow(null) }
    private val target = Marker(view).apply { setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); icon = circleIcon(view.context, Color.rgb(240, 124, 27), "▶"); setInfoWindow(null) }
    private val checkpointMk = Marker(view).apply { setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); icon = circleIcon(view.context, Color.rgb(126, 87, 194), "C"); setInfoWindow(null) }
    private var missionShown: Mission? = null

    fun showMission(m: Mission, fit: Boolean) {
        if (missionShown === m) return
        missionShown = m
        route.forEach { view.overlays.remove(it) }
        route = m.stages.mapIndexed { i, st ->
            Polyline(view).apply {
                setPoints(st.waypoints.map { GeoPoint(it.lat, it.lon) })
                outlinePaint.color = STAGE_COLORS[i % STAGE_COLORS.size]
                outlinePaint.strokeWidth = 5f
                setInfoWindow(null)
            }
        }
        view.overlays.addAll(0, route)
        if (fit) {
            val pts = m.allWaypoints.map { GeoPoint(it.lat, it.lon) }
            if (pts.isNotEmpty()) view.post { runCatching { view.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.3f), false) } }
        }
        view.invalidate()
    }

    fun update(dronePos: LatLon?, yaw: Double, homePos: LatLon?, targetPos: LatLon?, follow: Boolean, checkpoint: LatLon? = null) {
        fun place(mk: Marker, p: LatLon?) {
            if (p == null) { view.overlays.remove(mk); return }
            mk.position = GeoPoint(p.lat, p.lon)
            if (!view.overlays.contains(mk)) view.overlays.add(mk)
        }
        place(home, homePos)
        place(target, targetPos)
        place(checkpointMk, checkpoint)
        place(drone, dronePos)
        drone.rotation = (-yaw).toFloat()
        if (follow && dronePos != null) view.controller.setCenter(GeoPoint(dronePos.lat, dronePos.lon))
        view.invalidate()
    }

    /** À noite a imagem de satélite clara incomoda: escurece os blocos do mapa. */
    fun setDark(on: Boolean) {
        view.overlayManager.tilesOverlay.setColorFilter(if (!on) null else android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setScale(0.5f, 0.52f, 0.55f, 1f) }))
        view.invalidate()
    }

    /** Baixa a área da missão (zoom 12–18) para usar sem internet. */
    fun downloadOffline(m: Mission, onDone: (String) -> Unit) {
        val pts = m.allWaypoints.map { GeoPoint(it.lat, it.lon) } + GeoPoint(m.refTakeoff.lat, m.refTakeoff.lon)
        val box = BoundingBox.fromGeoPoints(pts).increaseByScale(1.6f)
        val cm = CacheManager(view)
        cm.downloadAreaAsync(view.context, box, 12, 18, object : CacheManager.CacheManagerCallback {
            override fun onTaskComplete() = onDone("Mapa offline salvo (${cm.possibleTilesInArea(box, 12, 18)} blocos).")
            override fun onTaskFailed(errors: Int) = onDone("Mapa offline com $errors falha(s) — tente de novo com internet.")
            override fun updateProgress(progress: Int, currentZoomLevel: Int, zoomMin: Int, zoomMax: Int) {}
            override fun downloadStarted() {}
            override fun setPossibleTilesInArea(total: Int) {}
        })
    }
}

@Composable
fun MissionMap(modifier: Modifier = Modifier, satellite: Boolean = true, onReady: (MapHandle) -> Unit) {
    val context = LocalContext.current
    val handle = remember {
        val mv = MapView(context).apply {
            setTileSource(if (satellite) EsriImagery else EsriStreets)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(4.0)
            controller.setCenter(GeoPoint(-14.2, -52.0))
            isTilesScaledToDpi = true
        }
        // posição do celular, para o mapa já abrir onde você está
        val me = MyLocationNewOverlay(GpsMyLocationProvider(context), mv)
        runCatching { me.enableMyLocation(); me.runOnFirstFix { mv.post { if (mv.overlays.none { it is Polyline }) mv.controller.animateTo(me.myLocation) } } }
        mv.overlays.add(me)
        MapHandle(mv)
    }
    DisposableEffect(Unit) {
        handle.view.onResume()
        onReady(handle)
        onDispose { handle.view.onPause() }
    }
    AndroidView(factory = { handle.view }, modifier = modifier, update = { handle.setDark(Aero.dark) })
}

private fun arrowIcon(ctx: Context): BitmapDrawable {
    val s = 56
    val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(230, 40, 40) }
    val path = Path().apply { moveTo(s / 2f, 4f); lineTo(s - 10f, s - 8f); lineTo(s / 2f, s - 18f); lineTo(10f, s - 8f); close() }
    c.drawPath(path, p)
    p.style = Paint.Style.STROKE; p.color = Color.WHITE; p.strokeWidth = 3f
    c.drawPath(path, p)
    return BitmapDrawable(ctx.resources, b)
}

private fun circleIcon(ctx: Context, color: Int, label: String): BitmapDrawable {
    val s = 48
    val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    c.drawCircle(s / 2f, s / 2f, s / 2f - 3, p)
    p.style = Paint.Style.STROKE; p.color = Color.WHITE; p.strokeWidth = 4f
    c.drawCircle(s / 2f, s / 2f, s / 2f - 3, p)
    p.style = Paint.Style.FILL; p.textSize = 24f; p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = true
    c.drawText(label, s / 2f, s / 2f + 8, p)
    return BitmapDrawable(ctx.resources, b)
}
