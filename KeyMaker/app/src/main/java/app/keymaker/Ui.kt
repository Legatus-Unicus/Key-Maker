package app.keymaker

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot

object C {
    var dark = true

    fun init(ctx: Context) {
        dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun p(light: Long, night: Long): Int = (if (dark) night else light).toInt()

    // Base surfaces (calm, neutral slate so semantic accents stand out cleanly)
    val BG: Int get() = p(0xFFF2F4F8, 0xFF0D1117)
    val SURFACE: Int get() = p(0xFFFFFFFF, 0xFF161B22)
    val SURFACE2: Int get() = p(0xFFE7ECF4, 0xFF212836)
    val BORDER: Int get() = p(0xFFDDE3EE, 0xFF283142)
    val DIVIDER: Int get() = p(0xFFECEFF5, 0xFF222A38)

    // Distinct styling specifically for Keyboard Cards (never confused with Settings!)
    val KB_BG: Int get() = p(0xFFEEF3FF, 0xFF172236)
    val KB_BORDER: Int get() = p(0xFFC8D7FA, 0xFF2B3F63)
    val KB_ACTIVE_BG: Int get() = p(0xFFE6FAF5, 0xFF122C33)
    val KB_ACTIVE_BORDER: Int get() = p(0xFF0D9488, 0xFF2DD4BF)

    // Semantic accents
    val BLUE: Int get() = p(0xFF4361EE, 0xFF5B7CFA)       // Primary CTA (New, Save, Apply)
    val PURPLE: Int get() = p(0xFF0D9488, 0xFF2DD4BF)     // Active state / Switch ON / Selected accent (Teal)
    val KEY_TEXT: Int get() = contrast(PURPLE)
    val GREEN: Int get() = p(0xFF16A34A, 0xFF22C55E)
    val AMBER: Int get() = p(0xFFD97706, 0xFFF59E0B)
    val VIOLET: Int get() = p(0xFF7C3AED, 0xFFA78BFA)
    val CYAN: Int get() = p(0xFF0284C7, 0xFF38BDF8)
    val ROSE: Int get() = p(0xFFE11D48, 0xFFFB7185)
    val RED: Int get() = p(0xFFDC2626, 0xFFEF4444)
    val SUN: Int get() = 0xFF38BDF8.toInt()

    val KEY: Int get() = 0xFFF2F4FA.toInt()
    val GRAY: Int get() = 0xFFB9C0D4.toInt()
    val TEXT: Int get() = p(0xFF111827, 0xFFF0F4F8)
    val MUTED: Int get() = p(0xFF64748B, 0xFF8B96A8)
    val DIALOG: Int
        get() = if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun contrast(c: Int): Int {
    val l = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
    return if (l > 150) 0xFF111827.toInt() else 0xFFFFFFFF.toInt()
}

fun blendColor(c1: Int, c2: Int, ratio: Float): Int {
    val r = ratio.coerceIn(0f, 1f)
    val inv = 1f - r
    val red = (Color.red(c1) * inv + Color.red(c2) * r).toInt().coerceIn(0, 255)
    val green = (Color.green(c1) * inv + Color.green(c2) * r).toInt().coerceIn(0, 255)
    val blue = (Color.blue(c1) * inv + Color.blue(c2) * r).toInt().coerceIn(0, 255)
    return Color.rgb(red, green, blue)
}

fun withAlpha(c: Int, pct: Int): Int =
    Color.argb(Color.alpha(c) * pct / 100, Color.red(c), Color.green(c), Color.blue(c))

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.rounded(color: Int, radiusDp: Int = 12): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

fun Context.roundedStroke(color: Int, strokeColor: Int, radiusDp: Int = 14, strokeDp: Int = 1): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(strokeDp), strokeColor)
    }

fun Context.lp(w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, m: Int = 0, top: Int = 0): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(m), dp(m + top), dp(m), dp(m)) }

fun Context.label(text: String, sizeSp: Float = 15f, color: Int = C.TEXT, bold: Boolean = false): TextView {
    val t = TextView(this)
    t.text = text
    t.textSize = sizeSp
    t.setTextColor(color)
    if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
    return t
}

fun Context.sectionHeader(title: String, badge: String? = null): LinearLayout {
    val row = LinearLayout(this)
    row.orientation = LinearLayout.HORIZONTAL
    row.gravity = Gravity.CENTER_VERTICAL
    row.setPadding(dp(4), 0, dp(4), 0)
    val tv = label(title.uppercase(), 11.5f, C.MUTED, true)
    tv.letterSpacing = 0.06f
    row.addView(tv, lp(0, WRAP, 1f))
    if (!badge.isNullOrEmpty()) {
        val b = label(badge, 11.5f, C.MUTED, true)
        row.addView(b, lp(WRAP, WRAP))
    }
    return row
}

fun Context.button(text: String, bg: Int = C.SURFACE2, fg: Int = 0, onClick: () -> Unit): TextView {
    val t = TextView(this)
    t.text = text
    t.textSize = 14f
    t.setTypeface(t.typeface, Typeface.BOLD)
    t.setTextColor(if (fg == 0) contrast(bg) else fg)
    t.gravity = Gravity.CENTER
    t.setPadding(dp(12), dp(10), dp(12), dp(10))
    val d = rounded(bg, 14)
    if (bg == C.SURFACE2 || bg == C.SURFACE) {
        d.setStroke(dp(1), C.BORDER)
    }
    t.background = d
    t.isClickable = true
    t.setOnClickListener { onClick() }
    t.pressable(0.95f)
    return t
}

fun Context.softButton(text: String, tintColor: Int, onClick: () -> Unit): TextView {
    val bg = blendColor(C.SURFACE, tintColor, if (C.dark) 0.22f else 0.13f)
    val stroke = blendColor(C.SURFACE, tintColor, if (C.dark) 0.45f else 0.30f)
    val t = TextView(this)
    t.text = text
    t.textSize = 13.5f
    t.setTypeface(t.typeface, Typeface.BOLD)
    t.setTextColor(tintColor)
    t.gravity = Gravity.CENTER
    t.setPadding(dp(12), dp(9), dp(12), dp(9))
    t.background = roundedStroke(bg, stroke, 13, 1)
    t.isClickable = true
    t.setOnClickListener { onClick() }
    t.pressable(0.95f)
    return t
}

fun Context.outlineButton(text: String, strokeColor: Int = C.BORDER, textColor: Int = C.TEXT, onClick: () -> Unit): TextView {
    val t = TextView(this)
    t.text = text
    t.textSize = 13.5f
    t.setTypeface(t.typeface, Typeface.BOLD)
    t.setTextColor(textColor)
    t.gravity = Gravity.CENTER
    t.setPadding(dp(12), dp(9), dp(12), dp(9))
    t.background = roundedStroke(Color.TRANSPARENT, strokeColor, 13, 1)
    t.isClickable = true
    t.setOnClickListener { onClick() }
    t.pressable(0.95f)
    return t
}

