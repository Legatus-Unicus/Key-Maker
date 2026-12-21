package app.keymaker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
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

/**
 * Bold, wide, unmistakable vector Shift arrow:
 * - shift == 0: crisp thick hollow outline upward arrow
 * - shift == 1: bold solid filled upward arrow
 * - shift == 2: bold solid filled upward arrow + thick Caps Lock underline bar
 */
class ShiftArrowView(ctx: Context) : View(ctx) {
    private var shiftState: Int = 0
    private var arrowColor: Int = 0xFFFFFFFF.toInt()
    private var textScalePct: Int = 100

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val capRect = RectF()

    fun setState(shift: Int, color: Int, textScale: Int) {
        shiftState = shift
        arrowColor = color
        textScalePct = textScale.coerceIn(60, 160)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val scale = (textScalePct / 100f).coerceIn(0.72f, 1.32f)
        val maxSide = minOf(w * 0.62f, h * 0.56f)
        val iconSize = (20.5f * density * scale).coerceAtMost(maxSide).coerceAtLeast(12f * density)

        val cx = w / 2f
        val isCaps = shiftState == 2
        val arrowH = if (isCaps) iconSize * 0.80f else iconSize * 0.90f
        val cy = if (isCaps) h / 2f - iconSize * 0.13f else h / 2f

        val topY = cy - arrowH / 2f
        val botY = cy + arrowH / 2f
        val headY = topY + arrowH * 0.54f
        val headHalfW = iconSize * 0.54f
        val stemHalfW = iconSize * 0.24f

        path.reset()
        path.moveTo(cx, topY)
        path.lineTo(cx + headHalfW, headY)
        path.lineTo(cx + stemHalfW, headY)
        path.lineTo(cx + stemHalfW, botY)
        path.lineTo(cx - stemHalfW, botY)
        path.lineTo(cx - stemHalfW, headY)
        path.lineTo(cx - headHalfW, headY)
        path.close()

        val sw = maxOf(1.9f * density, iconSize * 0.115f)
        strokePaint.color = arrowColor
        strokePaint.strokeWidth = sw
        fillPaint.color = arrowColor

        if (shiftState == 0) {
            c.drawPath(path, strokePaint)
        } else {
            // Solid bold fill + rounded stroke makes the arrow crisp and thick even in white
            c.drawPath(path, fillPaint)
            strokePaint.strokeWidth = sw * 0.55f
            c.drawPath(path, strokePaint)
        }

        if (isCaps) {
            val barH = maxOf(2.4f * density, iconSize * 0.14f)
            val barHalfW = iconSize * 0.40f
            val barTop = botY + maxOf(2.4f * density, iconSize * 0.14f)
            capRect.set(cx - barHalfW, barTop, cx + barHalfW, barTop + barH)
            c.drawRoundRect(capRect, barH / 2f, barH / 2f, fillPaint)
        }
    }
}

class KeyViewHolder(
    val key: Key,
    val cell: FrameLayout,
    val visual: FrameLayout,
    val mainTv: TextView,
    val hintTv: TextView? = null,
    val shiftView: ShiftArrowView? = null,
    val effectiveTf: Typeface? = null,
    val isScriptLigatureFont: Boolean = false
)

/**
 * Returns a per-key Typeface resolver for the special Ithkuil keyboard:
 * - Main letter keyboard remains Latin (normal `baseTf`).
 * - In `?123` page 0, applies `ithkuilTf` ONLY to the top digit row (row 0)
 *   and the bottom symbol row above navigation (punctuation glyphs `·`, `·01`..`·20`).
 */
fun ithkuilKeyTypefaceResolver(
    kb: Keyboard,
    isSymbolMode: Boolean,
    pageIdx: Int,
    page: Page,
    baseTf: Typeface?,
    ithkuilTf: Typeface?
): ((Int, Key) -> Pair<Typeface?, Boolean>)? {
    if (!kb.isIthkuilSpecial() || !isSymbolMode || pageIdx != 0 || ithkuilTf == null) return null
    val lastNonNavIdx = page.rows.indexOfLast { !isNavKeyRow(it) && it.isNotEmpty() }
    return { rowIdx, key ->
        val useIthkuil = !Keyboard.isSpecial(key.lower) && (rowIdx == 0 || (lastNonNavIdx > 0 && rowIdx == lastNonNavIdx))
        if (useIthkuil) (ithkuilTf to true) else (baseTf to false)
    }
}

