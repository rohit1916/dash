package com.hellorohit.dash

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings

/**
 * Music playing on the head unit itself (YouTube Music, Spotify… installed on the screen).
 * Used when no iPhone music is available over the link.
 */
class LocalMedia(private val ctx: Context, private val onChange: () -> Unit) {
    private var manager: MediaSessionManager? = null
    var controller: MediaController? = null
        private set
    private var started = false

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        pick(list)
    }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = onChange()
        override fun onPlaybackStateChanged(state: PlaybackState?) = onChange()
        override fun onSessionDestroyed() = setController(null)
    }

    fun accessGranted(): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")
            ?: return false
        return flat.contains(ctx.packageName)
    }

    fun start() {
        if (started || !accessGranted()) return
        val component = ComponentName(ctx, MediaListenerService::class.java)
        try {
            val m = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            m.addOnActiveSessionsChangedListener(sessionsListener, component)
            manager = m
            started = true
            pick(m.getActiveSessions(component))
        } catch (e: SecurityException) {
        }
    }

    fun stop() {
        manager?.removeOnActiveSessionsChangedListener(sessionsListener)
        controller?.unregisterCallback(callback)
        started = false
    }

    private fun pick(list: List<MediaController>?) {
        val best = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list?.firstOrNull()
        setController(best)
    }

    private fun setController(c: MediaController?) {
        if (c != null && controller?.sessionToken == c.sessionToken) {
            onChange(); return
        }
        controller?.unregisterCallback(callback)
        controller = c
        c?.registerCallback(callback)
        onChange()
    }

    val title: String
        get() = controller?.metadata?.let {
            it.getString(MediaMetadata.METADATA_KEY_TITLE) ?: it.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        } ?: ""

    val artist: String
        get() = controller?.metadata?.let {
            it.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: it.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                ?: it.getString(MediaMetadata.METADATA_KEY_ALBUM)
        } ?: ""

    val art: Bitmap?
        get() = controller?.metadata?.let {
            it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: it.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        }

    val playing: Boolean get() = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
    val packageName: String? get() = controller?.packageName

    fun command(cmd: Int) {
        val t = controller?.transportControls ?: return
        when (cmd) {
            PhoneHub.CMD_TOGGLE -> if (playing) t.pause() else t.play()
            PhoneHub.CMD_NEXT -> t.skipToNext()
            PhoneHub.CMD_PREV -> t.skipToPrevious()
            PhoneHub.CMD_PLAY -> t.play()
            PhoneHub.CMD_PAUSE -> t.pause()
        }
    }
}