fun Context.toggleButton(title: String, enabled: Boolean, onClick: () -> Unit): LinearLayout =
    switchRow(title, null, enabled, onClick)

fun Context.groupDivider(): View {
    val v = View(this)
    v.setBackgroundColor(C.DIVIDER)
    val p = LinearLayout.LayoutParams(MATCH, dp(1))
    p.setMargins(dp(14), 0, dp(14), 0)
    v.layoutParams = p
    return v
}

fun Context.settingsGroup(build: LinearLayout.() -> Unit): LinearLayout {
    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.background = roundedStroke(C.SURFACE, C.BORDER, 18, 1)
    box.elevation = dp(1).toFloat()
    box.build()
    return box
}

fun Context.switchPill(checked: Boolean): FrameLayout {
    val trackW = dp(44)
    val trackH = dp(24)
    val thumbSize = dp(18)
    val pad = dp(3)

    val track = FrameLayout(this)
    track.layoutParams = LinearLayout.LayoutParams(trackW, trackH)
    track.background = rounded(if (checked) C.PURPLE else C.SURFACE2, 14)
    if (!checked) {
        (track.background as GradientDrawable).setStroke(dp(1), C.BORDER)
    }

    val thumb = View(this)
    thumb.background = rounded(if (checked) contrast(C.PURPLE) else C.MUTED, 12)
    val tlp = FrameLayout.LayoutParams(thumbSize, thumbSize, Gravity.CENTER_VERTICAL or if (checked) Gravity.END else Gravity.START)
    tlp.setMargins(pad, 0, pad, 0)
    track.addView(thumb, tlp)
    return track
}

fun Context.switchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onToggle: () -> Unit
): LinearLayout {
    val row = LinearLayout(this)
    row.orientation = LinearLayout.HORIZONTAL
    row.gravity = Gravity.CENTER_VERTICAL
    row.setPadding(dp(14), dp(12), dp(14), dp(12))
    row.isClickable = true
    row.setOnClickListener { onToggle() }

    val textCol = LinearLayout(this)
    textCol.orientation = LinearLayout.VERTICAL
    val titleTv = label(title, 14.5f, C.TEXT, false)
    textCol.addView(titleTv)
    if (!subtitle.isNullOrEmpty()) {
        textCol.addView(label(subtitle, 12f, C.MUTED), lp(top = 2))
    }
    val tlp = LinearLayout.LayoutParams(0, WRAP, 1f)
    tlp.rightMargin = dp(12)
    row.addView(textCol, tlp)
    row.addView(switchPill(checked))
    return row
}

fun Context.navRow(
    icon: String,
    iconTint: Int,
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    onClick: () -> Unit
): LinearLayout {
    val row = LinearLayout(this)
    row.orientation = LinearLayout.HORIZONTAL
    row.gravity = Gravity.CENTER_VERTICAL
    row.setPadding(dp(14), dp(11), dp(14), dp(11))
    row.isClickable = true
    row.setOnClickListener { onClick() }

    val badgeBg = blendColor(C.SURFACE, iconTint, if (C.dark) 0.24f else 0.14f)
    val ic = TextView(this)
    ic.text = icon
    ic.textSize = 16f
    ic.gravity = Gravity.CENTER
    ic.setTextColor(iconTint)
    ic.background = rounded(badgeBg, 11)
    val ilp = LinearLayout.LayoutParams(dp(36), dp(36))
    ilp.rightMargin = dp(12)
    row.addView(ic, ilp)

    val textCol = LinearLayout(this)
    textCol.orientation = LinearLayout.VERTICAL
    val tTv = label(title, 14.5f, C.TEXT, true)
    tTv.maxLines = 1
    tTv.ellipsize = TextUtils.TruncateAt.END
    textCol.addView(tTv)
    if (!subtitle.isNullOrEmpty()) {
        val sTv = label(subtitle, 12f, C.MUTED)
        sTv.maxLines = 2
        sTv.ellipsize = TextUtils.TruncateAt.END
        textCol.addView(sTv, lp(top = 1))
    }
    row.addView(textCol, lp(0, WRAP, 1f))

    if (!trailingText.isNullOrEmpty()) {
        val tr = label(trailingText, 12.5f, C.MUTED, true)
        val trLp = lp(WRAP, WRAP)
        trLp.leftMargin = dp(8)
        row.addView(tr, trLp)
    }

    val chev = label("›", 20f, C.MUTED)
    val clp = lp(WRAP, WRAP)
    clp.leftMargin = dp(8)
    row.addView(chev, clp)
    return row
}

fun Context.segmentedControl(
    items: List<String>,
    selectedIdx: Int,
    accentColor: Int = C.BLUE,
    onSelect: (Int) -> Unit
): LinearLayout {
    val track = LinearLayout(this)
    track.orientation = LinearLayout.HORIZONTAL
    track.setPadding(dp(3), dp(3), dp(3), dp(3))
    track.background = roundedStroke(C.SURFACE2, C.BORDER, 13, 1)

    val compact = items.size >= 4
    items.forEachIndexed { idx, title ->
        val sel = idx == selectedIdx
        val seg = TextView(this)
        seg.text = title
        seg.textSize = if (compact) 11.5f else 12.5f
        seg.gravity = Gravity.CENTER
        seg.maxLines = 1
        seg.ellipsize = TextUtils.TruncateAt.END
        seg.setTypeface(seg.typeface, if (sel) Typeface.BOLD else Typeface.NORMAL)
        seg.setTextColor(if (sel) contrast(accentColor) else C.MUTED)
        seg.setPadding(dp(if (compact) 3 else 6), dp(8), dp(if (compact) 3 else 6), dp(8))
        seg.background = if (sel) rounded(accentColor, 10) else null
        seg.isClickable = true
        seg.setOnClickListener { onSelect(idx) }
        track.addView(seg, LinearLayout.LayoutParams(0, WRAP, 1f))
    }
    return track
}

fun Context.colorChip(title: String, color: Int, onClick: () -> Unit): LinearLayout {
    val col = LinearLayout(this)
    col.orientation = LinearLayout.VERTICAL
    col.gravity = Gravity.CENTER_HORIZONTAL
    col.setPadding(dp(4), dp(6), dp(4), dp(6))
    col.background = roundedStroke(C.SURFACE2, C.BORDER, 12, 1)
    col.isClickable = true
    col.setOnClickListener { onClick() }
    col.pressable(0.94f)

    val dot = View(this)
    val d = rounded(color, 14)
    d.setStroke(dp(1), withAlpha(contrast(color), 35))
    dot.background = d
    col.addView(dot, LinearLayout.LayoutParams(dp(26), dp(26)))

    val tv = label(title, 11f, C.TEXT, true)
    tv.gravity = Gravity.CENTER
    tv.maxLines = 1
    col.addView(tv, lp(WRAP, WRAP, top = 4))
    return col
}

