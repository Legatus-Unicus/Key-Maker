package app.keymaker

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

sealed class NoteBlock(val id: String)

class TextBlock(
    id: String = UUID.randomUUID().toString(),
    var text: String = "",
    var spans: String = "[]",
    var lineStyles: String = ""
) : NoteBlock(id)

class TableMerge(
    var r: Int,
    var c: Int,
    var rowSpan: Int = 1,
    var colSpan: Int = 1
) {
    fun contains(row: Int, col: Int): Boolean =
        row >= r && row < r + rowSpan && col >= c && col < c + colSpan

    fun isAnchor(row: Int, col: Int): Boolean = row == r && col == c
}

class TableCellStyle(
    var fontSet: Boolean = false,
    var fontName: String? = null, // null = explicit system font when fontSet == true
    var sizeSp: Int = 0,          // 0 = inherit table default, else 8..72
    var fgColor: Int = 0,         // 0 = inherit note.fg
    var bgColor: Int = 0,         // 0 = inherit header/stripe/transparent
    var bold: Int = -1,           // -1 = inherit (header bold / normal), 0 = off, 1 = on
    var italic: Int = -1,         // -1 = inherit, 0 = off, 1 = on
    var underline: Int = -1,      // -1 = inherit, 0 = off, 1 = on
    var strike: Int = -1,         // -1 = inherit, 0 = off, 1 = on
    var align: Int = -1           // -1 = inherit table.align, 0 = left, 1 = center, 2 = right
) {
    fun copy(): TableCellStyle = TableCellStyle(
        fontSet = fontSet,
        fontName = fontName,
        sizeSp = sizeSp,
        fgColor = fgColor,
        bgColor = bgColor,
        bold = bold,
        italic = italic,
        underline = underline,
        strike = strike,
        align = align
    )

    fun isEmpty(): Boolean =
        !fontSet && sizeSp <= 0 && fgColor == 0 && bgColor == 0 &&
            bold == -1 && italic == -1 && underline == -1 && strike == -1 && align == -1

    fun toJsonObj(): JSONObject {
        val o = JSONObject()
        if (fontSet) o.put("f", fontName ?: "")
        if (sizeSp > 0) o.put("z", sizeSp)
        if (fgColor != 0) o.put("c", fgColor)
        if (bgColor != 0) o.put("bg", bgColor)
        if (bold != -1) o.put("b", bold)
        if (italic != -1) o.put("i", italic)
        if (underline != -1) o.put("u", underline)
        if (strike != -1) o.put("x", strike)
        if (align != -1) o.put("a", align)
        return o
    }

    companion object {
        fun fromJsonObj(o: JSONObject?): TableCellStyle? {
            if (o == null || o.length() == 0) return null
            val st = TableCellStyle(
                fontSet = o.has("f"),
                fontName = if (o.has("f")) o.optString("f", "").ifEmpty { null } else null,
                sizeSp = if (o.has("z")) o.optInt("z", 0).coerceIn(8, 72) else 0,
                fgColor = o.optInt("c", 0),
                bgColor = o.optInt("bg", 0),
                bold = o.optInt("b", -1).coerceIn(-1, 1),
                italic = o.optInt("i", -1).coerceIn(-1, 1),
                underline = o.optInt("u", -1).coerceIn(-1, 1),
                strike = o.optInt("x", -1).coerceIn(-1, 1),
                align = o.optInt("a", -1).coerceIn(-1, 2)
            )
            return if (st.isEmpty()) null else st
        }
    }
}

