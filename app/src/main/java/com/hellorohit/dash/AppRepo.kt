package com.hellorohit.dash

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.drawable.Drawable
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

data class AppEntry(
    val label: String,
    val pkg: String,
    val component: ComponentName,
    val icon: Drawable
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
    fun load(context: Context, iconPack: String?): List<AppEntry> {
        val pm = context.packageManager
        val pack = iconPack?.let { IconPacks.open(context, it) }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .map { ri ->
                val cn = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
                AppEntry(
                    label = ri.loadLabel(pm).toString(),
                    pkg = ri.activityInfo.packageName,
                    component = cn,
                    icon = pack?.iconFor(cn) ?: ri.loadIcon(pm)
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
