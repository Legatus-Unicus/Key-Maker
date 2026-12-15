package app.keymaker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.graphics.Outline
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.OutputStream
import kotlin.math.roundToInt

/**
 * Single source of truth for A4 page dimensions used identically by NoteEditorActivity and NoteExporter,
 * guaranteeing 1:1 WYSIWYG line wrapping and page breaks between the editor and exported PDF/PNG/JPG.
 */
object NotePageMetrics {
    const val A4_PDF_W = 595
    const val A4_PDF_H = 842
    const val A4_RATIO = A4_PDF_H.toFloat() / A4_PDF_W.toFloat() // 1.415126f

    fun pageWidthPx(ctx: Context): Int {
        val dm = ctx.resources.displayMetrics
        val portraitW = minOf(dm.widthPixels, dm.heightPixels)
        val margin = (24 * dm.density).toInt()
        return maxOf((280 * dm.density).toInt(), portraitW - margin)
    }

    fun pageHeightPx(ctx: Context): Int = (pageWidthPx(ctx) * A4_RATIO).roundToInt()

    fun pagePadPx(ctx: Context): Int = (18 * ctx.resources.displayMetrics.density).toInt()
}

enum class NoteExportFormat(
    val ext: String,
    val mime: String,
    val icon: String,
    val tint: Int
) {
    PDF("pdf", "application/pdf", "PDF", 0xFFEF4444.toInt()),
    PNG("png", "image/png", "PNG", 0xFF5B7CFA.toInt()),
    JPG("jpg", "image/jpeg", "JPG", 0xFF2DD4BF.toInt()),
    HTML("html", "text/html", "HTML", 0xFFF59E0B.toInt()),
    MD("md", "text/markdown", "MD", 0xFFA78BFA.toInt()),
    TXT("txt", "text/plain", "TXT", 0xFF22C55E.toInt())
}

object NoteExporter {
    fun fileNameFor(note: Note, format: NoteExportFormat): String {
        val raw = note.title.ifBlank { "note" }
        val clean = raw
            .trim()
            .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim('.', ' ', '_')
            .ifEmpty { "note" }
            .take(48)
        return "$clean.${format.ext}"
    }

    fun exportToUri(ctx: Context, store: Store, note: Note, doc: NoteDoc, format: NoteExportFormat, uri: Uri): Boolean {
        return try {
            val stream = ctx.contentResolver.openOutputStream(uri) ?: return false
            stream.use { exportToStream(ctx, store, note, doc, format, it) }
        } catch (_: Throwable) {
            Store.trimMemory(aggressive = true)
            false
        }
    }

    fun exportToCache(ctx: Context, store: Store, note: Note, doc: NoteDoc, format: NoteExportFormat): File? {
        return try {
            val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
            val existing = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
            if (existing.size > 20) {
                for (old in existing.drop(20)) old.delete()
            }
            val file = File(dir, fileNameFor(note, format))
            val ok = file.outputStream().use { exportToStream(ctx, store, note, doc, format, it) }
            if (ok) file else { file.delete(); null }
        } catch (_: Throwable) {
            Store.trimMemory(aggressive = true)
            null
        }
    }

    fun exportToStream(
        ctx: Context,
        store: Store,
        note: Note,
        doc: NoteDoc,
        format: NoteExportFormat,
        out: OutputStream
    ): Boolean {
        return try {
            when (format) {
                NoteExportFormat.PDF -> writePdf(ctx, store, note, doc, out)
                NoteExportFormat.PNG -> writeImage(ctx, store, note, doc, Bitmap.CompressFormat.PNG, 100, out)
                NoteExportFormat.JPG -> writeImage(ctx, store, note, doc, Bitmap.CompressFormat.JPEG, 92, out)
                NoteExportFormat.HTML -> {
                    out.write(buildHtml(store, note, doc).toByteArray(Charsets.UTF_8))
                    true
                }
                NoteExportFormat.MD -> {
                    out.write(buildMarkdown(store, note, doc).toByteArray(Charsets.UTF_8))
                    true
                }
                NoteExportFormat.TXT -> {
                    out.write(buildPlainText(doc).toByteArray(Charsets.UTF_8))
                    true
                }
            }
        } catch (_: Throwable) {
            Store.trimMemory(aggressive = true)
            false
        }
    }

