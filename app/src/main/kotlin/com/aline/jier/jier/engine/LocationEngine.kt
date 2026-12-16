package com.aline.jier.jier.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.aline.jier.jier.model.FavoriteLocation
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.LocationTrackingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class ResolvedLocation(
    val label: String,
    val latitude: Double?,
    val longitude: Double?,
    val matchedFavorite: FavoriteLocation? = null,
)

data class SpendCluster(
    val centerLat: Double,
    val centerLon: Double,
    val label: String,
    val totalCny: Double,
    val entries: List<LedgerEntry>,
)

class LocationEngine(private val context: Context) {

    private var lastFix: Pair<Long, ResolvedLocation>? = null
    private val geocodeCache = object : LinkedHashMap<String, String>(120, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 120
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    suspend fun resolveCurrentLocation(
        mode: LocationTrackingMode,
        favorites: List<FavoriteLocation>,
    ): ResolvedLocation? = withContext(Dispatchers.IO) {
        if (mode == LocationTrackingMode.off) return@withContext null

        val cached = lastFix
        if (mode == LocationTrackingMode.foregroundLazy && cached != null &&
            System.currentTimeMillis() - cached.first < 3 * 60_000L
        ) {
            return@withContext matchFavorite(cached.second, favorites)
        }

        if (mode == LocationTrackingMode.ipRough || !hasLocationPermission()) {
            if (mode == LocationTrackingMode.ipRough) {
                return@withContext fetchIpLocation()?.also {
                    lastFix = System.currentTimeMillis() to it
                }
            }
            return@withContext null
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@withContext null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        var best: Location? = null
        for (p in providers) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) best = loc
        }

        val resolved = if (best != null) {
            val cityText = reverseGeocode(best.latitude, best.longitude)
                ?: "${String.format(Locale.US, "%.4f", best.latitude)}, ${String.format(Locale.US, "%.4f", best.longitude)}"
            ResolvedLocation(cityText, best.latitude, best.longitude)
        } else {
            fetchIpLocation()
        }

        resolved?.let {
            lastFix = System.currentTimeMillis() to it
            matchFavorite(it, favorites)
        }
    }

    private fun matchFavorite(loc: ResolvedLocation, favorites: List<FavoriteLocation>): ResolvedLocation {
        val lat = loc.latitude ?: return loc
        val lon = loc.longitude ?: return loc
        val nearest = findNearestFavorite(lat, lon, favorites)
        return if (nearest != null) {
            loc.copy(label = nearest.name, matchedFavorite = nearest)
        } else loc
    }

    fun findNearestFavorite(
        lat: Double,
        lon: Double,
        favorites: List<FavoriteLocation>,
        radiusMeters: Double = 200.0,
    ): FavoriteLocation? {
        return favorites
            .map { it to distanceMeters(lat, lon, it.latitude, it.longitude) }
            .filter { it.second <= radiusMeters }
            .minByOrNull { it.second }
            ?.first
    }

    private fun reverseGeocode(lat: Double, lon: Double): String? {
        val key = "${"%.3f".format(lat)},${"%.3f".format(lon)}"
        synchronized(geocodeCache) { geocodeCache[key] }?.let { return it }
        return runCatching {
            val url = URL("https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=$lat&longitude=$lon&localityLanguage=zh-Hans")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
            }
            conn.inputStream.bufferedReader().use { reader ->
                val obj = JSONObject(reader.readText())
                val parts = listOf(
                    obj.optString("city"),
                    obj.optString("locality"),
                ).filter { it.isNotBlank() }.distinct()
                val label = parts.joinToString(" · ").ifBlank { obj.optString("principalSubdivision") }
                label.takeIf { it.isNotBlank() }?.also {
                    synchronized(geocodeCache) { geocodeCache[key] = it }
                }
            }
        }.getOrNull()
    }

    private fun fetchIpLocation(): ResolvedLocation? = runCatching {
        val url = URL("https://ipwho.is/?lang=zh")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
        }
        conn.inputStream.bufferedReader().use { reader ->
            val obj = JSONObject(reader.readText())
            if (!obj.optBoolean("success", true)) return null
            val city = obj.optString("city").ifBlank { obj.optString("region") }
            val lat = obj.optDouble("latitude").takeIf { !it.isNaN() }
            val lon = obj.optDouble("longitude").takeIf { !it.isNaN() }
            if (city.isBlank() && lat == null) null
            else ResolvedLocation(city.ifBlank { "未知城市" }, lat, lon)
        }
    }.getOrNull()

    companion object {
        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2 * r * asin(sqrt(a))
        }

        fun clusterEntries(entries: List<LedgerEntry>, radiusMeters: Double = 150.0): List<SpendCluster> {
            val located = entries.filter { it.latitude != null && it.longitude != null }
            val clusters = mutableListOf<MutableList<LedgerEntry>>()
            for (e in located) {
                val lat = e.latitude!!
                val lon = e.longitude!!
                val match = clusters.firstOrNull { group ->
                    val ref = group.first()
                    distanceMeters(lat, lon, ref.latitude!!, ref.longitude!!) <= radiusMeters
                }
                if (match != null) match += e else clusters += mutableListOf(e)
            }
            return clusters.map { group ->
                val avgLat = group.mapNotNull { it.latitude }.average()
                val avgLon = group.mapNotNull { it.longitude }.average()
                val label = group.firstNotNullOfOrNull { it.locationInfo.takeIf { s -> s.isNotBlank() } } ?: "消费点"
                val total = group.sumOf { it.amount }
                SpendCluster(avgLat, avgLon, label, total, group)
            }.sortedByDescending { it.totalCny }
        }
    }
}