fun Context.topBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    rightView: View? = null
): LinearLayout {
    val head = LinearLayout(this)
    head.orientation = LinearLayout.HORIZONTAL
    head.gravity = Gravity.CENTER_VERTICAL
    head.setPadding(dp(2), dp(2), dp(2), dp(4))

    val backBtn = TextView(this)
    backBtn.text = "←"
    backBtn.textSize = 19f
    backBtn.setTypeface(backBtn.typeface, Typeface.BOLD)
    backBtn.setTextColor(C.TEXT)
    backBtn.gravity = Gravity.CENTER
    backBtn.background = roundedStroke(C.SURFACE, C.BORDER, 12, 1)
    backBtn.setOnClickListener { onBack() }
    backBtn.pressable(0.92f)
    head.addView(backBtn, LinearLayout.LayoutParams(dp(38), dp(38)))

    val titleCol = LinearLayout(this)
    titleCol.orientation = LinearLayout.VERTICAL
    val titleTv = label(title, 17f, C.TEXT, true)
    titleTv.maxLines = 1
    titleTv.ellipsize = TextUtils.TruncateAt.END
    titleCol.addView(titleTv)
    if (!subtitle.isNullOrEmpty()) {
        val subTv = label(subtitle, 11.5f, C.MUTED)
        subTv.maxLines = 1
        subTv.ellipsize = TextUtils.TruncateAt.END
        titleCol.addView(subTv)
    }
    val tlp = lp(0, WRAP, 1f)
    tlp.leftMargin = dp(10)
    head.addView(titleCol, tlp)

    if (rightView != null) {
        val rlp = lp(WRAP, WRAP)
        rlp.leftMargin = dp(8)
        head.addView(rightView, rlp)
    }
    return head
}

fun Context.btnRow(vararg views: View): LinearLayout {
    val r = LinearLayout(this)
    for (v in views) r.addView(v, lp(0, WRAP, 1f, 3))
    return r
}

fun Context.card(): LinearLayout {
    val c = LinearLayout(this)
    c.orientation = LinearLayout.VERTICAL
    c.setPadding(dp(16), dp(14), dp(16), dp(14))
    c.background = roundedStroke(C.SURFACE, C.BORDER, 18, 1)
    c.elevation = dp(1).toFloat()
    return c
}

fun Context.input(hint: String, value: String = ""): EditText {
    val e = EditText(this)
    e.setText(value)
    e.hint = hint
    e.setTextColor(C.TEXT)
    e.setHintTextColor(C.MUTED)
    e.background = roundedStroke(C.SURFACE, C.BORDER, 13, 1)
    e.setPadding(dp(12), dp(10), dp(12), dp(10))
    e.textSize = 15.5f
    return e
}

class SheetItem(
    val icon: String,
    val tint: Int,
    val title: String,
    val subtitle: String? = null,
    val destructive: Boolean = false,
    val badgeTextSizeSp: Float = 16f,
    val onClick: () -> Unit
)

class SheetAction(
    val text: String,
    val bg: Int = C.BLUE,
    val fg: Int = 0,
    val outline: Boolean = false,
    val soft: Boolean = false,
    val autoDismiss: Boolean = true,
    val onClick: (Dialog) -> Unit = {}
)


fun ScrollView.restoreScrollInstant(targetY: Int) {
    if (targetY <= 0) return
    viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            if (viewTreeObserver.isAlive) viewTreeObserver.removeOnPreDrawListener(this)
            val maxY = if (childCount > 0) (getChildAt(0).height - height).coerceAtLeast(0) else targetY
            scrollTo(0, targetY.coerceIn(0, maxY))
            return true
        }
    })
}

fun HorizontalScrollView.restoreScrollInstant(targetX: Int) {
    if (targetX <= 0) return
    viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            if (viewTreeObserver.isAlive) viewTreeObserver.removeOnPreDrawListener(this)
            val maxX = if (childCount > 0) (getChildAt(0).width - width).coerceAtLeast(0) else targetX
            scrollTo(targetX.coerceIn(0, maxX), 0)
            return true
        }
    })
}

fun View.preserveParentScroll(block: () -> Unit) {
    var p = parent
    var sv: ScrollView? = null
    while (p is View) {
        if (p is ScrollView) {
            sv = p
            break
        }
        p = (p as View).parent
    }
    val savedY = sv?.scrollY ?: 0
    block()
    if (sv != null && savedY > 0) {
        sv.restoreScrollInstant(savedY)
    }
}

private class MaxHeightScrollView(ctx: Context, private val maxH: Int) : ScrollView(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val hSpec = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, hSpec)
    }
}

fun Context.showBottomSheet(
    title: String? = null,
    subtitle: String? = null,
    bodyView: View? = null,
    actions: List<SheetAction> = emptyList(),
    scrollableBody: Boolean = false,
    showKeyboard: Boolean = false,
    onDismiss: (() -> Unit)? = null,
    extraFooter: View? = null
): Dialog {
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.setCanceledOnTouchOutside(true)

    val outer = FrameLayout(this)
    outer.setPadding(dp(10), dp(12), dp(10), dp(12))

    val sheet = LinearLayout(this)
    sheet.orientation = LinearLayout.VERTICAL
    sheet.setPadding(dp(16), dp(10), dp(16), dp(16))
    sheet.background = roundedStroke(C.SURFACE, C.BORDER, 24, 1)
    sheet.elevation = dp(16).toFloat()

    // Top drag handle pill
    val handle = View(this)
    handle.background = rounded(withAlpha(C.MUTED, 45), 3)
    val hlp = LinearLayout.LayoutParams(dp(38), dp(4))
    hlp.gravity = Gravity.CENTER_HORIZONTAL
    hlp.bottomMargin = dp(12)
    sheet.addView(handle, hlp)

    if (!title.isNullOrEmpty()) {
        val tTv = label(title, 18f, C.TEXT, true)
        tTv.setPadding(dp(2), 0, dp(2), 0)
        sheet.addView(tTv, lp())
    }
    if (!subtitle.isNullOrEmpty()) {
        val sTv = label(subtitle, 12.5f, C.MUTED)
        sTv.setPadding(dp(2), 0, dp(2), 0)
        sheet.addView(sTv, lp(top = 3))
    }

    if (bodyView != null) {
        val bodyContainer: View = if (scrollableBody) {
            val maxH = (resources.displayMetrics.heightPixels * 0.58f).toInt().coerceAtLeast(dp(220))
            val sv = MaxHeightScrollView(this, maxH)
            sv.isVerticalScrollBarEnabled = true
            sv.addView(bodyView, FrameLayout.LayoutParams(MATCH, WRAP))
            sv
        } else {
            bodyView
        }
        sheet.addView(bodyContainer, lp(top = if (!title.isNullOrEmpty() || !subtitle.isNullOrEmpty()) 12 else 2))
    }

    if (extraFooter != null) {
        sheet.addView(extraFooter, lp(top = 10))
    }

    if (actions.isNotEmpty()) {
        fun makeActionBtn(a: SheetAction): TextView {
            val click: () -> Unit = {
                if (a.autoDismiss) dialog.dismiss()
                a.onClick(dialog)
            }
            return when {
                a.outline -> outlineButton(a.text, if (a.bg == C.RED) withAlpha(C.RED, 55) else C.BORDER, if (a.fg != 0) a.fg else if (a.bg == C.RED) C.RED else C.TEXT, click)
                a.soft -> softButton(a.text, a.bg, click)
                else -> button(a.text, a.bg, a.fg, click)
            }
        }

        if (actions.size == 1) {
            sheet.addView(makeActionBtn(actions[0]), lp(top = 12))
        } else if (actions.size == 2) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            val b0 = makeActionBtn(actions[0])
            val b1 = makeActionBtn(actions[1])
            r.addView(b0, LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(4) })
            r.addView(b1, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(4) })
            sheet.addView(r, lp(top = 12))
        } else {
            // Stack cleanly when 3+ actions so text never truncates awkwardly
            val stack = LinearLayout(this)
            stack.orientation = LinearLayout.VERTICAL
            actions.forEachIndexed { idx, a ->
                stack.addView(makeActionBtn(a), lp(top = if (idx == 0) 0 else 6))
            }
            sheet.addView(stack, lp(top = 12))
        }
    }

    outer.addView(sheet, FrameLayout.LayoutParams(MATCH, WRAP))
    dialog.setContentView(outer)

    if (onDismiss != null) {
        dialog.setOnDismissListener { onDismiss() }
    }

    dialog.window?.let { w ->
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        w.setGravity(Gravity.BOTTOM)
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w.setDimAmount(0.62f)
        val softMode = if (showKeyboard) {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        w.setSoftInputMode(softMode)
    }

    dialog.show()
    sheet.translationY = dp(48).toFloat()
    sheet.alpha = 0f
    sheet.animate()
        .translationY(0f)
        .alpha(1f)
        .setDuration(200L)
        .setInterpolator(DecelerateInterpolator(1.7f))
        .start()
    return dialog
}

