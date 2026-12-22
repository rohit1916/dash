package com.hellorohit.dash

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max

// =====================================================================
// Wallpapers: a sharp image for the background and a pre-blurred copy
// that glass panels sample from (no live blur needed, so it's fast).
// =====================================================================
object Wallpapers {
    val ids = listOf("aurora", "sunset", "graphite")
    val names = listOf("Aurora", "Sunset", "Graphite")

    var sharp: Bitmap? = null
        private set
    var blur: Bitmap? = null
        private set
    var current: String = ""
        private set

    fun load(ctx: Context, id: String) {
        if (id == current && sharp != null) return
        val (s, b) = when (id) {
            "sunset" -> R.drawable.wall_sunset to R.drawable.wall_sunset_blur
            "graphite" -> R.drawable.wall_graphite to R.drawable.wall_graphite_blur
            else -> R.drawable.wall_aurora to R.drawable.wall_aurora_blur
        }
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        sharp = BitmapFactory.decodeResource(ctx.resources, s, opts)
        blur = BitmapFactory.decodeResource(ctx.resources, b)
        current = id
    }

    /** "Center crop" the bitmap onto a w×h screen. */
    fun cropMatrix(bmp: Bitmap, w: Float, h: Float, out: Matrix) {
        val s = max(w / bmp.width, h / bmp.height)
        out.setScale(s, s)
        out.postTranslate((w - bmp.width * s) / 2f, (h - bmp.height * s) / 2f)
    }
}

/** Full-screen wallpaper with a light darkening for legibility. */
class WallpaperView(ctx: Context) : View(ctx) {
    private val m = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun onDraw(canvas: Canvas) {
        val bmp = Wallpapers.sharp
        if (bmp == null) {
            canvas.drawColor(Color.BLACK)
            return
        }
        Wallpapers.cropMatrix(bmp, width.toFloat(), height.toFloat(), m)
        canvas.drawBitmap(bmp, m, paint)
        canvas.drawColor(Color.argb(70, 0, 0, 0))
    }
}

// =====================================================================
// GlassView: a frosted Liquid Glass panel.
// =====================================================================
open class GlassView(ctx: Context, radiusDp: Float = 26f) : FrameLayout(ctx) {
    var radius: Float = ctx.dp(radiusDp).toFloat()
        set(value) {
            field = value
            invalidateOutline()
            rebuildShaders()
            invalidate()
        }

    /** 0 = clearer glass, 1 = darker glass. */
    var tint: Int = Color.argb(128, 12, 12, 20)