class TableBlock(
    id: String = UUID.randomUUID().toString(),
    var rows: MutableList<MutableList<String>> = mutableListOf(
        mutableListOf("", "", ""),
        mutableListOf("", "", ""),
        mutableListOf("", "", "")
    ),
    var cellSpans: MutableList<MutableList<String>> = mutableListOf(),
    var cellStyles: MutableList<MutableList<TableCellStyle?>> = mutableListOf(),
    var hasHeader: Boolean = true,
    var borderStyle: Int = 0,          // 0 = сетка, 1 = линии, 2 = жирная сетка, 3 = без границ
    var borderColor: Int = 0,          // 0 = авто
    var headerBg: Int = 0,             // 0 = авто
    var striped: Boolean = true,
    var rounded: Boolean = true,
    var align: Int = 0,                // 0 = влево, 1 = по центру, 2 = вправо
    var cellPaddingDp: Int = 8,
    var tableWidthPercent: Int = 100,  // 30..100
    var tableAlign: Int = 1,           // 0 = слева, 1 = по центру, 2 = справа
    var fontSizeSp: Float = 0f,        // 0 = авто (85% от размера заметки), иначе 8..48
    var colWeights: MutableList<Float> = mutableListOf(),
    var rowHeightsDp: MutableList<Int> = mutableListOf(), // 0 = авто, иначе 28..320 dp
    var merges: MutableList<TableMerge> = mutableListOf()
) : NoteBlock(id) {
    fun colCount(): Int = rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1

    fun effectiveFontSize(noteSize: Float): Float =
        if (fontSizeSp > 0f) fontSizeSp.coerceIn(8f, 48f) else (noteSize * 0.85f).coerceIn(11f, 30f)

    fun effectiveCellFontSize(r: Int, c: Int, noteSize: Float): Float {
        val sz = styleAt(r, c)?.sizeSp ?: 0
        return if (sz > 0) sz.toFloat().coerceIn(8f, 72f) else effectiveFontSize(noteSize)
    }

    fun styleAt(r: Int, c: Int): TableCellStyle? {
        if (r in cellStyles.indices && c in cellStyles[r].indices) return cellStyles[r][c]
        return null
    }

    fun getOrCreateCellStyle(r: Int, c: Int): TableCellStyle {
        normalize()
        val cur = cellStyles[r][c]
        if (cur != null) return cur
        val created = TableCellStyle()
        cellStyles[r][c] = created
        return created
    }

    fun clearCellStyle(r: Int, c: Int) {
        if (r in cellStyles.indices && c in cellStyles[r].indices) {
            cellStyles[r][c] = null
        }
    }

    fun styledCellCount(): Int {
        var cnt = 0
        for (r in cellStyles.indices) {
            for (c in cellStyles[r].indices) {
                if (!isHiddenByMerge(r, c)) {
                    val st = cellStyles[r][c]
                    if (st != null && !st.isEmpty()) cnt++
                }
            }
        }
        return cnt
    }

    fun spansAt(r: Int, c: Int): String {
        if (r in cellSpans.indices && c in cellSpans[r].indices) {
            return cellSpans[r][c].ifEmpty { "[]" }
        }
        return "[]"
    }

    fun setCell(r: Int, c: Int, text: String, spansJson: String) {
        normalize()
        if (r in rows.indices && c in rows[r].indices) {
            rows[r][c] = text
            cellSpans[r][c] = spansJson.ifEmpty { "[]" }
        }
    }

    fun normalize() {
        if (rows.isEmpty()) rows.add(mutableListOf("", ""))
        val cols = colCount()
        for (r in rows) {
            while (r.size < cols) r.add("")
        }

        while (cellSpans.size < rows.size) cellSpans.add(MutableList(cols) { "[]" })
        while (cellSpans.size > rows.size) cellSpans.removeAt(cellSpans.size - 1)
        for (sr in cellSpans) {
            while (sr.size < cols) sr.add("[]")
            while (sr.size > cols) sr.removeAt(sr.size - 1)
        }

        while (cellStyles.size < rows.size) cellStyles.add(MutableList(cols) { null })
        while (cellStyles.size > rows.size) cellStyles.removeAt(cellStyles.size - 1)
        for (sr in cellStyles) {
            while (sr.size < cols) sr.add(null)
            while (sr.size > cols) sr.removeAt(sr.size - 1)
            for (ci in sr.indices) {
                if (sr[ci]?.isEmpty() == true) sr[ci] = null
            }
        }

        tableWidthPercent = tableWidthPercent.coerceIn(30, 100)
        tableAlign = tableAlign.coerceIn(0, 2)
        if (fontSizeSp > 0f) fontSizeSp = fontSizeSp.coerceIn(8f, 48f)

        while (colWeights.size < cols) colWeights.add(1f)
        while (colWeights.size > cols) colWeights.removeAt(colWeights.size - 1)
        for (i in colWeights.indices) colWeights[i] = colWeights[i].coerceIn(0.25f, 6.0f)

        while (rowHeightsDp.size < rows.size) rowHeightsDp.add(0)
        while (rowHeightsDp.size > rows.size) rowHeightsDp.removeAt(rowHeightsDp.size - 1)
        for (i in rowHeightsDp.indices) {
            val h = rowHeightsDp[i]
            rowHeightsDp[i] = if (h <= 0) 0 else h.coerceIn(28, 320)
        }

        val clean = mutableListOf<TableMerge>()
        val used = Array(rows.size) { BooleanArray(cols) }
        for (m in merges) {
            if (m.r !in rows.indices || m.c !in 0 until cols) continue
            val rs = m.rowSpan.coerceIn(1, rows.size - m.r)
            val cs = m.colSpan.coerceIn(1, cols - m.c)
            if (rs <= 1 && cs <= 1) continue
            var conflict = false
            for (rr in m.r until m.r + rs) {
                for (cc in m.c until m.c + cs) {
                    if (used[rr][cc]) { conflict = true; break }
                }
                if (conflict) break
            }
            if (conflict) continue
            for (rr in m.r until m.r + rs) {
                for (cc in m.c until m.c + cs) used[rr][cc] = true
            }
            clean.add(TableMerge(m.r, m.c, rs, cs))
        }
        merges.clear()
        merges.addAll(clean)
    }

    fun mergeAt(r: Int, c: Int): TableMerge? = merges.firstOrNull { it.r == r && it.c == c }

    fun coveredBy(r: Int, c: Int): TableMerge? = merges.firstOrNull { it.contains(r, c) }

    fun isHiddenByMerge(r: Int, c: Int): Boolean {
        val m = coveredBy(r, c) ?: return false
        return !m.isAnchor(r, c)
    }

    fun mergeRange(r1: Int, c1: Int, r2: Int, c2: Int): Boolean {
        normalize()
        val cols = colCount()
        var minR = minOf(r1, r2).coerceIn(0, rows.lastIndex)
        var maxR = maxOf(r1, r2).coerceIn(0, rows.lastIndex)
        var minC = minOf(c1, c2).coerceIn(0, cols - 1)
        var maxC = maxOf(c1, c2).coerceIn(0, cols - 1)

        var changed = true
        while (changed) {
            changed = false
            for (m in merges) {
                val mEndR = m.r + m.rowSpan - 1
                val mEndC = m.c + m.colSpan - 1
                val overlaps = !(mEndR < minR || m.r > maxR || mEndC < minC || m.c > maxC)
                if (overlaps) {
                    if (m.r < minR) { minR = m.r; changed = true }
                    if (mEndR > maxR) { maxR = mEndR; changed = true }
                    if (m.c < minC) { minC = m.c; changed = true }
                    if (mEndC > maxC) { maxC = mEndC; changed = true }
                }
            }
        }

        val rs = maxR - minR + 1
        val cs = maxC - minC + 1
        if (rs <= 1 && cs <= 1) return false

        // Merge text AND rich-text spans from all cells in range into anchor cell
        val combinedText = StringBuilder()
        val combinedSpans = JSONArray()
        for (rr in minR..maxR) {
            for (cc in minC..maxC) {
                val rawTxt = rows[rr][cc]
                val rawSp = cellSpans[rr][cc]
                if (rawTxt.isNotEmpty()) {
                    if (combinedText.isNotEmpty()) combinedText.append(' ')
                    val offset = combinedText.length
                    combinedText.append(rawTxt)
                    try {
                        val arr = JSONArray(rawSp)
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            val copy = JSONObject(o.toString())
                            copy.put("s", o.getInt("s") + offset)
                            copy.put("e", o.getInt("e") + offset)
                            combinedSpans.put(copy)
                        }
                    } catch (_: Exception) {
                    }
                }
                if (rr != minR || cc != minC) {
                    rows[rr][cc] = ""
                    cellSpans[rr][cc] = "[]"
                }
            }
        }
        rows[minR][minC] = combinedText.toString()
        cellSpans[minR][minC] = combinedSpans.toString()

        merges.removeAll { m ->
            val mEndR = m.r + m.rowSpan - 1
            val mEndC = m.c + m.colSpan - 1
            !(mEndR < minR || m.r > maxR || mEndC < minC || m.c > maxC)
        }
        merges.add(TableMerge(minR, minC, rs, cs))
        normalize()
        return true
    }

    fun unmergeAt(r: Int, c: Int): Boolean {
        val m = coveredBy(r, c) ?: return false
        merges.remove(m)
        return true
    }

    fun addRow(atTop: Boolean) {
        normalize()
        val cols = colCount()
        val blank = MutableList(cols) { "" }
        val blankSp = MutableList(cols) { "[]" }
        val blankSt = MutableList<TableCellStyle?>(cols) { null }
        if (atTop) {
            rows.add(0, blank)
            cellSpans.add(0, blankSp)
            cellStyles.add(0, blankSt)
            rowHeightsDp.add(0, 0)
            for (m in merges) m.r += 1
        } else {
            rows.add(blank)
            cellSpans.add(blankSp)
            cellStyles.add(blankSt)
            rowHeightsDp.add(0)
        }
        normalize()
    }

    fun removeRow(fromTop: Boolean): Boolean {
        normalize()
        if (rows.size <= 1) return false
        if (fromTop) {
            rows.removeAt(0)
            cellSpans.removeAt(0)
            cellStyles.removeAt(0)
            rowHeightsDp.removeAt(0)
            val updated = mutableListOf<TableMerge>()
            for (m in merges) {
                if (m.r == 0) {
                    if (m.rowSpan > 1) updated.add(TableMerge(0, m.c, m.rowSpan - 1, m.colSpan))
                } else {
                    updated.add(TableMerge(m.r - 1, m.c, m.rowSpan, m.colSpan))
                }
            }
            merges.clear()
            merges.addAll(updated)
        } else {
            val last = rows.lastIndex
            rows.removeAt(last)
            cellSpans.removeAt(last)
            cellStyles.removeAt(last)
            rowHeightsDp.removeAt(last)
            val updated = mutableListOf<TableMerge>()
            for (m in merges) {
                if (m.r < last) {
                    val newRs = minOf(m.rowSpan, last - m.r)
                    updated.add(TableMerge(m.r, m.c, newRs, m.colSpan))
                }
            }
            merges.clear()
            merges.addAll(updated)
        }
        normalize()
        return true
    }

    fun addCol(atLeft: Boolean) {
        normalize()
        if (atLeft) {
            for (r in rows) r.add(0, "")
            for (sr in cellSpans) sr.add(0, "[]")
            for (stR in cellStyles) stR.add(0, null)
            colWeights.add(0, 1f)
            for (m in merges) m.c += 1
        } else {
            for (r in rows) r.add("")
            for (sr in cellSpans) sr.add("[]")
            for (stR in cellStyles) stR.add(null)
            colWeights.add(1f)
        }
        normalize()
    }

    fun removeCol(fromLeft: Boolean): Boolean {
        normalize()
        val cols = colCount()
        if (cols <= 1) return false
        if (fromLeft) {
            for (r in rows) if (r.size > 1) r.removeAt(0)
            for (sr in cellSpans) if (sr.size > 1) sr.removeAt(0)
            for (stR in cellStyles) if (stR.size > 1) stR.removeAt(0)
            colWeights.removeAt(0)
            val updated = mutableListOf<TableMerge>()
            for (m in merges) {
                if (m.c == 0) {
                    if (m.colSpan > 1) updated.add(TableMerge(m.r, 0, m.rowSpan, m.colSpan - 1))
                } else {
                    updated.add(TableMerge(m.r, m.c - 1, m.rowSpan, m.colSpan))
                }
            }
            merges.clear()
            merges.addAll(updated)
        } else {
            val last = cols - 1
            for (r in rows) if (r.size > 1) r.removeAt(r.lastIndex)
            for (sr in cellSpans) if (sr.size > 1) sr.removeAt(sr.lastIndex)
            for (stR in cellStyles) if (stR.size > 1) stR.removeAt(stR.lastIndex)
            colWeights.removeAt(last)
            val updated = mutableListOf<TableMerge>()
            for (m in merges) {
                if (m.c < last) {
                    val newCs = minOf(m.colSpan, last - m.c)
                    updated.add(TableMerge(m.r, m.c, m.rowSpan, newCs))
                }
            }
            merges.clear()
            merges.addAll(updated)
        }
        normalize()
        return true
    }

    /**
     * Splits this table cleanly at row `splitRow` (1..rows.size-1) into two tables,
     * keeping identical styling, column weights, and adjusted merges.
     * Returns null if a vertical merge spans across `splitRow` or `splitRow` is out of bounds.
     */
    fun splitAtRow(splitRow: Int): TableBlock? {
        normalize()
        if (splitRow <= 0 || splitRow >= rows.size) return null
        for (m in merges) {
            if (m.r < splitRow && m.r + m.rowSpan > splitRow) return null
        }
        val tailRows = rows.subList(splitRow, rows.size).map { it.toMutableList() }.toMutableList()
        val tailSpans = cellSpans.subList(splitRow, cellSpans.size).map { it.toMutableList() }.toMutableList()
        val tailStyles = cellStyles.subList(splitRow, cellStyles.size)
            .map { rowSt -> rowSt.map { it?.copy() }.toMutableList() }
            .toMutableList()
        val tailHeights = rowHeightsDp.subList(splitRow, rowHeightsDp.size).toMutableList()
        val tailMerges = merges.filter { it.r >= splitRow }
            .map { TableMerge(it.r - splitRow, it.c, it.rowSpan, it.colSpan) }
            .toMutableList()

        rows.subList(splitRow, rows.size).clear()
        cellSpans.subList(splitRow, cellSpans.size).clear()
        cellStyles.subList(splitRow, cellStyles.size).clear()
        rowHeightsDp.subList(splitRow, rowHeightsDp.size).clear()
        merges.removeAll { it.r >= splitRow }
        normalize()

        return TableBlock(
            rows = tailRows,
            cellSpans = tailSpans,
            cellStyles = tailStyles,
            hasHeader = false,
            borderStyle = borderStyle,
            borderColor = borderColor,
            headerBg = headerBg,
            striped = striped,
            rounded = rounded,
            align = align,
            cellPaddingDp = cellPaddingDp,
            tableWidthPercent = tableWidthPercent,
            tableAlign = tableAlign,
            fontSizeSp = fontSizeSp,
            colWeights = colWeights.toMutableList(),
            rowHeightsDp = tailHeights,
            merges = tailMerges
        ).also { it.normalize() }
    }

    fun plainText(): String {
        normalize()
        val sb = StringBuilder()
        for (rIdx in rows.indices) {
            val visible = mutableListOf<String>()
            for (cIdx in rows[rIdx].indices) {
                if (!isHiddenByMerge(rIdx, cIdx)) {
                    visible.add(rows[rIdx][cIdx].trim())
                }
            }
            val line = visible.joinToString(" | ")
            if (line.replace("|", "").isNotBlank()) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(line)
            }
        }
        return sb.toString()
    }
}

