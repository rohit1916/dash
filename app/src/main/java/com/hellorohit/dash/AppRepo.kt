package com.hellorohit.dash

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.Drawable
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

data class AppEntry(
    val label: String,
    val pkg: String,
    val component: ComponentName,
    val icon: Drawable,
    /** Set when Dash draws its own premium icon (gradient tile + glyph). */
    val colors: IntArray? = null
)

object AppRepo {
    const val MAPS = "com.google.android.apps.maps"
    const val WAZE = "com.waze"

    /** Music apps, in the order we prefer them for the "Nothing playing" shortcut. */
    val MUSIC_APPS = listOf(
        "com.google.android.apps.youtube.music",
        "com.spotify.music",
        "com.jio.media.jiobeats",
        "com.bsbportal.music",
        "com.gaana",
        "com.google.android.youtube"
    )

    /** Every app with an icon in the app list, sorted A–Z (Dash itself left out). */
    fun load(context: Context, iconStyle: String): List<AppEntry> {
        val pm = context.packageManager
        val pack = iconStyle.removePrefix("pack:").takeIf { iconStyle.startsWith("pack:") }
            ?.let { IconPacks.open(context, it) }
        val useDash = iconStyle == "dash" || iconStyle == "mono"
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .map { ri ->
                val cn = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
                val label = ri.loadLabel(pm).toString()
                val pkg = ri.activityInfo.packageName
                val builtIn = if (useDash) BuiltInIcons.match(context, label, pkg, ri.activityInfo.applicationInfo) else null
                AppEntry(
                    label = label,
                    pkg = pkg,
                    component = cn,
                    icon = builtIn?.first ?: pack?.iconFor(cn) ?: ri.loadIcon(pm),
                    colors = builtIn?.second
                )
            }
            .distinctBy { it.component }
            .sortedBy { it.label.lowercase() }
    }

    /** The head unit's Bluetooth phone app (calls, contacts). */
    fun bluetoothApp(apps: List<AppEntry>): AppEntry? {
        fun l(a: AppEntry) = a.label.lowercase()
        return apps.firstOrNull { (l(it).contains("bluetooth") || l(it) == "bt" || l(it).startsWith("bt ")) && !l(it).contains("music") }
            ?: apps.firstOrNull { l(it).contains("phone") || l(it).contains("dial") }
            ?: apps.firstOrNull { it.pkg.contains(".bt") || it.pkg.contains("bluetooth") }
    }

    /** The head unit's Bluetooth music app (plays your iPhone's music through the car). */
    fun btMusicApp(apps: List<AppEntry>): AppEntry? {
        fun l(a: AppEntry) = a.label.lowercase()
        return apps.firstOrNull {
            (l(it).contains("bt") || l(it).contains("bluetooth") || l(it).contains("a2dp")) && l(it).contains("music")
        }
    }

    /** First-run favourites: the head unit's phone/Bluetooth app, maps and music. */
    fun defaultFavorites(apps: List<AppEntry>): List<String> {
        val phoneWords = listOf("bluetooth", "phone", "dial", "bt ", "call")
        val phone = apps.firstOrNull { app ->
            val l = app.label.lowercase() + " "
            phoneWords.any { l.contains(it) }
        }?.pkg
        val wanted = listOfNotNull(phone) + listOf(MAPS, WAZE) + MUSIC_APPS
        val installed = apps.map { it.pkg }.toSet()
        val picks = wanted.filter { it in installed }.distinct().toMutableList()
        for (app in apps) {
            if (picks.size >= 4) break
            if (app.pkg !in picks) picks.add(app.pkg)
        }
        return picks.take(4)
    }
}

/**
 * Icon pack support. Works with the thousands of free and paid icon packs on the
 * Play Store made for Nova / ADW launchers (search "iOS icon pack").
 */
object IconPacks {
    private val ACTIONS = listOf(
        "org.adw.launcher.THEMES",
        "com.novalauncher.THEME",
        "com.gau.go.launcherex.theme"
    )

    data class Pack(val pkg: String, val label: String)

