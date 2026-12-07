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

class KeyViewHolder(
    val key: Key,
    val cell: FrameLayout,
    val visual: FrameLayout,
    val mainTv: TextView,
    val hintTv: TextView? = null
)

fun isNavKeyRow(row: List<Key>): Boolean =
    row.any { it.lower == "{SPACE}" || it.lower == "{ENTER}" }

fun keyboardBackground(kb: Keyboard, bmp: Bitmap?, th: Theme = kb.theme): Drawable =
    if (bmp != null) CropDrawable(bmp) else ColorDrawable(th.bg)

fun keyDisplayCaption(t: String, kb: Keyboard, shift: Int): String = when (t) {
    "{SHIFT}" -> if (shift == 0) "⇧" else if (shift == 1) "⬆" else "⇪"
    "{SPACE}" -> kb.name
    "{ABC}" -> kb.abcLabel()
    else -> Keyboard.caption(t)
}

fun updateKeyHolderForShift(holder: KeyViewHolder, kb: Keyboard, shift: Int, th: Theme) {
    val t = if (shift != 0) holder.key.effUpper() else holder.key.lower
    val special = Keyboard.isSpecial(t)
    holder.mainTv.text = keyDisplayCaption(t, kb, shift)
    val base = when {
        t == "{SPACE}" -> 13f
        special -> 18f
        t.codePointCount(0, t.length) > 2 -> 15f
        else -> 22f
    }
    holder.mainTv.textSize = base * th.textScale / 100f
    val hTv = holder.hintTv
    if (hTv != null) {
        val activeHolds = if (shift != 0) holder.key.effUpperHold() else holder.key.hold
        val firstHint = activeHolds.firstOrNull { it.isNotEmpty() }
        hTv.text = if (firstHint != null) Keyboard.caption(firstHint) else ""
    }
}

fun Context.makeKeyHolder(k: Key, kb: Keyboard, tf: Typeface?, shift: Int, forEditor: Boolean, th: Theme = kb.theme): KeyViewHolder {
    val t = if (shift != 0) k.effUpper() else k.lower
    val special = Keyboard.isSpecial(t)
    val cap = keyDisplayCaption(t, kb, shift)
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

    val gx = dp(th.gap) / 2
    val gy = dp(th.rowGap) / 2
    val cell = FrameLayout(this)
    cell.setPadding(gx, gy, gx, gy)

    val visual = FrameLayout(this)
    val keyRad = if (k.radius >= 0) k.radius else th.radius
    visual.background = rounded(if (t.isEmpty()) bgc else withAlpha(bgc, th.keyAlpha), keyRad)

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
    visual.addView(main, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

    val activeHolds = if (shift != 0) k.effUpperHold() else k.hold
    val hints = activeHolds.filter { it.isNotEmpty() }
    val hint = hints.firstOrNull()
    var createdHintTv: TextView? = null
    if (hint != null && th.holdHintMode != 0) {
        when (th.holdHintMode) {
            1 -> {
                val dot = View(this)
                val dotSize = dp(4)
                dot.background = rounded(fg, 4)
                dot.alpha = 0.55f
                val lpDot = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.TOP or Gravity.END)
                lpDot.setMargins(0, dp(4), dp(5), 0)
                visual.addView(dot, lpDot)
            }
            else -> {
                val h = TextView(this)
                h.text = Keyboard.caption(hint)
                h.textSize = 10f
                h.setTextColor(fg)
                h.alpha = 0.65f
                h.maxLines = 1
                if (!Keyboard.isSpecial(hint) && tf != null) h.typeface = tf
                val lpH = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                )
                lpH.setMargins(0, dp(2), dp(4), 0)
                visual.addView(h, lpH)
                createdHintTv = h
            }
        }
    }

    if (t.isEmpty() && !forEditor) visual.visibility = View.INVISIBLE
    cell.addView(visual, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    return KeyViewHolder(k, cell, visual, main, createdHintTv)
}