fun Context.showMenuSheet(
    title: String,
    subtitle: String? = null,
    items: List<SheetItem>,
    cancelText: String = tr("Отмена")
): Dialog {
    var dlgRef: Dialog? = null
    val listBox = settingsGroup {
        items.forEachIndexed { idx, item ->
            if (idx > 0) addView(groupDivider())
            val row = LinearLayout(this@showMenuSheet)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(12), dp(11), dp(12), dp(11))
            row.isClickable = true
            row.setOnClickListener {
                dlgRef?.dismiss()
                item.onClick()
            }

            val tint = if (item.destructive) C.RED else item.tint
            val ic = TextView(this@showMenuSheet)
            ic.text = item.icon
            ic.textSize = item.badgeTextSizeSp
            ic.setTypeface(ic.typeface, Typeface.BOLD)
            ic.gravity = Gravity.CENTER
            ic.setTextColor(tint)
            ic.background = rounded(blendColor(C.SURFACE, tint, if (C.dark) 0.22f else 0.13f), 11)
            row.addView(ic, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(12) })

            val textCol = LinearLayout(this@showMenuSheet)
            textCol.orientation = LinearLayout.VERTICAL
            val tTv = label(item.title, 14.5f, if (item.destructive) C.RED else C.TEXT, true)
            tTv.maxLines = 2
            tTv.ellipsize = TextUtils.TruncateAt.END
            textCol.addView(tTv)
            if (!item.subtitle.isNullOrEmpty()) {
                val sTv = label(item.subtitle, 12f, C.MUTED)
                sTv.maxLines = 2
                sTv.ellipsize = TextUtils.TruncateAt.END
                textCol.addView(sTv, lp(top = 1))
            }
            row.addView(textCol, lp(0, WRAP, 1f))

            if (!item.destructive) {
                val chev = label("›", 20f, C.MUTED)
                chev.setPadding(dp(6), 0, dp(2), 0)
                row.addView(chev, lp(WRAP, WRAP))
            }
            addView(row, lp())
        }
    }

    val actions = if (cancelText.isNotEmpty()) {
        listOf(SheetAction(cancelText, outline = true))
    } else {
        emptyList()
    }
    dlgRef = showBottomSheet(title, subtitle, listBox, actions, scrollableBody = items.size > 6)
    return dlgRef
}

fun Context.showMessageSheet(
    title: String? = null,
    message: String,
    actions: List<SheetAction>
): Dialog {
    val msgTv = label(message, 14f, C.MUTED)
    msgTv.setLineSpacing(dp(3).toFloat(), 1f)
    msgTv.setPadding(dp(2), 0, dp(2), 0)
    return showBottomSheet(title, null, msgTv, actions, scrollableBody = message.length > 260)
}

fun Context.showMultiChoiceSheet(
    title: String,
    subtitle: String? = null,
    labels: List<String>,
    checked: BooleanArray,
    onSave: (BooleanArray) -> Unit,
    onSelectAll: (() -> Unit)? = null
): Dialog {
    val state = checked.copyOf()
    val listBox = LinearLayout(this)
    listBox.orientation = LinearLayout.VERTICAL

    fun renderRows() {
        listBox.removeAllViews()
        listBox.addView(settingsGroup {
            labels.forEachIndexed { idx, name ->
                if (idx > 0) addView(groupDivider())
                addView(switchRow(name, null, state[idx]) {
                    state[idx] = !state[idx]
                    renderRows()
                })
            }
        }, lp())
    }
    renderRows()

    val actions = mutableListOf<SheetAction>()
    actions.add(SheetAction(tr("Сохранить"), C.BLUE) { onSave(state) })
    if (onSelectAll != null) {
        actions.add(SheetAction(tr("Выбрать все"), C.PURPLE, soft = true) { onSelectAll() })
    }
    actions.add(SheetAction(tr("Отмена"), outline = true))
    return showBottomSheet(title, subtitle, listBox, actions, scrollableBody = true)
}

fun Context.confirm(msg: String, destructive: Boolean = true, ok: () -> Unit) {
    val title = if (destructive) tr("Подтвердите действие") else tr("Подтверждение")
    showMessageSheet(
        title = title,
        message = msg,
        actions = listOf(
            SheetAction(tr("Отмена"), outline = true),
            SheetAction(tr("Да"), if (destructive) C.RED else C.BLUE) { ok() }
        )
    )
}

fun Context.seek(
    title: String,
    min: Int,
    max: Int,
    value: Int,
    unit: String,
    onStop: ((Int) -> Unit)? = null,
    onChange: (Int) -> Unit
): LinearLayout {
    val c = LinearLayout(this)
    c.orientation = LinearLayout.VERTICAL
    val row = LinearLayout(this)
    row.orientation = LinearLayout.HORIZONTAL
    row.gravity = Gravity.CENTER_VERTICAL
    val labTitle = label(title, 13.5f, C.TEXT)
    val labVal = label("$value$unit", 13f, C.BLUE, true)
    row.addView(labTitle, lp(0, WRAP, 1f))
    row.addView(labVal, lp(WRAP, WRAP))

    val sb = SeekBar(this)
    sb.max = max - min
    sb.progress = (value - min).coerceIn(0, max - min)
    sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
            val v = p + min
            labVal.text = "$v$unit"
            if (fromUser) onChange(v)
        }

        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {
            onStop?.invoke((s?.progress ?: 0) + min)
        }
    })
    c.addView(row, lp())
    c.addView(sb, lp(top = 2))
    return c
}