    private val loc = IntArray(2)
    private val rootLoc = IntArray(2)
    private val m = Matrix()
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(1.2f).toFloat().coerceAtLeast(1.5f)
    }
    private val rect = RectF()

    init {
        setWillNotDraw(false)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        clipToOutline = true
        elevation = 0f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders()
    }

    private fun rebuildShaders() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        sheen.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(Color.argb(30, 255, 255, 255), Color.argb(6, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        rim.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.argb(170, 255, 255, 255),
                Color.argb(30, 255, 255, 255),
                Color.argb(18, 255, 255, 255),
                Color.argb(95, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val blur = Wallpapers.blur
        val root = rootView
        if (blur != null && root != null && root.width > 0) {
            getLocationInWindow(loc)
            root.getLocationInWindow(rootLoc)
            Wallpapers.cropMatrix(blur, root.width.toFloat(), root.height.toFloat(), m)
            m.postTranslate(
                (rootLoc[0] - loc[0]).toFloat() - translationXOffset(),
                (rootLoc[1] - loc[1]).toFloat()
            )
            canvas.drawBitmap(blur, m, bmpPaint)
        }
        canvas.drawColor(tint)
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRect(rect, sheen)
        super.onDraw(canvas)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        // Bright specular edge on top of everything inside
        val inset = rim.strokeWidth / 2f
        rect.set(inset, inset, width - inset, height - inset)
        canvas.drawRoundRect(rect, radius - inset, radius - inset, rim)
    }

    /** Subclasses can nudge sampling; default none. */
    protected open fun translationXOffset(): Float = 0f
}

// =====================================================================
// GlassIcon: CarPlay-style app icon. Real app icons are drawn full-bleed
// (adaptive icons edge to edge, older icons on a clean white tile, like iOS).
// =====================================================================
class GlassIcon(ctx: Context) : View(ctx) {
    var icon: Drawable? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Gradient tile with a white glyph (for Dash's own tiles). */
    var glyphColors: IntArray? = null

    /** Tinted style: icons shown in soft monochrome on dark glass, like iOS tinted icons. */
    var mono: Boolean = false

    private val monoFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply {
        setSaturation(0f)
        postConcat(android.graphics.ColorMatrix(floatArrayOf(
            1.15f, 0f, 0f, 0f, 18f,
            0f, 1.15f, 0f, 0f, 18f,
            0f, 0f, 1.2f, 0f, 26f,
            0f, 0f, 0f, 1f, 0f
        )))
    })

    private val back = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(1f).toFloat().coerceAtLeast(1.2f)
    }
    private val rect = RectF()

    init {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.width * 0.24f)
            }
        }
        clipToOutline = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rim.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(Color.argb(190, 255, 255, 255), Color.argb(20, 255, 255, 255), Color.argb(80, 255, 255, 255)),
            null, Shader.TileMode.CLAMP
        )
        // Soft glass sheen over the top half of every icon
        shade.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(Color.argb(60, 255, 255, 255), Color.argb(0, 255, 255, 255), Color.argb(0, 0, 0, 0), Color.argb(40, 0, 0, 0)),
            floatArrayOf(0f, 0.45f, 0.7f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = w * 0.24f
        rect.set(0f, 0f, w, h)
        val colors = glyphColors
        val d = icon
        if (mono && colors == null && d != null) {
            back.shader = LinearGradient(0f, 0f, 0f, h, BuiltInIcons.MONO, null, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(rect, r, r, back)
            val pad = (w * 0.16f).toInt()
            d.setBounds(pad, pad, (w - pad).toInt(), (h - pad).toInt())
            d.colorFilter = monoFilter
            d.draw(canvas)
            d.colorFilter = null
            canvas.drawRoundRect(rect, r, r, shade)
            val inset = rim.strokeWidth / 2f
            rect.set(inset, inset, w - inset, h - inset)
            canvas.drawRoundRect(rect, r - inset, r - inset, rim)
            return
        }
        when {
            colors != null -> {
                back.shader = LinearGradient(0f, 0f, 0f, h, colors, null, Shader.TileMode.CLAMP)
                canvas.drawRoundRect(rect, r, r, back)
                d?.let {
                    val pad = (w * 0.22f).toInt()
                    it.setBounds(pad, pad, (w - pad).toInt(), (h - pad).toInt())
                    it.draw(canvas)
                }
            }
            d != null && Build.VERSION.SDK_INT >= 26 && d is AdaptiveIconDrawable -> {
                // Draw both layers edge to edge; our rounded clip acts as the mask
                val ext = (w * 0.25f).toInt()
                d.background?.let { it.setBounds(-ext, -ext, (w + ext).toInt(), (h + ext).toInt()); it.draw(canvas) }
                d.foreground?.let { it.setBounds(-ext, -ext, (w + ext).toInt(), (h + ext).toInt()); it.draw(canvas) }
            }
            d != null && IconShape.isFullSquare(d) -> {
                d.setBounds(0, 0, w.toInt(), h.toInt())
                d.draw(canvas)
            }
            d != null -> {
                // Older round/irregular icon: place it on a clean white tile
                back.shader = LinearGradient(0f, 0f, 0f, h, Color.WHITE, Color.rgb(232, 232, 237), Shader.TileMode.CLAMP)
                canvas.drawRoundRect(rect, r, r, back)
                val pad = (w * 0.13f).toInt()
                d.setBounds(pad, pad, (w - pad).toInt(), (h - pad).toInt())
                d.draw(canvas)
            }
        }
        canvas.drawRoundRect(rect, r, r, shade)
        val inset = rim.strokeWidth / 2f
        rect.set(inset, inset, w - inset, h - inset)
        canvas.drawRoundRect(rect, r - inset, r - inset, rim)
    }
}

/** Works out once per icon whether it already fills its square (so it can go full-bleed). */
object IconShape {
    private val cache = java.util.WeakHashMap<Drawable, Boolean>()

