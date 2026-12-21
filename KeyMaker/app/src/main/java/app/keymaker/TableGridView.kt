package app.keymaker

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Context
import android.net.Uri
import android.os.Build
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.widget.EditText
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Shared rich-text EditText used both for document TextBlocks and for TableBlock cells,
 * ensuring 100% identical formatting, checkboxes, selection, and anti-snap-back scrolling everywhere.
 */
class NoteEditText(ctx: Context) : EditText(ctx) {
    var onSelectionChangeListener: (() -> Unit)? = null
    var onCheckboxToggle: ((lineStart: Int) -> Unit)? = null
    var allowBringIntoView: () -> Boolean = { false }
    var onShortTap: (() -> Unit)? = null
    var onCommitImageUri: ((Uri) -> Unit)? = null
    var suppressAutoCapAtStart: Boolean = false

    private fun shouldSuppressCapsAtCursor(): Boolean {
        if (!suppressAutoCapAtStart) return false
        val s = minOf(selectionStart, selectionEnd).coerceAtLeast(0)
        val t = text?.toString() ?: ""
        val prefix = t.substring(0, s.coerceAtMost(t.length))
        return prefix.isEmpty() || prefix.all { it == ' ' || it == '\t' }
    }

    @TargetApi(25)
    private inner class Api25NoteInputConnection(base: InputConnection) : InputConnectionWrapper(base, false) {
        override fun getCursorCapsMode(reqModes: Int): Int =
            if (shouldSuppressCapsAtCursor()) 0 else super.getCursorCapsMode(reqModes)

        override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?): Boolean {
            val cb = onCommitImageUri ?: return super.commitContent(inputContentInfo, flags, opts)
            if ((flags and InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION) != 0) {
                try {
                    inputContentInfo.requestPermission()
                } catch (_: Exception) {
                }
            }
            cb(inputContentInfo.contentUri)
            return true
        }
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        val ex = outAttrs.extras ?: Bundle().also { outAttrs.extras = it }
        ex.putBoolean("km_note_editor", true)
        if (suppressAutoCapAtStart) {
            ex.putBoolean("km_no_auto_cap_start", true)
        }
        if (Build.VERSION.SDK_INT >= 25 && onCommitImageUri != null) {
            outAttrs.contentMimeTypes = arrayOf("image/png", "image/jpeg", "image/*")
            return Api25NoteInputConnection(base)
        }
        return object : InputConnectionWrapper(base, false) {
            override fun getCursorCapsMode(reqModes: Int): Int =
                if (shouldSuppressCapsAtCursor()) 0 else super.getCursorCapsMode(reqModes)
        }
    }

    private var downX = 0f
    private var downY = 0f
    private var downTaskCharPos = -1
    private val touchSlopPx = ctx.dp(10).toFloat()

    init {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        isNestedScrollingEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }

    override fun scrollTo(x: Int, y: Int) {
        if (scrollX != 0 || scrollY != 0) super.scrollTo(0, 0)
    }

    override fun bringPointIntoView(offset: Int): Boolean {
        return if (allowBringIntoView()) super.bringPointIntoView(offset) else false
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onSelectionChangeListener?.invoke()
    }

    private fun findCheckboxAtTouch(ex: Float, ey: Float): Int {
        val l = layout ?: return -1
        val contentX = (ex - totalPaddingLeft + scrollX).coerceAtLeast(0f)
        val contentY = (ey - totalPaddingTop + scrollY).coerceAtLeast(0f)
        val line = l.getLineForVertical(contentY.toInt()).coerceIn(0, maxOf(0, l.lineCount - 1))
        val lineStart = l.getLineStart(line)
        val lineEnd = l.getLineEnd(line)
        val t = text?.toString() ?: return -1
        var lead = lineStart
        while (lead < lineEnd && (t[lead] == ' ' || t[lead] == '\t')) lead++
        if (lead + 1 >= lineEnd) return -1
        val ch = t[lead]
        if ((ch != '\u2610' && ch != '\u2611') || t[lead + 1] != ' ') return -1
        val boxLeft = l.getPrimaryHorizontal(lead)
        val boxRight = l.getPrimaryHorizontal(lead + 2) + context.dp(10)
        return if (contentX >= boxLeft - context.dp(12) && contentX <= boxRight) lead else -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                downTaskCharPos = findCheckboxAtTouch(e.x, e.y)
            }
            MotionEvent.ACTION_UP -> {
                val pos = downTaskCharPos
                downTaskCharPos = -1
                val isTap = hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) <= touchSlopPx
                if (isTap) {
                    if (pos >= 0) {
                        val cb = onCheckboxToggle
                        if (cb != null) {
                            cb(pos)
                            return true
                        }
                    }
                    onShortTap?.invoke()
                }
            }
            MotionEvent.ACTION_CANCEL -> downTaskCharPos = -1
        }
        return super.onTouchEvent(e)
    }
}