    fun installed(ctx: Context): List<Pack> {
        val pm = ctx.packageManager
        return ACTIONS.flatMap { a ->
            try {
                pm.queryIntentActivities(Intent(a), 0)
            } catch (e: Exception) {
                emptyList()
            }
        }
            .map { Pack(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }

    class Opened(private val res: Resources, private val pkg: String, private val map: Map<String, String>) {
        fun iconFor(cn: ComponentName): Drawable? {
            val key = "ComponentInfo{${cn.packageName}/${cn.className}}"
            val name = map[key] ?: return null
            var id = res.getIdentifier(name, "drawable", pkg)
            if (id == 0) id = res.getIdentifier(name, "mipmap", pkg)
            if (id == 0) return null
            return try {
                @Suppress("DEPRECATION")
                res.getDrawable(id)
            } catch (e: Exception) {
                null
            }
        }
    }

    fun open(ctx: Context, pkg: String): Opened? = try {
        val res = ctx.packageManager.getResourcesForApplication(pkg)
        val map = HashMap<String, String>()
        val id = res.getIdentifier("appfilter", "xml", pkg)
        val parser: XmlPullParser = if (id != 0) {
            res.getXml(id)
        } else {
            XmlPullParserFactory.newInstance().newPullParser().apply {
                setInput(res.assets.open("appfilter.xml"), "UTF-8")
            }
        }
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && parser.name == "item") {
                val comp = parser.getAttributeValue(null, "component")
                val draw = parser.getAttributeValue(null, "drawable")
                if (comp != null && draw != null) map[comp] = draw
            }
            ev = parser.next()
        }
        Opened(res, pkg, map)
    } catch (e: Exception) {
        null
    }
}

/**
 * Dash's own premium icons for the head unit's built-in apps (Bluetooth, Radio, Settings,
 * Files…), which usually ship with dated stock icons. Apps you installed from the Play Store
 * keep their real icons.
 */
object BuiltInIcons {
    private class Rule(val words: List<String>, val icon: Int, val top: Int, val bottom: Int)

    private fun c(hex: Long) = hex.toInt()

