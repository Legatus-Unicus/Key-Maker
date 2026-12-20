package app.keymaker

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Editable
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.AlignmentSpan
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.text.style.UpdateLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

class CustomFontSpan(
    val fontName: String?, // null = explicit system font
    val tf: Typeface?
) : MetricAffectingSpan() {
    private fun applyTypeface(paint: Paint) {
        val oldTf = paint.typeface
        val oldStyle = oldTf?.style ?: Typeface.NORMAL
        val base = tf ?: Typeface.DEFAULT
        val styled = if (oldStyle != Typeface.NORMAL) Typeface.create(base, oldStyle) else base
        val fake = oldStyle and styled.style.inv()
        if ((fake and Typeface.BOLD) != 0) paint.isFakeBoldText = true
        if ((fake and Typeface.ITALIC) != 0) paint.textSkewX = -0.25f
        paint.typeface = styled
    }

    override fun updateDrawState(ds: TextPaint) = applyTypeface(ds)
    override fun updateMeasureState(p: TextPaint) = applyTypeface(p)
}

class HeadingSpan(val level: Int, val baseTextSizePx: Float = 0f) : MetricAffectingSpan() {
    fun scaleFactor(): Float = when (level) {
        1 -> 1.58f
        2 -> 1.35f
        3 -> 1.18f
        else -> 1.07f
    }

    private fun apply(tp: TextPaint) {
        val base = if (baseTextSizePx > 0f) baseTextSizePx else tp.textSize
        tp.textSize = base * scaleFactor()
        val old = tp.typeface
        val style = (old?.style ?: Typeface.NORMAL) or Typeface.BOLD
        val styled = Typeface.create(old ?: Typeface.DEFAULT, style)
        if ((styled.style and Typeface.BOLD) == 0) tp.isFakeBoldText = true
        tp.typeface = styled
    }

    override fun updateDrawState(ds: TextPaint) = apply(ds)
    override fun updateMeasureState(p: TextPaint) = apply(p)
}

/**
 * Per-paragraph line spacing multiplier (works cleanly on API 24+ alongside EditText's global lineSpacing).
 */
class LineSpacingParagraphSpan(
    val mult: Float,
    var baseMult: Float = 1.15f
) : LineHeightSpan, UpdateLayout {
    override fun chooseHeight(
        text: CharSequence?,
        start: Int,
        end: Int,
        spanstartv: Int,
        lineHeight: Int,
        fm: Paint.FontMetricsInt?
    ) {
        if (fm == null) return
        val origH = (fm.descent - fm.ascent).coerceAtLeast(1)
        val safeBase = baseMult.coerceAtLeast(0.5f)
        val ratio = (mult / safeBase) - 1f
        if (kotlin.math.abs(ratio) < 0.01f) return
        val extra = (origH * ratio).roundToInt()
        if (extra > 0) {
            val topAdd = extra / 4
            val botAdd = extra - topAdd
            fm.ascent -= topAdd
            fm.top -= topAdd
            fm.descent += botAdd
            fm.bottom += botAdd
        } else {
            val shrink = (-extra).coerceAtMost((origH * 0.28f).toInt())
            fm.descent -= shrink
            fm.bottom -= shrink
        }
    }
}

/**
 * Draws a crisp Notion-style vector checkbox for '☐' (unchecked) or '☑' (checked).
 */
class TaskCheckboxSpan(
    val checked: Boolean,
    val accentColor: Int,
    val fgColor: Int
) : ReplacementSpan() {
    private val rect = RectF()
    private val checkPath = Path()

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        return (paint.textSize * 1.10f).roundToInt().coerceAtLeast(18)
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint
    ) {
        val ts = paint.textSize
        val boxSize = ts * 0.84f
        val left = x + ts * 0.08f
        val centerY = y + (paint.ascent() + paint.descent()) * 0.48f
        val boxTop = centerY - boxSize / 2f
        val rad = boxSize * 0.22f
        rect.set(left, boxTop, left + boxSize, boxTop + boxSize)

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (checked) {
            p.style = Paint.Style.FILL
            p.color = accentColor
            canvas.drawRoundRect(rect, rad, rad, p)

            p.style = Paint.Style.STROKE
            p.color = contrast(accentColor)
            p.strokeWidth = maxOf(2f, boxSize * 0.13f)
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            checkPath.reset()
            checkPath.moveTo(rect.left + boxSize * 0.22f, rect.top + boxSize * 0.52f)
            checkPath.lineTo(rect.left + boxSize * 0.43f, rect.top + boxSize * 0.72f)
            checkPath.lineTo(rect.left + boxSize * 0.78f, rect.top + boxSize * 0.30f)
            canvas.drawPath(checkPath, p)
        } else {
            p.style = Paint.Style.STROKE
            p.color = withAlpha(fgColor, 68)
            p.strokeWidth = maxOf(1.8f, boxSize * 0.10f)
            canvas.drawRoundRect(rect, rad, rad, p)
        }
    }
}

class TaskDoneTextSpan(val mutedColor: Int) : CharacterStyle() {
    override fun updateDrawState(tp: TextPaint) {
        tp.color = mutedColor
        tp.isStrikeThruText = true
    }
}


class CursorStyle(
    var size: Int? = null,
    var fontSet: Boolean = false,
    var fontName: String? = null,
    var color: Int? = null,
    var bold: Boolean? = null,
    var italic: Boolean? = null,
    var under: Boolean? = null,
    var strike: Boolean? = null,
    var heading: Int? = null,
    var align: Layout.Alignment? = null,
    var lineSpacing: Float? = null
) {
    fun copy(): CursorStyle = CursorStyle(
        size = size,
        fontSet = fontSet,
        fontName = fontName,
        color = color,
        bold = bold,
        italic = italic,
        under = under,
        strike = strike,
        heading = heading,
        align = align,
        lineSpacing = lineSpacing
    )

    fun isEmpty(): Boolean =
        size == null && !fontSet && color == null && bold == null && italic == null &&
            under == null && strike == null && heading == null && align == null && lineSpacing == null

    fun mergeFallback(base: CursorStyle, includeHeading: Boolean = false): CursorStyle = CursorStyle(
        size = size ?: base.size,
        fontSet = fontSet || base.fontSet,
        fontName = if (fontSet) fontName else base.fontName,
        color = color ?: base.color,
        bold = bold ?: base.bold,
        italic = italic ?: base.italic,
        under = under ?: base.under,
        strike = strike ?: base.strike,
        heading = heading ?: (if (includeHeading) base.heading else null),
        align = align ?: base.align,
        lineSpacing = lineSpacing ?: base.lineSpacing
    )

    fun toJsonObj(): JSONObject {
        val o = JSONObject()
        size?.let { o.put("z", it) }
        if (fontSet) o.put("f", fontName ?: "")
        color?.let { o.put("c", it) }
        bold?.let { o.put("b", it) }
        italic?.let { o.put("i", it) }
        under?.let { o.put("u", it) }
        strike?.let { o.put("x", it) }
        heading?.let { o.put("h", it) }
        align?.let {
            o.put("a", when (it) {
                Layout.Alignment.ALIGN_CENTER -> 1
                Layout.Alignment.ALIGN_OPPOSITE -> 2
                else -> 0
            })
        }
        lineSpacing?.let { o.put("ls", it.toDouble()) }
        return o
    }

    companion object {
        fun fromJsonObj(o: JSONObject): CursorStyle = CursorStyle(
            size = if (o.has("z")) o.optInt("z") else null,
            fontSet = o.has("f"),
            fontName = if (o.has("f")) o.optString("f", "").ifEmpty { null } else null,
            color = if (o.has("c")) o.optInt("c") else null,
            bold = if (o.has("b")) o.optBoolean("b") else null,
            italic = if (o.has("i")) o.optBoolean("i") else null,
            under = if (o.has("u")) o.optBoolean("u") else null,
            strike = if (o.has("x")) o.optBoolean("x") else null,
            heading = if (o.has("h")) o.optInt("h").coerceIn(0, 4) else null,
            align = if (o.has("a")) {
                when (o.optInt("a", 0)) {
                    1 -> Layout.Alignment.ALIGN_CENTER
                    2 -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_NORMAL
                }
            } else null,
            lineSpacing = if (o.has("ls")) o.optDouble("ls", 1.15).toFloat().coerceIn(0.85f, 2.5f) else null
        )

        fun mapToJson(map: Map<Int, CursorStyle>): String {
            if (map.isEmpty()) return ""
            val root = JSONObject()
            for ((lineIdx, st) in map) {
                if (lineIdx >= 0 && !st.isEmpty()) {
                    root.put(lineIdx.toString(), st.toJsonObj())
                }
            }
            return if (root.length() == 0) "" else root.toString()
        }

        fun mapFromJson(raw: String): HashMap<Int, CursorStyle> {
            val out = HashMap<Int, CursorStyle>()
            if (raw.isBlank()) return out
            try {
                val root = JSONObject(raw)
                val it = root.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val idx = k.toIntOrNull() ?: continue
                    val obj = root.optJSONObject(k) ?: continue
                    val cs = fromJsonObj(obj)
                    if (idx >= 0 && !cs.isEmpty()) out[idx] = cs
                }
            } catch (_: Exception) {
            }
            return out
        }
    }
}

