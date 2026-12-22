package com.hellorohit.dash

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

object Net {
    /** City name from the internet-based location, used when GPS has no fix yet. */
    var ipCity: String = ""

    /** GPS/network location if the screen has one; otherwise an approximate one from the internet. */
    fun bestLocation(ctx: Context): Location? {
        lastLocation(ctx)?.let { return it }
        return try {
            val j = JSONObject(text("https://ipwho.is/") ?: return null)
            if (!j.optBoolean("success", false)) return null
            ipCity = j.optString("city", "")
            Location("ip").apply {
                latitude = j.getDouble("latitude")
                longitude = j.getDouble("longitude")
                time = System.currentTimeMillis()
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Ask the GPS/network for a fresh fix so later calls have one. */
    @SuppressLint("MissingPermission")
    fun warmUp(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 23 &&
            ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            try {
                if (lm.isProviderEnabled(p)) {
                    @Suppress("DEPRECATION")
                    lm.requestSingleUpdate(p, object : android.location.LocationListener {
                        override fun onLocationChanged(location: Location) {}
                        @Deprecated("Deprecated in Java")
                        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                        override fun onProviderEnabled(provider: String) {}
                        override fun onProviderDisabled(provider: String) {}
                    }, Looper.getMainLooper())
                }
            } catch (e: Exception) {
            }
        }
    }

    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    fun <T> async(work: () -> T?, done: (T?) -> Unit) {
        pool.execute {
            val r = try {
                work()
            } catch (e: Exception) {
                null
            }
            main.post { done(r) }
        }
    }

    fun bytes(url: String): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "Dash/2.0 (personal car home screen)")
        return try {
            if (c.responseCode in 200..299) c.inputStream.use { it.readBytes() } else null
        } finally {
            c.disconnect()
        }
    }

    fun text(url: String): String? = bytes(url)?.toString(Charsets.UTF_8)

