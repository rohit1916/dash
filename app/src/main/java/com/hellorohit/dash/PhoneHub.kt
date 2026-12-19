package com.hellorohit.dash

import android.os.Handler
import android.os.Looper

/** One notification forwarded from the iPhone (via Apple's ANCS Bluetooth service). */
data class PhoneNotification(
    val uid: Int,
    val appId: String,
    val appName: String,
    val title: String,
    val message: String,
    val category: Int,
    val canPositive: Boolean,
    val canNegative: Boolean,
    val time: Long
) {
    val isCall: Boolean get() = category == PhoneHub.CAT_INCOMING_CALL
}

/**
 * Shared live state of the iPhone link. The Bluetooth service writes to it,
 * the screens read from it. Everything is delivered on the main thread.
 */
object PhoneHub {
    const val CAT_INCOMING_CALL = 1
    const val CAT_MISSED_CALL = 2

    // Media remote commands (Apple Media Service)
    const val CMD_PLAY = 0
    const val CMD_PAUSE = 1
    const val CMD_TOGGLE = 2
    const val CMD_NEXT = 3
    const val CMD_PREV = 4
    const val CMD_VOL_UP = 5
    const val CMD_VOL_DOWN = 6

    enum class Link { OFF, NO_BLUETOOTH, BLUETOOTH_OFF, NEEDS_PERMISSION, UNSUPPORTED, WAITING, PAIRING, CONNECTED }

    interface Actions {
        fun media(cmd: Int)
        fun notificationAction(uid: Int, positive: Boolean)
    }

    interface Listener {
        fun onPhoneChanged() {}
        fun onNewNotification(n: PhoneNotification) {}
        fun onNotificationRemoved(uid: Int) {}
    }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<Listener>()

    var link = Link.OFF
    var linkDetail = ""
    var phoneName: String? = null
    var battery = -1
    var mediaApp = ""
    var mediaTitle = ""
    var mediaArtist = ""
    var mediaAlbum = ""
    var mediaPlaying = false
    val notifications = mutableListOf<PhoneNotification>()
    var actions: Actions? = null

    val connected: Boolean get() = link == Link.CONNECTED
    val hasMedia: Boolean get() = connected && mediaTitle.isNotBlank()

    fun addListener(l: Listener) {
        if (l !in listeners) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    fun changed() = main.post { listeners.toList().forEach { it.onPhoneChanged() } }

    fun setLink(state: Link, detail: String = "") = main.post {
        link = state
        linkDetail = detail
        if (state != Link.CONNECTED) {
            mediaTitle = ""; mediaArtist = ""; mediaAlbum = ""; mediaApp = ""; mediaPlaying = false
            battery = -1
        }
        listeners.toList().forEach { it.onPhoneChanged() }
    }

    fun add(n: PhoneNotification) = main.post {
        notifications.removeAll { it.uid == n.uid }
        notifications.add(0, n)
        while (notifications.size > 50) notifications.removeAt(notifications.size - 1)
        listeners.toList().forEach {
            it.onNewNotification(n)
            it.onPhoneChanged()
        }
    }

    fun remove(uid: Int) = main.post {
        notifications.removeAll { it.uid == uid }
        listeners.toList().forEach {
            it.onNotificationRemoved(uid)
            it.onPhoneChanged()
        }
    }

    fun clearNotifications() {
        notifications.clear()
        changed()
    }
}

/** Friendly names for common iPhone apps (by their App Store bundle ID). */
object AppNames {
    private val known = mapOf(
        "net.whatsapp.WhatsApp" to "WhatsApp",
        "net.whatsapp.WhatsAppSMB" to "WhatsApp Business",
        "com.apple.MobileSMS" to "Messages",
        "com.apple.mobilephone" to "Phone",
        "com.apple.mobilemail" to "Mail",
        "com.apple.mobilecal" to "Calendar",
        "com.apple.reminders" to "Reminders",
        "com.apple.facetime" to "FaceTime",
        "com.google.Gmail" to "Gmail",
        "com.burbn.instagram" to "Instagram",
        "com.facebook.Facebook" to "Facebook",
        "com.facebook.Messenger" to "Messenger",
        "ph.telegra.Telegraph" to "Telegram",
        "com.atebits.Tweetie2" to "X",
        "com.toyopagroup.picaboo" to "Snapchat",
        "com.linkedin.LinkedIn" to "LinkedIn",
        "com.tinyspeck.chatlyio" to "Slack",
        "com.microsoft.skype.teams" to "Teams",
        "com.google.Maps" to "Google Maps",
        "com.apple.Maps" to "Maps",
        "com.ubercab.UberClient" to "Uber",
        "com.olacabs.customer" to "Ola",
        "com.swiggy.swiggy" to "Swiggy",
        "com.zomato.zomato" to "Zomato",
        "com.phonepe.PhonePeApp" to "PhonePe",
        "com.google.paisa" to "Google Pay",
        "net.one97.paytm" to "Paytm",
        "com.spotify.client" to "Spotify",
        "com.google.ios.youtube" to "YouTube",
        "com.google.ios.youtubemusic" to "YouTube Music",
        "com.apple.Music" to "Music",
        "in.amazon.mShop.android.shopping" to "Amazon",
        "com.amazon.Amazon" to "Amazon"
    )

    fun name(bundleId: String): String {
        known[bundleId]?.let { return it }
        val last = bundleId.substringAfterLast('.').ifBlank { return "iPhone" }
        return last.replaceFirstChar { it.uppercase() }
    }

    /** Icon colour per app, so banners feel familiar. */
    fun color(bundleId: String): Int = when {
        bundleId.contains("whatsapp", true) -> 0xFF25D366.toInt()
        bundleId == "com.apple.MobileSMS" || bundleId == "com.apple.mobilephone" ||
            bundleId == "com.apple.facetime" -> C.GREEN
        bundleId.contains("instagram", true) -> 0xFFE1306C.toInt()
        bundleId.contains("gmail", true) || bundleId.contains("youtube", true) -> 0xFFEA4335.toInt()
        bundleId.contains("telegra", true) || bundleId.contains("mail", true) -> 0xFF2AABEE.toInt()
        bundleId.contains("spotify", true) -> 0xFF1DB954.toInt()
        bundleId.contains("snap", true) -> 0xFFFFC300.toInt()
        bundleId.contains("linkedin", true) || bundleId.contains("facebook", true) -> 0xFF1877F2.toInt()
        else -> C.ACCENT
    }
}