fun Context.makePopupPreviewRow(th: Theme, tf: Typeface? = null): Pair<LinearLayout, (Theme) -> Unit> {
    val box = LinearLayout(this)
    box.orientation = LinearLayout.HORIZONTAL
    box.gravity = Gravity.CENTER_VERTICAL
    box.setPadding(dp(12), dp(8), dp(12), dp(8))
    val hint = label(tr("Пример всплывающей буквы:"), 12f, C.MUTED)
    box.addView(hint, lp(0, WRAP, 1f))

    val bubble = TextView(this)
    bubble.text = "А"
    bubble.gravity = Gravity.CENTER
    bubble.maxLines = 1
    bubble.includeFontPadding = false
    if (tf != null) bubble.typeface = tf
    box.addView(bubble, LinearLayout.LayoutParams(dp(40), dp(40)))

    fun update(cur: Theme) {
        val bgd = rounded(cur.bg, 12)
        bgd.setStroke(dp(1), 0x33FFFFFF)
        box.background = bgd
        hint.setTextColor(withAlpha(contrast(cur.bg), 75))

        val keyCol = cur.key or 0xFF000000.toInt()
        val lum = 0.299 * Color.red(keyCol) + 0.587 * Color.green(keyCol) + 0.114 * Color.blue(keyCol)
        val bubbleBg = if (lum <= 185.0) {
            blendColor(keyCol, Color.WHITE, 0.28f)
        } else {
            blendColor(keyCol, cur.accent or 0xFF000000.toInt(), 0.14f)
        }
        val bubbleFg = if (lum <= 185.0) contrast(bubbleBg) else cur.text
        val popScale = cur.popupScale.coerceIn(50, 150) / 100f
        val bubbleH = maxOf(dp(28), (dp(50) * popScale).toInt()).coerceAtMost(dp(82))

        bubble.textSize = 28f * (cur.textScale / 100f) * popScale
        bubble.setTextColor(bubbleFg)
        val d = GradientDrawable()
        d.setColor(bubbleBg)
        d.cornerRadius = bubbleH / 2f
        d.setStroke(dp(1), withAlpha(bubbleFg, 20))
        bubble.background = d
        bubble.layoutParams = LinearLayout.LayoutParams(bubbleH, bubbleH)
    }
    update(th)
    return box to ::update
}

fun Context.makePresetChip(name: String, preset: Theme, active: Boolean, onClick: () -> Unit): LinearLayout {
    val chip = LinearLayout(this)
    chip.orientation = LinearLayout.HORIZONTAL
    chip.gravity = Gravity.CENTER_VERTICAL
    chip.setPadding(dp(10), dp(7), dp(12), dp(7))
    val bg = rounded(preset.bg, 12)
    bg.setStroke(dp(if (active) 2 else 1), if (active) C.PURPLE else 0x55FFFFFF)
    chip.background = bg

    fun dot(color: Int, marginRight: Int): View {
        val v = View(this)
        val d = rounded(color, 6)
        d.setStroke(dp(1), 0x44FFFFFF)
        v.background = d
        val p = LinearLayout.LayoutParams(dp(11), dp(11))
        p.rightMargin = dp(marginRight)
        v.layoutParams = p
        return v
    }

    chip.addView(dot(preset.key, 3))
    chip.addView(dot(preset.accent, 6))

    val tv = TextView(this)
    tv.text = name
    tv.textSize = 13f
    tv.setTextColor(contrast(preset.bg))
    tv.maxLines = 1
    chip.addView(tv, LinearLayout.LayoutParams(WRAP, WRAP))
    chip.isClickable = true
    chip.setOnClickListener { onClick() }
    return chip
}

fun Context.openPaletteThemeDialog(initialAccent: Int, onApply: (Theme) -> Unit) {
    var baseColor = initialAccent
    var variant = 0

    val col = LinearLayout(this)
    col.orientation = LinearLayout.VERTICAL
    col.setPadding(dp(16), dp(8), dp(16), dp(8))

    val miniPreview = LinearLayout(this)
    miniPreview.orientation = LinearLayout.HORIZONTAL
    miniPreview.gravity = Gravity.CENTER_VERTICAL
    miniPreview.setPadding(dp(6), dp(8), dp(6), dp(8))
    col.addView(miniPreview, lp())

    val varNames = listOf(tr("Тёмный"), tr("Светлый"), tr("Яркий"), tr("Контраст"))
    val varBtns = mutableListOf<TextView>()

    fun refreshPreview() {
        val gen = Theme.fromBaseColor(baseColor, variant)
        val bgD = rounded(gen.bg, 12)
        bgD.setStroke(dp(1), 0x44FFFFFF)
        miniPreview.background = bgD
        miniPreview.removeAllViews()

        val sampleKeys = listOf(
            Triple("⇧", gen.fn, contrast(gen.fn)),
            Triple("А", gen.key, gen.text),
            Triple("Б", gen.key, gen.text),
            Triple("В", gen.key, gen.text),
            Triple("⏎", gen.accent, contrast(gen.accent))
        )
        for ((sym, kBg, kFg) in sampleKeys) {
            val tv = TextView(this)
            tv.text = sym
            tv.textSize = 16f
            tv.gravity = Gravity.CENTER
            tv.setTextColor(kFg)
            tv.background = rounded(kBg, 8)
            tv.setPadding(0, dp(8), 0, dp(8))
            miniPreview.addView(tv, lp(0, WRAP, 1f, 3))
        }

        varBtns.forEachIndexed { idx, b ->
            val sel = idx == variant
            b.background = rounded(if (sel) C.PURPLE else C.SURFACE2, 10)
            b.setTextColor(if (sel) C.KEY_TEXT else C.TEXT)
        }
    }

    val varRow = LinearLayout(this)
    varNames.forEachIndexed { idx, title ->
        val b = button(title) {
            variant = idx
            refreshPreview()
        }
        b.textSize = 12f
        b.setPadding(dp(4), dp(8), dp(4), dp(8))
        varBtns.add(b)
        varRow.addView(b, lp(0, WRAP, 1f, 2))
    }
    col.addView(varRow, lp(top = 8))

    val palette = createColorPalette(baseColor) { c ->
        baseColor = c
        refreshPreview()
    }
    col.addView(palette.view, lp(top = 8))
    refreshPreview()

    col.setPadding(0, dp(2), 0, dp(2))
    showBottomSheet(
        title = tr("Свой цвет клавиатуры"),
        subtitle = tr("Выберите базовый цвет и стиль контраста"),
        bodyView = col,
        actions = listOf(
            SheetAction(tr("Отмена"), outline = true),
            SheetAction(tr("Применить"), C.BLUE) { onApply(Theme.fromBaseColor(palette.getColor(), variant)) }
        ),
        scrollableBody = true
    )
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
    val holder = createColorPalette(initial) {}
    showBottomSheet(
        title = title,
        bodyView = holder.view,
        actions = listOf(
            SheetAction(tr("Отмена"), outline = true),
            SheetAction(tr("Выбрать"), C.BLUE) { cb(holder.getColor()) }
        ),
        scrollableBody = true
    )
}