    @SuppressLint("MissingPermission")
    fun lastLocation(ctx: Context): Location? {
        if (Build.VERSION.SDK_INT >= 23 &&
            ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        return try {
            lm.getProviders(true)
                .mapNotNull {
                    try {
                        lm.getLastKnownLocation(it)
                    } catch (e: Exception) {
                        null
                    }
                }
                .maxByOrNull { it.time }
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Live dark map around the car for the Dashboard card.
 * Uses CARTO's free dark basemap tiles (© OpenStreetMap contributors, © CARTO).
 */
object MapTiles {
    private const val ZOOM = 15
    private const val TILE = 256

    /** Builds a 3×3 tile image with the car's position at the centre. */
    fun render(lat: Double, lon: Double): Bitmap? {
        val n = 1 shl ZOOM
        val xf = (lon + 180.0) / 360.0 * n
        val latRad = lat * PI / 180.0
        val yf = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        val cx = floor(xf).toInt()
        val cy = floor(yf).toInt()
        val out = Bitmap.createBitmap(TILE * 3, TILE * 3, Bitmap.Config.RGB_565)
        val canvas = Canvas(out)
        canvas.drawColor(Color.rgb(20, 22, 26))
        val filter = Paint(Paint.FILTER_BITMAP_FLAG)
        // Backup source: standard OpenStreetMap, turned into a dark map
        val darken = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix(floatArrayOf(
                -0.55f, -0.25f, -0.05f, 0f, 235f,
                -0.25f, -0.55f, -0.05f, 0f, 238f,
                -0.20f, -0.25f, -0.45f, 0f, 250f,
                0f, 0f, 0f, 1f, 0f
            )))
        }
        var any = false
        for (dx in -1..1) for (dy in -1..1) {
            val x = cx + dx
            val y = cy + dy
            val dst = android.graphics.Rect((dx + 1) * TILE, (dy + 1) * TILE, (dx + 2) * TILE, (dy + 2) * TILE)
            val base = tile("https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/$ZOOM/$y/$x")
            if (base != null) {
                canvas.drawBitmap(base, null, dst, filter)
                tile("https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Reference/MapServer/tile/$ZOOM/$y/$x")
                    ?.let { canvas.drawBitmap(it, null, dst, filter) }
                any = true
                continue
            }
            val osm = tile("https://tile.openstreetmap.org/$ZOOM/$x/$y.png") ?: continue
            canvas.drawBitmap(osm, null, dst, darken)
            any = true
        }
        if (!any) return null
        // Shift so the exact position is at the centre, then crop a square around it
        val px = ((xf - cx + 1) * TILE).toInt()
        val py = ((yf - cy + 1) * TILE).toInt()
        val half = TILE
        val left = (px - half).coerceIn(0, TILE)
        val top = (py - half).coerceIn(0, TILE)
        return Bitmap.createBitmap(out, left, top, TILE * 2, TILE * 2)
    }

    private fun tile(url: String): Bitmap? {
        val b = Net.bytes(url) ?: return null
        return BitmapFactory.decodeByteArray(b, 0, b.size)
    }
}

data class WeatherNow(val temp: Int, val hi: Int, val lo: Int, val code: Int, val isDay: Boolean, val place: String) {
    val icon: Int
        get() = when (code) {
            0 -> if (isDay) R.drawable.wx_sun else R.drawable.wx_moon
            1, 2 -> R.drawable.wx_cloud_sun
            3 -> R.drawable.wx_cloud
            45, 48 -> R.drawable.wx_fog
            71, 73, 75, 77, 85, 86 -> R.drawable.wx_snow
            95, 96, 99 -> R.drawable.wx_storm
            51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> R.drawable.wx_rain
            else -> R.drawable.wx_cloud
        }

    val text: String
        get() = when (code) {
            0 -> if (isDay) "Sunny" else "Clear"
            1, 2 -> "Partly cloudy"
            3 -> "Cloudy"
            45, 48 -> "Fog"
            51, 53, 55, 56, 57 -> "Drizzle"
            61, 63, 65, 66, 67, 80, 81, 82 -> "Rain"
            71, 73, 75, 77, 85, 86 -> "Snow"
            95, 96, 99 -> "Thunderstorm"
            else -> "—"
        }
}

/** Free weather from Open-Meteo (no account or key needed). */
object Weather {
    fun fetch(ctx: Context, loc: Location): WeatherNow? {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${loc.latitude}&longitude=${loc.longitude}" +
            "&current=temperature_2m,weather_code,is_day&daily=temperature_2m_max,temperature_2m_min" +
            "&timezone=auto&forecast_days=1"
        val j = JSONObject(Net.text(url) ?: return null)
        val cur = j.getJSONObject("current")
        val daily = j.getJSONObject("daily")
        var place = ""
        try {
            @Suppress("DEPRECATION")
            val a = android.location.Geocoder(ctx).getFromLocation(loc.latitude, loc.longitude, 1)
            place = a?.firstOrNull()?.let { it.subLocality ?: it.locality } ?: ""
        } catch (e: Exception) {
        }
        if (place.isBlank()) place = Net.ipCity
        return WeatherNow(
            temp = Math.round(cur.getDouble("temperature_2m")).toInt(),
            hi = Math.round(daily.getJSONArray("temperature_2m_max").getDouble(0)).toInt(),
            lo = Math.round(daily.getJSONArray("temperature_2m_min").getDouble(0)).toInt(),
            code = cur.getInt("weather_code"),
            isDay = cur.optInt("is_day", 1) == 1,
            place = place
        )
    }
}

/**
 * Album artwork for songs that arrive without a picture (e.g. iPhone music over Bluetooth).
 * Looks the song up in Apple's free iTunes Search API by title and artist.
 */
object Artwork {
    private val cache = object : LinkedHashMap<String, Bitmap?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap?>?) = size > 30
    }
    private val pending = HashSet<String>()

    private fun key(title: String, artist: String) = (title.trim() + "|" + artist.trim()).lowercase()

    /** Cached cover if we have it; otherwise starts a lookup and calls [ready] when it's done. */
    fun get(title: String, artist: String, ready: () -> Unit): Bitmap? {
        if (title.isBlank()) return null
        val k = key(title, artist)
        if (cache.containsKey(k)) return cache[k]
        if (!pending.add(k)) return null
        Net.async({ fetch(title, artist) }) { bmp ->
            pending.remove(k)
            cache[k] = bmp
            if (bmp != null) ready()
        }
        return null
    }

    private fun fetch(title: String, artist: String): Bitmap? {
        // Clean up typical extras like "(Official Video)" or "[Lyrics]"
        val t = title.replace(Regex("""[\(\[].*?[\)\]]"""), " ").replace(Regex("\\s+"), " ").trim()
        val a = artist.substringBefore(",").substringBefore("&").replace(" - Topic", "").trim()
        val term = java.net.URLEncoder.encode("$t $a".trim(), "UTF-8")
        val j = JSONObject(Net.text("https://itunes.apple.com/search?term=$term&entity=song&limit=1") ?: return null)
        val results = j.optJSONArray("results") ?: return null
        if (results.length() == 0) return null
        val url = results.getJSONObject(0).optString("artworkUrl100").ifBlank { return null }
            .replace("100x100bb", "600x600bb")
        val bytes = Net.bytes(url) ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