    private val rules = listOf(
        Rule(listOf("bt music", "bluetooth music", "a2dp", "btmusic"), R.drawable.ai_music_notes, c(0xFF5AC8FA), c(0xFF0A60FF)),
        Rule(listOf("bluetooth", "bt phone", "btphone"), R.drawable.ai_bluetooth, c(0xFF3D9BFF), c(0xFF0040DD)),
        Rule(listOf("phone", "dial", "call log", "calls"), R.drawable.ai_phone, c(0xFF5EE07A), c(0xFF1DA83E)),
        Rule(listOf("contact"), R.drawable.ai_address_book, c(0xFFB0B0B8), c(0xFF6E6E78)),
        Rule(listOf("zlink", "carlink", "phonelink", "phone link", "easyconnect", "mirror", "carplay", "android auto", "autokit", "tlink", "t-link"), R.drawable.ai_screencast, c(0xFF40E0D0), c(0xFF0A8F9A)),
        Rule(listOf("radio", " fm", "fm ", "tuner"), R.drawable.ai_radio, c(0xFFFFA43A), c(0xFFE8590C)),
        Rule(listOf("equalizer", "eq", "dsp", "sound", "audio effect", "audio"), R.drawable.ai_sliders_horizontal, c(0xFFFF6B6B), c(0xFFD6336C)),
        Rule(listOf("music", "media player", "audio player"), R.drawable.ai_music_notes, c(0xFFFF5E7E), c(0xFFE02050)),
        Rule(listOf("video", "movie", "player"), R.drawable.ai_film_strip, c(0xFFB57CFF), c(0xFF7A3FE0)),
        Rule(listOf("gallery", "photo", "picture", "image", "album"), R.drawable.ai_image, c(0xFFFFD24A), c(0xFFFF8A00)),
        Rule(listOf("file", "explorer", "documents", "storage"), R.drawable.ai_folder, c(0xFF64B5FF), c(0xFF2F7BE8)),
        Rule(listOf("browser", "web", "internet"), R.drawable.ai_globe, c(0xFF5AC8FA), c(0xFF1F6FE5)),
        Rule(listOf("navi", "gps", "navigation", "map"), R.drawable.ai_navigation_arrow, c(0xFF4FC3F7), c(0xFF1565C0)),
        Rule(listOf("dvr", "dashcam", "dash cam", "camera", "avm", "360", "reverse", "rear view"), R.drawable.ai_video_camera, c(0xFF8E8E98), c(0xFF4A4A52)),
        Rule(listOf("car setting", "vehicle", "car info", "steering", "swc", "canbus", "can bus"), R.drawable.ai_steering_wheel, c(0xFF7D8BA6), c(0xFF3E4A63)),
        Rule(listOf("car"), R.drawable.ai_car, c(0xFF7D8BA6), c(0xFF3E4A63)),
        Rule(listOf("update", "upgrade", "fota", "ota"), R.drawable.ai_arrows_clockwise, c(0xFF5EE07A), c(0xFF1DA83E)),
        Rule(listOf("voice", "assistant", "speech"), R.drawable.ai_microphone, c(0xFFC77DFF), c(0xFF7B2CBF)),
        Rule(listOf("calendar"), R.drawable.ai_calendar_blank, c(0xFFFF6B6B), c(0xFFE03131)),
        Rule(listOf("clock", "alarm", "timer"), R.drawable.ai_clock, c(0xFF5A5A64), c(0xFF1C1C22)),
        Rule(listOf("calculator"), R.drawable.ai_calculator, c(0xFFFFA43A), c(0xFFE8590C)),
        Rule(listOf("aux", "av in", "avin", "av input"), R.drawable.ai_plugs, c(0xFF8E8E98), c(0xFF4A4A52)),
        Rule(listOf("usb"), R.drawable.ai_usb, c(0xFF8E8E98), c(0xFF4A4A52)),
        Rule(listOf("wifi", "wlan", "hotspot"), R.drawable.ai_wifi_high, c(0xFF3D9BFF), c(0xFF0040DD)),
        Rule(listOf("apk", "install", "app store", "market", "download"), R.drawable.ai_package, c(0xFF5AC8FA), c(0xFF1F6FE5)),
        Rule(listOf("theme", "wallpaper", "ui style"), R.drawable.ai_paint_brush, c(0xFFFF8FCB), c(0xFFC2257A)),
        Rule(listOf("game"), R.drawable.ai_game_controller, c(0xFF7CE38B), c(0xFF2B9348)),
        Rule(listOf("tv", "dtv", "dvb"), R.drawable.ai_television, c(0xFF8E8E98), c(0xFF4A4A52)),
        Rule(listOf("weather"), R.drawable.ai_cloud_sun, c(0xFF64B5FF), c(0xFF2F7BE8)),
        Rule(listOf("setting", "设置"), R.drawable.ai_gear_six, c(0xFF9A9AA2), c(0xFF55555E))
    )

    /** Brands keep their real icons even when the head unit preinstalled them. */
    private val brandPrefixes = listOf(
        "com.google.", "com.android.chrome", "com.android.vending", "com.spotify", "com.netflix", "com.waze",
        "com.whatsapp", "com.amazon", "in.amazon", "com.facebook", "com.instagram", "com.jio", "com.gaana",
        "com.bsbportal", "com.mxtech", "com.mapmyindia", "org.videolan", "tv.", "com.hotstar", "in.startv"
    )

    fun match(ctx: Context, label: String, pkg: String, info: ApplicationInfo): Pair<Drawable, IntArray>? {
        val system = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        if (!system) return null
        if (brandPrefixes.any { pkg.startsWith(it) }) return null
        val text = " " + label.lowercase() + " "
        val p = pkg.lowercase()
        val rule = rules.firstOrNull { r -> r.words.any { w -> text.contains(w) } }
            ?: rules.firstOrNull { r -> r.words.any { w -> w.length >= 4 && !w.contains(' ') && p.contains(w) } }
            ?: return null
        @Suppress("DEPRECATION")
        val d = ctx.resources.getDrawable(rule.icon) ?: return null
        return d to intArrayOf(rule.top, rule.bottom)
    }

    /** The same tile colours, toned down for the Tinted style. */
    val MONO = intArrayOf(Color.rgb(78, 78, 88), Color.rgb(36, 36, 44))
}