/**
 * Custom 2D table layout engine supporting:
 * - Full rich-text NoteEditText inside every cell (bold/italic/size/font/color/headings/checklists/etc.)
 * - Arbitrary horizontal, vertical, and rectangular cell merges (rowSpan x colSpan)
 * - Direct finger drag-to-resize mode (Google Sheets style) for column dividers, row dividers, and right outer edge!
 * - Shared identically by NoteEditorActivity (editable) and NoteExporter (static PDF/PNG/JPG)
 */
class TableGridView(
    ctx: Context,
    private val table: TableBlock,
    private val note: Note,
    private val baseTf: Typeface,
    private val fontResolver: (String?) -> Typeface?,
    private val editable: Boolean,
    private val resizeMode: Boolean = false,
    private val maxPageAvailWidthPx: Int = 0,
    private val zoomScaleProvider: () -> Float = { 1f },
    private val onCellEditorCreated: ((row: Int, col: Int, ed: NoteEditText) -> Unit)? = null,
    private val onResizeStart: (() -> Unit)? = null,
    private val onResizeStatus: ((String) -> Unit)? = null,
    private val onResizeFinished: (() -> Unit)? = null
) : ViewGroup(ctx) {

    private class CellEntry(
        val r: Int,
        val c: Int,
        val rowSpan: Int,
        val colSpan: Int,
        val view: TextView
    )

    private val cells = ArrayList<CellEntry>()
    private var numRows = 0
    private var numCols = 0
    private var colX = IntArray(0)
    private var rowY = IntArray(0)

    private var selectedR = -1
    private var selectedC = -1

    // Interactive border drag state (when resizeMode == true)
    // dragType: 0 = none, 1 = internal vertical divider k (between col k-1 and k), 2 = horizontal divider k (below row k-1), 3 = outer right edge (tableWidthPercent)
    private var dragType = 0
    private var dragIndex = -1
    private var downRawX = 0f
    private var downRawY = 0f
    private var startColWLeft = 1f
    private var startColWRight = 1f
    private var startTotalW = 1f
    private var startTableWidthPx = 1
    private var startRowHDp = 40

    private val density = ctx.resources.displayMetrics.density
    private val hitSlopPx = 22f * density
    private val borderCol: Int
    private val headerBg: Int
    private val stripeBg: Int
    private val strokePx: Float
    private val radiusPx: Float

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(2f, 2f * density)
        color = C.BLUE
    }
    private val guideLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(2f, 2f * density)
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(1.5f, 1.5f * density)
        color = Color.WHITE
    }
    private val tmpRect = RectF()

    init {
        table.normalize()
        numRows = table.rows.size
        numCols = table.colCount()
        colX = IntArray(numCols + 1)
        rowY = IntArray(numRows + 1)

        borderCol = if (table.borderColor != 0) table.borderColor else withAlpha(note.fg, 35)
        headerBg = if (table.headerBg != 0) table.headerBg else blendColor(note.bg, note.fg, 0.12f)
        stripeBg = blendColor(note.bg, note.fg, 0.05f)
        strokePx = when (table.borderStyle) {
            2 -> maxOf(2f, 2f * density)
            3 -> 0f
            else -> maxOf(1f, 1f * density)
        }
        radiusPx = if (table.rounded) 10f * density else 0f
        borderPaint.color = borderCol
        borderPaint.strokeWidth = strokePx

        setWillNotDraw(false)
        if (table.rounded && !resizeMode) {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
            clipToOutline = true
        }

        val cellPad = (table.cellPaddingDp * density).roundToInt()

        for (r in 0 until numRows) {
            for (c in 0 until numCols) {
                if (table.isHiddenByMerge(r, c)) continue
                val m = table.mergeAt(r, c)
                val rs = m?.rowSpan ?: 1
                val cs = m?.colSpan ?: 1
                val isHeader = table.hasHeader && r == 0
                val cellSt = table.styleAt(r, c)

                val cellFontSize = table.effectiveCellFontSize(r, c, note.size)
                val cellFg = if (cellSt != null && cellSt.fgColor != 0) cellSt.fgColor else note.fg
                val cellAlignInt = if (cellSt != null && cellSt.align in 0..2) cellSt.align else table.align
                val cellGrav = when (cellAlignInt) {
                    1 -> Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                    2 -> Gravity.END or Gravity.CENTER_VERTICAL
                    else -> Gravity.START or Gravity.CENTER_VERTICAL
                }
                val cellTfBase = if (cellSt != null && cellSt.fontSet) {
                    if (cellSt.fontName != null) fontResolver(cellSt.fontName) ?: Typeface.DEFAULT else Typeface.DEFAULT
                } else {
                    baseTf
                }
                val wantBold = when (cellSt?.bold ?: -1) {
                    1 -> true
                    0 -> false
                    else -> isHeader
                }
                val wantItalic = (cellSt?.italic ?: -1) == 1
                val tfStyle = (if (wantBold) Typeface.BOLD else 0) or (if (wantItalic) Typeface.ITALIC else 0)
                val cellTf = if (tfStyle != 0) Typeface.create(cellTfBase, tfStyle) else cellTfBase
                val fakeStyle = tfStyle and cellTf.style.inv()

                val sp = RichText.fromJson(table.rows[r][c], table.spansAt(r, c), note.lineSpacing, fontResolver)
                RichText.refreshTaskSpans(sp, C.PURPLE, cellFg)

                val tv: TextView = if (editable && !resizeMode) {
                    val et = NoteEditText(ctx)
                    et.setText(sp)
                    et.hint = if (isHeader) tr("Заголовок") else ""
                    et.setTextColor(cellFg)
                    et.setHintTextColor(withAlpha(cellFg, 36))
                    et.textSize = cellFontSize
                    et.setBackgroundColor(Color.TRANSPARENT)
                    et.gravity = cellGrav
                    et.setPadding(cellPad, cellPad, cellPad, cellPad)
                    et.typeface = cellTf
                    if ((fakeStyle and Typeface.BOLD) != 0) et.paint.isFakeBoldText = true
                    if ((fakeStyle and Typeface.ITALIC) != 0) et.paint.textSkewX = -0.25f
                    if (cellSt?.underline == 1) et.paintFlags = et.paintFlags or Paint.UNDERLINE_TEXT_FLAG
                    if (cellSt?.strike == 1) et.paintFlags = et.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    et.setLineSpacing(0f, note.lineSpacing)
                    et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    onCellEditorCreated?.invoke(r, c, et)
                    et
                } else {
                    val staticTv = TextView(ctx)
                    staticTv.text = sp
                    staticTv.textSize = cellFontSize
                    staticTv.setTextColor(cellFg)
                    staticTv.gravity = cellGrav
                    staticTv.setPadding(cellPad, cellPad, cellPad, cellPad)
                    staticTv.typeface = cellTf
                    if ((fakeStyle and Typeface.BOLD) != 0) staticTv.paint.isFakeBoldText = true
                    if ((fakeStyle and Typeface.ITALIC) != 0) staticTv.paint.textSkewX = -0.25f
                    if (cellSt?.underline == 1) staticTv.paintFlags = staticTv.paintFlags or Paint.UNDERLINE_TEXT_FLAG
                    if (cellSt?.strike == 1) staticTv.paintFlags = staticTv.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    staticTv.setLineSpacing(0f, note.lineSpacing)
                    staticTv
                }

                cells.add(CellEntry(r, c, rs, cs, tv))
                addView(tv)
            }
        }
    }

    fun setHighlightedCell(r: Int, c: Int) {
        if (selectedR == r && selectedC == c) return
        selectedR = r
        selectedC = c
        invalidate()
    }

    fun rowBottomY(rowIdx: Int): Int =
        if (rowIdx in 0 until numRows && rowIdx + 1 < rowY.size) rowY[rowIdx + 1] else height

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        return resizeMode
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!resizeMode) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val tx = ev.x
                val ty = ev.y
                var bestType = 0
                var bestIdx = -1
                var bestDist = hitSlopPx

                // 1. Check internal vertical column dividers (colX[1..numCols-1])
                for (k in 1 until numCols) {
                    val d = abs(tx - colX[k].toFloat())
                    if (d < bestDist) {
                        bestDist = d
                        bestType = 1
                        bestIdx = k
                    }
                }
                // 2. Check outer right edge of table (overall tableWidthPercent)
                if (maxPageAvailWidthPx > 0) {
                    val dRight = abs(tx - width.toFloat())
                    if (dRight < bestDist) {
                        bestDist = dRight
                        bestType = 3
                        bestIdx = numCols
                    }
                }
                // 3. Check horizontal row dividers (rowY[1..numRows], including bottom outer edge)
                for (k in 1..numRows) {
                    val d = abs(ty - rowY[k].toFloat())
                    if (d < bestDist) {
                        bestDist = d
                        bestType = 2
                        bestIdx = k
                    }
                }

                if (bestType != 0) {
                    dragType = bestType
                    dragIndex = bestIdx
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startTotalW = table.colWeights.sum().coerceAtLeast(0.01f)
                    startTableWidthPx = width.coerceAtLeast(1)
                    if (dragType == 1) {
                        startColWLeft = table.colWeights[dragIndex - 1]
                        startColWRight = table.colWeights[dragIndex]
                    } else if (dragType == 2) {
                        val curPx = (rowY[dragIndex] - rowY[dragIndex - 1]).coerceAtLeast((28 * density).roundToInt())
                        startRowHDp = (curPx / density).roundToInt().coerceIn(28, 320)
                    }
                    parent?.requestDisallowInterceptTouchEvent(true)
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onResizeStart?.invoke()
                    invalidate()
                    return true
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (dragType == 0) return false
                val z = zoomScaleProvider().coerceIn(0.35f, 3.0f)
                val dx = (ev.rawX - downRawX) / z
                val dy = (ev.rawY - downRawY) / z

                when (dragType) {
                    1 -> {
                        val pairSum = startColWLeft + startColWRight
                        val minW = maxOf(0.25f, (30f * density / maxOf(1f, startTableWidthPx.toFloat())) * startTotalW)
                        val deltaW = (dx / maxOf(1f, startTableWidthPx.toFloat())) * startTotalW
                        val newLeft = (startColWLeft + deltaW).coerceIn(minW, (pairSum - minW).coerceAtLeast(minW))
                        val newRight = (pairSum - newLeft).coerceAtLeast(minW)
                        table.colWeights[dragIndex - 1] = newLeft
                        table.colWeights[dragIndex] = newRight
                        val pctL = ((newLeft / startTotalW) * 100f).roundToInt()
                        val pctR = ((newRight / startTotalW) * 100f).roundToInt()
                        onResizeStatus?.invoke("$pctL% ↔ $pctR%")
                        requestLayout()
                        invalidate()
                    }
                    2 -> {
                        val newHDp = (startRowHDp + (dy / density)).roundToInt().coerceIn(28, 320)
                        table.rowHeightsDp[dragIndex - 1] = newHDp
                        onResizeStatus?.invoke(tr("Строка {0}", dragIndex) + ": $newHDp dp")
                        requestLayout()
                        invalidate()
                    }
                    3 -> {
                        val newPx = (startTableWidthPx + dx).roundToInt()
                        val pct = ((newPx.toFloat() / maxOf(1, maxPageAvailWidthPx).toFloat()) * 100f).roundToInt().coerceIn(30, 100)
                        table.tableWidthPercent = pct
                        val clampedPx = maxOf((80 * density).roundToInt(), (maxPageAvailWidthPx * pct / 100f).roundToInt())
                        layoutParams = layoutParams?.apply { width = clampedPx } ?: LayoutParams(clampedPx, LayoutParams.WRAP_CONTENT)
                        onResizeStatus?.invoke(tr("Ширина таблицы: {0}%", pct))
                        requestLayout()
                        invalidate()
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragType != 0) {
                    dragType = 0
                    dragIndex = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onResizeFinished?.invoke()
                    invalidate()
                    return true
                }
                return false
            }
        }
        return false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val totalW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val totalWeight = table.colWeights.sum().coerceAtLeast(0.01f)

        colX[0] = 0
        var accW = 0f
        for (c in 0 until numCols) {
            accW += table.colWeights[c]
            colX[c + 1] = ((accW / totalWeight) * totalW).roundToInt().coerceIn(colX[c], totalW)
        }
        colX[numCols] = totalW

        val defaultMinRowH = (36 * density).roundToInt()
        val rowH = IntArray(numRows) { r ->
            val custom = table.rowHeightsDp.getOrElse(r) { 0 }
            if (custom > 0) (custom * density).roundToInt() else defaultMinRowH
        }

        for (cell in cells) {
            val cw = maxOf(1, colX[cell.c + cell.colSpan] - colX[cell.c])
            val wSpec = MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY)
            val hSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            cell.view.measure(wSpec, hSpec)
            if (cell.rowSpan == 1) {
                val h = cell.view.measuredHeight
                if (h > rowH[cell.r]) rowH[cell.r] = h
            }
        }

        for (cell in cells) {
            if (cell.rowSpan > 1) {
                var spanH = 0
                for (rr in cell.r until cell.r + cell.rowSpan) spanH += rowH[rr]
                val needed = cell.view.measuredHeight
                if (needed > spanH) {
                    val extra = needed - spanH
                    val perRow = extra / cell.rowSpan
                    val rem = extra - perRow * cell.rowSpan
                    for (rr in cell.r until cell.r + cell.rowSpan) {
                        rowH[rr] += perRow + if (rr == cell.r + cell.rowSpan - 1) rem else 0
                    }
                }
            }
        }

        rowY[0] = 0
        for (r in 0 until numRows) {
            rowY[r + 1] = rowY[r] + rowH[r]
        }

        for (cell in cells) {
            val cw = maxOf(1, colX[cell.c + cell.colSpan] - colX[cell.c])
            val ch = maxOf(1, rowY[cell.r + cell.rowSpan] - rowY[cell.r])
            cell.view.measure(
                MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY)
            )
        }

        setMeasuredDimension(totalW, maxOf(1, rowY[numRows]))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (cell in cells) {
            val x0 = colX[cell.c]
            val y0 = rowY[cell.r]
            val x1 = colX[cell.c + cell.colSpan]
            val y1 = rowY[cell.r + cell.rowSpan]
            cell.view.layout(x0, y0, x1, y1)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (cell in cells) {
            val isHeader = table.hasHeader && cell.r == 0
            val customBg = table.styleAt(cell.r, cell.c)?.bgColor ?: 0
            val bg = when {
                customBg != 0 -> customBg
                isHeader -> headerBg
                table.striped && cell.r % 2 == (if (table.hasHeader) 0 else 1) -> stripeBg
                else -> Color.TRANSPARENT
            }
            if (bg != Color.TRANSPARENT) {
                bgPaint.color = bg
                canvas.drawRect(
                    colX[cell.c].toFloat(),
                    rowY[cell.r].toFloat(),
                    colX[cell.c + cell.colSpan].toFloat(),
                    rowY[cell.r + cell.rowSpan].toFloat(),
                    bgPaint
                )
            }
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)

        if (strokePx > 0f) {
            borderPaint.color = borderCol
            borderPaint.strokeWidth = strokePx

            for (cell in cells) {
                val x0 = colX[cell.c].toFloat()
                val y0 = rowY[cell.r].toFloat()
                val x1 = colX[cell.c + cell.colSpan].toFloat()
                val y1 = rowY[cell.r + cell.rowSpan].toFloat()

                if (cell.r + cell.rowSpan < numRows) {
                    canvas.drawLine(x0, y1, x1, y1, borderPaint)
                }
                if (table.borderStyle != 1 && cell.c + cell.colSpan < numCols) {
                    canvas.drawLine(x1, y0, x1, y1, borderPaint)
                }
            }

            if (table.borderStyle != 1) {
                val half = strokePx / 2f
                tmpRect.set(half, half, width - half, height - half)
                if (radiusPx > 0f) {
                    canvas.drawRoundRect(tmpRect, radiusPx, radiusPx, borderPaint)
                } else {
                    canvas.drawRect(tmpRect, borderPaint)
                }
            }
        }

        if (resizeMode) {
            // Google-Sheets-style interactive blue/purple drag lines & pill handles on every border!
            val vPillW = 6f * density
            val vPillH = 22f * density
            val hPillW = 22f * density
            val hPillH = 6f * density

            // Internal vertical column dividers
            for (k in 1 until numCols) {
                val active = dragType == 1 && dragIndex == k
                val x = colX[k].toFloat()
                guideLinePaint.color = if (active) C.BLUE else withAlpha(C.BLUE, 60)
                guideLinePaint.strokeWidth = if (active) 3f * density else 1.8f * density
                canvas.drawLine(x, 0f, x, height.toFloat(), guideLinePaint)

                val cy = height / 2f
                handleFillPaint.color = if (active) C.BLUE else withAlpha(C.BLUE, 88)
                tmpRect.set(x - vPillW / 2f, cy - vPillH / 2f, x + vPillW / 2f, cy + vPillH / 2f)
                canvas.drawRoundRect(tmpRect, vPillW / 2f, vPillW / 2f, handleFillPaint)
                canvas.drawRoundRect(tmpRect, vPillW / 2f, vPillW / 2f, handleStrokePaint)
            }

            // Outer right edge (table width %)
            if (maxPageAvailWidthPx > 0) {
                val active = dragType == 3
                val rx = width - vPillW / 2f - 1f * density
                guideLinePaint.color = if (active) C.CYAN else withAlpha(C.CYAN, 65)
                guideLinePaint.strokeWidth = if (active) 3f * density else 2f * density
                canvas.drawLine(width - density, 0f, width - density, height.toFloat(), guideLinePaint)

                val cy = height / 2f
                handleFillPaint.color = C.CYAN
                tmpRect.set(rx - vPillW / 2f, cy - vPillH / 2f, rx + vPillW / 2f, cy + vPillH / 2f)
                canvas.drawRoundRect(tmpRect, vPillW / 2f, vPillW / 2f, handleFillPaint)
                canvas.drawRoundRect(tmpRect, vPillW / 2f, vPillW / 2f, handleStrokePaint)
            }

            // Horizontal row dividers (including bottom edge of last row)
            for (k in 1..numRows) {
                val active = dragType == 2 && dragIndex == k
                val y = if (k == numRows) height - hPillH / 2f - 1f * density else rowY[k].toFloat()
                val lineY = if (k == numRows) height - density else rowY[k].toFloat()
                guideLinePaint.color = if (active) C.PURPLE else withAlpha(C.PURPLE, 55)
                guideLinePaint.strokeWidth = if (active) 3f * density else 1.8f * density
                canvas.drawLine(0f, lineY, width.toFloat(), lineY, guideLinePaint)

                val cx = width / 2f
                handleFillPaint.color = if (active) C.PURPLE else withAlpha(C.PURPLE, 88)
                tmpRect.set(cx - hPillW / 2f, y - hPillH / 2f, cx + hPillW / 2f, y + hPillH / 2f)
                canvas.drawRoundRect(tmpRect, hPillH / 2f, hPillH / 2f, handleFillPaint)
                canvas.drawRoundRect(tmpRect, hPillH / 2f, hPillH / 2f, handleStrokePaint)
            }
            return
        }

        // Subtle blue focus ring on currently active cell in normal edit mode
        if (editable && selectedR >= 0 && selectedC >= 0) {
            val activeCell = cells.firstOrNull { it.r == selectedR && it.c == selectedC }
            if (activeCell != null) {
                val inset = selPaint.strokeWidth / 2f
                tmpRect.set(
                    colX[activeCell.c] + inset,
                    rowY[activeCell.r] + inset,
                    colX[activeCell.c + activeCell.colSpan] - inset,
                    rowY[activeCell.r + activeCell.rowSpan] - inset
                )
                canvas.drawRect(tmpRect, selPaint)
            }
        }
    }
}