class ImageBlock(
    id: String = UUID.randomUUID().toString(),
    var fileName: String,
    var widthPercent: Int = 100, // 25..100
    var align: Int = 1,          // 0 = left, 1 = center, 2 = right
    var rounded: Boolean = true,
    var caption: String = ""
) : NoteBlock(id)

class NotePage(
    val id: String = UUID.randomUUID().toString(),
    val blocks: MutableList<NoteBlock> = mutableListOf(TextBlock()),
    var manualBreak: Boolean = false,
    var startsNewParagraph: Boolean = true
) {
    companion object {
        fun appendTextBlocks(dst: TextBlock, src: TextBlock, hardBreak: Boolean = true) {
            if (src.text.isEmpty()) return
            if (dst.text.isEmpty()) {
                dst.text = src.text
                dst.spans = src.spans
                return
            }
            val sep = when {
                dst.text.endsWith('\n') || src.text.startsWith('\n') -> ""
                hardBreak -> "\n"
                dst.text.endsWith(' ') || dst.text.endsWith('\t') || src.text.startsWith(' ') || src.text.startsWith('\t') -> ""
                else -> " "
            }
            val shift = dst.text.length + sep.length
            val merged = JSONArray()
            try {
                val a1 = JSONArray(dst.spans)
                for (i in 0 until a1.length()) merged.put(a1.getJSONObject(i))
            } catch (_: Exception) {
            }
            try {
                val a2 = JSONArray(src.spans)
                for (i in 0 until a2.length()) {
                    val o = a2.getJSONObject(i)
                    val copy = JSONObject(o.toString())
                    copy.put("s", o.getInt("s") + shift)
                    copy.put("e", o.getInt("e") + shift)
                    merged.put(copy)
                }
            } catch (_: Exception) {
            }
            dst.text = dst.text + sep + src.text
            dst.spans = merged.toString()
        }
    }

    /**
     * Keeps page valid (at least 1 block, adjacent TextBlocks merged) WITHOUT injecting unwanted
     * empty TextBlocks above or below tables/photos so they can sit flush at the very top of a page.
     */
    fun ensureNotEmpty() {
        if (blocks.isEmpty()) {
            blocks.add(TextBlock())
            return
        }
        var i = 0
        while (i < blocks.size - 1) {
            val a = blocks[i]
            val b = blocks[i + 1]
            if (a is TextBlock && b is TextBlock) {
                appendTextBlocks(a, b)
                blocks.removeAt(i + 1)
            } else {
                i++
            }
        }
    }

    fun isCompletelyEmpty(): Boolean =
        blocks.all { it is TextBlock && it.text.isEmpty() }

    fun isBlankForCleanup(): Boolean =
        blocks.all { it is TextBlock && it.text.isBlank() }
}