object RichText {
    private const val FLAG = Spanned.SPAN_EXCLUSIVE_INCLUSIVE
    private const val PARA_FLAG = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
    const val TASK_UNCHECKED = "\u2610 "
    const val TASK_CHECKED = "\u2611 "
    const val TAB_INDENT = "    "

    fun toJson(sp: Spanned): String {
        val arr = JSONArray()
        for (o in sp.getSpans(0, sp.length, Any::class.java)) {
            val s = sp.getSpanStart(o)
            val e = sp.getSpanEnd(o)
            if (s < 0 || e <= s) continue
            val j = JSONObject()
            j.put("s", s)
            j.put("e", e)
            when (o) {
                is StyleSpan -> j.put("t", if (o.style == Typeface.ITALIC) "i" else "b")
                is UnderlineSpan -> j.put("t", "u")
                is StrikethroughSpan -> j.put("t", "x")
                is ForegroundColorSpan -> { j.put("t", "c"); j.put("v", o.foregroundColor) }
                is AbsoluteSizeSpan -> { j.put("t", "z"); j.put("v", o.size) }
                is CustomFontSpan -> { j.put("t", "f"); j.put("v", o.fontName ?: "") }
                is HeadingSpan -> { j.put("t", "h"); j.put("v", o.level) }
                is LineSpacingParagraphSpan -> { j.put("t", "ls"); j.put("v", o.mult.toDouble()) }
                is AlignmentSpan.Standard -> {
                    j.put("t", "a")
                    j.put("v", if (o.alignment == Layout.Alignment.ALIGN_CENTER) 1 else if (o.alignment == Layout.Alignment.ALIGN_OPPOSITE) 2 else 0)
                }
                else -> continue
            }
            arr.put(j)
        }
        return arr.toString()
    }

