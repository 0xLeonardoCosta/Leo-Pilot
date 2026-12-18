package com.leopilot.app.model

import kotlin.math.*

/** Ponto geográfico (graus). */
data class LatLon(val lat: Double, val lon: Double)

object Geo {
    private const val R = 6378137.0
    private const val DEG = PI / 180.0

    fun distance(a: LatLon, b: LatLon): Double {
        val dLat = (b.lat - a.lat) * DEG
        val dLon = (b.lon - a.lon) * DEG
        val s = sin(dLat / 2).pow(2) + cos(a.lat * DEG) * cos(b.lat * DEG) * sin(dLon / 2).pow(2)
        return 2 * R * asin(sqrt(s))
    }

    /** Rumo de a para b (0 = norte, sentido horário), em graus 0..360. */
    fun bearing(a: LatLon, b: LatLon): Double {
        val y = sin((b.lon - a.lon) * DEG) * cos(b.lat * DEG)
        val x = cos(a.lat * DEG) * sin(b.lat * DEG) - sin(a.lat * DEG) * cos(b.lat * DEG) * cos((b.lon - a.lon) * DEG)
        return (atan2(y, x) / DEG + 360) % 360
    }

    /** Deslocamento em metros (leste, norte) de `origin` até `p` (aproximação local). */
    fun enu(origin: LatLon, p: LatLon): Pair<Double, Double> {
        val e = (p.lon - origin.lon) * DEG * R * cos(origin.lat * DEG)
        val n = (p.lat - origin.lat) * DEG * R
        return e to n
    }

    fun offset(origin: LatLon, east: Double, north: Double): LatLon =
        LatLon(origin.lat + north / R / DEG, origin.lon + east / (R * cos(origin.lat * DEG)) / DEG)

    /** Normaliza ângulo para -180..180. */
    fun wrap180(a: Double): Double {
        var x = (a + 180) % 360
        if (x < 0) x += 360
        return x - 180
    }
}

/** SIRGAS 2000 / UTM (elipsoide GRS80), zona automática. */
data class Utm(val easting: Double, val northing: Double, val zone: Int, val south: Boolean) {
    val epsg: Int?
        get() = when {
            south && zone in 17..25 -> 31960 + zone
            !south && zone in 17..22 -> 31954 + zone
            else -> null
        }
    val crsName: String get() = "SIRGAS 2000 / UTM $zone${if (south) "S" else "N"}"

    companion object {
        private const val A = 6378137.0
        private const val F = 1 / 298.257222101
        private const val K0 = 0.9996

        fun zoneFor(lon: Double) = min(60, floor((lon + 180) / 6).toInt() + 1)

        fun from(lat: Double, lon: Double, forcedZone: Int? = null): Utm {
            val zone = forcedZone ?: zoneFor(lon)
            val lon0 = (zone - 1) * 6 - 180 + 3.0
            val e2 = F * (2 - F)
            val ep2 = e2 / (1 - e2)
            val phi = Math.toRadians(lat)
            val dl = Math.toRadians(lon - lon0)
            val n = A / sqrt(1 - e2 * sin(phi).pow(2))
            val t = tan(phi).pow(2)
            val c = ep2 * cos(phi).pow(2)
            val a = cos(phi) * dl
            val m = A * ((1 - e2 / 4 - 3 * e2 * e2 / 64 - 5 * e2.pow(3) / 256) * phi -
                (3 * e2 / 8 + 3 * e2 * e2 / 32 + 45 * e2.pow(3) / 1024) * sin(2 * phi) +
                (15 * e2 * e2 / 256 + 45 * e2.pow(3) / 1024) * sin(4 * phi) -
                (35 * e2.pow(3) / 3072) * sin(6 * phi))
            val x = K0 * n * (a + (1 - t + c) * a.pow(3) / 6 + (5 - 18 * t + t * t + 72 * c - 58 * ep2) * a.pow(5) / 120) + 500000.0
            var y = K0 * (m + n * tan(phi) * (a * a / 2 + (5 - t + 9 * c + 4 * c * c) * a.pow(4) / 24 +
                (61 - 58 * t + t * t + 600 * c - 330 * ep2) * a.pow(6) / 720))
            val south = lat < 0
            if (south) y += 10000000.0
            return Utm(x, y, zone, south)
        }
    }
}
