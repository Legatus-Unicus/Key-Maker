package app.keymaker

import android.annotation.TargetApi
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import java.io.File
import kotlin.math.ceil

object IthkuilScriptRenderer {

    /**
     * Converts romanized New Ithkuil text into `IthkuilBasic.ttf` morpho-phonemic
     * (or alphabetic) script glyph sequences.
     */
    fun convertToScript(rawInput: String, alphabeticMode: Boolean = false): String =
        IthkuilScriptConverter.convertText(rawInput, forceAlphabetic = alphabeticMode)

    fun renderToPngFile(ctx: Context, scriptText: String, typeface: Typeface?): File? {
        val clean = scriptText.trim()
        if (clean.isEmpty()) return null
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        pruneOldImages(dir)

        // Render at crisp HD resolution so glyphs and fine diacritics stay razor-sharp
        // even when zoomed or scaled inside messaging apps and notes.
        val maxContentW = 2160
        val maxBmpW = 2400
        val maxBmpH = 3600
        var fontSizePx = when {
            clean.length <= 24 -> 260f
            clean.length <= 80 -> 220f
            else -> 180f
        }

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.DEV_KERN_TEXT_FLAG).apply {
            color = 0xFF111827.toInt()
            isDither = true
            if (typeface != null) this.typeface = typeface
        }

        fun buildLayout(sz: Float): StaticLayout {
            paint.textSize = sz
            val lines = clean.split('\n')
            var maxLineW = 0f
            for (ln in lines) {
                val w = paint.measureText(if (ln.isEmpty()) " " else ln)
                if (w > maxLineW) maxLineW = w
            }
            val lw = ceil(maxLineW.toDouble()).toInt().coerceIn(220, maxContentW)
            val spacingAdd = sz * 0.16f
            @Suppress("DEPRECATION")
            return if (Build.VERSION.SDK_INT >= 23) {
                StaticLayout.Builder.obtain(clean, 0, clean.length, paint, lw)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(spacingAdd, 1.18f)
                    .setIncludePad(true)
                    .build()
            } else {
                StaticLayout(clean, paint, lw, Layout.Alignment.ALIGN_CENTER, 1.18f, spacingAdd, true)
            }
        }

        var layout = buildLayout(fontSizePx)
        while (layout.height + 220 > maxBmpH && fontSizePx > 96f) {
            fontSizePx = (fontSizePx * 0.82f).coerceAtLeast(96f)
            layout = buildLayout(fontSizePx)
        }

        val padX = (fontSizePx * 0.48f).toInt().coerceIn(64, 128)
        val padY = (fontSizePx * 0.44f).toInt().coerceIn(64, 120)
        val bmpW = (layout.width + padX * 2).coerceIn(480, maxBmpW)
        val bmpH = (layout.height + padY * 2).coerceIn(300, maxBmpH)

        var bmp: Bitmap? = null
        return try {
            bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(0x00000000)

            val cardRect = RectF(4f, 4f, bmpW - 4f, bmpH - 4f)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                style = Paint.Style.FILL
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x22000000
                style = Paint.Style.STROKE
                strokeWidth = 4f
            }
            val corner = (minOf(bmpW, bmpH) * 0.14f).coerceIn(36f, 64f)
            canvas.drawRoundRect(cardRect, corner, corner, bgPaint)
            canvas.drawRoundRect(cardRect, corner, corner, borderPaint)

            val drawX = (bmpW - layout.width) / 2f
            val drawY = (bmpH - layout.height) / 2f
            canvas.save()
            canvas.translate(drawX, drawY)
            layout.draw(canvas)
            canvas.restore()

            val outFile = File(dir, "ithkuil_${System.currentTimeMillis()}.png")
            outFile.outputStream().use { os ->
                if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, os)) return null
            }
            outFile
        } catch (_: Throwable) {
            Store.trimMemory(aggressive = true)
            null
        } finally {
            bmp?.recycle()
        }
    }

    private fun pruneOldImages(dir: File) {
        try {
            val files = dir.listFiles { f -> f.isFile && f.name.startsWith("ithkuil_") && f.name.endsWith(".png") }
                ?: return
            if (files.size <= 10) return
            files.sortByDescending { it.lastModified() }
            for (i in 10 until files.size) {
                files[i].delete()
            }
        } catch (_: Exception) {
        }
    }

    fun tryCommitPng(
        ctx: Context,
        ic: InputConnection?,
        editorInfo: EditorInfo?,
        uri: Uri
    ): Boolean {
        if (ic == null || editorInfo == null) return false
        if (Build.VERSION.SDK_INT < 25) return false
        return Api25CommitHelper.commitPng(ctx, ic, editorInfo, uri)
    }

    fun sharePngFallback(ctx: Context, fileName: String, uri: Uri): Boolean {
        return try {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(fileName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(share, tr("Отправить изображение Iţkuil")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(chooser)
            true
        } catch (_: Exception) {
            false
        }
    }

    @TargetApi(25)
    private object Api25CommitHelper {
        fun commitPng(ctx: Context, ic: InputConnection, editorInfo: EditorInfo, uri: Uri): Boolean {
            val mimes = editorInfo.contentMimeTypes ?: return false
            val acceptsPng = mimes.any { m ->
                val low = m.lowercase()
                low == "image/png" || low == "image/*" || low == "*/*"
            }
            if (!acceptsPng) return false
            val pkg = editorInfo.packageName
            if (!pkg.isNullOrEmpty()) {
                try {
                    ctx.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {
                }
            }
            val desc = ClipDescription("Iţkuil", arrayOf("image/png"))
            val info = InputContentInfo(uri, desc, null)
            return try {
                ic.commitContent(info, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
            } catch (_: Exception) {
                false
            }
        }
    }
}
