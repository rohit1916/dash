package com.hellorohit.dash

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min

/**
 * Dash: the whole home screen.
 *
 *  ┌──────┬──────────────────────────────────────────┐
 *  │clock │  Page 1: Dashboard (map · now playing ·   │
 *  │status│          latest notification)            │
 *  │recent│  Page 2: Widgets (clock · weather · phone)│
 *  │ apps │  Page 3+: App grid                        │
 *  │  🔔  │                                           │
 *  │  ⊞   │            • • •                          │
 *  └──────┴──────────────────────────────────────────┘
 */
class MainActivity : Activity(), PhoneHub.Listener {

    private lateinit var prefs: Prefs
    private var apps: List<AppEntry> = emptyList()
    private lateinit var localMedia: LocalMedia
    private val h = Handler(Looper.getMainLooper())

    // Shell
    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var pager: Pager
    private lateinit var dots: PageDots
    private lateinit var screenLayer: FrameLayout
    private lateinit var bannerLayer: FrameLayout

    // Sidebar
    private lateinit var statusIcon: ImageView
    private lateinit var statusText: TextView
    private lateinit var recentsBox: LinearLayout
    private lateinit var badge: TextView
    private lateinit var homeGlyph: ImageView

    // Dashboard
    private lateinit var mapImage: ImageView
    private lateinit var mapDot: View
    private lateinit var mapHint: TextView
    private lateinit var npArt: ImageView
    private lateinit var npTitle: TextView
    private lateinit var npArtist: TextView
    private lateinit var npSource: TextView
    private lateinit var npPlay: ImageView
    private lateinit var npControls: View
    private lateinit var infoCard: LinearLayout

    // Widgets page
    private lateinit var wxPlace: TextView
    private lateinit var wxTemp: TextView
    private lateinit var wxText: TextView
    private lateinit var wxRange: TextView
    private lateinit var wxIcon: ImageView
    private lateinit var phBattery: TextView
    private lateinit var phBar: View
    private lateinit var phBarBox: FrameLayout
    private lateinit var phStatus: TextView
    private lateinit var phName: TextView
    private lateinit var phRecent: LinearLayout

    // Overlays
    private var screen: View? = null
    private var screenRefresh: (() -> Unit)? = null
    private var banner: View? = null
    private var bannerUid: Int? = null

