package com.hellorohit.dash

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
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

    // Many head-unit music apps (including Bluetooth music) announce songs with these broadcasts
    private var bcTitle = ""
    private var bcArtist = ""
    private var bcPlaying = false
    private var bcPackage: String? = null
    private var bcRegistered = false

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val t = i.getStringExtra("track") ?: i.getStringExtra("title") ?: i.getStringExtra("TITLE")
            val a = i.getStringExtra("artist") ?: i.getStringExtra("ARTIST")
            if (t != null) bcTitle = t
            if (a != null) bcArtist = a
            if (i.hasExtra("playing")) bcPlaying = i.getBooleanExtra("playing", bcPlaying)
            if (i.hasExtra("isPlaying")) bcPlaying = i.getBooleanExtra("isPlaying", bcPlaying)
            bcPackage = i.getStringExtra("package") ?: bcPackage
            onChange()
        }
    }

    private val broadcastActions = listOf(
        "com.android.music.metachanged", "com.android.music.playstatechanged",
        "com.android.music.playbackcomplete", "com.android.music.queuechanged",
        "com.htc.music.metachanged", "com.sec.android.app.music.metachanged",
        "com.miui.player.metachanged", "com.amazon.mp3.metachanged",
        "com.andrew.apollo.metachanged", "com.real.IMP.metachanged",
        "com.sonyericsson.music.metachanged", "com.samsung.sec.android.MusicPlayer.metachanged",
        "com.syu.music.metachanged", "com.syu.bt.metachanged", "com.fyt.music.metachanged",
        "android.bluetooth.avrcp.metachanged"
    )

    fun listenForBroadcasts() {
        NotificationMedia.listener = { onChange() }
        if (bcRegistered) return
        val f = IntentFilter()
        broadcastActions.forEach { f.addAction(it) }
        try {
            ctx.registerReceiver(broadcastReceiver, f)
            bcRegistered = true
        } catch (e: Exception) {
        }
    }

    /** Sends play/pause/next/previous to whatever is playing, including the car's Bluetooth music. */
    fun mediaKey(cmd: Int) {
        val code = when (cmd) {
            PhoneHub.CMD_NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            PhoneHub.CMD_PREV -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            PhoneHub.CMD_PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            PhoneHub.CMD_PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val t = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
            am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) bcPlaying = !bcPlaying
            onChange()
        } catch (e: Exception) {
        }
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
        if (bcRegistered) try {
            ctx.unregisterReceiver(broadcastReceiver)
        } catch (e: Exception) {
        }
        bcRegistered = false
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
        } ?: bcTitle.ifBlank { NotificationMedia.title }

    val artist: String
        get() = controller?.metadata?.let {
            it.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: it.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                ?: it.getString(MediaMetadata.METADATA_KEY_ALBUM)
        } ?: bcArtist.ifBlank { NotificationMedia.artist }

    val art: Bitmap?
        get() = controller?.metadata?.let {
            it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: it.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        }

    val playing: Boolean
        get() = controller?.let { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: bcPlaying
    val packageName: String? get() = controller?.packageName ?: bcPackage ?: NotificationMedia.pkg

    fun command(cmd: Int) {
        val t = controller?.transportControls
        if (t == null) {
            mediaKey(cmd); return
        }
        when (cmd) {
            PhoneHub.CMD_TOGGLE -> if (playing) t.pause() else t.play()
            PhoneHub.CMD_NEXT -> t.skipToNext()
            PhoneHub.CMD_PREV -> t.skipToPrevious()
            PhoneHub.CMD_PLAY -> t.play()
            PhoneHub.CMD_PAUSE -> t.pause()
        }
    }
}