fun isNavKeyRow(row: List<Key>): Boolean =
    row.any { it.lower == "{SPACE}" || it.lower == "{ENTER}" }

fun keyboardBackground(kb: Keyboard, bmp: Bitmap?, th: Theme = kb.theme): Drawable =
    if (bmp != null) CropDrawable(bmp) else ColorDrawable(th.bg)

fun keyDisplayCaption(t: String, kb: Keyboard, shift: Int): String = when (t) {
    "{SHIFT}" -> ""
    "{SPACE}" -> kb.name
    "{ABC}" -> kb.abcLabel()
    else -> Keyboard.caption(t)
}

fun updateKeyHolderForShift(holder: KeyViewHolder, kb: Keyboard, shift: Int, th: Theme) {
    val t = if (shift != 0) holder.key.effUpper() else holder.key.lower
    val special = Keyboard.isSpecial(t)
    val sv = holder.shiftView
    if (t == "{SHIFT}" && sv != null) {
        val fg = contrast(th.fn)
        sv.visibility = View.VISIBLE
        sv.setState(shift, fg, th.textScale)
        holder.mainTv.text = ""
    } else {
        sv?.visibility = View.GONE
        holder.mainTv.text = keyDisplayCaption(t, kb, shift)
        val base = when {
            t == "{SPACE}" -> 13f
            special -> 18f
            holder.isScriptLigatureFont -> 22f
            t.codePointCount(0, t.length) > 2 -> 15f
            else -> 22f
        }
        holder.mainTv.textSize = base * th.textScale / 100f
    }
    val hTv = holder.hintTv
    if (hTv != null) {
        val activeHolds = if (shift != 0) holder.key.effUpperHold() else holder.key.hold
        val firstHint = activeHolds.firstOrNull { it.isNotEmpty() }
        hTv.text = if (firstHint != null) Keyboard.caption(firstHint) else ""
    }
}

fun Context.makeKeyHolder(
    k: Key,
    kb: Keyboard,
    tf: Typeface?,
    shift: Int,
    forEditor: Boolean,
    th: Theme = kb.theme,
    isScriptLigatureFont: Boolean = false
): KeyViewHolder {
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
        isScriptLigatureFont -> 22f
        t.codePointCount(0, t.length) > 2 -> 15f
        else -> 22f
    }
    main.textSize = base * th.textScale / 100f
    if (!special && tf != null) main.typeface = tf
    visual.addView(main, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

    var shiftArrow: ShiftArrowView? = null
    if (k.lower == "{SHIFT}" || t == "{SHIFT}") {
        val sv = ShiftArrowView(this)
        sv.setState(shift, fg, th.textScale)
        visual.addView(sv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        shiftArrow = sv
    }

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
    return KeyViewHolder(k, cell, visual, main, createdHintTv, shiftArrow, if (special) null else tf, isScriptLigatureFont)
}

fun Context.makeKey(k: Key, kb: Keyboard, tf: Typeface?, shift: Int, forEditor: Boolean, th: Theme = kb.theme): View =
    makeKeyHolder(k, kb, tf, shift, forEditor, th).cell

fun Context.buildPageHolders(
    p: Page,
    kb: Keyboard,
    tf: Typeface?,
    shift: Int,
    forEditor: Boolean,
    th: Theme = kb.theme,
    keyTfResolver: ((Int, Key) -> Pair<Typeface?, Boolean>)? = null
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

    p.rows.forEachIndexed { rowIdx, row ->
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL

        fun addKeyView(k: Key) {
            val resolved = keyTfResolver?.invoke(rowIdx, k)
            val keyTf = resolved?.first ?: tf
            val isLig = resolved?.second ?: false
            val holder = makeKeyHolder(k, kb, keyTf, shift, forEditor, th, isLig)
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
    keyTfResolver: ((Int, Key) -> Pair<Typeface?, Boolean>)? = null,
    attach: (Key, View) -> Unit
): LinearLayout {
    val (col, holders) = buildPageHolders(p, kb, tf, shift, forEditor, th, keyTfResolver)
    for (h in holders) attach(h.key, h.cell)
    return col
}
