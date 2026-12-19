package com.hellorohit.dash

import android.service.notification.NotificationListenerService

/**
 * Empty on purpose. Android only lets an app see "what's playing" in other apps
 * (YouTube Music, Spotify…) if it has notification access, and that access is granted
 * to a service like this one. Dash never reads or stores your notifications.
 */
class MediaListenerService : NotificationListenerService()