class DraggableHoldChipsView(ctx: Context) : ViewGroup(ctx) {
    private val uiHandler = Handler(Looper.getMainLooper())
    private val hGap = ctx.dp(6)
    private val vGap = ctx.dp(6)
    private val dragSlop = ctx.dp(7).toFloat()

    private var boundItems: MutableList<String> = mutableListOf()
    private val chipViews = ArrayList<LinearLayout>()
    private var highlightFirst = true
    private var onTapEditCb: ((Int) -> Unit)? = null
    private var onChangedCb: (() -> Unit)? = null

    private var dragging = false
    private var settling = false
    private var dragChip: LinearLayout? = null
    private var startSlot = 0
    private var targetSlot = 0
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var pendingLongLift: Runnable? = null

    private val baseLeft = HashMap<LinearLayout, Float>()
    private val baseTop = HashMap<LinearLayout, Float>()
    private val chipW = HashMap<LinearLayout, Int>()
    private val chipH = HashMap<LinearLayout, Int>()

    init {
        clipChildren = false
        clipToPadding = false
        setPadding(ctx.dp(2), ctx.dp(4), ctx.dp(2), ctx.dp(4))
    }

    private fun normalChipBg(isPrimary: Boolean): GradientDrawable {
        val bg = context.rounded(C.SURFACE2, 10)
        if (isPrimary && highlightFirst) {
            bg.setStroke(context.dp(2), C.PURPLE)
        } else {
            bg.setStroke(context.dp(1), C.BORDER)
        }
        return bg
    }

    private fun activeDragChipBg(): GradientDrawable =
        context.roundedStroke(C.SURFACE2, C.BLUE, 10, 2)

    private fun refreshPrimaryBorders(primaryView: LinearLayout?) {
        for (v in chipViews) {
            if (v === dragChip && dragging) continue
            v.background = normalChipBg(v === primaryView)
        }
    }

    fun setItems(
        items: MutableList<String>,
        tf: Typeface?,
        highlightFirst: Boolean,
        onTapEdit: ((Int) -> Unit)?,
        onChanged: () -> Unit
    ) {
        cancelPending()
        dragging = false
        settling = false
        dragChip = null
        boundItems = items
        this.highlightFirst = highlightFirst
        onTapEditCb = onTapEdit
        onChangedCb = onChanged

        removeAllViews()
        chipViews.clear()

        for (idx in items.indices) {
            val item = items[idx]
            val cap = Keyboard.caption(item)

            val chip = LinearLayout(context)
            chip.orientation = LinearLayout.HORIZONTAL
            chip.gravity = Gravity.CENTER_VERTICAL
            chip.background = normalChipBg(idx == 0)
            chip.elevation = context.dp(1).toFloat()

            val tv = TextView(context)
            tv.text = cap
            tv.textSize = 18f
            tv.setTextColor(C.TEXT)
            tv.gravity = Gravity.CENTER
            tv.maxLines = 1
            tv.ellipsize = TextUtils.TruncateAt.END
            tv.minWidth = context.dp(28)
            tv.maxWidth = context.dp(130)
            tv.setPadding(context.dp(10), context.dp(6), context.dp(4), context.dp(6))
            if (!Keyboard.isSpecial(item) && tf != null) tv.typeface = tf

            val del = TextView(context)
            del.text = "✕"
            del.textSize = 12f
            del.setTextColor(C.MUTED)
            del.gravity = Gravity.CENTER
            del.setPadding(context.dp(4), context.dp(6), context.dp(8), context.dp(6))
            del.setOnClickListener {
                if (dragging || settling) return@setOnClickListener
                val curIdx = chipViews.indexOf(chip)
                if (curIdx in boundItems.indices) {
                    boundItems.removeAt(curIdx)
                    onChangedCb?.invoke()
                }
            }

            chip.addView(tv, LinearLayout.LayoutParams(WRAP, WRAP))
            chip.addView(del, LinearLayout.LayoutParams(WRAP, WRAP))
            attachDrag(tv, chip)

            chipViews.add(chip)
            addView(chip, LayoutParams(WRAP, WRAP))
        }
        requestLayout()
    }

    private fun cancelPending() {
        pendingLongLift?.let { uiHandler.removeCallbacks(it) }
        pendingLongLift = null
    }

    override fun onDetachedFromWindow() {
        cancelPending()
        super.onDetachedFromWindow()
    }

    private fun computeFlowLayout(order: List<LinearLayout>, availWidth: Int): LinkedHashMap<LinearLayout, Pair<Float, Float>> {
        val maxW = maxOf(1, availWidth)
        val res = LinkedHashMap<LinearLayout, Pair<Float, Float>>(order.size)
        var x = paddingLeft
        var y = paddingTop
        var rowH = 0
        for (v in order) {
            val w = chipW[v] ?: v.measuredWidth
            val h = chipH[v] ?: v.measuredHeight
            if (x > paddingLeft && x + w > paddingLeft + maxW) {
                x = paddingLeft
                y += rowH + vGap
                rowH = 0
            }
            res[v] = x.toFloat() to y.toFloat()
            x += w + hGap
            if (h > rowH) rowH = h
        }
        return res
    }

    private fun virtualOrder(forTarget: Int): ArrayList<LinearLayout> {
        val dc = dragChip ?: return ArrayList(chipViews)
        val virt = ArrayList<LinearLayout>(chipViews.size)
        for (v in chipViews) if (v !== dc) virt.add(v)
        val safeTarget = forTarget.coerceIn(0, virt.size)
        virt.add(safeTarget, dc)
        return virt
    }

    private fun beginDrag(chip: LinearLayout) {
        if (dragging || settling || chipViews.size <= 1) return
        val idx = chipViews.indexOf(chip)
        if (idx < 0) return

        cancelPending()
        dragging = true
        dragChip = chip
        startSlot = idx
        targetSlot = idx

        baseLeft.clear()
        baseTop.clear()
        chipW.clear()
        chipH.clear()
        for (v in chipViews) {
            v.animate().cancel()
            v.translationX = 0f
            v.translationY = 0f
            baseLeft[v] = v.left.toFloat()
            baseTop[v] = v.top.toFloat()
            chipW[v] = v.width
            chipH[v] = v.height
        }

        parent?.requestDisallowInterceptTouchEvent(true)
        chip.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        chip.translationZ = context.dp(14).toFloat()
        chip.elevation = context.dp(10).toFloat()
        chip.background = activeDragChipBg()
        chip.animate()
            .scaleX(1.12f)
            .scaleY(1.12f)
            .alpha(0.95f)
            .setDuration(110L)
            .start()
        updateDrag()
    }

