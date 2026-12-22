package com.hellorohit.dash

import android.content.Context

/** Saved settings: favourites, recents, hidden apps, wallpaper, Home/Work addresses. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("dash_prefs", Context.MODE_PRIVATE)

    fun hasFavorites(): Boolean = sp.contains(KEY_FAVORITES)

    var favorites: List<String>
        get() = split(sp.getString(KEY_FAVORITES, "") ?: "")
        set(value) = put(KEY_FAVORITES, value.joinToString(","))

    val recents: List<String>
        get() = split(sp.getString(KEY_RECENTS, "") ?: "")

    fun addRecent(pkg: String) {
        put(KEY_RECENTS, (listOf(pkg) + recents.filter { it != pkg }).take(8).joinToString(","))
    }

    var hidden: Set<String>
        get() = split(sp.getString(KEY_HIDDEN, "") ?: "").toSet()
        set(value) = put(KEY_HIDDEN, value.joinToString(","))

    var wallpaper: String
        get() = sp.getString(KEY_WALL, "aurora") ?: "aurora"
        set(value) = put(KEY_WALL, value)

    var iconPack: String?
        get() = sp.getString(KEY_PACK, null)
        set(value) = put(KEY_PACK, value)

    /** "dash" (built-in premium icons), "original", "mono" (tinted), or "pack:<package>". */
    var iconStyle: String
        get() = sp.getString(KEY_STYLE, null) ?: iconPack?.let { "pack:$it" } ?: "dash"
        set(value) = put(KEY_STYLE, value)

    var musicApp: String?
        get() = sp.getString(KEY_MUSIC, null)
        set(value) = put(KEY_MUSIC, value)

    var homeAddress: String?
        get() = sp.getString(KEY_HOME, null)
        set(value) = put(KEY_HOME, value)

    var workAddress: String?
        get() = sp.getString(KEY_WORK, null)
        set(value) = put(KEY_WORK, value)

    var firstRunDone: Boolean
        get() = sp.getBoolean(KEY_FIRST, false)
        set(value) {
            sp.edit().putBoolean(KEY_FIRST, value).apply()
        }

    private fun put(k: String, v: String?) {
        sp.edit().putString(k, v).apply()
    }

    private fun split(s: String): List<String> = s.split(",").filter { it.isNotBlank() }

    private companion object {
        const val KEY_FAVORITES = "favorites"
        const val KEY_RECENTS = "recents"
        const val KEY_HIDDEN = "hidden"
        const val KEY_WALL = "wallpaper"
        const val KEY_HOME = "home"
        const val KEY_WORK = "work"
        const val KEY_FIRST = "first_run_done"
        const val KEY_PACK = "icon_pack"
        const val KEY_MUSIC = "music_app"
        const val KEY_STYLE = "icon_style"
    }
}