class NoteDoc(
    val pages: MutableList<NotePage> = mutableListOf(NotePage())
) {
    fun ensureNotEmpty() {
        if (pages.isEmpty()) pages.add(NotePage())
        for (p in pages) p.ensureNotEmpty()
    }

    fun isEffectivelyEmpty(): Boolean {
        for (p in pages) {
            for (b in p.blocks) {
                when (b) {
                    is TextBlock -> if (b.text.isNotBlank()) return false
                    is TableBlock, is ImageBlock -> return false
                }
            }
        }
        return true
    }

    fun hasTables(): Boolean = pages.any { p -> p.blocks.any { it is TableBlock } }

    fun plainTextSummary(): String {
        val parts = mutableListOf<String>()
        for (p in pages) {
            for (b in p.blocks) {
                val t = when (b) {
                    is TextBlock -> b.text.trim()
                    is TableBlock -> b.plainText()
                    is ImageBlock -> b.caption.trim()
                }
                if (t.isNotEmpty()) parts.add(t)
            }
        }
        return parts.joinToString("\n\n")
    }

    fun firstTextBlock(): TextBlock? {
        for (p in pages) {
            for (b in p.blocks) {
                if (b is TextBlock && b.text.isNotBlank()) return b
            }
        }
        return pages.firstOrNull()?.blocks?.firstOrNull { it is TextBlock } as? TextBlock
    }

    fun mergeIntoSinglePage() {
        if (pages.size <= 1) return
        val combined = mutableListOf<NoteBlock>()
        for (p in pages) {
            for (b in p.blocks) {
                if (b is TextBlock && combined.lastOrNull() is TextBlock) {
                    val prev = combined.last() as TextBlock
                    if (prev.text.isEmpty()) {
                        prev.text = b.text
                        prev.spans = b.spans
                    } else if (b.text.isNotEmpty()) {
                        val offset = prev.text.length + 1
                        val mergedSpans = JSONArray()
                        try {
                            val a1 = JSONArray(prev.spans)
                            for (i in 0 until a1.length()) mergedSpans.put(a1.getJSONObject(i))
                        } catch (_: Exception) {
                        }
                        try {
                            val a2 = JSONArray(b.spans)
                            for (i in 0 until a2.length()) {
                                val o = a2.getJSONObject(i)
                                val copy = JSONObject(o.toString())
                                copy.put("s", o.getInt("s") + offset)
                                copy.put("e", o.getInt("e") + offset)
                                mergedSpans.put(copy)
                            }
                        } catch (_: Exception) {
                        }
                        prev.text = prev.text + "\n" + b.text
                        prev.spans = mergedSpans.toString()
                    }
                } else {
                    combined.add(b)
                }
            }
        }
        pages.clear()
        pages.add(NotePage(blocks = combined))
        ensureNotEmpty()
    }

    fun toJson(): String {
        val root = JSONObject()
        root.put("v", 1)
        val pArr = JSONArray()
        for (p in pages) {
            val po = JSONObject()
            po.put("id", p.id)
            if (p.manualBreak) po.put("mb", true)
            if (!p.startsNewParagraph) po.put("np", false)
            val bArr = JSONArray()
            for (b in p.blocks) {
                val bo = JSONObject()
                bo.put("id", b.id)
                when (b) {
                    is TextBlock -> {
                        bo.put("k", "txt")
                        bo.put("t", b.text)
                        bo.put("sp", b.spans)
                        if (b.lineStyles.isNotEmpty()) bo.put("lst", b.lineStyles)
                    }
                    is TableBlock -> {
                        b.normalize()
                        bo.put("k", "tbl")
                        val rArr = JSONArray()
                        for (row in b.rows) {
                            val cArr = JSONArray()
                            for (cell in row) cArr.put(cell)
                            rArr.put(cArr)
                        }
                        bo.put("r", rArr)
                        val hasAnyCellSpans = b.cellSpans.any { sr -> sr.any { it.isNotEmpty() && it != "[]" } }
                        if (hasAnyCellSpans) {
                            val spArr = JSONArray()
                            for (sr in b.cellSpans) {
                                val cArr = JSONArray()
                                for (sp in sr) cArr.put(sp)
                                spArr.put(cArr)
                            }
                            bo.put("sp", spArr)
                        }
                        val hasAnyCellStyles = b.cellStyles.any { sr -> sr.any { it != null && !it.isEmpty() } }
                        if (hasAnyCellStyles) {
                            val csObj = JSONObject()
                            for (ri in b.cellStyles.indices) {
                                for (ci in b.cellStyles[ri].indices) {
                                    val st = b.cellStyles[ri][ci]
                                    if (st != null && !st.isEmpty()) {
                                        csObj.put("$ri:$ci", st.toJsonObj())
                                    }
                                }
                            }
                            if (csObj.length() > 0) bo.put("cst", csObj)
                        }
                        bo.put("hh", b.hasHeader)
                        bo.put("bs", b.borderStyle)
                        bo.put("bc", b.borderColor)
                        bo.put("hb", b.headerBg)
                        bo.put("st", b.striped)
                        bo.put("rd", b.rounded)
                        bo.put("al", b.align)
                        bo.put("pd", b.cellPaddingDp)
                        bo.put("wp", b.tableWidthPercent)
                        bo.put("ta", b.tableAlign)
                        if (b.fontSizeSp > 0f) bo.put("fs", b.fontSizeSp.toDouble())
                        if (b.colWeights.any { kotlin.math.abs(it - 1f) > 0.01f }) {
                            val cw = JSONArray()
                            for (w in b.colWeights) cw.put(w.toDouble())
                            bo.put("cw", cw)
                        }
                        if (b.rowHeightsDp.any { it > 0 }) {
                            val rh = JSONArray()
                            for (h in b.rowHeightsDp) rh.put(h)
                            bo.put("rh", rh)
                        }
                        if (b.merges.isNotEmpty()) {
                            val mArr = JSONArray()
                            for (m in b.merges) {
                                val mo = JSONObject()
                                mo.put("r", m.r)
                                mo.put("c", m.c)
                                mo.put("rs", m.rowSpan)
                                mo.put("cs", m.colSpan)
                                mArr.put(mo)
                            }
                            bo.put("mg", mArr)
                        }
                    }
                    is ImageBlock -> {
                        bo.put("k", "img")
                        bo.put("fn", b.fileName)
                        bo.put("wp", b.widthPercent)
                        bo.put("al", b.align)
                        bo.put("rd", b.rounded)
                        if (b.caption.isNotEmpty()) bo.put("cap", b.caption)
                    }
                }
                bArr.put(bo)
            }
            po.put("b", bArr)
            pArr.put(po)
        }
        root.put("p", pArr)
        return root.toString()
    }

    companion object {
        fun fromNote(note: Note): NoteDoc {
            if (note.docJson.isNotBlank()) {
                try {
                    val root = JSONObject(note.docJson)
                    val pArr = root.optJSONArray("p")
                    if (pArr != null && pArr.length() > 0) {
                        val pages = mutableListOf<NotePage>()
                        for (i in 0 until pArr.length()) {
                            val po = pArr.getJSONObject(i)
                            val pid = po.optString("id", "").ifEmpty { UUID.randomUUID().toString() }
                            val bArr = po.optJSONArray("b")
                            val blocks = mutableListOf<NoteBlock>()
                            if (bArr != null) {
                                for (j in 0 until bArr.length()) {
                                    val bo = bArr.getJSONObject(j)
                                    val bid = bo.optString("id", "").ifEmpty { UUID.randomUUID().toString() }
                                    when (bo.optString("k", "txt")) {
                                        "tbl" -> {
                                            val rows = mutableListOf<MutableList<String>>()
                                            val rArr = bo.optJSONArray("r")
                                            if (rArr != null) {
                                                for (ri in 0 until rArr.length()) {
                                                    val cArr = rArr.getJSONArray(ri)
                                                    val row = mutableListOf<String>()
                                                    for (ci in 0 until cArr.length()) row.add(cArr.optString(ci, ""))
                                                    rows.add(row)
                                                }
                                            }
                                            val cellSpans = mutableListOf<MutableList<String>>()
                                            bo.optJSONArray("sp")?.let { spArr ->
                                                for (ri in 0 until spArr.length()) {
                                                    val cArr = spArr.optJSONArray(ri) ?: continue
                                                    val sRow = mutableListOf<String>()
                                                    for (ci in 0 until cArr.length()) sRow.add(cArr.optString(ci, "[]"))
                                                    cellSpans.add(sRow)
                                                }
                                            }
                                            val cwList = mutableListOf<Float>()
                                            bo.optJSONArray("cw")?.let { arr ->
                                                for (k in 0 until arr.length()) cwList.add(arr.optDouble(k, 1.0).toFloat())
                                            }
                                            val rhList = mutableListOf<Int>()
                                            bo.optJSONArray("rh")?.let { arr ->
                                                for (k in 0 until arr.length()) rhList.add(arr.optInt(k, 0))
                                            }
                                            val mgList = mutableListOf<TableMerge>()
                                            bo.optJSONArray("mg")?.let { arr ->
                                                for (k in 0 until arr.length()) {
                                                    val mo = arr.optJSONObject(k) ?: continue
                                                    mgList.add(
                                                        TableMerge(
                                                            r = mo.optInt("r", 0),
                                                            c = mo.optInt("c", 0),
                                                            rowSpan = mo.optInt("rs", 1),
                                                            colSpan = mo.optInt("cs", 1)
                                                        )
                                                    )
                                                }
                                            }
                                            val rowCountParsed = if (rows.isEmpty()) 1 else rows.size
                                            val colCountParsed = (rows.maxOfOrNull { it.size } ?: 2).coerceAtLeast(1)
                                            val parsedCellStyles = MutableList(rowCountParsed) { MutableList<TableCellStyle?>(colCountParsed) { null } }
                                            bo.optJSONObject("cst")?.let { csObj ->
                                                val it = csObj.keys()
                                                while (it.hasNext()) {
                                                    val key = it.next()
                                                    val sep = key.indexOf(':')
                                                    if (sep > 0) {
                                                        val rr = key.substring(0, sep).toIntOrNull()
                                                        val cc = key.substring(sep + 1).toIntOrNull()
                                                        if (rr != null && cc != null && rr in 0 until rowCountParsed && cc in 0 until colCountParsed) {
                                                            parsedCellStyles[rr][cc] = TableCellStyle.fromJsonObj(csObj.optJSONObject(key))
                                                        }
                                                    }
                                                }
                                            }
                                            val tb = TableBlock(
                                                id = bid,
                                                rows = if (rows.isEmpty()) mutableListOf(mutableListOf("", "")) else rows,
                                                cellSpans = cellSpans,
                                                cellStyles = parsedCellStyles,
                                                hasHeader = bo.optBoolean("hh", true),
                                                borderStyle = bo.optInt("bs", 0).coerceIn(0, 3),
                                                borderColor = bo.optInt("bc", 0),
                                                headerBg = bo.optInt("hb", 0),
                                                striped = bo.optBoolean("st", true),
                                                rounded = bo.optBoolean("rd", true),
                                                align = bo.optInt("al", 0).coerceIn(0, 2),
                                                cellPaddingDp = bo.optInt("pd", 8).coerceIn(4, 16),
                                                tableWidthPercent = bo.optInt("wp", 100).coerceIn(30, 100),
                                                tableAlign = bo.optInt("ta", 1).coerceIn(0, 2),
                                                fontSizeSp = bo.optDouble("fs", 0.0).toFloat(),
                                                colWeights = cwList,
                                                rowHeightsDp = rhList,
                                                merges = mgList
                                            )
                                            tb.normalize()
                                            blocks.add(tb)
                                        }
                                        "img" -> {
                                            val fn = bo.optString("fn", "")
                                            if (fn.isNotEmpty()) {
                                                blocks.add(
                                                    ImageBlock(
                                                        id = bid,
                                                        fileName = fn,
                                                        widthPercent = bo.optInt("wp", 100).coerceIn(25, 100),
                                                        align = bo.optInt("al", 1).coerceIn(0, 2),
                                                        rounded = bo.optBoolean("rd", true),
                                                        caption = bo.optString("cap", "")
                                                    )
                                                )
                                            }
                                        }
                                        else -> {
                                            blocks.add(
                                                TextBlock(
                                                    id = bid,
                                                    text = bo.optString("t", ""),
                                                    spans = bo.optString("sp", "[]"),
                                                    lineStyles = bo.optString("lst", "")
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                            val pg = NotePage(
                                id = pid,
                                blocks = blocks,
                                manualBreak = po.optBoolean("mb", false),
                                startsNewParagraph = po.optBoolean("np", true)
                            )
                            pg.ensureNotEmpty()
                            pages.add(pg)
                        }
                        if (pages.isNotEmpty()) {
                            if (pages.size >= 6) {
                                while (pages.size > 1 &&
                                    pages.last().isBlankForCleanup() &&
                                    pages[pages.size - 2].isBlankForCleanup()
                                ) {
                                    pages.removeAt(pages.lastIndex)
                                }
                            }
                            return NoteDoc(pages)
                        }
                    }
                } catch (_: Exception) {
                }
            }
            val legacy = NoteDoc(mutableListOf(NotePage(blocks = mutableListOf(TextBlock(text = note.text, spans = note.spans)))))
            legacy.ensureNotEmpty()
            return legacy
        }
    }
}