    private fun updateDrag() {
        val dc = dragChip ?: return
        val dx = lastRawX - downRawX
        val dy = lastRawY - downRawY

        val bL = baseLeft[dc] ?: dc.left.toFloat()
        val bT = baseTop[dc] ?: dc.top.toFloat()
        val dcW = (chipW[dc] ?: dc.width).toFloat()
        val dcH = (chipH[dc] ?: dc.height).toFloat()
        val pad = context.dp(20).toFloat()

        val clampedX = dx.coerceIn(-pad - bL, (width + pad) - (bL + dcW))
        val clampedY = dy.coerceIn(-pad - bT, (height + pad) - (bT + dcH))
        dc.translationX = clampedX
        dc.translationY = clampedY

        val fingerCx = bL + dcW / 2f + clampedX
        val fingerCy = bT + dcH / 2f + clampedY
        val availW = width - paddingLeft - paddingRight

        var bestSlot = targetSlot
        var bestDist = Float.MAX_VALUE
        var curSlotDist = Float.MAX_VALUE

        for (cand in chipViews.indices) {
            val posMap = computeFlowLayout(virtualOrder(cand), availW)
            val p = posMap[dc] ?: continue
            val destCx = p.first + dcW / 2f
            val destCy = p.second + dcH / 2f
            val dist = hypot((fingerCx - destCx).toDouble(), (fingerCy - destCy).toDouble()).toFloat()
            if (cand == targetSlot) curSlotDist = dist
            if (dist < bestDist) {
                bestDist = dist
                bestSlot = cand
            }
        }

        // Small hysteresis prevents flicker when hovering right on the boundary between two chips
        val hyst = context.dp(5).toFloat()
        if (bestSlot != targetSlot && bestDist + hyst < curSlotDist) {
            targetSlot = bestSlot
            val virt = virtualOrder(targetSlot)
            val desired = computeFlowLayout(virt, availW)
            for (v in chipViews) {
                if (v === dc) continue
                val dest = desired[v] ?: continue
                val origL = baseLeft[v] ?: v.left.toFloat()
                val origT = baseTop[v] ?: v.top.toFloat()
                v.animate()
                    .translationX(dest.first - origL)
                    .translationY(dest.second - origT)
                    .setDuration(175L)
                    .setInterpolator(DecelerateInterpolator(1.6f))
                    .start()
            }
            refreshPrimaryBorders(virt.firstOrNull())
            dc.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    private fun finishDrag() {
        cancelPending()
        val dc = dragChip ?: return
        dragging = false
        settling = true
        parent?.requestDisallowInterceptTouchEvent(false)

        val availW = width - paddingLeft - paddingRight
        val virt = virtualOrder(targetSlot)
        val finalPos = computeFlowLayout(virt, availW)
        val dest = finalPos[dc] ?: ((baseLeft[dc] ?: dc.left.toFloat()) to (baseTop[dc] ?: dc.top.toFloat()))
        val origL = baseLeft[dc] ?: dc.left.toFloat()
        val origT = baseTop[dc] ?: dc.top.toFloat()
        val fromSlot = startSlot
        val toSlot = targetSlot

        dc.animate()
            .translationX(dest.first - origL)
            .translationY(dest.second - origT)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(165L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .withEndAction {
                dc.translationZ = 0f
                dc.elevation = context.dp(1).toFloat()
                for (v in chipViews) {
                    v.animate().cancel()
                    v.translationX = 0f
                    v.translationY = 0f
                }
                if (toSlot != fromSlot && fromSlot in chipViews.indices && toSlot in chipViews.indices) {
                    val movedChip = chipViews.removeAt(fromSlot)
                    chipViews.add(toSlot, movedChip)
                    if (fromSlot in boundItems.indices && toSlot in boundItems.indices) {
                        val movedItem = boundItems.removeAt(fromSlot)
                        boundItems.add(toSlot, movedItem)
                    }
                    removeAllViews()
                    for (v in chipViews) addView(v)
                    requestLayout()
                }
                dragChip = null
                settling = false
                refreshPrimaryBorders(chipViews.firstOrNull())
            }
            .start()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(handle: View, chip: LinearLayout) {
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (dragging || settling) return@setOnTouchListener false
                    downRawX = e.rawX
                    downRawY = e.rawY
                    lastRawX = e.rawX
                    lastRawY = e.rawY
                    cancelPending()
                    if (chipViews.size > 1) {
                        val r = Runnable { beginDrag(chip) }
                        pendingLongLift = r
                        uiHandler.postDelayed(r, 140L)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lastRawX = e.rawX
                    lastRawY = e.rawY
                    if (!dragging) {
                        val dx = lastRawX - downRawX
                        val dy = lastRawY - downRawY
                        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                        if (dist > dragSlop) {
                            if (chipViews.size > 1 && abs(dx) >= abs(dy) * 0.75f) {
                                beginDrag(chip)
                            } else {
                                // User is vertically scrolling the bottom sheet; yield cleanly
                                cancelPending()
                                return@setOnTouchListener false
                            }
                        }
                    } else if (dragChip === chip) {
                        updateDrag()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    cancelPending()
                    if (dragging && dragChip === chip) {
                        finishDrag()
                    } else if (!settling) {
                        val dist = hypot((e.rawX - downRawX).toDouble(), (e.rawY - downRawY).toDouble()).toFloat()
                        if (dist <= dragSlop * 1.5f) {
                            val idx = chipViews.indexOf(chip)
                            if (idx in boundItems.indices) onTapEditCb?.invoke(idx)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelPending()
                    if (dragging && dragChip === chip) finishDrag()
                    true
                }
                else -> false
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val totalW = MeasureSpec.getSize(widthMeasureSpec)
        val availW = maxOf(1, totalW - paddingLeft - paddingRight)
        val childWSpec = MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST)
        val childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        var x = paddingLeft
        var y = paddingTop
        var rowH = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            child.measure(childWSpec, childHSpec)
            val w = child.measuredWidth
            val h = child.measuredHeight
            if (x > paddingLeft && x + w > paddingLeft + availW) {
                x = paddingLeft
                y += rowH + vGap
                rowH = 0
            }
            x += w + hGap
            if (h > rowH) rowH = h
        }
        val measuredH = y + rowH + paddingBottom
        setMeasuredDimension(totalW, resolveSize(measuredH, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val availW = maxOf(1, (r - l) - paddingLeft - paddingRight)
        var x = paddingLeft
        var y = paddingTop
        var rowH = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val w = child.measuredWidth
            val h = child.measuredHeight
            if (x > paddingLeft && x + w > paddingLeft + availW) {
                x = paddingLeft
                y += rowH + vGap
                rowH = 0
            }
            child.layout(x, y, x + w, y + h)
            x += w + hGap
            if (h > rowH) rowH = h
        }
    }
}

fun Context.showFunctionalKeyPicker(currentCode: String, onPick: (String) -> Unit) {
    val items = Keyboard.SPECIALS.map { code ->
        val badge = Keyboard.caption(code)
        val full = Keyboard.fullName(code)
        val title = if (full.startsWith("$badge ")) full.substring(badge.length + 1) else full
        val tint = when (code) {
            "{BS}" -> C.RED
            "{ENTER}" -> C.BLUE
            "{SPACE}", "{SHIFT}" -> C.PURPLE
            "{SYM}", "{ABC}" -> C.AMBER
            "{NEXT}", "{PREV}" -> C.CYAN
            "{KB}", "{SWITCH}" -> C.GREEN
            "{EMOJI}" -> C.ROSE
            else -> C.VIOLET
        }
        val sub = if (currentCode == code) tr("Выбран сейчас") else code
        SheetItem(
            icon = badge,
            tint = tint,
            title = title,
            subtitle = sub,
            badgeTextSizeSp = if (badge.length > 2) 11.5f else 16f
        ) {
            onPick(code)
        }
    }
    showMenuSheet(
        title = tr("Назначить функциональную клавишу"),
        subtitle = tr("Выберите действие для этой кнопки"),
        items = items
    )
}

fun Context.showScriptPresetPicker(onPick: (ScriptPreset) -> Unit) {
    val allPresets = ScriptPresets.all()
    val wrap = LinearLayout(this)
    wrap.orientation = LinearLayout.VERTICAL

    val searchEt = input(tr("Поиск письменности (напр. кириллица, иврит, IPA…)"), "")
    searchEt.setSingleLine(true)
    searchEt.textSize = 14f
    searchEt.setPadding(dp(12), dp(9), dp(12), dp(9))
    wrap.addView(searchEt, lp())

    val listBox = LinearLayout(this)
    listBox.orientation = LinearLayout.VERTICAL
    val maxListH = (resources.displayMetrics.heightPixels * 0.48f).toInt().coerceAtLeast(dp(240))
    val sv = MaxHeightScrollView(this, maxListH)
    sv.addView(listBox)
    val svLp = LinearLayout.LayoutParams(MATCH, WRAP)
    svLp.topMargin = dp(8)
    wrap.addView(sv, svLp)

    var dlg: Dialog? = null

    fun renderList(query: String) {
        listBox.removeAllViews()
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            allPresets
        } else {
            allPresets.filter {
                it.title.lowercase().contains(q) ||
                    it.defaultKbName.lowercase().contains(q) ||
                    it.description.lowercase().contains(q) ||
                    it.id.contains(q)
            }
        }
        if (filtered.isEmpty()) {
            listBox.addView(label(tr("Ничего не найдено"), 13.5f, C.MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(24), dp(8), dp(24))
            })
            return
        }
        val group = settingsGroup {
            filtered.forEachIndexed { idx, preset ->
                if (idx > 0) addView(groupDivider())
                val row = LinearLayout(this@showScriptPresetPicker)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(12), dp(10), dp(12), dp(10))
                row.isClickable = true
                row.setOnClickListener {
                    dlg?.dismiss()
                    onPick(preset)
                }

                val badge = TextView(this@showScriptPresetPicker)
                badge.text = preset.badge
                badge.textSize = 14.5f
                badge.setTypeface(badge.typeface, Typeface.BOLD)
                badge.gravity = Gravity.CENTER
                badge.setTextColor(preset.accentColor)
                badge.background = rounded(blendColor(C.SURFACE, preset.accentColor, if (C.dark) 0.24f else 0.14f), 11)
                row.addView(badge, LinearLayout.LayoutParams(dp(42), dp(38)).apply { rightMargin = dp(12) })

                val info = LinearLayout(this@showScriptPresetPicker)
                info.orientation = LinearLayout.VERTICAL
                info.addView(label(preset.title, 14.5f, C.TEXT, true))
                val descTv = label(preset.description, 11.5f, C.MUTED)
                descTv.maxLines = 2
                descTv.ellipsize = TextUtils.TruncateAt.END
                info.addView(descTv, lp(top = 2))
                row.addView(info, lp(0, WRAP, 1f))

                val chev = label("›", 20f, C.MUTED)
                chev.setPadding(dp(6), 0, 0, 0)
                row.addView(chev, lp(WRAP, WRAP))

                addView(row, lp())
            }
        }
        listBox.addView(group, lp())
    }

    renderList("")
    searchEt.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(cs: CharSequence?, st: Int, cnt: Int, aft: Int) {}
        override fun onTextChanged(cs: CharSequence?, st: Int, bef: Int, cnt: Int) {}
        override fun afterTextChanged(ed: Editable?) {
            renderList(ed?.toString() ?: "")
        }
    })

    dlg = showBottomSheet(
        title = tr("Готовые раскладки ({0})", allPresets.size),
        subtitle = tr("Выберите письменную систему — она подстроится под ваши общие настройки"),
        bodyView = wrap,
        actions = listOf(SheetAction(tr("Отмена"), outline = true)),
        scrollableBody = false
    )
}

// ---------------- Оформление и анимации ----------------

@SuppressLint("ClickableViewAccessibility")
fun View.pressable(scale: Float = 0.94f) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(scale).scaleY(scale).setDuration(80).setInterpolator(DecelerateInterpolator()).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(OvershootInterpolator(2.2f)).start()
        }
        false
    }
}