    private var lastMapLoc: android.location.Location? = null
    private var lastWeather = 0L
    private var lastUpdateCheck = 0L
    private var pendingUpdate: Updater.Release? = null
    private var appPagesSize = Pair(0, 0)

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = loadApps()
    }

    // =========================================================
    // Lifecycle
    // =========================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        Wallpapers.load(this, prefs.wallpaper)
        localMedia = LocalMedia(this) { refreshMedia() }
        localMedia.listenForBroadcasts()

        buildShell()
        setContentView(root)
        immersive()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        registerReceiver(packageReceiver, filter)

        PhoneHub.addListener(this)
        askPermissions()
        PhoneLinkService.start(this)
        loadApps()
        refreshAll()
        h.post(tick)
        if (!prefs.firstRunDone) h.postDelayed({ showWelcome() }, 700)
    }

    override fun onResume() {
        super.onResume()
        immersive()
        localMedia.start()
        PhoneLinkService.start(this)
        renderRecents()
        refreshAll()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home button while Dash is open → back to the Dashboard
        closeScreen()
        pager.goTo(0)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            screen != null -> closeScreen()
            pager.current != 0 -> pager.goTo(0)
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(packageReceiver)
        } catch (e: Exception) {
        }
        PhoneHub.removeListener(this)
        localMedia.stop()
        h.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
    }

    private val tick = object : Runnable {
        override fun run() {
            refreshMap()
            refreshWeather()
            checkUpdates(false)
            h.postDelayed(this, 60_000)
        }
    }

    private fun askPermissions() {
        if (Build.VERSION.SDK_INT < 23) return
        val wanted = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 31) {
            wanted += Manifest.permission.BLUETOOTH_CONNECT
            wanted += Manifest.permission.BLUETOOTH_ADVERTISE
        }
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        PhoneLinkService.start(this)
        lastMapLoc = null
        lastWeather = 0
        refreshMap()
        refreshWeather()
    }

    // =========================================================
    // Shell: wallpaper, sidebar, pager
    // =========================================================

    private fun buildShell() {
        root = FrameLayout(this)
        root.addView(WallpaperView(this), flp(MATCH, MATCH))

        val shell = hbox(Gravity.NO_GRAVITY)
        val p = dp(10)
        shell.setPadding(p, p, p, p)
        root.addView(shell, flp(MATCH, MATCH))

        shell.addView(buildSidebar(), lp(dp(84), MATCH))

        content = FrameLayout(this)
        shell.addView(content, lp(0, MATCH, 1f).margins(l = dp(10)))

        pager = Pager(this)
        content.addView(pager, flp(MATCH, MATCH).margins(b = dp(16)))
        dots = PageDots(this)
        content.addView(dots, flp(MATCH, dp(16), Gravity.BOTTOM))
        screenLayer = FrameLayout(this)
        content.addView(screenLayer, flp(MATCH, MATCH))

        bannerLayer = FrameLayout(this)
        root.addView(bannerLayer, flp(MATCH, WRAP, Gravity.TOP))

        pager.addPage(buildDashboard())
        pager.addPage(buildWidgets())
        pager.onPageChanged = { i ->
            dots.selected = i
            homeGlyph.setImageResource(if (i >= 2) R.drawable.ic_dashboard else R.drawable.ic_apps)
        }
        dots.count = pager.pages.size

        pager.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val size = Pair(r - l, b - t)
            if (size != appPagesSize && size.first > 0) {
                appPagesSize = size
                h.post { buildAppPages(); renderRecents() }
            }
        }
    }

    private fun buildSidebar(): View {
        val g = GlassView(this, 30f)
        val col = vbox(Gravity.CENTER_HORIZONTAL)
        col.setPadding(0, dp(16), 0, dp(12))
        g.addView(col, flp(MATCH, MATCH))

        val clock = TextClock(this).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            textSize = 20f
            setTextColor(C.TEXT)
            typeface = BOLD
        }
        col.addView(clock, lp(WRAP, WRAP))

        val status = hbox(Gravity.CENTER)
        statusIcon = glyph(R.drawable.ic_bluetooth, C.TEXT3)
        statusText = label("", 11f, C.TEXT2)
        status.addView(statusIcon, lp(dp(13), dp(13)))
        status.addView(statusText, lp(WRAP, WRAP).margins(l = dp(2)))
        col.addView(status, lp(WRAP, WRAP).margins(t = dp(4)))

        recentsBox = vbox(Gravity.CENTER_HORIZONTAL)
        col.addView(recentsBox, lp(MATCH, 0, 1f).margins(t = dp(10)))

        // Notifications bell with badge
        val bell = FrameLayout(this)
        bell.addView(glyph(R.drawable.ic_bell, C.TEXT, 10), flp(dp(44), dp(44), Gravity.CENTER))
        badge = label("", 10f, C.TEXT, BOLD).apply {
            gravity = Gravity.CENTER
            background = oval(C.RED)
            visibility = View.GONE
        }
        bell.addView(badge, flp(dp(18), dp(18), Gravity.TOP or Gravity.END))
        bell.pressable { openNotifications() }
        col.addView(bell, lp(dp(48), dp(48)).margins(b = dp(6)))

        // CarPlay's bottom button: Dashboard ⇄ apps
        val home = FrameLayout(this)
        home.background = oval(Color.argb(60, 255, 255, 255))
        homeGlyph = glyph(R.drawable.ic_apps, C.TEXT, 13)
        home.addView(homeGlyph, flp(MATCH, MATCH))
        home.pressable {
            closeScreen()
            pager.goTo(if (pager.current >= 2) 0 else min(2, pager.pages.size - 1))
        }
        home.setOnLongClickListener { openSettings(); true }
        col.addView(home, lp(dp(52), dp(52)))
        return g
    }

    // =========================================================
    // Page 1: Dashboard
    // =========================================================

    private fun buildDashboard(): View {
        val row = hbox(Gravity.NO_GRAVITY)

        // ---- Map card ----
        val map = GlassView(this, 28f)
        mapImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.95f
        }
        map.addView(mapImage, flp(MATCH, MATCH))
        mapHint = label("Turn on location to see the map here", 14f, C.TEXT2, lines = 2).apply {
            gravity = Gravity.CENTER
        }
        map.addView(mapHint, flp(MATCH, WRAP, Gravity.CENTER).margins(l = dp(24), r = dp(24)))
        mapDot = FrameLayout(this).apply {
            background = oval(Color.WHITE)
            val inner = View(this@MainActivity).apply { background = oval(C.ACCENT) }
            addView(inner, flp(dp(14), dp(14), Gravity.CENTER))
            visibility = View.GONE
        }
        map.addView(mapDot, flp(dp(22), dp(22), Gravity.CENTER))

        map.addView(label("Map data © Esri, © OpenStreetMap", 8f, C.TEXT3), flp(WRAP, WRAP, Gravity.TOP or Gravity.END).margins(t = dp(68), r = dp(16)))

        val overlay = vbox()
        overlay.setPadding(dp(12), dp(12), dp(12), dp(12))
        map.addView(overlay, flp(MATCH, MATCH))

        val search = GlassView(this, 24f).apply { tint = Color.argb(110, 20, 20, 28) }
        val searchRow = hbox()
        searchRow.setPadding(dp(16), 0, dp(16), 0)
        searchRow.addView(glyph(R.drawable.ic_search, C.TEXT2), lp(dp(22), dp(22)))
        searchRow.addView(label("Where to?", 17f, C.TEXT2), lp(WRAP, WRAP).margins(l = dp(10)))
        search.addView(searchRow, flp(MATCH, MATCH))
        search.pressable { askText("Where to?", null, "Search a place or address") { searchPlace(it) } }
        overlay.addView(search, lp(MATCH, dp(50)))

        overlay.addView(spacer(), lp(MATCH, 0, 1f))

        val places = hbox()
        places.addView(placePill(R.drawable.ic_house, "Home", true), lp(0, dp(52), 1f).margins(r = dp(8)))
        places.addView(placePill(R.drawable.ic_work, "Work", false), lp(0, dp(52), 1f))
        overlay.addView(places, lp(MATCH, WRAP))
        map.pressable { openMaps() }
        row.addView(map, lp(0, MATCH, 1.15f).margins(r = dp(10)))

        // ---- Right column ----
        val right = vbox()
        right.addView(buildNowPlayingCard(), lp(MATCH, 0, 1.35f).margins(b = dp(10)))
        val info = GlassView(this, 28f)
        infoCard = vbox()
        infoCard.setPadding(dp(16), dp(14), dp(16), dp(14))
        info.addView(infoCard, flp(MATCH, MATCH))
        info.pressable {
            when {
                PhoneHub.notifications.isNotEmpty() -> openNotifications()
                else -> openPhoneApp()
            }
        }
        right.addView(info, lp(MATCH, 0, 1f))
        row.addView(right, lp(0, MATCH, 1f))
        return row
    }

    private fun placePill(icon: Int, name: String, isHome: Boolean): View {
        val g = GlassView(this, 24f).apply { tint = Color.argb(110, 20, 20, 28) }
        val r = hbox(Gravity.CENTER)
        r.addView(glyph(icon, C.ACCENT), lp(dp(22), dp(22)))
        r.addView(label(name, 16f, C.TEXT, BOLD), lp(WRAP, WRAP).margins(l = dp(8)))
        g.addView(r, flp(MATCH, MATCH))
        g.pressable {
            val addr = if (isHome) prefs.homeAddress else prefs.workAddress
            if (addr == null) editAddress(isHome) else navigateTo(addr)
        }
        g.setOnLongClickListener { editAddress(isHome); true }
        return g
    }

    private fun buildNowPlayingCard(): View {
        val g = GlassView(this, 28f)
        val col = vbox()
        col.setPadding(dp(16), dp(14), dp(16), dp(12))
        g.addView(col, flp(MATCH, MATCH))

        val head = hbox()
        head.addView(label("NOW PLAYING", 11f, C.TEXT3, BOLD).apply { letterSpacing = 0.08f }, lp(WRAP, WRAP))
        head.addView(spacer(), lp(0, 1, 1f))
        npSource = label("", 12f, C.ACCENT)
        head.addView(npSource, lp(WRAP, WRAP))
        col.addView(head, lp(MATCH, WRAP))

        val body = hbox()
        npArt = artView()
        body.addView(npArt, lp(dp(68), dp(68)))
        val texts = vbox()
        npTitle = label("", 17f, C.TEXT, BOLD)
        npArtist = label("", 14f, C.TEXT2, lines = 2)
        texts.addView(npTitle, lp(MATCH, WRAP))
        texts.addView(npArtist, lp(MATCH, WRAP).margins(t = dp(3)))
        body.addView(texts, lp(0, WRAP, 1f).margins(l = dp(12)))
        col.addView(body, lp(MATCH, WRAP).margins(t = dp(10)))

        col.addView(spacer(), lp(MATCH, 0, 1f))

        val controls = hbox(Gravity.CENTER)
        controls.addView(glyph(R.drawable.ic_prev, C.TEXT, 8).also { it.pressable { mediaCmd(PhoneHub.CMD_PREV) } }, lp(dp(46), dp(46)))
        npPlay = glyph(R.drawable.ic_play, Color.BLACK, 13).apply { background = oval(Color.WHITE) }
        npPlay.pressable { mediaCmd(PhoneHub.CMD_TOGGLE) }
        controls.addView(npPlay, lp(dp(54), dp(54)).margins(l = dp(22), r = dp(22)))
        controls.addView(glyph(R.drawable.ic_next, C.TEXT, 8).also { it.pressable { mediaCmd(PhoneHub.CMD_NEXT) } }, lp(dp(46), dp(46)))
        npControls = controls
        col.addView(controls, lp(MATCH, WRAP))

        g.pressable { openNowPlaying() }
        return g
    }

    private fun artView(): ImageView = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.width * 0.16f)
            }
        }
        clipToOutline = true
    }

    // =========================================================
    // Page 2: Widgets (like CarPlay's iOS 26 widget page)
    // =========================================================

    private fun buildWidgets(): View {
        val row = hbox(Gravity.NO_GRAVITY)

        // Clock
        val clock = GlassView(this, 28f)
        val cc = vbox(Gravity.CENTER)
        cc.addView(TextClock(this).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            textSize = 58f
            setTextColor(C.TEXT)
            typeface = LIGHT
        }, lp(WRAP, WRAP))
        cc.addView(TextClock(this).apply {
            format12Hour = "EEEE, d MMMM"
            format24Hour = "EEEE, d MMMM"
            textSize = 16f
            setTextColor(C.TEXT2)
            typeface = ROUNDED
        }, lp(WRAP, WRAP).margins(t = dp(4)))
        clock.addView(cc, flp(MATCH, MATCH))
        row.addView(clock, lp(0, MATCH, 1f).margins(r = dp(10)))

        // Weather
        val wx = GlassView(this, 28f)
        val wc = vbox()
        wc.setPadding(dp(18), dp(16), dp(18), dp(16))
        wxPlace = label("Weather", 15f, C.TEXT, BOLD)
        wxTemp = label("--°", 60f, C.TEXT, LIGHT)
        wc.addView(wxPlace, lp(MATCH, WRAP))
        wc.addView(wxTemp, lp(WRAP, WRAP).margins(t = dp(4)))
        wc.addView(spacer(), lp(MATCH, 0, 1f))
        wxIcon = glyph(R.drawable.wx_cloud_sun, C.TEXT)
        wc.addView(wxIcon, lp(dp(72), dp(72)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        wc.addView(spacer(), lp(MATCH, 0, 1f))
        wxText = label("Needs location", 15f, C.TEXT, BOLD)
        wxRange = label("", 14f, C.TEXT2)
        wc.addView(wxText, lp(MATCH, WRAP).margins(t = dp(6)))
        wc.addView(wxRange, lp(MATCH, WRAP).margins(t = dp(2)))
        wx.addView(wc, flp(MATCH, MATCH))
        wx.pressable { lastWeather = 0; refreshWeather() }
        row.addView(wx, lp(0, MATCH, 1f).margins(r = dp(10)))

        // Phone
        val ph = GlassView(this, 28f)
        val pc = vbox()
        pc.setPadding(dp(18), dp(16), dp(18), dp(16))
        phName = label("iPhone", 15f, C.TEXT, BOLD)
        pc.addView(phName, lp(MATCH, WRAP))
        phBattery = label("--", 52f, C.TEXT, LIGHT)
        pc.addView(phBattery, lp(WRAP, WRAP).margins(t = dp(4)))
        phBarBox = FrameLayout(this).apply { background = rounded(Color.argb(50, 255, 255, 255), dp(5).toFloat()) }
        phBar = View(this).apply { background = rounded(C.GREEN, dp(5).toFloat()) }
        phBarBox.addView(phBar, flp(0, MATCH))
        pc.addView(phBarBox, lp(MATCH, dp(10)).margins(t = dp(8)))
        phRecent = vbox()
        pc.addView(phRecent, lp(MATCH, 0, 1f).margins(t = dp(14)))
        phStatus = label("", 14f, C.TEXT2, lines = 3)
        pc.addView(phStatus, lp(MATCH, WRAP))
        ph.addView(pc, flp(MATCH, MATCH))
        ph.pressable { openSettings() }
        row.addView(ph, lp(0, MATCH, 1f))
        return row
    }

    // =========================================================
    // Pages 3+: app grid
    // =========================================================

    private class Tile(
        val label: String,
        val icon: Drawable?,
        val colors: IntArray?,
        val onClick: () -> Unit,
        val onLong: (() -> Unit)?
    )

    private fun tileColors(a: AppEntry): IntArray? =
        if (a.colors != null && prefs.iconStyle == "mono") BuiltInIcons.MONO else a.colors

    private fun builtInTiles(): List<Tile> = if (prefs.iconStyle == "mono") listOf(
        Tile("Now Playing", getDrawable(R.drawable.ic_music), BuiltInIcons.MONO, { openNowPlaying() }, null),
        Tile("Notifications", getDrawable(R.drawable.ic_chat), BuiltInIcons.MONO, { openNotifications() }, null),
        Tile("Dash Settings", getDrawable(R.drawable.ic_settings), BuiltInIcons.MONO, { openSettings() }, null)
    ) else listOf(
        Tile("Now Playing", getDrawable(R.drawable.ic_music), intArrayOf(C.PINK, Color.rgb(200, 30, 70)), { openNowPlaying() }, null),
        Tile("Notifications", getDrawable(R.drawable.ic_chat), intArrayOf(C.GREEN, Color.rgb(30, 150, 60)), { openNotifications() }, null),
        Tile("Dash Settings", getDrawable(R.drawable.ic_settings), intArrayOf(Color.rgb(142, 142, 147), Color.rgb(72, 72, 78)), { openSettings() }, null)
    )

    private fun buildAppPages() {
        if (pager.width == 0) return
        val hidden = prefs.hidden
        val tiles = builtInTiles() + apps.filter { it.pkg !in hidden }.map { a ->
            Tile(a.label, a.icon, tileColors(a), { launch(a) }, { appMenu(a) })
        }
        val cols = max(4, pager.width / dp(116))
        val rows = max(2, pager.height / dp(132))
        val perPage = cols * rows
        val keepPage = pager.current
        pager.removePagesFrom(2)
        tiles.chunked(perPage).forEach { chunk ->
            val page = vbox()
            page.setPadding(0, dp(6), 0, 0)
            chunk.chunked(cols).forEach { rowTiles ->
                val r = hbox(Gravity.NO_GRAVITY)
                rowTiles.forEach { r.addView(tileView(it), lp(0, MATCH, 1f)) }
                repeat(cols - rowTiles.size) { r.addView(spacer(), lp(0, MATCH, 1f)) }
                page.addView(r, lp(MATCH, 0, 1f))
            }
            repeat(rows - (chunk.size + cols - 1) / cols) { page.addView(spacer(), lp(MATCH, 0, 1f)) }
            pager.addPage(page)
        }
        dots.count = pager.pages.size
        pager.goTo(min(keepPage, pager.pages.size - 1), animate = false)
        dots.selected = pager.current
    }

    private fun tileView(t: Tile, iconDp: Int = 68, showLabel: Boolean = true): View {
        val box = vbox(Gravity.CENTER)
        val icon = GlassIcon(this).apply {
            glyphColors = t.colors
            icon = t.icon
            mono = prefs.iconStyle == "mono"
        }
        box.addView(icon, lp(dp(iconDp), dp(iconDp)))
        if (showLabel) {
            box.addView(label(t.label, 12.5f, C.TEXT).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP).margins(t = dp(7)))
        }
        box.pressable { t.onClick() }
        t.onLong?.let { long -> box.setOnLongClickListener { long(); true } }
        return box
    }

    // =========================================================
    // Apps, recents, launching
    // =========================================================

    private fun loadApps() {
        Net.async({ AppRepo.load(this, prefs.iconStyle) }) { list ->
            apps = list ?: emptyList()
            if (!prefs.hasFavorites()) prefs.favorites = AppRepo.defaultFavorites(apps)
            buildAppPages()
            renderRecents()
        }
    }

    private fun appFor(pkg: String?): AppEntry? = apps.firstOrNull { it.pkg == pkg }

    private fun renderRecents() {
        if (!::recentsBox.isInitialized) return
        recentsBox.removeAllViews()
        val slots = if (recentsBox.height > 0) max(1, min(4, recentsBox.height / dp(66))) else 3
        (prefs.recents + prefs.favorites).distinct()
            .mapNotNull { appFor(it) }
            .filter { it.pkg !in prefs.hidden }
            .take(slots)
            .forEach { a ->
                val t = Tile(a.label, a.icon, tileColors(a), { launch(a) }, { appMenu(a) })
                recentsBox.addView(tileView(t, 54, false), lp(MATCH, dp(66)))
            }
    }

    private fun launch(a: AppEntry) {
        try {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(a.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            )
            prefs.addRecent(a.pkg)
        } catch (e: Exception) {
            toast("Couldn't open ${a.label}")
        }
    }

    private fun launchPackage(pkg: String): Boolean {
        appFor(pkg)?.let { launch(it); return true }
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (e: Exception) {
            false
        }
    }

    private fun appMenu(a: AppEntry) {
        val fav = a.pkg in prefs.favorites
        val items = arrayOf(
            if (fav) "Unpin from sidebar" else "Pin to sidebar",
            "Hide from Home",
            "App info"
        )
        dialog().setTitle(a.label).setItems(items) { _, which ->
            when (which) {
                0 -> {
                    prefs.favorites = if (fav) prefs.favorites - a.pkg else (listOf(a.pkg) + prefs.favorites).distinct().take(4)
                    renderRecents()
                }
                1 -> {
                    prefs.hidden = prefs.hidden + a.pkg
                    buildAppPages(); renderRecents()
                    toast("Hidden. Unhide it in Dash Settings.")
                }
                2 -> try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.pkg)))
                } catch (e: Exception) {
                }
            }
        }.show()
    }

    // =========================================================
    // Live data: map, weather, phone, media
    // =========================================================

    private fun refreshAll() {
        refreshMedia()
        refreshPhone()
    }

    private var mapBusy = false

    private fun refreshMap() {
        if (mapBusy) return
        mapBusy = true
        Net.warmUp(this)
        Net.async({
            val loc = Net.bestLocation(this) ?: return@async null
            val prev = lastMapLoc
            if (prev != null && prev.distanceTo(loc) < 150 && mapImage.drawable != null) return@async null
            lastMapLoc = loc
            MapTiles.render(loc.latitude, loc.longitude)
        }) { bmp ->
            mapBusy = false
            if (bmp != null) {
                mapImage.setImageBitmap(bmp)
                mapHint.visibility = View.GONE
                mapDot.visibility = View.VISIBLE
            } else if (mapImage.drawable == null) {
                lastMapLoc = null
                mapHint.text = "Map needs internet. Connect this screen's Wi-Fi to your iPhone hotspot"
            }
        }
    }

    private fun refreshWeather() {
        if (System.currentTimeMillis() - lastWeather < 30 * 60_000) return
        lastWeather = System.currentTimeMillis()
        Net.async({
            val loc = Net.bestLocation(this) ?: return@async null
            Weather.fetch(this, loc)
        }) { w ->
            if (w == null) {
                lastWeather = 0
                wxText.text = "Needs internet"
                return@async
            }
            wxPlace.text = w.place.ifBlank { "Weather" }
            wxTemp.text = "${w.temp}°"
            wxText.text = w.text
            wxRange.text = "H:${w.hi}°  L:${w.lo}°"
            wxIcon.setImageResource(w.icon)
        }
    }

    override fun onPhoneChanged() {
        refreshPhone()
        refreshMedia()
    }

    override fun onNewNotification(n: PhoneNotification) = showBanner(n)

    override fun onNotificationRemoved(uid: Int) {
        if (bannerUid == uid) dismissBanner()
    }

    private fun linkDescription(): String = when (PhoneHub.link) {
        PhoneHub.Link.CONNECTED -> "Connected · notifications, calls and music are live"
        PhoneHub.Link.WAITING -> "Not connected. On iPhone: Settings › Bluetooth › tap ${PhoneHub.linkDetail.ifBlank { "this screen" }}"
        PhoneHub.Link.PAIRING -> PhoneHub.linkDetail.ifBlank { "Pairing…" }
        PhoneHub.Link.NEEDS_PERMISSION -> "Allow Bluetooth access in Dash Settings"
        PhoneHub.Link.BLUETOOTH_OFF ->
            "Calls and music use the screen's own Bluetooth. For iPhone notifications, turn on the screen's second Bluetooth in Dash Settings"
        PhoneHub.Link.UNSUPPORTED, PhoneHub.Link.NO_BLUETOOTH ->
            "Calls and music work through the car's Bluetooth. This screen's Bluetooth can't share iPhone notifications"
        PhoneHub.Link.OFF -> "Starting…"
    }

    private fun refreshPhone() {
        val connected = PhoneHub.connected
        val batt = PhoneHub.battery
        statusIcon.setColorFilter(if (connected) C.ACCENT else C.TEXT3)
        statusIcon.setImageResource(if (connected && batt >= 0) R.drawable.ic_battery else R.drawable.ic_bluetooth)
        statusText.text = if (connected && batt >= 0) "$batt%" else ""

        val count = PhoneHub.notifications.size
        badge.visibility = if (count > 0) View.VISIBLE else View.GONE
        badge.text = if (count > 9) "9+" else count.toString()

        // Widgets page phone card
        phName.text = PhoneHub.phoneName ?: "iPhone"
        phBattery.text = if (connected && batt >= 0) "$batt%" else "--"
        phBarBox.post {
            val frac = if (connected && batt >= 0) batt / 100f else 0f
            phBar.layoutParams = (phBar.layoutParams as FrameLayout.LayoutParams).apply {
                width = (phBarBox.width * frac).toInt()
            }
            phBar.background = rounded(if (batt in 0..20) C.RED else C.GREEN, dp(5).toFloat())
            phBar.requestLayout()
        }
        phStatus.text = linkDescription()
        phRecent.removeAllViews()
        PhoneHub.notifications.take(3).forEach { n ->
            val r = hbox()
            r.addView(appBadge(n, 22), lp(dp(22), dp(22)))
            val t = vbox()
            t.addView(label(n.title.ifBlank { n.appName }, 13f, C.TEXT, BOLD), lp(MATCH, WRAP))
            t.addView(label(n.message, 12f, C.TEXT2), lp(MATCH, WRAP))
            r.addView(t, lp(0, WRAP, 1f).margins(l = dp(8)))
            phRecent.addView(r, lp(MATCH, WRAP).margins(b = dp(10)))
        }

        // Dashboard info card: latest notification, or phone status
        infoCard.removeAllViews()
        val latest = PhoneHub.notifications.firstOrNull()
        if (latest != null) {
            val head = hbox()
            head.addView(appBadge(latest, 26), lp(dp(26), dp(26)))
            head.addView(label(latest.appName.uppercase(), 11f, C.TEXT2, BOLD).apply { letterSpacing = 0.06f }, lp(0, WRAP, 1f).margins(l = dp(8)))
            head.addView(label(ago(latest.time), 11f, C.TEXT3), lp(WRAP, WRAP))
            infoCard.addView(head, lp(MATCH, WRAP))
            infoCard.addView(label(latest.title.ifBlank { latest.appName }, 16f, C.TEXT, BOLD), lp(MATCH, WRAP).margins(t = dp(8)))
            infoCard.addView(label(latest.message, 14f, C.TEXT2, lines = 3), lp(MATCH, WRAP).margins(t = dp(3)))
        } else {
            val head = hbox()
            head.addView(glyph(R.drawable.ic_phone, if (connected) C.GREEN else C.TEXT2), lp(dp(20), dp(20)))
            head.addView(label(PhoneHub.phoneName ?: "iPhone", 16f, C.TEXT, BOLD), lp(0, WRAP, 1f).margins(l = dp(8)))
            if (connected && batt >= 0) head.addView(label("$batt%", 14f, C.TEXT2), lp(WRAP, WRAP))
            infoCard.addView(head, lp(MATCH, WRAP))
            infoCard.addView(
                label(if (connected) "No new notifications" else linkDescription(), 14f, C.TEXT2, lines = 3),
                lp(MATCH, WRAP).margins(t = dp(8))
            )
        }
        screenRefresh?.invoke()
    }

    private class Media(
        val title: String, val artist: String, val source: String,
        val playing: Boolean, val art: Bitmap?, val fromPhone: Boolean
    )

    private fun media(): Media? {
        if (PhoneHub.hasMedia) {
            return Media(
                PhoneHub.mediaTitle, PhoneHub.mediaArtist,
                PhoneHub.mediaApp.ifBlank { "iPhone" } + " · iPhone",
                PhoneHub.mediaPlaying, null, true
            )
        }
        if (localMedia.title.isNotBlank()) {
            return Media(
                localMedia.title, localMedia.artist,
                appFor(localMedia.packageName)?.label ?: "Bluetooth music",
                localMedia.playing, localMedia.art, false
            )
        }
        return null
    }

    /** Adds an album cover from the internet when the music source didn't send one. */
    private fun withArtwork(m: Media?): Media? {
        if (m == null || m.art != null || m.title.isBlank()) return m
        val art = Artwork.get(m.title, m.artist) { refreshMedia() } ?: return m
        return Media(m.title, m.artist, m.source, m.playing, art, m.fromPhone)
    }

    private fun mediaCmd(cmd: Int) {
        val m = media()
        if (m == null) {
            // Nothing identified: send the button to whatever is playing (e.g. iPhone via Bluetooth)
            localMedia.mediaKey(cmd); return
        }
        if (m.fromPhone) PhoneHub.actions?.media(cmd) else localMedia.command(cmd)
    }

    private fun setArt(view: ImageView, m: Media?) {
        if (m?.art != null) {
            view.background = null
            view.setPadding(0, 0, 0, 0)
            view.scaleType = ImageView.ScaleType.CENTER_CROP
            view.clearColorFilter()
            view.setImageBitmap(m.art)
        } else {
            val seed = (m?.title ?: "").hashCode()
            val palettes = listOf(
                intArrayOf(C.PINK, C.PURPLE), intArrayOf(C.ORANGE, C.PINK),
                intArrayOf(C.ACCENT, C.PURPLE), intArrayOf(Color.rgb(100, 210, 255), C.ACCENT)
            )
            val pal = palettes[((seed % palettes.size) + palettes.size) % palettes.size]
            view.background = gradient(pal[0], pal[1], 0f)
            val p = view.width.takeIf { it > 0 }?.let { it / 4 } ?: dp(16)
            view.setPadding(p, p, p, p)
            view.scaleType = ImageView.ScaleType.FIT_CENTER
            view.setImageResource(R.drawable.ic_music)
            view.setColorFilter(Color.WHITE)
        }
    }

    private fun refreshMedia() {
        if (!::npTitle.isInitialized) return
        val m = withArtwork(media())
        setArt(npArt, m)
        if (m == null) {
            npTitle.text = "Bluetooth music"
            npArtist.text = if (localMedia.accessGranted()) "Buttons control your iPhone's music" else "Buttons control your iPhone's music · tap for song names"
            npSource.text = musicAppLabel()
            npPlay.setImageResource(if (localMedia.playing) R.drawable.ic_pause else R.drawable.ic_play)
        } else {
            npTitle.text = m.title
            npArtist.text = m.artist
            npSource.text = m.source
            npPlay.setImageResource(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play)
        }
        screenRefresh?.invoke()
    }

    /** The app the music button opens: your choice, else the screen's Bluetooth music app. */
    private fun musicApp(): AppEntry? =
        prefs.musicApp?.let { appFor(it) } ?: AppRepo.btMusicApp(apps) ?: AppRepo.bluetoothApp(apps)

    private fun musicAppLabel(): String = musicApp()?.label ?: ""

    private fun openMusicApp() {
        val a = musicApp()
        if (a != null) launch(a) else chooseMusicApp()
    }

    private fun chooseMusicApp() {
        val list = apps.filter { it.pkg !in prefs.hidden }
        dialog().setTitle("Which app plays your music?")
            .setItems(list.map { it.label }.toTypedArray()) { _, which ->
                prefs.musicApp = list[which].pkg
                refreshMedia()
                screenRefresh?.invoke()
            }.show()
    }

    private fun openPhoneApp() {
        val a = AppRepo.bluetoothApp(apps)
        if (a != null) launch(a) else openSettings()
    }

    private fun enableSecondBluetooth() {
        try {
            startActivity(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (e: Exception) {
            toast("This screen doesn't allow turning it on")
        }
    }

    // =========================================================
    // Banners: notifications and incoming calls
    // =========================================================

    private fun appBadge(n: PhoneNotification, sizeDp: Int): View {
        val f = FrameLayout(this)
        f.background = rounded(AppNames.color(n.appId), dp(sizeDp) * 0.26f)
        val icon = if (n.category == PhoneHub.CAT_INCOMING_CALL || n.category == PhoneHub.CAT_MISSED_CALL) R.drawable.ic_phone else R.drawable.ic_chat
        f.addView(glyph(icon, Color.WHITE, max(3, sizeDp / 5)), flp(MATCH, MATCH))
        return f
    }

    private fun showBanner(n: PhoneNotification) {
        dismissBanner(animate = false)
        val g = GlassView(this, 26f).apply { tint = Color.argb(130, 22, 22, 30) }
        val row = hbox()
        row.setPadding(dp(14), dp(12), dp(14), dp(12))
        row.addView(appBadge(n, 44), lp(dp(44), dp(44)))
        val texts = vbox()
        val top = hbox()
        top.addView(label(n.appName, 12f, C.TEXT2, BOLD), lp(0, WRAP, 1f))
        top.addView(label(if (n.isCall) "Incoming call" else "now", 12f, C.TEXT3), lp(WRAP, WRAP))
        texts.addView(top, lp(MATCH, WRAP))
        texts.addView(label(n.title.ifBlank { n.appName }, 16f, C.TEXT, BOLD), lp(MATCH, WRAP).margins(t = dp(2)))
        if (n.message.isNotBlank() && !n.isCall) {
            texts.addView(label(n.message, 14f, C.TEXT2, lines = 2), lp(MATCH, WRAP).margins(t = dp(2)))
        }
        row.addView(texts, lp(0, WRAP, 1f).margins(l = dp(12)))

        if (n.isCall) {
            if (n.canNegative) row.addView(callButton(false, n.uid), lp(dp(50), dp(50)).margins(l = dp(10)))
            if (n.canPositive) row.addView(callButton(true, n.uid), lp(dp(50), dp(50)).margins(l = dp(10)))
        }
        g.addView(row, flp(MATCH, WRAP))
        if (!n.isCall) g.pressable { dismissBanner(); openNotifications() }

        val width = if (root.width > dp(100)) min(dp(560), root.width - dp(40)) else dp(560)
        bannerLayer.addView(g, flp(width, WRAP, Gravity.CENTER_HORIZONTAL).margins(t = dp(12)))
        banner = g
        bannerUid = n.uid
        g.translationY = -dp(140).toFloat()
        g.animate().translationY(0f).setDuration(320)
            .setInterpolator(android.view.animation.OvershootInterpolator(0.8f))
            .setUpdateListener { g.invalidate() }
            .withEndAction { g.invalidate() }
            .start()
        h.removeCallbacks(autoDismiss)
        h.postDelayed(autoDismiss, if (n.isCall) 45_000 else 6_000)
    }

    private fun callButton(answer: Boolean, uid: Int): View {
        val b = FrameLayout(this)
        b.background = oval(if (answer) C.GREEN else C.RED)
        b.addView(glyph(if (answer) R.drawable.ic_phone else R.drawable.ic_call_end, Color.WHITE, 12), flp(MATCH, MATCH))
        b.pressable {
            PhoneHub.actions?.notificationAction(uid, answer)
            dismissBanner()
        }
        return b
    }

    private val autoDismiss = Runnable { dismissBanner() }

    private fun dismissBanner(animate: Boolean = true) {
        val b = banner ?: return
        banner = null
        bannerUid = null
        if (!animate) {
            bannerLayer.removeView(b); return
        }
        b.animate().translationY(-b.height.toFloat() - dp(20)).setDuration(220)
            .withEndAction { bannerLayer.removeView(b) }.start()
    }

    private fun ago(t: Long): String =
        if (System.currentTimeMillis() - t < 60_000) "now"
        else DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

    // =========================================================
    // Full screens (shown over the pages, sidebar stays)
    // =========================================================

    private fun openScreen(title: String, body: View, action: View? = null, refresh: (() -> Unit)? = null) {
        closeScreen(animate = false)
        val g = GlassView(this, 28f).apply { tint = Color.argb(120, 16, 16, 22) }
        val col = vbox()
        g.addView(col, flp(MATCH, MATCH))
        val head = hbox()
        head.setPadding(dp(8), dp(8), dp(16), 0)
        head.addView(glyph(R.drawable.ic_back, C.TEXT, 12).also { it.pressable { closeScreen() } }, lp(dp(48), dp(48)))
        head.addView(label(title, 22f, C.TEXT, BOLD), lp(0, WRAP, 1f).margins(l = dp(4)))
        action?.let { head.addView(it, lp(WRAP, WRAP)) }
        col.addView(head, lp(MATCH, WRAP))
        col.addView(body, lp(MATCH, 0, 1f))
        screenLayer.addView(g, flp(MATCH, MATCH))
        screen = g
        screenRefresh = refresh
        g.alpha = 0f
        g.scaleX = 0.96f
        g.scaleY = 0.96f
        g.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200)
            .withEndAction { invalidateTree(g) }.start()
    }

    private fun closeScreen(animate: Boolean = true) {
        val s = screen ?: return
        screen = null
        screenRefresh = null
        if (!animate) {
            screenLayer.removeView(s); return
        }
        s.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(160)
            .withEndAction { screenLayer.removeView(s) }.start()
    }

    private fun pillButton(text: String, color: Int = Color.argb(60, 255, 255, 255), onClick: () -> Unit): TextView =
        label(text, 14f, C.TEXT, BOLD).apply {
            gravity = Gravity.CENTER
            background = rounded(color, dp(20).toFloat())
            setPadding(dp(16), dp(10), dp(16), dp(10))
            pressable(onClick)
        }

    // ---- Now Playing ----
    private fun openNowPlaying() {
        val body = hbox(Gravity.CENTER_VERTICAL)
        body.setPadding(dp(28), dp(8), dp(28), dp(20))
        val art = artView()
        body.addView(art, lp(dp(200), dp(200)))
        val col = vbox()
        val source = label("", 14f, C.ACCENT, BOLD)
        val title = label("", 28f, C.TEXT, BOLD, lines = 2)
        val artist = label("", 18f, C.TEXT2, lines = 2)
        col.addView(source, lp(MATCH, WRAP))
        col.addView(title, lp(MATCH, WRAP).margins(t = dp(6)))
        col.addView(artist, lp(MATCH, WRAP).margins(t = dp(4)))
        val controls = hbox(Gravity.CENTER_VERTICAL)
        controls.addView(glyph(R.drawable.ic_prev, C.TEXT, 10).also { it.pressable { mediaCmd(PhoneHub.CMD_PREV) } }, lp(dp(62), dp(62)))
        val play = glyph(R.drawable.ic_play, Color.BLACK, 20).apply { background = oval(Color.WHITE) }
        play.pressable { mediaCmd(PhoneHub.CMD_TOGGLE) }
        controls.addView(play, lp(dp(82), dp(82)).margins(l = dp(20), r = dp(20)))
        controls.addView(glyph(R.drawable.ic_next, C.TEXT, 10).also { it.pressable { mediaCmd(PhoneHub.CMD_NEXT) } }, lp(dp(62), dp(62)))
        col.addView(controls, lp(WRAP, WRAP).margins(t = dp(22)))
        val vol = hbox()
        vol.addView(glyph(R.drawable.ic_vol_down, C.TEXT, 10).also { it.background = oval(Color.argb(50, 255, 255, 255)); it.pressable { mediaCmd(PhoneHub.CMD_VOL_DOWN) } }, lp(dp(46), dp(46)))
        vol.addView(glyph(R.drawable.ic_vol_up, C.TEXT, 10).also { it.background = oval(Color.argb(50, 255, 255, 255)); it.pressable { mediaCmd(PhoneHub.CMD_VOL_UP) } }, lp(dp(46), dp(46)).margins(l = dp(12)))
        col.addView(vol, lp(WRAP, WRAP).margins(t = dp(14)))
        val extra = hbox()
        extra.addView(pillButton("Open ${musicAppLabel().ifBlank { "music app" }}") { openMusicApp() }, lp(WRAP, WRAP))
        if (!localMedia.accessGranted()) {
            extra.addView(pillButton("Show song names", C.ACCENT) { openListenerSettings() }, lp(WRAP, WRAP).margins(l = dp(10)))
        }
        col.addView(extra, lp(WRAP, WRAP).margins(t = dp(16)))
        body.addView(col, lp(0, WRAP, 1f).margins(l = dp(32)))

        val update = {
            val m = withArtwork(media())
            setArt(art, m)
            source.text = m?.source ?: ""
            title.text = m?.title ?: "Bluetooth music"
            artist.text = m?.artist ?: "Play on your iPhone. These buttons control it through the car's Bluetooth."
            play.setImageResource(if (m?.playing ?: localMedia.playing) R.drawable.ic_pause else R.drawable.ic_play)
            vol.visibility = if (m?.fromPhone == true) View.VISIBLE else View.GONE
            extra.visibility = if (m == null) View.VISIBLE else View.GONE
        }
        openScreen("Now Playing", body, refresh = update)
        art.post { update() }
    }

    // ---- Notifications ----
    private fun openNotifications() {
        val list = vbox()
        list.setPadding(dp(16), dp(8), dp(16), dp(16))
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(list) }
        val fill = {
            list.removeAllViews()
            if (PhoneHub.notifications.isEmpty()) {
                list.addView(label(
                    if (PhoneHub.connected) "You're all caught up" else "Connect your iPhone to see notifications here.\n${linkDescription()}",
                    16f, C.TEXT2, lines = 4
                ).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP).margins(t = dp(60)))
            }
            PhoneHub.notifications.forEach { n -> list.addView(notificationRow(n), lp(MATCH, WRAP).margins(b = dp(8))) }
        }
        fill()
        openScreen("Notifications", scroll, pillButton("Clear") { PhoneHub.clearNotifications() }, refresh = fill)
    }

    private fun notificationRow(n: PhoneNotification): View {
        val r = hbox(Gravity.TOP)
        r.background = rounded(C.ROW, dp(18).toFloat())
        r.setPadding(dp(14), dp(12), dp(14), dp(12))
        r.addView(appBadge(n, 40), lp(dp(40), dp(40)))
        val t = vbox()
        val top = hbox()
        top.addView(label(n.appName, 12f, C.TEXT2, BOLD), lp(0, WRAP, 1f))
        top.addView(label(ago(n.time), 12f, C.TEXT3), lp(WRAP, WRAP))
        t.addView(top, lp(MATCH, WRAP))
        t.addView(label(n.title.ifBlank { n.appName }, 15f, C.TEXT, BOLD), lp(MATCH, WRAP).margins(t = dp(2)))
        if (n.message.isNotBlank()) t.addView(label(n.message, 14f, C.TEXT2, lines = 4), lp(MATCH, WRAP).margins(t = dp(2)))
        r.addView(t, lp(0, WRAP, 1f).margins(l = dp(12)))
        if (n.isCall) {
            if (n.canNegative) r.addView(callButton(false, n.uid), lp(dp(44), dp(44)).margins(l = dp(8)))
            if (n.canPositive) r.addView(callButton(true, n.uid), lp(dp(44), dp(44)).margins(l = dp(8)))
        }
        return r
    }

    // ---- Settings ----
    private fun section(parent: LinearLayout, title: String) {
        parent.addView(label(title.uppercase(), 12f, C.TEXT3, BOLD).apply { letterSpacing = 0.08f }, lp(MATCH, WRAP).margins(t = dp(18), b = dp(8)))
    }

    private fun settingRow(parent: LinearLayout, title: String, sub: String, action: String?, onClick: (() -> Unit)?): TextView {
        val r = hbox()
        r.background = rounded(C.ROW, dp(16).toFloat())
        r.setPadding(dp(16), dp(12), dp(12), dp(12))
        val t = vbox()
        t.addView(label(title, 15f, C.TEXT, BOLD), lp(MATCH, WRAP))
        val subView = label(sub, 13f, C.TEXT2, lines = 6)
        t.addView(subView, lp(MATCH, WRAP).margins(t = dp(2)))
        r.addView(t, lp(0, WRAP, 1f))
        if (action != null && onClick != null) r.addView(pillButton(action, C.ACCENT, onClick), lp(WRAP, WRAP).margins(l = dp(10)))
        parent.addView(r, lp(MATCH, WRAP).margins(b = dp(8)))
        return subView
    }

    private fun openSettings() {
        val list = vbox()
        list.setPadding(dp(18), 0, dp(18), dp(20))
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(list) }
        val fill = {
            list.removeAllViews()

            section(list, "iPhone")
            val needsPerm = PhoneHub.link == PhoneHub.Link.NEEDS_PERMISSION
            val btOff = PhoneHub.link == PhoneHub.Link.BLUETOOTH_OFF
            settingRow(list, PhoneHub.phoneName ?: "iPhone notifications", linkDescription(),
                when { needsPerm -> "Allow"; btOff -> "Turn on"; else -> null },
                when { needsPerm -> ({ askPermissions() }); btOff -> ({ enableSecondBluetooth() }); else -> null })
            settingRow(list, "Calls", "Calls use the screen's own Bluetooth phone app, as before.",
                if (AppRepo.bluetoothApp(apps) != null) "Open" else null,
                if (AppRepo.bluetoothApp(apps) != null) ({ openPhoneApp() }) else null)
            if (PhoneHub.link != PhoneHub.Link.UNSUPPORTED && PhoneHub.link != PhoneHub.Link.NO_BLUETOOTH) settingRow(list, "How to connect (one time)",
                "1. On your iPhone open Settings › Bluetooth.\n" +
                    "2. Under Other Devices tap \"${PhoneHub.linkDetail.ifBlank { "this screen's name" }}\" and tap Pair.\n" +
                    "3. Tap Allow when asked to share notifications.\n" +
                    "Not listed? Install the free \"LightBlue\" app on the iPhone, tap the same name once, then come back.",
                null, null)

            section(list, "Wallpaper")
            val walls = hbox()
            Wallpapers.ids.forEachIndexed { i, id ->
                val thumb = vbox(Gravity.CENTER)
                val img = artView().apply {
                    val res = when (id) {
                        "sunset" -> R.drawable.wall_sunset_blur
                        "graphite" -> R.drawable.wall_graphite_blur
                        else -> R.drawable.wall_aurora_blur
                    }
                    setImageResource(res)
                    if (id == prefs.wallpaper) {
                        background = rounded(Color.WHITE, dp(14).toFloat())
                        setPadding(dp(3), dp(3), dp(3), dp(3))
                    }
                }
                thumb.addView(img, lp(dp(132), dp(76)))
                thumb.addView(label(Wallpapers.names[i], 13f, C.TEXT2), lp(WRAP, WRAP).margins(t = dp(6)))
                thumb.pressable {
                    prefs.wallpaper = id
                    Wallpapers.load(this, id)
                    invalidateTree(root)
                    screenRefresh?.invoke()
                }
                walls.addView(thumb, lp(WRAP, WRAP).margins(r = dp(14)))
            }
            list.addView(walls, lp(MATCH, WRAP))

            section(list, "Home screen")
            settingRow(list, "Use Dash as the home screen",
                if (isDefaultHome()) "Dash is your home screen." else "Make the Home button always open Dash.",
                if (isDefaultHome()) null else "Set", if (isDefaultHome()) null else ({ openHomeSettings() }))
            val hidden = prefs.hidden.mapNotNull { appFor(it) }
            settingRow(list, "Hidden apps",
                if (hidden.isEmpty()) "Long-press any app on the app pages and choose Hide." else hidden.joinToString(", ") { it.label },
                if (hidden.isEmpty()) null else "Unhide all",
                if (hidden.isEmpty()) null else ({
                    prefs.hidden = emptySet(); buildAppPages(); renderRecents(); screenRefresh?.invoke()
                }))

            section(list, "App icons")
            settingRow(list, "Icon style", iconStyleName() + ". Built in, nothing to download.", "Change", { chooseIconStyle() })

            section(list, "Places")
            settingRow(list, "Home", prefs.homeAddress ?: "Not set", "Edit", { editAddress(true) })
            settingRow(list, "Work", prefs.workAddress ?: "Not set", "Edit", { editAddress(false) })

            section(list, "Music")
            settingRow(list, "Music app", musicAppLabel().ifBlank { "Not chosen" } + ". Opens when you tap Open music.", "Change", { chooseMusicApp() })
            settingRow(list, "Song names on screen",
                if (localMedia.accessGranted()) "On. Songs show in Now Playing when the music app shares them."
                else "Lets Dash read the song name from the screen's music apps.",
                if (localMedia.accessGranted()) null else "Allow",
                if (localMedia.accessGranted()) null else ({ openListenerSettings() }))

            section(list, "Updates")
            val status = settingRow(list, "Dash ${BuildConfig.VERSION_NAME}",
                if (Updater.enabled) "Updates install from GitHub automatically." else "Built outside GitHub, so automatic updates are off.",
                if (Updater.enabled) "Check" else null,
                if (Updater.enabled) ({ checkUpdates(true) }) else null)
            updateStatusView = status
        }
        fill()
        openScreen("Dash Settings", scroll, refresh = fill)
    }

    private var updateStatusView: TextView? = null

    private fun iconStyleName(): String = when {
        prefs.iconStyle == "dash" -> "Dash icons"
        prefs.iconStyle == "original" -> "Original icons"
        prefs.iconStyle == "mono" -> "Tinted"
        else -> IconPacks.installed(this).firstOrNull { "pack:" + it.pkg == prefs.iconStyle }?.label ?: "Icon pack"
    }

    private fun chooseIconStyle() {
        val packs = IconPacks.installed(this)
        val names = arrayOf(
            "Dash icons: premium icons for the screen's built-in apps",
            "Tinted: every icon in soft monochrome glass",
            "Original icons"
        ) + packs.map { "Icon pack: " + it.label }.toTypedArray()
        val values = arrayOf("dash", "mono", "original") + packs.map { "pack:" + it.pkg }.toTypedArray()
        dialog().setTitle("Icon style").setItems(names) { _, which ->
            prefs.iconStyle = values[which]
            loadApps()
            screenRefresh?.invoke()
        }.show()
    }

    private fun findIconPacks() {
        val q = Uri.encode("ios icon pack")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=$q&c=apps")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=$q&c=apps")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) {
                toast("Open the Play Store and search \"iOS icon pack\"")
            }
        }
    }

    private fun isDefaultHome(): Boolean {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName
    }

    private fun openHomeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
                toast("Find Apps › Default apps › Home app, and choose Dash")
            } catch (e2: Exception) {
            }
        }
    }

    private fun openListenerSettings() {
        try {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            toast("Turn on Dash, then come back")
        } catch (e: ActivityNotFoundException) {
            toast("This screen hides that setting; see the README for the one-line fix")
        }
    }

    // ---- Welcome (first run) ----
    private fun showWelcome() {
        val list = vbox()
        list.setPadding(dp(24), dp(4), dp(24), dp(20))
        list.addView(label("Your car, CarPlay-style. Three quick steps:", 16f, C.TEXT2, lines = 2), lp(MATCH, WRAP).margins(b = dp(12)))
        settingRow(list, "1. Make Dash the home screen", "So the Home button always brings you here.", "Set") { openHomeSettings() }
        settingRow(list, "2. Connect your iPhone",
            "On the iPhone: Settings › Bluetooth › tap \"${PhoneHub.linkDetail.ifBlank { "this screen" }}\" › Pair › Allow notifications. " +
                "Music, calls and notifications then work with no logins.", null, null)
        settingRow(list, "3. Internet for maps & weather", "Turn on iPhone Personal Hotspot and join it from this screen's Wi-Fi once.", "Wi-Fi") {
            try {
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            } catch (e: Exception) {
            }
        }
        val scroll = ScrollView(this).apply { addView(list) }
        prefs.firstRunDone = true
        openScreen("Welcome to Dash", scroll, pillButton("Done", C.ACCENT) { closeScreen() })
    }

    // =========================================================
    // Navigation (Google Maps on the screen, no sign-in needed)
    // =========================================================

    private fun editAddress(isHome: Boolean) {
        val current = if (isHome) prefs.homeAddress else prefs.workAddress
        askText(if (isHome) "Home address" else "Work address", current, "e.g. Indiranagar, Bangalore") { v ->
            if (isHome) prefs.homeAddress = v else prefs.workAddress = v
            screenRefresh?.invoke()
            toast("Saved. Tap to navigate, long-press to change.")
        }
    }

    private fun openMaps() {
        if (!launchPackage(AppRepo.MAPS) && !launchPackage(AppRepo.WAZE)) toast("Install Google Maps to navigate")
    }

    private fun navigateTo(address: String) {
        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(address)))
            .setPackage(AppRepo.MAPS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(nav)
        } catch (e: ActivityNotFoundException) {
            searchPlace(address)
        }
    }

    private fun searchPlace(query: String) {
        val uri = Uri.parse("geo:0,0?q=" + Uri.encode(query))
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage(AppRepo.MAPS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: ActivityNotFoundException) {
                toast("Install Google Maps to navigate")
            }
        }
    }

    // =========================================================
    // Updates
    // =========================================================

    private fun checkUpdates(manual: Boolean) {
        if (!Updater.enabled) return
        val now = System.currentTimeMillis()
        if (!manual && now - lastUpdateCheck < 6 * 3600_000L) return
        lastUpdateCheck = now
        if (manual) updateStatusView?.text = "Checking…"
        Updater.check { r ->
            pendingUpdate = r
            if (r == null) {
                if (manual) updateStatusView?.text = "You're on the latest version."
                return@check
            }
            if (manual) {
                Updater.install(this, r) { updateStatusView?.text = it }
            } else {
                showBanner(
                    PhoneNotification(-1, "dash", "Dash", "Update ready", "Open Dash Settings › Updates › Check to install.",
                        0, false, false, now)
                )
            }
        }
    }

    // =========================================================
    // Small helpers
    // =========================================================

    private fun dialog() = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)

    private fun askText(title: String, current: String?, hint: String, onDone: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(current ?: "")
            this.hint = hint
            setSingleLine()
            setSelection(text.length)
        }
        val wrap = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        dialog().setTitle(title).setView(wrap)
            .setPositiveButton("OK") { _, _ ->
                val v = input.text.toString().trim()
                if (v.isNotEmpty()) onDone(v)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
