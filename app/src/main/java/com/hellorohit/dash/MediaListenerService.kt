package com.hellorohit.dash

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * With notification access, Android lets Dash see "what's playing" in other apps.
 * Many head units' Bluetooth music apps don't share song details the standard way,
 * but do show them in their notification, so Dash also reads the song title and
 * artist from music-related notifications. Nothing is stored.
 */
class MediaListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        try {
            activeNotifications?.forEach { read(it) }
        } catch (e: Exception) {
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = read(sbn)

    private fun read(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        val pkg = sbn.packageName ?: return
        val e = n.extras ?: return
        val isMedia = e.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            n.category == Notification.CATEGORY_TRANSPORT ||
            pkg.contains("music", true) || pkg.contains("bt", true) || pkg.contains("bluetooth", true) ||
            pkg.contains("a2dp", true) || pkg.contains("media", true)
        if (!isMedia || pkg == packageName) return
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isBlank()) return
        // Skip generic status lines like "Bluetooth connected"
        val lower = title.lowercase()
        if (lower.contains("connected") || lower.contains("bluetooth") || lower == "music") return
        NotificationMedia.update(pkg, title, text)
    }
}

/** Latest song seen in a music notification. */
object NotificationMedia {
    var title = ""
        private set
    var artist = ""
        private set
    var pkg: String? = null
        private set
    var listener: (() -> Unit)? = null

    fun update(p: String, t: String, a: String) {
        if (t == title && a == artist) return
        pkg = p
        title = t
        artist = a
        android.os.Handler(android.os.Looper.getMainLooper()).post { listener?.invoke() }
    }
}
