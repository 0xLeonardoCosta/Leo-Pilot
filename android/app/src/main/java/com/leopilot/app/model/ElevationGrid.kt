package com.leopilot.app.model

import org.json.JSONObject
import java.util.Base64
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Grade de elevação embutida no arquivo da missão (mesmo formato do planejador web):
 * Int16 little-endian em decímetros, base64, linha 0 = sul. Altitudes ortométricas (EGM96).
 */
class ElevationGrid(
    val south: Double, val west: Double, val dLat: Double, val dLon: Double,
    val rows: Int, val cols: Int, val data: FloatArray, val source: String,
) {
    val north get() = south + (rows - 1) * dLat
    val east get() = west + (cols - 1) * dLon

    fun contains(lat: Double, lon: Double) = lat in south..north && lon in west..east

    fun sample(lat: Double, lon: Double): Double {
        if (rows < 2 || cols < 2) return data[0].toDouble()
        val r = min(max((lat - south) / dLat, 0.0), rows - 1.0)
        val c = min(max((lon - west) / dLon, 0.0), cols - 1.0)
        val r0 = min(floor(r).toInt(), rows - 2)
        val c0 = min(floor(c).toInt(), cols - 2)
        val fr = r - r0
        val fc = c - c0
        fun g(i: Int, j: Int) = data[i * cols + j].toDouble()
        return g(r0, c0) * (1 - fr) * (1 - fc) + g(r0, c0 + 1) * (1 - fr) * fc +
            g(r0 + 1, c0) * fr * (1 - fc) + g(r0 + 1, c0 + 1) * fr * fc
    }

    companion object {
        fun fromJson(j: JSONObject): ElevationGrid {
            val rows = j.getInt("rows")
            val cols = j.getInt("cols")
            val bytes = Base64.getDecoder().decode(j.getString("data"))
            val data = FloatArray(rows * cols)
            for (i in data.indices) {
                val lo = bytes[2 * i].toInt() and 0xff
                val hi = bytes[2 * i + 1].toInt()
                data[i] = ((hi shl 8) or lo).toShort() / 10f
            }
            return ElevationGrid(
                j.getDouble("south"), j.getDouble("west"), j.getDouble("dLat"), j.getDouble("dLon"),
                rows, cols, data, j.optString("source", "?"),
            )
        }
    }
}
