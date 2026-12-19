package com.hellorohit.dash

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Small helpers so screens can be built in code without lots of XML. */
object C {
    const val TEXT = Color.WHITE
    val TEXT2 = Color.argb(170, 235, 235, 245)
    val TEXT3 = Color.argb(115, 235, 235, 245)
    val ACCENT = Color.rgb(10, 132, 255)
    val GREEN = Color.rgb(48, 209, 88)
    val RED = Color.rgb(255, 69, 58)
    val ORANGE = Color.rgb(255, 159, 10)
    val PINK = Color.rgb(255, 55, 95)
    val PURPLE = Color.rgb(191, 90, 242)
    val ROW = Color.argb(26, 255, 255, 255)
}

fun Context.dp(v: Float): Int = TypedValue.applyDimension(
    TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics
).toInt()

fun Context.dp(v: Int): Int = dp(v.toFloat())

val ROUNDED: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
val BOLD: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
val LIGHT: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)

fun Context.label(
    text: CharSequence = "",
    sizeSp: Float = 15f,
    color: Int = C.TEXT,
    face: Typeface = ROUNDED,
    lines: Int = 1
): TextView = TextView(this).apply {
    this.text = text
    textSize = sizeSp
    setTextColor(color)
    typeface = face
    maxLines = lines
    ellipsize = TextUtils.TruncateAt.END
    includeFontPadding = false
    setShadowLayer(6f, 0f, 1f, Color.argb(60, 0, 0, 0))
}

fun Context.glyph(resId: Int, color: Int = C.TEXT, padDp: Int = 0): ImageView =
    ImageView(this).apply {
        setImageResource(resId)
        setColorFilter(color)
        scaleType = ImageView.ScaleType.FIT_CENTER
        val p = dp(padDp)
        setPadding(p, p, p, p)
    }

fun rounded(color: Int, radiusPx: Float): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusPx
    }

fun oval(color: Int): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

fun gradient(c1: Int, c2: Int, radiusPx: Float): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply {
        cornerRadius = radiusPx
    }

fun Context.vbox(gravity: Int = Gravity.NO_GRAVITY): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    this.gravity = gravity
}

fun Context.hbox(gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    this.gravity = gravity
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
fun flp(w: Int, h: Int, gravity: Int = Gravity.NO_GRAVITY) = FrameLayout.LayoutParams(w, h, gravity)

fun LinearLayout.LayoutParams.margins(l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
    apply { setMargins(l, t, r, b) }

fun FrameLayout.LayoutParams.margins(l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
    apply { setMargins(l, t, r, b) }

fun Context.spacer(): View = View(this)

/** Glass content depends on where a view sits on screen, so redraw after things move. */
fun invalidateTree(v: View) {
    v.invalidate()
    if (v is ViewGroup) for (i in 0 until v.childCount) invalidateTree(v.getChildAt(i))
}

/** Gentle press feedback, like CarPlay's. */
fun View.pressable(onClick: () -> Unit): View {
    isClickable = true
    setOnClickListener { onClick() }
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(0.94f).scaleY(0.94f).alpha(0.85f).setDuration(90).start()
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).start()
        }
        false
    }
    return this
}
