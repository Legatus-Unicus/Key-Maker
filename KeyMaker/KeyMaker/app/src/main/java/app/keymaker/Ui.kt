package app.keymaker

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.Configuration
import android.graphics.ColorFilter
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

object C {
    var dark = true

    fun init(ctx: Context) {
        dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun p(light: Long, night: Long): Int = (if (dark) night else light).toInt()

    val BG: Int get() = p(0xFFFFF3DD, 0xFF160F33)
    val SURFACE: Int get() = p(0xFFFFFFFF, 0xFF261C54)
    val SURFACE2: Int get() = p(0xFFFFD66B, 0xFF3B2D7A)
    val KEY: Int get() = 0xFFF2F4FA.toInt()
    val BLUE: Int get() = p(0xFF5B3DF5, 0xFF7A5CFF)
    val PURPLE: Int get() = p(0xFFFF3E86, 0xFFFF6FA5)
    val KEY_TEXT: Int get() = contrast(PURPLE)
    val GRAY: Int get() = 0xFFB9C0D4.toInt()
    val TEXT: Int get() = p(0xFF22103F, 0xFFF6F1FF)
    val MUTED: Int get() = p(0xFF6F5F8E, 0xFFB5A9E0)
    val RED: Int get() = p(0xFFE5383B, 0xFFFF5B6E)
    val SUN: Int get() = 0xFFFFC93C.toInt()
    val DIALOG: Int
        get() = if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun contrast(c: Int): Int {
    val l = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
    return if (l > 150) 0xFF1B1B1B.toInt() else 0xFFFFFFFF.toInt()
}

fun withAlpha(c: Int, pct: Int): Int =
    Color.argb(Color.alpha(c) * pct / 100, Color.red(c), Color.green(c), Color.blue(c))

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.rounded(color: Int, radiusDp: Int = 12): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

fun Context.lp(w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, m: Int = 0, top: Int = 0): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(m), dp(m + top), dp(m), dp(m)) }

fun Context.label(text: String, sizeSp: Float = 16f, color: Int = C.TEXT, bold: Boolean = false): TextView {
    val t = TextView(this)
    t.text = text
    t.textSize = sizeSp
    t.setTextColor(color)
    if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
    return t
}

fun Context.button(text: String, bg: Int = C.SURFACE2, fg: Int = 0, onClick: () -> Unit): TextView {
    val t = TextView(this)
    t.text = text
    t.textSize = 15f
    t.setTypeface(t.typeface, Typeface.BOLD)
    t.setTextColor(if (fg == 0) contrast(bg) else fg)
    t.gravity = Gravity.CENTER
    t.setPadding(dp(14), dp(12), dp(14), dp(12))
    t.background = rounded(bg, 18)
    t.isClickable = true
    t.setOnClickListener { onClick() }
    t.pressable()
    return t
}

fun Context.btnRow(vararg views: View): LinearLayout {
    val r = LinearLayout(this)
    for (v in views) r.addView(v, lp(0, WRAP, 1f, 3))
    return r
}

fun Context.card(): LinearLayout {
    val c = LinearLayout(this)
    c.orientation = LinearLayout.VERTICAL
    c.setPadding(dp(18), dp(18), dp(18), dp(18))
    c.background = rounded(C.SURFACE, 26)
    c.elevation = dp(3).toFloat()
    return c
}

fun Context.input(hint: String, value: String = ""): EditText {
    val e = EditText(this)
    e.setText(value)
    e.hint = hint
    e.setTextColor(C.TEXT)
    e.setHintTextColor(C.MUTED)
    val bgd = rounded(C.SURFACE, 16)
    bgd.setStroke(dp(2), C.SURFACE2)
    e.background = bgd
    e.setPadding(dp(14), dp(12), dp(14), dp(12))
    e.textSize = 18f
    return e
}

fun Context.confirm(msg: String, ok: () -> Unit) {
    AlertDialog.Builder(this, C.DIALOG)
        .setMessage(msg)
        .setPositiveButton("Да") { _, _ -> ok() }
        .setNegativeButton("Отмена", null)
        .show()
}

fun Context.seek(title: String, min: Int, max: Int, value: Int, unit: String, onChange: (Int) -> Unit): LinearLayout {
    val c = LinearLayout(this)
    c.orientation = LinearLayout.VERTICAL
    val lab = label(title + ": " + value + unit, 14f, C.MUTED)
    val sb = SeekBar(this)
    sb.max = max - min
    sb.progress = value - min
    sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
            val v = p + min
            lab.text = title + ": " + v + unit
            if (fromUser) onChange(v)
        }

        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {}
    })
    c.addView(lab)
    c.addView(sb, lp())
    return c
}