fun Context.makeKey(k: Key, kb: Keyboard, tf: Typeface?, shift: Int, forEditor: Boolean, th: Theme = kb.theme): View =
    makeKeyHolder(k, kb, tf, shift, forEditor, th).cell

fun Context.buildPageHolders(
    p: Page,
    kb: Keyboard,
    tf: Typeface?,
    shift: Int,
    forEditor: Boolean,
    th: Theme = kb.theme
): Pair<LinearLayout, List<KeyViewHolder>> {
    val col = LinearLayout(this)
    col.orientation = LinearLayout.VERTICAL
    val holders = ArrayList<KeyViewHolder>()
    val gy = dp(th.rowGap) / 2
    val rowH = dp(th.keyHeight) + gy * 2

    val charRows = p.rows.filter { !isNavKeyRow(it) && it.isNotEmpty() }
    val pageUnits = maxOf(
        1f,
        charRows.maxOfOrNull { r -> r.sumOf { it.weight.toDouble() }.toFloat() } ?: 10f
    )

    for (row in p.rows) {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL

        fun addKeyView(k: Key) {
            val holder = makeKeyHolder(k, kb, tf, shift, forEditor, th)
            holders.add(holder)
            r.addView(holder.cell, LinearLayout.LayoutParams(0, rowH, k.weight))
        }

        fun addSpacer(w: Float) {
            if (w <= 0.001f) return
            val sp = View(this)
            sp.isClickable = false
            sp.isFocusable = false
            r.addView(sp, LinearLayout.LayoutParams(0, rowH, w))
        }

        if (isNavKeyRow(row) || row.isEmpty()) {
            for (k in row) addKeyView(k)
        } else {
            val rowSum = row.sumOf { it.weight.toDouble() }.toFloat()
            val spare = (pageUnits - rowSum).coerceAtLeast(0f)
            r.weightSum = maxOf(pageUnits, rowSum)

            if (spare <= 0.001f) {
                for (k in row) addKeyView(k)
            } else {
                var leadEnd = 0
                while (leadEnd < row.size && Keyboard.isSpecial(row[leadEnd].lower)) leadEnd++
                var trailStart = row.size
                while (trailStart > leadEnd && Keyboard.isSpecial(row[trailStart - 1].lower)) trailStart--

                val hasLead = leadEnd > 0
                val hasTrail = trailStart < row.size
                val hasMiddle = trailStart > leadEnd

                when {
                    hasLead && hasTrail && hasMiddle -> {
                        for (i in 0 until leadEnd) addKeyView(row[i])
                        addSpacer(spare / 2f)
                        for (i in leadEnd until trailStart) addKeyView(row[i])
                        addSpacer(spare / 2f)
                        for (i in trailStart until row.size) addKeyView(row[i])
                    }
                    hasLead && hasMiddle -> {
                        for (i in 0 until leadEnd) addKeyView(row[i])
                        addSpacer(spare / 2f)
                        for (i in leadEnd until row.size) addKeyView(row[i])
                        addSpacer(spare / 2f)
                    }
                    hasTrail && hasMiddle -> {
                        addSpacer(spare / 2f)
                        for (i in 0 until trailStart) addKeyView(row[i])
                        addSpacer(spare / 2f)
                        for (i in trailStart until row.size) addKeyView(row[i])
                    }
                    else -> {
                        addSpacer(spare / 2f)
                        for (k in row) addKeyView(k)
                        addSpacer(spare / 2f)
                    }
                }
            }
        }
        col.addView(r, LinearLayout.LayoutParams(MATCH, WRAP))
    }
    return col to holders
}

fun Context.buildPage(
    p: Page,
    kb: Keyboard,
    tf: Typeface?,
    shift: Int,
    forEditor: Boolean,
    th: Theme = kb.theme,
    attach: (Key, View) -> Unit
): LinearLayout {
    val (col, holders) = buildPageHolders(p, kb, tf, shift, forEditor, th)
    for (h in holders) attach(h.key, h.cell)
    return col
}