    // ---------- Off-screen Page View Builder (matches NoteEditorActivity 1:1!) ----------
    private fun renderPageView(
        ctx: Context,
        store: Store,
        note: Note,
        page: NotePage,
        widthPx: Int,
        minHeightPx: Int
    ): View {
        val density = ctx.resources.displayMetrics.density
        val pad = NotePageMetrics.pagePadPx(ctx)
        val baseTf = store.typeface(note.font) ?: Typeface.DEFAULT

        val container = LinearLayout(ctx)
        container.orientation = LinearLayout.VERTICAL
        container.setBackgroundColor(note.bg)
        container.setPadding(pad, pad, pad, pad)
        container.minimumHeight = minHeightPx

        for (block in page.blocks) {
            when (block) {
                is TextBlock -> {
                    if (block.text.isEmpty() && page.blocks.size > 1) continue
                    val tv = TextView(ctx)
                    val sp = RichText.fromJson(block.text, block.spans, note.lineSpacing) { store.typeface(it) }
                    RichText.refreshTaskSpans(sp, C.PURPLE, note.fg)
                    tv.text = sp
                    tv.textSize = note.size
                    tv.setTextColor(note.fg)
                    tv.typeface = baseTf
                    tv.setLineSpacing(0f, note.lineSpacing)
                    val vPad = (2 * density).toInt()
                    tv.setPadding(0, vPad, 0, vPad)
                    val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    container.addView(tv, lp)
                }
                is TableBlock -> {
                    val tblView = buildStaticTableView(ctx, store, block, note, baseTf, widthPx - pad * 2)
                    val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    lp.topMargin = (6 * density).toInt()
                    lp.bottomMargin = (6 * density).toInt()
                    container.addView(tblView, lp)
                }
                is ImageBlock -> {
                    val imgView = buildStaticImageView(ctx, store, block, note, widthPx - pad * 2, baseTf)
                    if (imgView != null) {
                        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        lp.topMargin = (6 * density).toInt()
                        lp.bottomMargin = (8 * density).toInt()
                        container.addView(imgView, lp)
                    }
                }
            }
        }

        val wSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        container.measure(wSpec, hSpec)
        val finalH = maxOf(container.measuredHeight, minHeightPx)
        container.measure(wSpec, View.MeasureSpec.makeMeasureSpec(finalH, View.MeasureSpec.EXACTLY))
        container.layout(0, 0, widthPx, finalH)
        return container
    }