private class SatValView(private val ctx: Context) : View(ctx) {
    private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(1).toFloat()
        color = 0x55FFFFFF
    }
    private val ringOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(2).toFloat()
        color = 0xCC000000.toInt()
    }
    private val ringInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(2).toFloat()
        color = 0xFFFFFFFF.toInt()
    }
    private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private val pad = ctx.dp(8).toFloat()
    private val rad = ctx.dp(10).toFloat()

    var hue: Float = 0f
        set(v) {
            field = v.coerceIn(0f, 360f)
            rebuildSatShader()
            invalidate()
        }
    var sat: Float = 1f
    var value: Float = 1f
    var onChanged: ((Float, Float) -> Unit)? = null

    private fun rebuildSatShader() {
        if (rect.width() <= 0f) return
        val pure = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        satPaint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.top, Color.WHITE, pure, Shader.TileMode.CLAMP)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rect.set(pad, pad, maxOf(pad, w - pad), maxOf(pad, h - pad))
        rebuildSatShader()
        if (rect.height() > 0f) {
            valPaint.shader = LinearGradient(rect.left, rect.top, rect.left, rect.bottom, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (rect.width() <= 0f || rect.height() <= 0f) return
        canvas.drawRoundRect(rect, rad, rad, satPaint)
        canvas.drawRoundRect(rect, rad, rad, valPaint)
        canvas.drawRoundRect(rect, rad, rad, borderPaint)
        val cx = rect.left + sat.coerceIn(0f, 1f) * rect.width()
        val cy = rect.top + (1f - value.coerceIn(0f, 1f)) * rect.height()
        dotFill.color = Color.HSVToColor(floatArrayOf(hue, sat, value))
        val r = ctx.dp(9).toFloat()
        canvas.drawCircle(cx, cy, r, dotFill)
        canvas.drawCircle(cx, cy, r, ringInner)
        canvas.drawCircle(cx, cy, r + ctx.dp(2).toFloat(), ringOuter)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (rect.width() > 0f && rect.height() > 0f) {
                    sat = ((e.x - rect.left) / rect.width()).coerceIn(0f, 1f)
                    value = (1f - (e.y - rect.top) / rect.height()).coerceIn(0f, 1f)
                    invalidate()
                    onChanged?.invoke(sat, value)
                }
                return true
            }
        }
        return super.onTouchEvent(e)
    }
}

private class HueBarView(private val ctx: Context) : View(ctx) {
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(1).toFloat()
        color = 0x55FFFFFF
    }
    private val ringOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(2).toFloat()
        color = 0xCC000000.toInt()
    }
    private val ringInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(2).toFloat()
        color = 0xFFFFFFFF.toInt()
    }
    private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private val pad = ctx.dp(12).toFloat()
    private val colors = intArrayOf(
        0xFFFF0000.toInt(), 0xFFFFFF00.toInt(), 0xFF00FF00.toInt(),
        0xFF00FFFF.toInt(), 0xFF0000FF.toInt(), 0xFFFF00FF.toInt(), 0xFFFF0000.toInt()
    )

    var hue: Float = 0f
        set(v) {
            field = v.coerceIn(0f, 360f)
            invalidate()
        }
    var onChanged: ((Float) -> Unit)? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val top = ctx.dp(7).toFloat()
        val bot = maxOf(top + 2f, h - ctx.dp(7).toFloat())
        rect.set(pad, top, maxOf(pad + 2f, w - pad), bot)
        if (rect.width() > 0f) {
            barPaint.shader = LinearGradient(rect.left, 0f, rect.right, 0f, colors, null, Shader.TileMode.CLAMP)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (rect.width() <= 0f || rect.height() <= 0f) return
        val rad = rect.height() / 2f
        canvas.drawRoundRect(rect, rad, rad, barPaint)
        canvas.drawRoundRect(rect, rad, rad, borderPaint)
        val cx = rect.left + (hue / 360f).coerceIn(0f, 1f) * rect.width()
        val cy = height / 2f
        dotFill.color = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        val r = ctx.dp(10).toFloat()
        canvas.drawCircle(cx, cy, r, dotFill)
        canvas.drawCircle(cx, cy, r, ringInner)
        canvas.drawCircle(cx, cy, r + ctx.dp(2).toFloat(), ringOuter)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (rect.width() > 0f) {
                    hue = (((e.x - rect.left) / rect.width()).coerceIn(0f, 1f) * 359.99f)
                    onChanged?.invoke(hue)
                }
                return true
            }
        }
        return super.onTouchEvent(e)
    }
}

