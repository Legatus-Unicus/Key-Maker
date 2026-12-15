package app.keymaker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class CropDrawable(private val bmp: Bitmap) : Drawable() {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val s = maxOf(b.width().toFloat() / bmp.width, b.height().toFloat() / bmp.height)
        val w = bmp.width * s
        val h = bmp.height * s
        val l = b.left + (b.width() - w) / 2f
        val t = b.top + (b.height() - h) / 2f
        c.save()
        c.clipRect(b)
        c.drawBitmap(bmp, null, RectF(l, t, l + w, t + h), p)
        c.restore()
    }

    override fun setAlpha(a: Int) {
        p.alpha = a
    }

    override fun setColorFilter(cf: ColorFilter?) {
        p.colorFilter = cf
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

fun keyboardBackground(kb: Keyboard, bmp: Bitmap?): Drawable =
    if (bmp != null) CropDrawable(bmp) else ColorDrawable(kb.theme.bg)

fun Context.makeKey(k: Key, kb: Keyboard, tf: Typeface?, shift: Int, forEditor: Boolean): View {
    val th = kb.theme
    val t = if (shift != 0) k.effUpper() else k.lower
    val special = Keyboard.isSpecial(t)
    val cap = when (t) {
        "{SHIFT}" -> if (shift == 0) "⇧" else if (shift == 1) "⬆" else "⇪"
        "{SPACE}" -> kb.name
        "{ABC}" -> kb.abcLabel()
        else -> Keyboard.caption(t)
    }
    val fnKey = special && t != "{SPACE}"
    val bgc = when {
        t.isEmpty() -> 0x33FFFFFF
        t == "{ENTER}" -> th.accent
        fnKey -> th.fn
        else -> th.key
    }
    val fg = when {
        t.isEmpty() -> 0xFFFFFFFF.toInt()
        t == "{ENTER}" -> contrast(th.accent)
        fnKey -> contrast(th.fn)
        else -> th.text
    }
    val fl = FrameLayout(this)
    fl.background = rounded(if (t.isEmpty()) bgc else withAlpha(bgc, th.keyAlpha), th.radius)

    val main = TextView(this)
    main.gravity = Gravity.CENTER
    main.maxLines = 1
    main.text = cap
    main.setTextColor(fg)
    val base = when {
        t == "{SPACE}" -> 13f
        special -> 18f
        t.codePointCount(0, t.length) > 2 -> 15f
        else -> 22f
    }
    main.textSize = base * th.textScale / 100f
    if (!special && tf != null) main.typeface = tf
    fl.addView(main, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

    val hints = k.hold.filter { it.isNotEmpty() }
    val hint = hints.firstOrNull()
    if (hint != null) {
        val hintBox = LinearLayout(this)
        hintBox.orientation = LinearLayout.HORIZONTAL
        hintBox.gravity = Gravity.CENTER_VERTICAL

        val h = TextView(this)
        h.text = Keyboard.caption(hint)
        h.textSize = 10f
        h.setTextColor(fg)
        h.alpha = 0.65f
        h.maxLines = 1
        if (!Keyboard.isSpecial(hint) && tf != null) h.typeface = tf
        hintBox.addView(h)

        if (hints.size > 1) {
            val more = TextView(this)
            more.text = "…"
            more.textSize = 9f
            more.setTextColor(fg)
            more.alpha = 0.55f
            more.maxLines = 1
            hintBox.addView(more)
        }

        val lpH = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        )
        lpH.setMargins(0, dp(2), dp(4), 0)
        fl.addView(hintBox, lpH)
    }
    if (t.isEmpty() && !forEditor) fl.visibility = View.INVISIBLE
    return fl
}

fun Context.buildPage(p: Page, kb: Keyboard, tf: Typeface?, shift: Int, forEditor: Boolean, attach: (Key, View) -> Unit): LinearLayout {
    val col = LinearLayout(this)
    col.orientation = LinearLayout.VERTICAL
    val g = dp(kb.theme.gap) / 2
    for (row in p.rows) {
        val r = LinearLayout(this)
        for (k in row) {
            val v = makeKey(k, kb, tf, shift, forEditor)
            attach(k, v)
            val params = LinearLayout.LayoutParams(0, dp(kb.theme.keyHeight), k.weight)
            params.setMargins(g, g, g, g)
            r.addView(v, params)
        }
        col.addView(r, LinearLayout.LayoutParams(MATCH, WRAP))
    }
    return col
}