    fun buildStaticImageView(
        ctx: Context,
        store: Store,
        block: ImageBlock,
        note: Note,
        availWidthPx: Int,
        baseTf: Typeface
    ): View? {
        val bmp = store.noteImageBitmap(block.fileName) ?: return null
        val density = ctx.resources.displayMetrics.density
        var targetW = maxOf((48 * density).toInt(), (availWidthPx * block.widthPercent / 100f).roundToInt())
        val aspect = bmp.height.toFloat() / maxOf(1, bmp.width).toFloat()
        var targetH = maxOf((36 * density).toInt(), (targetW * aspect).roundToInt())
        if (note.pagedMode) {
            val maxImgH = (NotePageMetrics.pageHeightPx(ctx) - NotePageMetrics.pagePadPx(ctx) * 2 - (44 * density).toInt()).coerceAtLeast((120 * density).toInt())
            if (targetH > maxImgH) {
                targetH = maxImgH
                targetW = maxOf((48 * density).toInt(), (targetH / maxOf(0.05f, aspect)).roundToInt())
            }
        }

        val wrap = LinearLayout(ctx)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.gravity = when (block.align) {
            0 -> Gravity.START
            2 -> Gravity.END
            else -> Gravity.CENTER_HORIZONTAL
        }

        val iv = ImageView(ctx)
        iv.setImageBitmap(bmp)
        iv.scaleType = ImageView.ScaleType.FIT_XY
        if (block.rounded) {
            val rad = 10f * density
            iv.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, rad)
                }
            }
            iv.clipToOutline = true
        }
        wrap.addView(iv, LinearLayout.LayoutParams(targetW, targetH))

        if (block.caption.isNotBlank()) {
            val capTv = TextView(ctx)
            capTv.text = block.caption
            capTv.textSize = (note.size * 0.72f).coerceIn(10f, 20f)
            capTv.setTextColor(withAlpha(note.fg, 68))
            capTv.typeface = Typeface.create(baseTf, Typeface.ITALIC)
            capTv.gravity = when (block.align) {
                0 -> Gravity.START
                2 -> Gravity.END
                else -> Gravity.CENTER_HORIZONTAL
            }
            val clp = LinearLayout.LayoutParams(targetW, LinearLayout.LayoutParams.WRAP_CONTENT)
            clp.topMargin = (4 * density).toInt()
            wrap.addView(capTv, clp)
        }
        return wrap
    }

    fun buildStaticTableView(
        ctx: Context,
        store: Store,
        table: TableBlock,
        note: Note,
        baseTf: Typeface,
        availWidthPx: Int = 0
    ): View {
        table.normalize()
        val density = ctx.resources.displayMetrics.density
        val baseAvail = if (availWidthPx > 0) availWidthPx else (NotePageMetrics.pageWidthPx(ctx) - NotePageMetrics.pagePadPx(ctx) * 2)
        val targetW = maxOf((80 * density).roundToInt(), (baseAvail * table.tableWidthPercent / 100f).roundToInt())

        val grid = TableGridView(ctx, table, note, baseTf, fontResolver = { store.typeface(it) }, editable = false)
        if (table.tableWidthPercent >= 100) return grid

        val holder = LinearLayout(ctx)
        holder.orientation = LinearLayout.VERTICAL
        holder.gravity = when (table.tableAlign) {
            0 -> Gravity.START
            2 -> Gravity.END
            else -> Gravity.CENTER_HORIZONTAL
        }
        holder.addView(grid, LinearLayout.LayoutParams(targetW, LinearLayout.LayoutParams.WRAP_CONTENT))
        return holder
    }

    // ---------- PDF Export (A4 595 x 842 pt, exact 1:1 WYSIWYG with editor) ----------
    private fun writePdf(ctx: Context, store: Store, note: Note, doc: NoteDoc, out: OutputStream): Boolean {
        val pdfW = NotePageMetrics.A4_PDF_W
        val pdfH = NotePageMetrics.A4_PDF_H
        val renderW = NotePageMetrics.pageWidthPx(ctx)
        val a4RenderH = NotePageMetrics.pageHeightPx(ctx)
        val scale = pdfW.toFloat() / renderW.toFloat()

        val pdf = PdfDocument()
        try {
            var pdfPageNum = 1
            for (pIdx in doc.pages.indices) {
                val page = doc.pages[pIdx]
                val minH = if (note.pagedMode) a4RenderH else (renderW * 0.4f).toInt()
                val view = renderPageView(
                    ctx = ctx,
                    store = store,
                    note = note,
                    page = page,
                    widthPx = renderW,
                    minHeightPx = minH
                )
                val totalH = view.measuredHeight
                if (totalH <= a4RenderH + 6) {
                    val info = PdfDocument.PageInfo.Builder(pdfW, pdfH, pdfPageNum++).create()
                    val pdfPage = pdf.startPage(info)
                    val c = pdfPage.canvas
                    c.drawColor(note.bg)
                    c.save()
                    c.scale(scale, scale)
                    view.draw(c)
                    c.restore()
                    pdf.finishPage(pdfPage)
                } else {
                    // Slice tall continuous or overflowing content across exact A4 pages
                    var offsetY = 0
                    while (offsetY < totalH) {
                        val info = PdfDocument.PageInfo.Builder(pdfW, pdfH, pdfPageNum++).create()
                        val pdfPage = pdf.startPage(info)
                        val c = pdfPage.canvas
                        c.drawColor(note.bg)
                        c.save()
                        c.scale(scale, scale)
                        c.translate(0f, -offsetY.toFloat())
                        view.draw(c)
                        c.restore()
                        pdf.finishPage(pdfPage)
                        offsetY += a4RenderH
                        if (pdfPageNum > 80) break
                    }
                }
            }
            pdf.writeTo(out)
            return true
        } finally {
            pdf.close()
        }
    }

    // ---------- Image Export (PNG / JPG — laid out at exact canonical A4 width, rendered crisply at 1080px+) ----------
    private fun writeImage(
        ctx: Context,
        store: Store,
        note: Note,
        doc: NoteDoc,
        format: Bitmap.CompressFormat,
        quality: Int,
        out: OutputStream
    ): Boolean {
        val density = ctx.resources.displayMetrics.density
        val pageW = NotePageMetrics.pageWidthPx(ctx)
        val a4H = NotePageMetrics.pageHeightPx(ctx)
        val pageMargin = if (note.pagedMode && doc.pages.size > 1) (16 * density).toInt() else 0
        val pageGap = (20 * density).toInt()
        val logicalW = pageW + pageMargin * 2

        val views = ArrayList<View>(doc.pages.size)
        var logicalH = pageMargin
        for (pIdx in doc.pages.indices) {
            val minH = if (note.pagedMode) a4H else (pageW * 0.45f).toInt()
            val v = renderPageView(
                ctx = ctx,
                store = store,
                note = note,
                page = doc.pages[pIdx],
                widthPx = pageW,
                minHeightPx = minH
            )
            views.add(v)
            logicalH += v.measuredHeight
            if (pIdx < doc.pages.lastIndex) logicalH += pageGap
        }
        logicalH += pageMargin

        val lowRam = Runtime.getRuntime().maxMemory() < 280L * 1024L * 1024L
        val maxScale = if (lowRam) 1.5f else 2f
        val desiredScale = maxOf(1f, 1080f / logicalW.toFloat()).coerceAtMost(maxScale)
        val maxBmpH = if (lowRam) 9000 else 14000
        var scale = if (logicalH * desiredScale > maxBmpH) maxBmpH.toFloat() / logicalH.toFloat() else desiredScale
        val cfg = if (format == Bitmap.CompressFormat.JPEG) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888

        var bmp: Bitmap? = null
        for (attempt in 0..2) {
            val bmpW = maxOf(1, (logicalW * scale).roundToInt())
            val bmpH = maxOf(1, (logicalH * scale).roundToInt())
            try {
                bmp = Bitmap.createBitmap(bmpW, bmpH, cfg)
                break
            } catch (_: OutOfMemoryError) {
                Store.trimMemory(aggressive = true)
                T9Engine.trimSharedCaches(aggressive = true)
                scale *= 0.68f
            }
        }
        val finalBmp = bmp ?: return false
        try {
            val canvas = Canvas(finalBmp)
            val deskBg = if (pageMargin > 0) blendColor(note.bg, contrast(note.bg), 0.10f) else note.bg
            canvas.drawColor(deskBg)
            canvas.save()
            canvas.scale(scale, scale)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = maxOf(1.5f, density)
                color = withAlpha(contrast(note.bg), 22)
            }

            var y = pageMargin.toFloat()
            for (v in views) {
                canvas.save()
                canvas.translate(pageMargin.toFloat(), y)
                v.draw(canvas)
                if (pageMargin > 0) {
                    canvas.drawRect(0f, 0f, v.measuredWidth.toFloat(), v.measuredHeight.toFloat(), borderPaint)
                }
                canvas.restore()
                y += v.measuredHeight + pageGap
            }
            canvas.restore()
            return finalBmp.compress(format, quality, out)
        } finally {
            finalBmp.recycle()
        }
    }

    // ---------- HTML Export (note.title only in <head><title>, never inside note body) ----------
    private fun buildHtml(store: Store, note: Note, doc: NoteDoc): String {
        val bgHex = RichText.hexColor(note.bg)
        val fgHex = RichText.hexColor(note.fg)
        val borderHex = RichText.hexColor(blendColor(note.bg, note.fg, 0.25f))
        val hdrHex = RichText.hexColor(blendColor(note.bg, note.fg, 0.12f))
        val stripeHex = RichText.hexColor(blendColor(note.bg, note.fg, 0.05f))

        return buildString {
            append("<!DOCTYPE html>\n<html lang=\"und\"><head><meta charset=\"UTF-8\">\n")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n")
            append("<title>").append(RichText.escapeHtml(note.title.ifBlank { "Note" })).append("</title>\n")
            append("<style>")
            append("body{margin:0;padding:24px;background:").append(bgHex).append(";color:").append(fgHex)
            append(";font-family:sans-serif;font-size:").append(note.size.toInt()).append("px;line-height:")
            append(String.format(java.util.Locale.US, "%.2f", note.lineSpacing)).append(";}")
            append(".page{max-width:794px;margin:0 auto 24px auto;padding:24px;background:").append(bgHex)
            if (note.pagedMode) append(";min-height:1123px;box-sizing:border-box;border:1px solid ").append(borderHex).append(";border-radius:10px;page-break-after:always;")
            append("}p,h1,h2,h3,h4{margin:0 0 8px 0;}")
            append("table{width:100%;border-collapse:collapse;margin:12px 0;}")
            append("th,td{padding:8px 10px;border:1px solid ").append(borderHex).append(";}")
            append("th{background:").append(hdrHex).append(";font-weight:bold;}")
            append("tr:nth-child(even) td{background:").append(stripeHex).append(";}")
            append("</style></head><body>\n")

            for (pIdx in doc.pages.indices) {
                append("<div class=\"page\">\n")
                for (b in doc.pages[pIdx].blocks) {
                    when (b) {
                        is TextBlock -> {
                            val sp = RichText.fromJson(b.text, b.spans, note.lineSpacing) { store.typeface(it) }
                            val html = RichText.toHtml(sp, note.lineSpacing)
                            if (html.isNotEmpty()) append(html)
                        }
                        is TableBlock -> {
                            b.normalize()
                            val alignCss = when (b.align) {
                                1 -> "center"
                                2 -> "right"
                                else -> "left"
                            }
                            val marginCss = when (b.tableAlign) {
                                0 -> "12px auto 12px 0"
                                2 -> "12px 0 12px auto"
                                else -> "12px auto"
                            }
                            val fsPx = b.effectiveFontSize(note.size).roundToInt()
                            append("<table style=\"width:").append(b.tableWidthPercent)
                                .append("%;margin:").append(marginCss)
                                .append(";text-align:").append(alignCss)
                                .append(";font-size:").append(fsPx).append("px;\">\n")
                            val sumW = b.colWeights.sum().coerceAtLeast(0.01f)
                            append("<colgroup>")
                            for (w in b.colWeights) {
                                val pct = String.format(java.util.Locale.US, "%.2f", (w / sumW) * 100f)
                                append("<col style=\"width:").append(pct).append("%;\">")
                            }
                            append("</colgroup>\n")
                            b.rows.forEachIndexed { rIdx, row ->
                                val rh = b.rowHeightsDp.getOrElse(rIdx) { 0 }
                                if (rh > 0) append("<tr style=\"height:").append(rh).append("px;\">") else append("<tr>")
                                val tag = if (b.hasHeader && rIdx == 0) "th" else "td"
                                for (cIdx in row.indices) {
                                    if (b.isHiddenByMerge(rIdx, cIdx)) continue
                                    val m = b.mergeAt(rIdx, cIdx)
                                    val cst = b.styleAt(rIdx, cIdx)
                                    val cStyles = mutableListOf<String>()
                                    if (cst != null) {
                                        if (cst.bgColor != 0) cStyles.add("background-color:${RichText.hexColor(cst.bgColor)}")
                                        if (cst.fgColor != 0) cStyles.add("color:${RichText.hexColor(cst.fgColor)}")
                                        if (cst.sizeSp > 0) cStyles.add("font-size:${cst.sizeSp}px")
                                        if (cst.bold == 1) cStyles.add("font-weight:bold")
                                        else if (cst.bold == 0) cStyles.add("font-weight:normal")
                                        if (cst.italic == 1) cStyles.add("font-style:italic")
                                        if (cst.underline == 1 && cst.strike == 1) cStyles.add("text-decoration:underline line-through")
                                        else if (cst.underline == 1) cStyles.add("text-decoration:underline")
                                        else if (cst.strike == 1) cStyles.add("text-decoration:line-through")
                                        when (cst.align) {
                                            0 -> cStyles.add("text-align:left")
                                            1 -> cStyles.add("text-align:center")
                                            2 -> cStyles.add("text-align:right")
                                        }
                                    }
                                    append("<").append(tag)
                                    if (m != null && m.colSpan > 1) append(" colspan=\"").append(m.colSpan).append("\"")
                                    if (m != null && m.rowSpan > 1) append(" rowspan=\"").append(m.rowSpan).append("\"")
                                    if (cStyles.isNotEmpty()) append(" style=\"").append(cStyles.joinToString(";")).append("\"")
                                    append(">")
                                    val csp = RichText.fromJson(row[cIdx], b.spansAt(rIdx, cIdx), note.lineSpacing) { store.typeface(it) }
                                    append(RichText.toHtml(csp, note.lineSpacing))
                                    append("</").append(tag).append(">")
                                }
                                append("</tr>\n")
                            }
                            append("</table>\n")
                        }
                        is ImageBlock -> {
                            val imgFile = store.noteImageFile(b.fileName)
                            if (imgFile.isFile) {
                                val bytes = try { imgFile.readBytes() } catch (_: Exception) { null }
                                if (bytes != null && bytes.isNotEmpty()) {
                                    val mime = if (b.fileName.endsWith(".png", ignoreCase = true)) "image/png" else "image/jpeg"
                                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                    val alignCss = when (b.align) {
                                        0 -> "left"
                                        2 -> "right"
                                        else -> "center"
                                    }
                                    val radCss = if (b.rounded) "border-radius:10px;" else ""
                                    append("<div style=\"text-align:").append(alignCss).append(";margin:10px 0;\">")
                                    append("<img src=\"data:").append(mime).append(";base64,").append(b64)
                                    append("\" style=\"max-width:100%;width:").append(b.widthPercent).append("%;").append(radCss).append("\">")
                                    if (b.caption.isNotBlank()) {
                                        append("<div style=\"font-size:0.8em;opacity:0.7;font-style:italic;margin-top:4px;\">")
                                        append(RichText.escapeHtml(b.caption)).append("</div>")
                                    }
                                    append("</div>\n")
                                }
                            }
                        }
                    }
                }
                append("</div>\n")
            }
            append("</body></html>")
        }
    }

    // ---------- Markdown Export (pure note body, no title) ----------
    private fun buildMarkdown(store: Store, note: Note, doc: NoteDoc): String = buildString {
        doc.pages.forEachIndexed { pIdx, page ->
            if (pIdx > 0) append("\n---\n\n")
            for (b in page.blocks) {
                when (b) {
                    is TextBlock -> {
                        val sp = RichText.fromJson(b.text, b.spans, note.lineSpacing) { store.typeface(it) }
                        val md = RichText.toMarkdown(sp).trim()
                        if (md.isNotEmpty()) append(md).append("\n\n")
                    }
                    is TableBlock -> {
                        b.normalize()
                        val cols = b.colCount()
                        val sepCell = when (b.align) {
                            1 -> ":---:"
                            2 -> "---:"
                            else -> "---"
                        }
                        b.rows.forEachIndexed { rIdx, row ->
                            append("| ")
                            val mdCells = row.indices.map { cIdx ->
                                val csp = RichText.fromJson(row[cIdx], b.spansAt(rIdx, cIdx), note.lineSpacing) { store.typeface(it) }
                                RichText.toMarkdown(csp).trim().replace("|", "\\|").replace("\n", " ")
                            }
                            append(mdCells.joinToString(" | "))
                            append(" |\n")
                            if (rIdx == 0) {
                                append("| ")
                                append(List(cols) { sepCell }.joinToString(" | "))
                                append(" |\n")
                            }
                        }
                        append("\n")
                    }
                    is ImageBlock -> {
                        val alt = b.caption.ifBlank { b.fileName }
                        append("![").append(alt).append("](").append(b.fileName).append(")\n\n")
                    }
                }
            }
        }
    }.trimEnd() + "\n"

    // ---------- Plain Text Export (pure note body, no title) ----------
    private fun buildPlainText(doc: NoteDoc): String = buildString {
        doc.pages.forEachIndexed { pIdx, page ->
            if (pIdx > 0) append("\n----------\n\n")
            for (b in page.blocks) {
                val txt = when (b) {
                    is TextBlock -> b.text.trim()
                    is TableBlock -> b.plainText()
                    is ImageBlock -> b.caption.trim()
                }
                if (txt.isNotEmpty()) append(txt).append("\n\n")
            }
        }
    }.trimEnd() + "\n"
}