private val QUICK_SWATCHES = intArrayOf(
    0xFFFFFFFF.toInt(), 0xFFE5EAF2.toInt(), 0xFF94A3B8.toInt(), 0xFF475569.toInt(),
    0xFF1E293B.toInt(), 0xFF000000.toInt(), 0xFF0B1730.toInt(), 0xFF2563EB.toInt(),
    0xFF06B6D4.toInt(), 0xFF10B981.toInt(), 0xFF84CC16.toInt(), 0xFFF59E0B.toInt(),
    0xFFF97316.toInt(), 0xFFEF4444.toInt(), 0xFFEC4899.toInt(), 0xFF8B5CF6.toInt()
)

class ColorPaletteHolder(val view: LinearLayout, val getColor: () -> Int)

fun Context.createColorPalette(initial: Int, onColorChange: (Int) -> Unit): ColorPaletteHolder {
    val initOpaque = initial or 0xFF000000.toInt()
    val hsv = FloatArray(3)
    Color.colorToHSV(initOpaque, hsv)
    var curColor = initOpaque
    var syncingHex = false

    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL

    val sv = SatValView(this)
    sv.hue = hsv[0]
    sv.sat = hsv[1]
    sv.value = hsv[2]
    box.addView(sv, lp(MATCH, dp(175)))

    val hueBar = HueBarView(this)
    hueBar.hue = hsv[0]
    box.addView(hueBar, lp(MATCH, dp(34), top = 4))

    val previewRow = LinearLayout(this)
    previewRow.gravity = Gravity.CENTER_VERTICAL
    val swatchPreview = View(this)
    val hexEt = input("#RRGGBB", String.format("#%06X", curColor and 0xFFFFFF))
    hexEt.textSize = 15f
    hexEt.setSingleLine(true)

    fun updatePreviewBox(c: Int) {
        val d = GradientDrawable()
        d.setColor(c)
        d.cornerRadius = dp(10).toFloat()
        d.setStroke(dp(1), 0x66FFFFFF)
        swatchPreview.background = d
    }
    updatePreviewBox(curColor)

    previewRow.addView(swatchPreview, lp(dp(56), dp(42)))
    val hexLp = lp(0, WRAP, 1f)
    hexLp.leftMargin = dp(8)
    previewRow.addView(hexEt, hexLp)
    box.addView(previewRow, lp(top = 8))

    fun setFromHsv(h: Float, s: Float, v: Float) {
        curColor = Color.HSVToColor(floatArrayOf(h, s, v)) or 0xFF000000.toInt()
        updatePreviewBox(curColor)
        syncingHex = true
        hexEt.setText(String.format("#%06X", curColor and 0xFFFFFF))
        hexEt.setSelection(hexEt.text.length)
        syncingHex = false
        onColorChange(curColor)
    }

    fun setFromColor(c: Int, updateHex: Boolean) {
        val opaque = c or 0xFF000000.toInt()
        curColor = opaque
        val nhsv = FloatArray(3)
        Color.colorToHSV(opaque, nhsv)
        hueBar.hue = nhsv[0]
        sv.hue = nhsv[0]
        sv.sat = nhsv[1]
        sv.value = nhsv[2]
        sv.invalidate()
        updatePreviewBox(opaque)
        if (updateHex) {
            syncingHex = true
            hexEt.setText(String.format("#%06X", opaque and 0xFFFFFF))
            hexEt.setSelection(hexEt.text.length)
            syncingHex = false
        }
        onColorChange(opaque)
    }

    sv.onChanged = { s, v -> setFromHsv(sv.hue, s, v) }
    hueBar.onChanged = { h ->
        sv.hue = h
        setFromHsv(h, sv.sat, sv.value)
    }

    hexEt.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(cs: CharSequence?, st: Int, cnt: Int, aft: Int) {}
        override fun onTextChanged(cs: CharSequence?, st: Int, bef: Int, cnt: Int) {}
        override fun afterTextChanged(ed: Editable?) {
            if (syncingHex) return
            val raw = ed?.toString()?.trim() ?: return
            val normalized = if (raw.startsWith("#")) raw else "#" + raw
            if (normalized.length == 7) {
                try {
                    val parsed = Color.parseColor(normalized) or 0xFF000000.toInt()
                    setFromColor(parsed, false)
                } catch (_: Exception) {
                }
            }
        }
    })

    var row: LinearLayout? = null
    for (i in QUICK_SWATCHES.indices) {
        if (i % 8 == 0) {
            row = LinearLayout(this)
            box.addView(row, lp(top = 5))
        }
        val c = QUICK_SWATCHES[i]
        val sw = View(this)
        val d = GradientDrawable()
        d.setColor(c)
        d.cornerRadius = dp(14).toFloat()
        d.setStroke(dp(1), 0x66FFFFFF)
        sw.background = d
        sw.setOnClickListener { setFromColor(c, true) }
        row!!.addView(sw, lp(0, dp(28), 1f, 3))
    }

    return ColorPaletteHolder(box) { curColor }
}

