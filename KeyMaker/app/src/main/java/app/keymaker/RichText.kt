package app.keymaker

import android.graphics.Typeface
import android.text.Editable
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.AlignmentSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import org.json.JSONArray
import org.json.JSONObject

object RichText {
    private const val FLAG = Spanned.SPAN_EXCLUSIVE_INCLUSIVE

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

    fun fromJson(text: String, json: String): SpannableStringBuilder {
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
                    "a" -> AlignmentSpan.Standard(
                        when (j.getInt("v")) {
                            1 -> Layout.Alignment.ALIGN_CENTER
                            2 -> Layout.Alignment.ALIGN_OPPOSITE
                            else -> Layout.Alignment.ALIGN_NORMAL
                        }
                    )
                    else -> null
                }
                if (span != null) sb.setSpan(span, s, e, FLAG)
            }
        } catch (e: Exception) {
        }
        return sb
    }

    private fun cp(o: Any): Any? = when (o) {
        is StyleSpan -> StyleSpan(o.style)
        is UnderlineSpan -> UnderlineSpan()
        is StrikethroughSpan -> StrikethroughSpan()
        is ForegroundColorSpan -> ForegroundColorSpan(o.foregroundColor)
        is AbsoluteSizeSpan -> AbsoluteSizeSpan(o.size, o.dip)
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
            if (st < s) cp(o)?.let { ed.setSpan(it, st, s, FLAG) }
            if (en > e) cp(o)?.let { ed.setSpan(it, e, en, FLAG) }
        }
    }

    private fun <T : Any> covers(ed: Editable, cls: Class<T>, s: Int, e: Int, pred: (T) -> Boolean): Boolean =
        ed.getSpans(s, e, cls).any { pred(it) && ed.getSpanStart(it) <= s && ed.getSpanEnd(it) >= e }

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

    fun setColor(ed: Editable, s: Int, e: Int, color: Int) {
        removeIn(ed, ForegroundColorSpan::class.java, s, e) { true }
        ed.setSpan(ForegroundColorSpan(color), s, e, FLAG)
    }

    fun sizeAt(ed: Editable, s: Int, e: Int, def: Int): Int {
        if (s == e) {
            var found = def
            for (o in ed.getSpans(maxOf(0, s - 1), s, AbsoluteSizeSpan::class.java)) {
                if (ed.getSpanStart(o) < s && ed.getSpanEnd(o) >= s) found = o.size
            }
            return found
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

    fun setAlign(ed: Editable, s: Int, e: Int, a: Layout.Alignment) {
        val t = ed.toString()
        val pStart = t.lastIndexOf('\n', s - 1) + 1
        val endRef = if (e > s) e - 1 else e
        val nl = t.indexOf('\n', endRef)
        val pEnd = if (nl < 0) t.length else nl + 1
        if (pEnd <= pStart) {
            return
        }
        removeIn(ed, AlignmentSpan.Standard::class.java, pStart, pEnd) { true }
        ed.setSpan(AlignmentSpan.Standard(a), pStart, pEnd, FLAG)
    }

    fun toggleList(ed: Editable, s: Int, e: Int, numbered: Boolean) {
        val t = ed.toString()
        val pStart = t.lastIndexOf('\n', s - 1) + 1
        val endRef = if (e > s) e - 1 else e
        val nl = t.indexOf('\n', endRef)
        val pEnd = if (nl < 0) t.length else nl
        val starts = mutableListOf<Int>()
        var p = pStart
        while (true) {
            starts.add(p)
            val n = t.indexOf('\n', p)
            if (n < 0 || n >= pEnd) break
            p = n + 1
        }
        val numRe = Regex("^\\d+\\. ")
        fun markerLen(st: Int): Int {
            val end = t.indexOf('\n', st).let { if (it < 0) t.length else it }
            val line = t.substring(st, end)
            return if (numbered) (numRe.find(line)?.value?.length ?: 0) else (if (line.startsWith("• ")) 2 else 0)
        }
        val all = starts.all { markerLen(it) > 0 }
        for (i in starts.indices.reversed()) {
            val st = starts[i]
            if (all) {
                ed.delete(st, st + markerLen(st))
            } else if (markerLen(st) == 0) {
                ed.insert(st, if (numbered) (i + 1).toString() + ". " else "• ")
            }
        }
    }
}