    fun isFullSquare(d: Drawable): Boolean = cache.getOrPut(d) {
        try {
            val s = 48
            val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val old = d.copyBounds()
            d.setBounds(0, 0, s, s)
            d.draw(c)
            d.bounds = old
            // Opaque near all four corners → a square icon
            val pts = listOf(3 to 3, s - 4 to 3, 3 to s - 4, s - 4 to s - 4)
            val full = pts.all { (x, y) -> Color.alpha(bmp.getPixel(x, y)) > 200 }
            bmp.recycle()
            full
        } catch (e: Exception) {
            false
        }
    }
}

// =====================================================================
// Pager: swipe between Dashboard, Widgets and App pages (like CarPlay).
// =====================================================================
class Pager(ctx: Context) : FrameLayout(ctx) {
    val pages = mutableListOf<View>()
    var current = 0
        private set
    var onPageChanged: ((Int) -> Unit)? = null

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var tracker: VelocityTracker? = null
    private var anim: ValueAnimator? = null

    fun addPage(v: View) {
        pages.add(v)
        addView(v, LayoutParams(MATCH, MATCH))
        place(0f)
    }

    fun removePagesFrom(index: Int) {
        while (pages.size > index) removeView(pages.removeAt(pages.size - 1))
        if (current >= pages.size) current = (pages.size - 1).coerceAtLeast(0)
        place(0f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        place(0f)
    }

    private fun place(offset: Float) {
        val w = width.toFloat()
        pages.forEachIndexed { i, p ->
            p.translationX = (i - current) * w + offset
            p.visibility = if (abs(p.translationX) < w + 1) VISIBLE else INVISIBLE
        }
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> start(e)
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(e)
                val dx = e.x - downX
                val dy = e.y - downY
                if (!dragging && abs(dx) > slop && abs(dx) > abs(dy) * 1.3f) {
                    dragging = true
                    downX = e.x
                    anim?.cancel()
                }
            }
        }
        return dragging
    }

    private fun start(e: MotionEvent) {
        downX = e.x
        downY = e.y
        dragging = false
        tracker?.recycle()
        tracker = VelocityTracker.obtain().also { it.addMovement(e) }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> start(e)
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(e)
                if (!dragging && abs(e.x - downX) > slop) {
                    dragging = true
                    downX = e.x
                }
                if (dragging) {
                    var off = e.x - downX
                    if ((current == 0 && off > 0) || (current == pages.size - 1 && off < 0)) off /= 3f
                    place(off)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracker?.addMovement(e)
                tracker?.computeCurrentVelocity(1000)
                val v = tracker?.xVelocity ?: 0f
                val off = if (dragging) e.x - downX else 0f
                var target = current
                if (dragging) {
                    if (off < -width / 4f || v < -900f) target++
                    else if (off > width / 4f || v > 900f) target--
                }
                tracker?.recycle()
                tracker = null
                dragging = false
                goTo(target.coerceIn(0, (pages.size - 1).coerceAtLeast(0)), off)
            }
        }
        return true
    }

    fun goTo(index: Int, fromOffset: Float = 0f, animate: Boolean = true) {
        if (pages.isEmpty()) return
        val old = current
        current = index.coerceIn(0, pages.size - 1)
        val startOff = fromOffset + (current - old) * width.toFloat()
        anim?.cancel()
        if (!animate || width == 0) {
            place(0f)
            invalidateTree(this)
        } else {
            anim = ValueAnimator.ofFloat(startOff, 0f).apply {
                duration = 280
                interpolator = DecelerateInterpolator(2.2f)
                addUpdateListener { place(it.animatedValue as Float) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        invalidateTree(this@Pager)
                    }
                })
                start()
            }
        }
        if (old != current) onPageChanged?.invoke(current)
    }
}

/** Little page indicator dots. */
class PageDots(ctx: Context) : View(ctx) {
    var count = 0
        set(v) {
            field = v
            invalidate()
        }
    var selected = 0
        set(v) {
            field = v
            invalidate()
        }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = ctx.dp(3.5f).toFloat()
    private val gap = ctx.dp(14).toFloat()

    override fun onDraw(canvas: Canvas) {
        if (count <= 1) return
        val total = (count - 1) * gap
        var x = width / 2f - total / 2f
        val y = height / 2f
        for (i in 0 until count) {
            p.color = if (i == selected) Color.WHITE else Color.argb(90, 255, 255, 255)
            canvas.drawCircle(x, y, r, p)
            x += gap
        }
    }
}