fun Context.pickColor(title: String, initial: Int, cb: (Int) -> Unit) {
    val wrap = LinearLayout(this)
    wrap.orientation = LinearLayout.VERTICAL
    wrap.setPadding(dp(16), dp(8), dp(16), dp(8))
    val holder = createColorPalette(initial) {}
    wrap.addView(holder.view, lp())
    val sv = ScrollView(this)
    sv.addView(wrap)
    val dlg = AlertDialog.Builder(this, C.DIALOG)
        .setTitle(title)
        .setView(sv)
        .setPositiveButton("OK") { _, _ -> cb(holder.getColor()) }
        .setNegativeButton("Отмена", null)
        .create()
    dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
    dlg.show()
}

// ---------------- Оформление и анимации ----------------

@SuppressLint("ClickableViewAccessibility")
fun View.pressable(scale: Float = 0.92f) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(scale).scaleY(scale).setDuration(90).setInterpolator(DecelerateInterpolator()).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(OvershootInterpolator(4f)).start()
        }
        false
    }
}

fun View.popIn(delayMs: Long = 0L) {
    alpha = 0f
    translationY = context.dp(28).toFloat()
    scaleX = 0.92f
    scaleY = 0.92f
    animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
        .setStartDelay(delayMs).setDuration(480)
        .setInterpolator(OvershootInterpolator(1.15f)).start()
}

class HeroDrawable(private val ctx: Context, private val base: Int, private val c1: Int, private val c2: Int) : Drawable() {
    var phase = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val r = ctx.dp(30).toFloat()
        clip.reset()
        clip.addRoundRect(RectF(b), r, r, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        p.color = base
        c.drawRect(RectF(b), p)
        p.color = c1
        c.drawCircle(b.left + w * 0.9f - phase * ctx.dp(16), b.top + h * 0.12f + phase * ctx.dp(10), h * 0.62f, p)
        p.color = c2
        c.drawCircle(b.left + w * 0.08f + phase * ctx.dp(20), b.top + h * 1.02f - phase * ctx.dp(8), h * 0.5f, p)
        c.restore()
    }

    override fun setAlpha(a: Int) {
        p.alpha = a
    }

    override fun setColorFilter(cf: ColorFilter?) {
        p.colorFilter = cf
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

fun Context.hero(title: String, sub: String): View {
    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.setPadding(dp(22), dp(26), dp(22), dp(26))
    val d = HeroDrawable(this, C.BLUE, withAlpha(C.SUN, 90), withAlpha(C.PURPLE, 75))
    box.background = d
    box.addView(label(title, 30f, 0xFFFFFFFF.toInt(), true))
    if (sub.isNotEmpty()) box.addView(label(sub, 14f, 0xE6FFFFFF.toInt()), lp(top = 4))
    val va = ValueAnimator.ofFloat(0f, 1f)
    va.duration = 4200
    va.repeatMode = ValueAnimator.REVERSE
    va.repeatCount = ValueAnimator.INFINITE
    va.interpolator = AccelerateDecelerateInterpolator()
    va.addUpdateListener {
        d.phase = it.animatedValue as Float
        d.invalidateSelf()
    }
    box.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            if (!va.isStarted) va.start()
        }

        override fun onViewDetachedFromWindow(v: View) {
            va.cancel()
        }
    })
    return box
}

@Suppress("DEPRECATION")
fun Activity.initTheme() {
    C.init(this)
    window.statusBarColor = C.BG
    window.navigationBarColor = C.BG
    var f = window.decorView.systemUiVisibility
    f = if (C.dark) f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() else f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
    if (Build.VERSION.SDK_INT >= 26) {
        f = if (C.dark) f and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv() else f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
    window.decorView.systemUiVisibility = f
}