fun View.popIn(delayMs: Long = 0L) {
    alpha = 0f
    translationY = context.dp(18).toFloat()
    animate().alpha(1f).translationY(0f)
        .setStartDelay(delayMs).setDuration(300)
        .setInterpolator(DecelerateInterpolator(1.6f)).start()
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
        val r = ctx.dp(22).toFloat()
        clip.reset()
        clip.addRoundRect(RectF(b), r, r, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        p.color = base
        c.drawRect(RectF(b), p)
        p.color = c1
        c.drawCircle(b.left + w * 0.92f - phase * ctx.dp(14), b.top + h * 0.12f + phase * ctx.dp(8), h * 0.65f, p)
        p.color = c2
        c.drawCircle(b.left + w * 0.08f + phase * ctx.dp(16), b.top + h * 1.05f - phase * ctx.dp(6), h * 0.55f, p)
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

fun Context.hero(title: String, sub: String, baseColor: Int = C.BLUE): View {
    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.setPadding(dp(18), dp(18), dp(18), dp(18))
    val d = HeroDrawable(this, baseColor, withAlpha(C.PURPLE, 42), withAlpha(0xFF000000.toInt(), 22))
    box.background = d
    box.addView(label(title, 24f, 0xFFFFFFFF.toInt(), true))
    if (sub.isNotEmpty()) box.addView(label(sub, 13f, 0xD9FFFFFF.toInt()), lp(top = 3))
    val va = ValueAnimator.ofFloat(0f, 1f)
    va.duration = 5200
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
    I18n.init(this)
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