    fun fromJson(
        text: String,
        json: String,
        defaultLineSpacing: Float = 1.15f,
        fontResolver: ((String?) -> Typeface?)? = null
    ): SpannableStringBuilder {
        val sb = SpannableStringBuilder(text)
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val j = arr.getJSONObject(i)
                val s = j.getInt("s").coerceIn(0, sb.length)
                val e = j.getInt("e").coerceIn(0, sb.length)
                if (e <= s) continue
                val span: Any? = when (j.getString("t")) {
                    "b" -> StyleSpan(Typeface.BOLD)
                    "i" -> StyleSpan(Typeface.ITALIC)
                    "u" -> UnderlineSpan()
                    "x" -> StrikethroughSpan()
                    "c" -> ForegroundColorSpan(j.getInt("v"))
                    "z" -> AbsoluteSizeSpan(j.getInt("v"), true)
                    "f" -> {
                        val fn = j.optString("v", "").ifEmpty { null }
                        val tf = fontResolver?.invoke(fn)
                        CustomFontSpan(fn, tf)
                    }
                    "h" -> HeadingSpan(j.optInt("v", 1).coerceIn(1, 4))
                    "ls" -> LineSpacingParagraphSpan(j.optDouble("v", defaultLineSpacing.toDouble()).toFloat().coerceIn(0.85f, 2.5f), defaultLineSpacing)
                    "a" -> AlignmentSpan.Standard(
                        when (j.getInt("v")) {
                            1 -> Layout.Alignment.ALIGN_CENTER
                            2 -> Layout.Alignment.ALIGN_OPPOSITE
                            else -> Layout.Alignment.ALIGN_NORMAL
                        }
                    )
                    else -> null
                }
                if (span != null) {
                    if (span is AlignmentSpan.Standard) {
                        var ae = e
                        if (ae > s && sb[ae - 1] == '\n') ae--
                        if (ae > s) sb.setSpan(span, s, ae, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
                    } else {
                        val isSingleNlSize = span is AbsoluteSizeSpan && e == s + 1 && sb[s] == '\n'
                        val fl = when {
                            span is LineSpacingParagraphSpan -> PARA_FLAG
                            isSingleNlSize -> Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                            else -> FLAG
                        }
                        sb.setSpan(span, s, e, fl)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return sb
    }

    private fun cp(o: Any): Any? = when (o) {
        is StyleSpan -> StyleSpan(o.style)
        is UnderlineSpan -> UnderlineSpan()
        is StrikethroughSpan -> StrikethroughSpan()
        is ForegroundColorSpan -> ForegroundColorSpan(o.foregroundColor)
        is AbsoluteSizeSpan -> AbsoluteSizeSpan(o.size, o.dip)
        is CustomFontSpan -> CustomFontSpan(o.fontName, o.tf)
        is HeadingSpan -> HeadingSpan(o.level)
        is LineSpacingParagraphSpan -> LineSpacingParagraphSpan(o.mult, o.baseMult)
        is AlignmentSpan.Standard -> AlignmentSpan.Standard(o.alignment)
        else -> null
    }

    private fun <T : Any> removeIn(ed: Editable, cls: Class<T>, s: Int, e: Int, pred: (T) -> Boolean) {
        for (o in ed.getSpans(s, e, cls)) {
            if (!pred(o)) continue
            val st = ed.getSpanStart(o)
            val en = ed.getSpanEnd(o)
            if (en <= s || st >= e) continue
            ed.removeSpan(o)
            val fl = when (o) {
                is AlignmentSpan.Standard -> Spanned.SPAN_INCLUSIVE_INCLUSIVE
                is LineSpacingParagraphSpan -> PARA_FLAG
                else -> FLAG
            }
            if (st < s) cp(o)?.let { ed.setSpan(it, st, s, fl) }
            if (en > e) cp(o)?.let { ed.setSpan(it, e, en, fl) }
        }
    }

    private fun <T : Any> covers(ed: Editable, cls: Class<T>, s: Int, e: Int, pred: (T) -> Boolean): Boolean =
        ed.getSpans(s, e, cls).any { pred(it) && ed.getSpanStart(it) <= s && ed.getSpanEnd(it) >= e }

    fun hasStyle(ed: Editable, s: Int, e: Int, kind: String): Boolean {
        if (ed.isEmpty()) return false
        val qs = if (s == e) maxOf(0, s - 1) else s
        val qe = if (s == e) minOf(ed.length, s + 1) else maxOf(qs, e)
        return when (kind) {
            "b" -> ed.getSpans(qs, qe, StyleSpan::class.java).any { it.style == Typeface.BOLD && spanHits(ed, it, s, e) }
            "i" -> ed.getSpans(qs, qe, StyleSpan::class.java).any { it.style == Typeface.ITALIC && spanHits(ed, it, s, e) }
            "u" -> ed.getSpans(qs, qe, UnderlineSpan::class.java).any { spanHits(ed, it, s, e) }
            "x" -> ed.getSpans(qs, qe, StrikethroughSpan::class.java).any { spanHits(ed, it, s, e) }
            else -> false
        }
    }

    private fun spanHits(ed: Editable, span: Any, s: Int, e: Int): Boolean {
        val st = ed.getSpanStart(span)
        val en = ed.getSpanEnd(span)
        if (s != e) return st <= s && en >= e
        if (st < s && en >= s) return true
        // When cursor is right at line start (s == 0 or right after '\n'), inspect first character of this line
        val atLineStart = (s == 0 || (s > 0 && s <= ed.length && ed[s - 1] == '\n'))
        return atLineStart && s < ed.length && ed[s] != '\n' && st <= s && en > s
    }

    fun toggle(ed: Editable, s: Int, e: Int, kind: String) {
        when (kind) {
            "b", "i" -> {
                val st = if (kind == "b") Typeface.BOLD else Typeface.ITALIC
                val on = covers(ed, StyleSpan::class.java, s, e) { it.style == st }
                removeIn(ed, StyleSpan::class.java, s, e) { it.style == st }
                if (!on) ed.setSpan(StyleSpan(st), s, e, FLAG)
            }
            "u" -> {
                val on = covers(ed, UnderlineSpan::class.java, s, e) { true }
                removeIn(ed, UnderlineSpan::class.java, s, e) { true }
                if (!on) ed.setSpan(UnderlineSpan(), s, e, FLAG)
            }
            "x" -> {
                val on = covers(ed, StrikethroughSpan::class.java, s, e) { true }
                removeIn(ed, StrikethroughSpan::class.java, s, e) { true }
                if (!on) ed.setSpan(StrikethroughSpan(), s, e, FLAG)
            }
        }
    }

    fun setStyleState(ed: Editable, s: Int, e: Int, kind: String, enabled: Boolean) {
        when (kind) {
            "b", "i" -> {
                val st = if (kind == "b") Typeface.BOLD else Typeface.ITALIC
                removeIn(ed, StyleSpan::class.java, s, e) { it.style == st }
                if (enabled) ed.setSpan(StyleSpan(st), s, e, FLAG)
            }
            "u" -> {
                removeIn(ed, UnderlineSpan::class.java, s, e) { true }
                if (enabled) ed.setSpan(UnderlineSpan(), s, e, FLAG)
            }
            "x" -> {
                removeIn(ed, StrikethroughSpan::class.java, s, e) { true }
                if (enabled) ed.setSpan(StrikethroughSpan(), s, e, FLAG)
            }
        }
    }

    fun setColor(ed: Editable, s: Int, e: Int, color: Int) {
        removeIn(ed, ForegroundColorSpan::class.java, s, e) { true }
        ed.setSpan(ForegroundColorSpan(color), s, e, FLAG)
    }

    fun colorAt(ed: Editable, s: Int, e: Int): Int? {
        if (ed.isEmpty()) return null
        if (s == e) {
            var found: Int? = null
            for (o in ed.getSpans(maxOf(0, s - 1), s, ForegroundColorSpan::class.java)) {
                if (ed.getSpanStart(o) < s && ed.getSpanEnd(o) >= s) found = o.foregroundColor
            }
            if (found == null && (s == 0 || (s > 0 && s <= ed.length && ed[s - 1] == '\n')) && s < ed.length && ed[s] != '\n') {
                for (o in ed.getSpans(s, s + 1, ForegroundColorSpan::class.java)) {
                    if (ed.getSpanStart(o) <= s && ed.getSpanEnd(o) > s) found = o.foregroundColor
                }
            }
            return found
        }
        return ed.getSpans(s, e, ForegroundColorSpan::class.java)
            .lastOrNull { ed.getSpanStart(it) <= s && ed.getSpanEnd(it) >= e }
            ?.foregroundColor
    }

    /**
     * Captures the exact explicit formatting present on character `charPos` (0..ed.length-1)
     * so erasing a line/note back to empty preserves every font, size, color, bold/italic/underline/strike, alignment, and line spacing.
     */
    fun captureCharStyle(ed: Editable, charPos: Int, defaultLineSpacing: Float): CursorStyle {
        val st = CursorStyle()
        if (charPos !in 0 until ed.length) return st
        val end = charPos + 1

        ed.getSpans(charPos, end, AbsoluteSizeSpan::class.java)
            .lastOrNull { ed.getSpanStart(it) <= charPos && ed.getSpanEnd(it) >= end }
            ?.let { st.size = it.size }

        ed.getSpans(charPos, end, CustomFontSpan::class.java)
            .lastOrNull { ed.getSpanStart(it) <= charPos && ed.getSpanEnd(it) >= end }
            ?.let { st.fontSet = true; st.fontName = it.fontName }

        ed.getSpans(charPos, end, ForegroundColorSpan::class.java)
            .lastOrNull { ed.getSpanStart(it) <= charPos && ed.getSpanEnd(it) >= end }
            ?.let { st.color = it.foregroundColor }

        val styles = ed.getSpans(charPos, end, StyleSpan::class.java)
            .filter { ed.getSpanStart(it) <= charPos && ed.getSpanEnd(it) >= end }
        if (styles.any { it.style == Typeface.BOLD }) st.bold = true
        if (styles.any { it.style == Typeface.ITALIC }) st.italic = true

        if (ed.getSpans(charPos, end, UnderlineSpan::class.java).any { ed.getSpanStart(it) <= charPos && ed.getSpanEnd(it) >= end }) {
            st.under = true
        }
        if (ed.getSpans(charPos, end, StrikethroughSpan::class.java).any { ed.getSpanStart(it) <= charPos && ed.getSpanEnd(it) >= end }) {
            st.strike = true
        }

        val al = alignAt(ed, charPos, charPos)
        if (al != Layout.Alignment.ALIGN_NORMAL) st.align = al

        val ls = lineSpacingAt(ed, charPos, charPos, defaultLineSpacing)
        if (kotlin.math.abs(ls - defaultLineSpacing) >= 0.02f) st.lineSpacing = ls

        return st
    }

    /**
     * Applies a CursorStyle onto range [cs, ce) cleanly, overriding any span that may have bled from a preceding line.
     * Returns true if layout reflow is recommended (heading / align / lineSpacing changed).
     */
    fun applyCursorStyle(
        ed: Editable,
        cs: Int,
        ce: Int,
        style: CursorStyle,
        baseSizeSp: Int,
        baseFontName: String?,
        defaultLineSpacing: Float,
        fontResolver: (String?) -> Typeface?
    ): Boolean {
        if (ce <= cs) return false
        var needReflow = false
        style.heading?.let { hLvl ->
            setHeading(ed, cs, ce, hLvl)
            needReflow = true
        }
        style.align?.let { al ->
            setAlign(ed, cs, ce, al)
            needReflow = true
        }
        style.lineSpacing?.let { ls ->
            setLineSpacing(ed, cs, ce, if (kotlin.math.abs(ls - defaultLineSpacing) < 0.02f) null else ls, defaultLineSpacing)
            needReflow = true
        }
        style.size?.let { sz ->
            if (style.heading == null || style.heading == 0) {
                if (sz == baseSizeSp) clearSize(ed, cs, ce) else setSize(ed, cs, ce, sz)
            }
        }
        if (style.fontSet) {
            if (style.fontName == baseFontName) {
                clearFont(ed, cs, ce)
            } else {
                val tf = if (style.fontName != null) fontResolver(style.fontName) else Typeface.DEFAULT
                setFont(ed, cs, ce, style.fontName, tf)
            }
        }
        style.color?.let { setColor(ed, cs, ce, it) }
        style.bold?.let { setStyleState(ed, cs, ce, "b", it) }
        style.italic?.let { setStyleState(ed, cs, ce, "i", it) }
        style.under?.let { setStyleState(ed, cs, ce, "u", it) }
        style.strike?.let { setStyleState(ed, cs, ce, "x", it) }
        return needReflow
    }

    fun setFont(ed: Editable, s: Int, e: Int, fontName: String?, tf: Typeface?) {
        removeIn(ed, CustomFontSpan::class.java, s, e) { true }
        ed.setSpan(CustomFontSpan(fontName, tf), s, e, FLAG)
    }

    fun clearFont(ed: Editable, s: Int, e: Int) {
        removeIn(ed, CustomFontSpan::class.java, s, e) { true }
    }

    fun fontAt(ed: Editable, s: Int, e: Int, defFont: String?): String? {
        if (s == e) {
            var found: String? = null
            var hit = false
            for (o in ed.getSpans(maxOf(0, s - 1), s, CustomFontSpan::class.java)) {
                if (ed.getSpanStart(o) < s && ed.getSpanEnd(o) >= s) { found = o.fontName; hit = true }
            }
            if (!hit && (s == 0 || (s > 0 && s <= ed.length && ed[s - 1] == '\n')) && s < ed.length && ed[s] != '\n') {
                for (o in ed.getSpans(s, s + 1, CustomFontSpan::class.java)) {
                    if (ed.getSpanStart(o) <= s && ed.getSpanEnd(o) > s) { found = o.fontName; hit = true }
                }
            }
            return if (hit) found else defFont
        }
        val overlapping = ed.getSpans(s, e, CustomFontSpan::class.java)
            .filter { ed.getSpanStart(it) < e && ed.getSpanEnd(it) > s }
        if (overlapping.isEmpty()) return defFont
        for (o in overlapping.reversed()) {
            if (ed.getSpanStart(o) <= s && ed.getSpanEnd(o) >= e) return o.fontName
        }
        return overlapping.last().fontName
    }

    // ---------- Headings (Notion-style H1..H4) ----------
    private fun paragraphRange(t: String, s: Int, e: Int, includeTrailingNewline: Boolean): Pair<Int, Int> {
        val cs = s.coerceIn(0, t.length)
        val ce = e.coerceIn(cs, t.length)
        val pStart = t.lastIndexOf('\n', cs - 1) + 1
        val endRef = if (ce > cs) ce - 1 else ce
        val nl = t.indexOf('\n', endRef)
        val pEnd = if (nl < 0) t.length else if (includeTrailingNewline) nl + 1 else nl
        return pStart to pEnd
    }

    fun headingAt(ed: Editable, s: Int, e: Int): Int {
        val (pStart, pEnd) = paragraphRange(ed.toString(), s, e, false)
        if (pEnd <= pStart) return 0
        val spans = ed.getSpans(pStart, pEnd, HeadingSpan::class.java)
            .filter { ed.getSpanStart(it) < pEnd && ed.getSpanEnd(it) > pStart }
        return spans.lastOrNull()?.level ?: 0
    }

    fun setHeading(ed: Editable, s: Int, e: Int, level: Int) {
        val (pStart, pEnd) = paragraphRange(ed.toString(), s, e, false)
        if (pEnd <= pStart) return
        removeIn(ed, HeadingSpan::class.java, pStart, pEnd) { true }
        if (level in 1..4) {
            removeIn(ed, AbsoluteSizeSpan::class.java, pStart, pEnd) { true }
            ed.setSpan(HeadingSpan(level), pStart, pEnd, FLAG)
        }
    }

    // ---------- Per-line / Per-paragraph Line Spacing ----------
    fun lineSpacingAt(ed: Editable, s: Int, e: Int, defMult: Float): Float {
        val (pStart, pEnd) = paragraphRange(ed.toString(), s, e, true)
        if (pEnd <= pStart) return defMult
        val spans = ed.getSpans(pStart, pEnd, LineSpacingParagraphSpan::class.java)
            .filter { ed.getSpanStart(it) < pEnd && ed.getSpanEnd(it) > pStart }
        return spans.lastOrNull()?.mult ?: defMult
    }

    fun setLineSpacing(ed: Editable, s: Int, e: Int, mult: Float?, baseMult: Float) {
        val t = ed.toString()
        val (pStart, pEnd) = paragraphRange(t, s, e, true)
        if (pEnd <= pStart) return
        removeIn(ed, LineSpacingParagraphSpan::class.java, pStart, pEnd) { true }
        if (mult != null) {
            val clamped = mult.coerceIn(0.85f, 2.5f)
            // Apply per-paragraph so every selected line/paragraph gets exact LineHeightSpan boundaries
            var cur = pStart
            while (cur < pEnd) {
                val nl = t.indexOf('\n', cur)
                val segEnd = if (nl < 0 || nl + 1 > pEnd) pEnd else nl + 1
                if (segEnd > cur) {
                    ed.setSpan(LineSpacingParagraphSpan(clamped, baseMult), cur, segEnd, PARA_FLAG)
                }
                cur = segEnd
            }
        }
    }

    fun clearLineSpacing(ed: Editable, s: Int, e: Int) {
        removeIn(ed, LineSpacingParagraphSpan::class.java, s, e) { true }
    }

    // ---------- Text Size ----------
    fun sizeAt(ed: Editable, s: Int, e: Int, def: Int): Int {
        if (s == e) {
            var found = -1
            for (o in ed.getSpans(maxOf(0, s - 1), s, AbsoluteSizeSpan::class.java)) {
                if (ed.getSpanStart(o) < s && ed.getSpanEnd(o) >= s) found = o.size
            }
            if (found < 0 && (s == 0 || (s > 0 && s <= ed.length && ed[s - 1] == '\n')) && s < ed.length && ed[s] != '\n') {
                for (o in ed.getSpans(s, s + 1, AbsoluteSizeSpan::class.java)) {
                    if (ed.getSpanStart(o) <= s && ed.getSpanEnd(o) > s) found = o.size
                }
            }
            return if (found > 0) found else def
        }
        val overlapping = ed.getSpans(s, e, AbsoluteSizeSpan::class.java)
            .filter { ed.getSpanStart(it) < e && ed.getSpanEnd(it) > s }
        if (overlapping.isEmpty()) return def
        for (o in overlapping.reversed()) {
            if (ed.getSpanStart(o) <= s && ed.getSpanEnd(o) >= e) return o.size
        }
        val sorted = overlapping.sortedBy { ed.getSpanStart(it) }
        var pos = s
        var expected: Int? = null
        for (o in sorted) {
            val st = maxOf(s, ed.getSpanStart(o))
            val en = minOf(e, ed.getSpanEnd(o))
            if (st > pos) {
                if (expected == null) expected = def else if (expected != def) return -1
            }
            if (en > pos) {
                if (expected == null) expected = o.size else if (expected != o.size) return -1
                pos = en
            }
        }
        if (pos < e) {
            if (expected == null) expected = def else if (expected != def) return -1
        }
        return expected ?: def
    }

    fun setSize(ed: Editable, s: Int, e: Int, size: Int) {
        removeIn(ed, AbsoluteSizeSpan::class.java, s, e) { true }
        ed.setSpan(AbsoluteSizeSpan(size, true), s, e, FLAG)
    }

    fun clearSize(ed: Editable, s: Int, e: Int) {
        removeIn(ed, AbsoluteSizeSpan::class.java, s, e) { true }
    }

    fun hasSizeSpans(ed: Editable): Boolean =
        ed.getSpans(0, ed.length, AbsoluteSizeSpan::class.java).isNotEmpty()

    /**
     * Locks all currently unspanned characters in `ed` to explicit `baseSizeSp` and locks any relative
     * `HeadingSpan` to `baseSizePx`, so changing `EditText.textSize` for a trailing empty line cursor
     * NEVER alters the rendered size of existing text or headings!
     */
    fun lockUnspannedTextAtBaseSize(ed: Editable, baseSizeSp: Int, baseSizePx: Float) {
        val len = ed.length
        if (len <= 0) return

        // 1. Lock any HeadingSpan whose baseTextSizePx isn't fixed yet
        for (hs in ed.getSpans(0, len, HeadingSpan::class.java)) {
            if (hs.baseTextSizePx <= 0f) {
                val st = ed.getSpanStart(hs)
                val en = ed.getSpanEnd(hs)
                val fl = ed.getSpanFlags(hs)
                if (st >= 0 && en > st) {
                    ed.removeSpan(hs)
                    ed.setSpan(HeadingSpan(hs.level, baseSizePx), st, en, fl)
                }
            }
        }

        // 2. Mark characters already covered by AbsoluteSizeSpan or HeadingSpan
        val covered = BooleanArray(len)
        for (sp in ed.getSpans(0, len, AbsoluteSizeSpan::class.java)) {
            val st = ed.getSpanStart(sp).coerceIn(0, len)
            val en = ed.getSpanEnd(sp).coerceIn(st, len)
            for (i in st until en) covered[i] = true
        }
        for (hs in ed.getSpans(0, len, HeadingSpan::class.java)) {
            val st = ed.getSpanStart(hs).coerceIn(0, len)
            val en = ed.getSpanEnd(hs).coerceIn(st, len)
            for (i in st until en) covered[i] = true
        }

        // 3. Stamp baseSizeSp on uncovered gaps (using SPAN_EXCLUSIVE_EXCLUSIVE on lone newlines)
        var i = 0
        while (i < len) {
            if (covered[i]) { i++; continue }
            val start = i
            while (i < len && !covered[i]) i++
            val end = i
            val fl = if (end == start + 1 && ed[start] == '\n') Spanned.SPAN_EXCLUSIVE_EXCLUSIVE else FLAG
            ed.setSpan(AbsoluteSizeSpan(baseSizeSp, true), start, end, fl)
        }
    }

    fun setEmptyNewlineSize(ed: Editable, nlPos: Int, sizeSp: Int) {
        if (nlPos !in 0 until ed.length || ed[nlPos] != '\n') return
        removeIn(ed, AbsoluteSizeSpan::class.java, nlPos, nlPos + 1) { true }
        ed.setSpan(AbsoluteSizeSpan(sizeSp, true), nlPos, nlPos + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    fun clearInlineSpan(ed: Editable, kind: String) {
        val len = ed.length
        if (len <= 0) return
        when (kind) {
            "z" -> removeIn(ed, AbsoluteSizeSpan::class.java, 0, len) { true }
            "f" -> removeIn(ed, CustomFontSpan::class.java, 0, len) { true }
            "c" -> removeIn(ed, ForegroundColorSpan::class.java, 0, len) { true }
            "b" -> removeIn(ed, StyleSpan::class.java, 0, len) { it.style == Typeface.BOLD }
            "i" -> removeIn(ed, StyleSpan::class.java, 0, len) { it.style == Typeface.ITALIC }
            "u" -> removeIn(ed, UnderlineSpan::class.java, 0, len) { true }
            "x" -> removeIn(ed, StrikethroughSpan::class.java, 0, len) { true }
            "a" -> removeIn(ed, AlignmentSpan.Standard::class.java, 0, len) { true }
            "all" -> {
                removeIn(ed, AbsoluteSizeSpan::class.java, 0, len) { true }
                removeIn(ed, CustomFontSpan::class.java, 0, len) { true }
                removeIn(ed, ForegroundColorSpan::class.java, 0, len) { true }
                removeIn(ed, StyleSpan::class.java, 0, len) { true }
                removeIn(ed, UnderlineSpan::class.java, 0, len) { true }
                removeIn(ed, StrikethroughSpan::class.java, 0, len) { true }
                removeIn(ed, AlignmentSpan.Standard::class.java, 0, len) { true }
            }
        }
    }

    // ---------- Alignment ----------
    fun alignAt(ed: Editable, s: Int, e: Int): Layout.Alignment {
        val t = ed.toString()
        val (pStart, pEnd) = paragraphRange(t, s, e, false)
        if (pEnd <= pStart) return Layout.Alignment.ALIGN_NORMAL
        val spans = ed.getSpans(pStart, pEnd, AlignmentSpan.Standard::class.java)
            .filter { ed.getSpanStart(it) < pEnd && ed.getSpanEnd(it) > pStart }
        return spans.lastOrNull()?.alignment ?: Layout.Alignment.ALIGN_NORMAL
    }

    /**
     * Applies alignment per paragraph on [pStart, lineEnd) (excluding '\n') with SPAN_INCLUSIVE_INCLUSIVE,
     * so typing at the start or end of the paragraph keeps its alignment without leaking to neighbors.
     * Returns true if applied to existing characters, or false if the target line is empty (caller stores on line CursorStyle).
     */
    fun setAlign(ed: Editable, s: Int, e: Int, a: Layout.Alignment): Boolean {
        val t = ed.toString()
        val (pStart, pEnd) = paragraphRange(t, s, e, false)
        if (pEnd <= pStart) return false
        removeIn(ed, AlignmentSpan.Standard::class.java, pStart, pEnd) { true }
        var cur = pStart
        var applied = false
        while (cur <= pEnd) {
            val nl = t.indexOf('\n', cur)
            val lineEnd = if (nl < 0 || nl > pEnd) pEnd else nl
            if (lineEnd > cur) {
                if (a != Layout.Alignment.ALIGN_NORMAL) {
                    ed.setSpan(AlignmentSpan.Standard(a), cur, lineEnd, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
                }
                applied = true
            }
            if (nl < 0 || nl >= pEnd) break
            cur = nl + 1
        }
        return applied
    }

    // ---------- Bullet, Numbered, and Checklist Lists ----------
    private fun lineStartsIn(t: String, s: Int, e: Int): List<Int> {
        val (pStart, pEnd) = paragraphRange(t, s, e, false)
        val starts = mutableListOf<Int>()
        var p = pStart
        while (true) {
            starts.add(p)
            val n = t.indexOf('\n', p)
            if (n < 0 || n >= pEnd) break
            p = n + 1
        }
        return starts
    }

    private val NUM_PREFIX_RE = Regex("^(\\d+)\\. ")

    /**
     * Returns active list type on the line at cursor `s`:
     * 0 = none, 1 = checklist (☐/☑), 2 = bullet (• ), 3 = numbered (1. )
     */
    fun listKindAt(ed: Editable, s: Int, e: Int): Int {
        val t = ed.toString()
        val (pStart, pEnd) = paragraphRange(t, s, e, false)
        val firstNl = t.indexOf('\n', pStart)
        val lineEnd = if (firstNl < 0 || firstNl > pEnd) pEnd else firstNl
        val line = t.substring(pStart, lineEnd)
        var lead = 0
        while (lead < line.length && (line[lead] == ' ' || line[lead] == '\t')) lead++
        val rest = line.substring(lead)
        return when {
            rest.startsWith(TASK_UNCHECKED) || rest.startsWith(TASK_CHECKED) -> 1
            rest.startsWith("• ") -> 2
            NUM_PREFIX_RE.containsMatchIn(rest) -> 3
            else -> 0
        }
    }

    /**
     * Renumbers consecutive numbered list lines with the same indentation immediately following `afterPos`.
     */
    fun renumberFollowingLines(ed: Editable, afterPos: Int, indentPrefix: String, prevNum: Int) {
        var cur = afterPos.coerceIn(0, ed.length)
        var expected = prevNum + 1
        while (cur <= ed.length) {
            val nl = ed.indexOf('\n', cur)
            if (nl < 0 || nl + 1 >= ed.length) break
            val lineStart = nl + 1
            val nextNl = ed.indexOf('\n', lineStart)
            val lineEnd = if (nextNl < 0) ed.length else nextNl
            val line = ed.subSequence(lineStart, lineEnd).toString()
            if (!line.startsWith(indentPrefix)) break
            val rest = line.substring(indentPrefix.length)
            val m = NUM_PREFIX_RE.find(rest) ?: break
            val oldDigits = m.groupValues[1]
            val newDigits = expected.toString()
            if (oldDigits != newDigits) {
                val dStart = lineStart + indentPrefix.length
                ed.replace(dStart, dStart + oldDigits.length, newDigits)
                cur = dStart + newDigits.length
            } else {
                cur = lineEnd
            }
            expected++
        }
    }

    /**
     * Toggles bullet (`• `) or numbered (`1. `, `2. `...) list on all lines in `[s, e]`.
     * Preserves indentation, continues numbering from the preceding numbered line if present,
     * and returns Pair(firstInsertedStart, firstInsertedEnd) when a marker was newly added on a single line.
     */
    fun toggleList(ed: Editable, s: Int, e: Int, numbered: Boolean): Pair<Int, Int>? {
        val t = ed.toString()
        val starts = lineStartsIn(t, s, e)

        fun leadLen(st: Int): Int {
            val end = t.indexOf('\n', st).let { if (it < 0) t.length else it }
            var l = 0
            while (st + l < end && (t[st + l] == ' ' || t[st + l] == '\t')) l++
            return l
        }

        fun markerLen(st: Int): Int {
            val end = t.indexOf('\n', st).let { if (it < 0) t.length else it }
            val rest = t.substring(st + leadLen(st), end)
            return if (numbered) (NUM_PREFIX_RE.find(rest)?.value?.length ?: 0) else (if (rest.startsWith("• ")) 2 else 0)
        }

        val all = starts.all { markerLen(it) > 0 }
        // If starting a numbered list right below an existing numbered line with same indent, continue its numbering!
        var baseNum = 1
        if (numbered && !all && starts.isNotEmpty() && starts[0] > 0) {
            val firstLead = t.substring(starts[0], starts[0] + leadLen(starts[0]))
            val prevNl = t.lastIndexOf('\n', starts[0] - 2)
            val prevLine = t.substring(prevNl + 1, starts[0] - 1)
            if (prevLine.startsWith(firstLead)) {
                val pm = NUM_PREFIX_RE.find(prevLine.substring(firstLead.length))
                if (pm != null) {
                    baseNum = (pm.groupValues[1].toIntOrNull() ?: 0) + 1
                }
            }
        }

        var firstInserted: Pair<Int, Int>? = null
        for (i in starts.indices.reversed()) {
            val st = starts[i]
            val ll = leadLen(st)
            val mPos = st + ll
            if (all) {
                ed.delete(mPos, (mPos + markerLen(st)).coerceAtMost(ed.length))
            } else {
                val end = t.indexOf('\n', st).let { if (it < 0) t.length else it }
                val rest = t.substring(mPos, end)
                val curOwnLen = markerLen(st)
                if (curOwnLen > 0) {
                    if (numbered) {
                        val want = (baseNum + i).toString() + ". "
                        val curTxt = rest.substring(0, curOwnLen)
                        if (curTxt != want) ed.replace(mPos, mPos + curOwnLen, want)
                    }
                    continue
                }
                val otherLen = when {
                    rest.startsWith(TASK_UNCHECKED) || rest.startsWith(TASK_CHECKED) -> 2
                    !numbered -> NUM_PREFIX_RE.find(rest)?.value?.length ?: 0
                    rest.startsWith("• ") -> 2
                    else -> 0
                }
                if (otherLen > 0) ed.delete(mPos, (mPos + otherLen).coerceAtMost(ed.length))
                val ins = if (numbered) (baseNum + i).toString() + ". " else "• "
                ed.insert(mPos, ins)
                if (i == 0) firstInserted = mPos to (mPos + ins.length)
            }
        }

        if (numbered && !all && starts.isNotEmpty()) {
            val lastSt = starts.last()
            val lastLead = t.substring(lastSt, lastSt + leadLen(lastSt))
            val curText = ed.toString()
            val lastLineEnd = curText.indexOf('\n', lastSt.coerceAtMost(curText.length)).let { if (it < 0) curText.length else it }
            renumberFollowingLines(ed, lastLineEnd, lastLead, baseNum + starts.size - 1)
        }
        return firstInserted
    }

    fun toggleChecklist(ed: Editable, s: Int, e: Int): Pair<Int, Int>? {
        val t = ed.toString()
        val starts = lineStartsIn(t, s, e)

        fun leadLen(st: Int): Int {
            val end = t.indexOf('\n', st).let { if (it < 0) t.length else it }
            var l = 0
            while (st + l < end && (t[st + l] == ' ' || t[st + l] == '\t')) l++
            return l
        }

        fun isTask(st: Int): Boolean {
            val end = t.indexOf('\n', st).let { if (it < 0) t.length else it }
            val rest = t.substring(st + leadLen(st), end)
            return rest.startsWith(TASK_UNCHECKED) || rest.startsWith(TASK_CHECKED)
        }

        val allTasks = starts.all { isTask(it) }
        var firstInserted: Pair<Int, Int>? = null
        for (i in starts.indices.reversed()) {
            val st = starts[i]
            val mPos = st + leadLen(st)
            if (allTasks) {
                ed.delete(mPos, (mPos + 2).coerceAtMost(ed.length))
            } else if (!isTask(st)) {
                val end = t.indexOf('\n', st).let { if (it < 0) t.length else it }
                val rest = t.substring(mPos, end)
                val otherLen = when {
                    rest.startsWith("• ") -> 2
                    else -> NUM_PREFIX_RE.find(rest)?.value?.length ?: 0
                }
                if (otherLen > 0) ed.delete(mPos, (mPos + otherLen).coerceAtMost(ed.length))
                ed.insert(mPos, TASK_UNCHECKED)
                if (i == 0) firstInserted = mPos to (mPos + TASK_UNCHECKED.length)
            }
        }
        return firstInserted
    }

    fun toggleTaskAtLineStart(ed: Editable, lineStart: Int): Boolean {
        if (lineStart < 0 || lineStart + 1 > ed.length) return false
        val ch = ed[lineStart]
        if (ch == '\u2610') {
            ed.replace(lineStart, lineStart + 1, "\u2611")
            return true
        } else if (ch == '\u2611') {
            ed.replace(lineStart, lineStart + 1, "\u2610")
            return true
        }
        return false
    }

    fun refreshTaskSpans(sp: Spannable, accentColor: Int, fgColor: Int) {
        val t = sp.toString()
        val len = t.length
        val hasBoxes = t.indexOf('\u2610') >= 0 || t.indexOf('\u2611') >= 0
        val oldBoxes = sp.getSpans(0, sp.length, TaskCheckboxSpan::class.java)
        val oldDone = sp.getSpans(0, sp.length, TaskDoneTextSpan::class.java)
        if (!hasBoxes && oldBoxes.isEmpty() && oldDone.isEmpty()) return
        for (old in oldBoxes) sp.removeSpan(old)
        for (old in oldDone) sp.removeSpan(old)
        if (len == 0 || !hasBoxes) return
        val muted = withAlpha(fgColor, 46)
        var pos = 0
        while (pos < len) {
            val nl = t.indexOf('\n', pos)
            val lineEnd = if (nl < 0) len else nl
            // Allow leading spaces before checkbox (when indented with Tab!)
            var lead = pos
            while (lead < lineEnd && (t[lead] == ' ' || t[lead] == '\t')) lead++
            if (lead + 1 < lineEnd && (t[lead] == '\u2610' || t[lead] == '\u2611') && t[lead + 1] == ' ') {
                val isChecked = t[lead] == '\u2611'
                sp.setSpan(TaskCheckboxSpan(isChecked, accentColor, fgColor), lead, lead + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (isChecked && lead + 2 < lineEnd) {
                    sp.setSpan(TaskDoneTextSpan(muted), lead + 2, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            if (nl < 0) break
            pos = nl + 1
        }
    }

    // ---------- TAB Indent / Outdent ----------
    fun indent(ed: Editable, s: Int, e: Int): Pair<Int, Int> {
        val t = ed.toString()
        val cs = s.coerceIn(0, t.length)
        val ce = e.coerceIn(cs, t.length)
        val lineStart = t.lastIndexOf('\n', cs - 1) + 1
        val onlySpacesBeforeCursor = t.substring(lineStart, cs).all { it == ' ' || it == '\t' }
        if (cs == ce && !onlySpacesBeforeCursor) {
            ed.insert(cs, TAB_INDENT)
            val np = cs + TAB_INDENT.length
            return np to np
        }
        val starts = lineStartsIn(t, cs, ce)
        for (i in starts.indices.reversed()) {
            ed.insert(starts[i], TAB_INDENT)
        }
        val newS = cs + TAB_INDENT.length
        val newE = ce + TAB_INDENT.length * starts.size
        return newS.coerceIn(0, ed.length) to newE.coerceIn(0, ed.length)
    }

    fun outdent(ed: Editable, s: Int, e: Int): Pair<Int, Int> {
        val t = ed.toString()
        val cs = s.coerceIn(0, t.length)
        val ce = e.coerceIn(cs, t.length)
        val starts = lineStartsIn(t, cs, ce)

        var anyLeadingRemoved = false
        var firstRemoved = 0
        var totalRemoved = 0

        for (i in starts.indices.reversed()) {
            val st = starts[i]
            val rem = when {
                st < ed.length && ed[st] == '\t' -> 1
                else -> {
                    var cnt = 0
                    while (cnt < 4 && st + cnt < ed.length && ed[st + cnt] == ' ') cnt++
                    cnt
                }
            }
            if (rem > 0) {
                ed.delete(st, st + rem)
                anyLeadingRemoved = true
                totalRemoved += rem
                if (i == 0) firstRemoved = rem
            }
        }
        if (anyLeadingRemoved) {
            val newS = (cs - firstRemoved).coerceAtLeast(starts.first()).coerceIn(0, ed.length)
            val newE = (ce - totalRemoved).coerceAtLeast(newS).coerceIn(0, ed.length)
            return newS to newE
        }
        // Fallback: if cursor has inline spaces immediately before it, delete up to 4 spaces!
        if (cs == ce && cs > 0) {
            var cnt = 0
            while (cnt < 4 && cs - 1 - cnt >= 0 && ed[cs - 1 - cnt] == ' ') cnt++
            if (cnt > 0) {
                ed.delete(cs - cnt, cs)
                val np = (cs - cnt).coerceIn(0, ed.length)
                return np to np
            }
        }
        return cs to ce
    }

    fun escapeHtml(s: String): String = buildString(s.length + 16) {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(c)
            }
        }
    }

    fun hexColor(c: Int): String = String.format("#%06X", c and 0xFFFFFF)

    fun toHtml(sp: Spanned, defaultLineSpacing: Float = 1.15f): String {
        if (sp.isEmpty()) return ""
        val raw = sp.toString()
        val len = raw.length
        val out = StringBuilder(len * 2)
        var pos = 0
        while (pos <= len) {
            val nl = raw.indexOf('\n', pos)
            val lineEnd = if (nl < 0) len else nl

            // Check paragraph-level heading and line spacing
            val hSpan = if (lineEnd > pos) sp.getSpans(pos, lineEnd, HeadingSpan::class.java).lastOrNull() else null
            val lsSpan = if (lineEnd > pos) sp.getSpans(pos, lineEnd, LineSpacingParagraphSpan::class.java).lastOrNull() else null
            val alignSpan = if (lineEnd > pos) sp.getSpans(pos, lineEnd, AlignmentSpan.Standard::class.java).lastOrNull() else null

            val pStyles = mutableListOf<String>()
            val lsVal = lsSpan?.mult ?: defaultLineSpacing
            pStyles.add(String.format(java.util.Locale.US, "line-height:%.2f", lsVal))
            if (alignSpan != null) {
                when (alignSpan.alignment) {
                    Layout.Alignment.ALIGN_CENTER -> pStyles.add("text-align:center")
                    Layout.Alignment.ALIGN_OPPOSITE -> pStyles.add("text-align:right")
                    else -> {}
                }
            }
            val tag = if (hSpan != null) "h${hSpan.level.coerceIn(1, 4)}" else "p"
            out.append("<").append(tag).append(" style=\"").append(pStyles.joinToString(";")).append("\">")

            var contentStart = pos
            var lead = pos
            while (lead < lineEnd && raw[lead] == ' ') lead++
            if (lead > pos) {
                repeat(lead - pos) { out.append("&nbsp;") }
                contentStart = lead
            }

            var checkedTask = false
            if (contentStart + 1 < lineEnd && (raw[contentStart] == '\u2610' || raw[contentStart] == '\u2611') && raw[contentStart + 1] == ' ') {
                checkedTask = raw[contentStart] == '\u2611'
                out.append(if (checkedTask) "<input type=\"checkbox\" checked disabled> " else "<input type=\"checkbox\" disabled> ")
                contentStart += 2
            }

            if (checkedTask) out.append("<span style=\"opacity:0.5;text-decoration:line-through\">")
            if (contentStart < lineEnd) {
                out.append(renderInlineHtml(sp, contentStart, lineEnd))
            } else {
                out.append("&nbsp;")
            }
            if (checkedTask) out.append("</span>")
            out.append("</").append(tag).append(">\n")

            if (nl < 0) break
            pos = nl + 1
        }
        return out.toString()
    }

    private fun renderInlineHtml(sp: Spanned, rangeStart: Int, rangeEnd: Int): String {
        val breaks = sortedSetOf(rangeStart, rangeEnd)
        val spans = sp.getSpans(rangeStart, rangeEnd, Any::class.java)
        for (o in spans) {
            if (o is StyleSpan || o is UnderlineSpan || o is StrikethroughSpan ||
                o is ForegroundColorSpan || o is AbsoluteSizeSpan || o is CustomFontSpan
            ) {
                val s = sp.getSpanStart(o).coerceIn(rangeStart, rangeEnd)
                val e = sp.getSpanEnd(o).coerceIn(rangeStart, rangeEnd)
                if (e > s) {
                    breaks.add(s)
                    breaks.add(e)
                }
            }
        }
        val pts = breaks.toList()
        val sb = StringBuilder((rangeEnd - rangeStart) * 2)
        for (i in 0 until pts.size - 1) {
            val s = pts[i]
            val e = pts[i + 1]
            if (e <= s) continue
            val chunk = escapeHtml(sp.subSequence(s, e).toString())
            var bold = false
            var italic = false
            var under = false
            var strike = false
            var color: Int? = null
            var size: Int? = null
            for (o in spans) {
                val os = sp.getSpanStart(o)
                val oe = sp.getSpanEnd(o)
                if (os <= s && oe >= e) {
                    when (o) {
                        is StyleSpan -> if (o.style == Typeface.ITALIC) italic = true else bold = true
                        is UnderlineSpan -> under = true
                        is StrikethroughSpan -> strike = true
                        is ForegroundColorSpan -> color = o.foregroundColor
                        is AbsoluteSizeSpan -> size = o.size
                    }
                }
            }
            val styles = mutableListOf<String>()
            if (bold) styles.add("font-weight:bold")
            if (italic) styles.add("font-style:italic")
            if (under && strike) styles.add("text-decoration:underline line-through")
            else if (under) styles.add("text-decoration:underline")
            else if (strike) styles.add("text-decoration:line-through")
            if (color != null) styles.add("color:${hexColor(color)}")
            if (size != null) styles.add("font-size:${size}px")
            if (styles.isEmpty()) {
                sb.append(chunk)
            } else {
                sb.append("<span style=\"").append(styles.joinToString(";")).append("\">")
                sb.append(chunk).append("</span>")
            }
        }
        return sb.toString()
    }

    fun toMarkdown(sp: Spanned): String {
        if (sp.isEmpty()) return ""
        val raw = sp.toString()
        val len = raw.length
        val out = StringBuilder(len + 64)
        var pos = 0
        while (pos <= len) {
            val nl = raw.indexOf('\n', pos)
            val lineEnd = if (nl < 0) len else nl

            val hSpan = if (lineEnd > pos) sp.getSpans(pos, lineEnd, HeadingSpan::class.java).lastOrNull() else null
            if (hSpan != null) {
                out.append("#".repeat(hSpan.level.coerceIn(1, 4))).append(' ')
            }

            var contentStart = pos
            var lead = pos
            while (lead < lineEnd && (raw[lead] == ' ' || raw[lead] == '\t')) lead++
            if (lead > pos) {
                out.append(raw.substring(pos, lead))
                contentStart = lead
            }
            if (contentStart + 1 < lineEnd && (raw[contentStart] == '\u2610' || raw[contentStart] == '\u2611') && raw[contentStart + 1] == ' ') {
                out.append(if (raw[contentStart] == '\u2611') "- [x] " else "- [ ] ")
                contentStart += 2
            }

            if (contentStart < lineEnd) {
                out.append(renderInlineMd(sp, contentStart, lineEnd))
            }
            if (nl < 0) break
            out.append('\n')
            pos = nl + 1
        }
        return out.toString()
    }

    private fun renderInlineMd(sp: Spanned, rangeStart: Int, rangeEnd: Int): String {
        val breaks = sortedSetOf(rangeStart, rangeEnd)
        val spans = sp.getSpans(rangeStart, rangeEnd, Any::class.java)
        for (o in spans) {
            if (o is StyleSpan || o is StrikethroughSpan) {
                val s = sp.getSpanStart(o).coerceIn(rangeStart, rangeEnd)
                val e = sp.getSpanEnd(o).coerceIn(rangeStart, rangeEnd)
                if (e > s) {
                    breaks.add(s)
                    breaks.add(e)
                }
            }
        }
        val pts = breaks.toList()
        val sb = StringBuilder(rangeEnd - rangeStart + 16)
        for (i in 0 until pts.size - 1) {
            val s = pts[i]
            val e = pts[i + 1]
            if (e <= s) continue
            val chunk = sp.subSequence(s, e).toString()
            if (chunk.isBlank()) {
                sb.append(chunk)
                continue
            }
            var bold = false
            var italic = false
            var strike = false
            for (o in spans) {
                if (sp.getSpanStart(o) <= s && sp.getSpanEnd(o) >= e) {
                    when (o) {
                        is StyleSpan -> if (o.style == Typeface.ITALIC) italic = true else bold = true
                        is StrikethroughSpan -> strike = true
                    }
                }
            }
            if (strike) sb.append("~~")
            if (bold) sb.append("**")
            if (italic) sb.append("*")
            sb.append(chunk)
            if (italic) sb.append("*")
            if (bold) sb.append("**")
            if (strike) sb.append("~~")
        }
        return sb.toString()
    }
}
