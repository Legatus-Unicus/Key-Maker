package app.keymaker

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.Layout
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class NoteEditorActivity : Activity() {
    companion object {
        private val WORD_SIZES = intArrayOf(
            8, 9, 10, 11,
            12, 14, 16, 18,
            20, 22, 24, 26,
            28, 36, 48, 72
        )
        private const val MIN_SIZE = 6
        private const val MAX_SIZE = 120
    }

    private class NoteEditText(ctx: Context) : EditText(ctx) {
        var onSelectionChangeListener: (() -> Unit)? = null

        override fun onSelectionChanged(selStart: Int, selEnd: Int) {
            super.onSelectionChanged(selStart, selEnd)
            onSelectionChangeListener?.invoke()
        }
    }

    private lateinit var store: Store
    private lateinit var note: Note
    private lateinit var titleEt: EditText
    private lateinit var bodyEt: NoteEditText
    private lateinit var sheet: LinearLayout
    private lateinit var fontBtn: TextView
    private lateinit var sizeBtn: TextView
    private var deleted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initTheme()
        window.statusBarColor = C.BG
        window.navigationBarColor = C.BG
        store = Store(this)
        val id = intent.getStringExtra("id") ?: run { finish(); return }
        note = store.note(id) ?: Note(id, "", "", store.fontNames().firstOrNull(), System.currentTimeMillis())

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)

        val bar = LinearLayout(this)
        bar.setPadding(dp(6), dp(8), dp(6), dp(8))
        fun add(v: View) {
            bar.addView(v, lp(WRAP, WRAP, 0f, 3))
        }
        add(fmt("B", Typeface.BOLD, 0) { withSel { ed, s, e -> RichText.toggle(ed, s, e, "b") } })
        add(fmt("I", Typeface.ITALIC, 0) { withSel { ed, s, e -> RichText.toggle(ed, s, e, "i") } })
        add(fmt("U", Typeface.NORMAL, Paint.UNDERLINE_TEXT_FLAG) { withSel { ed, s, e -> RichText.toggle(ed, s, e, "u") } })
        add(fmt("S", Typeface.NORMAL, Paint.STRIKE_THRU_TEXT_FLAG) { withSel { ed, s, e -> RichText.toggle(ed, s, e, "x") } })
        add(fmt("⇤", Typeface.NORMAL, 0) { align(Layout.Alignment.ALIGN_NORMAL) })
        add(fmt("↔", Typeface.NORMAL, 0) { align(Layout.Alignment.ALIGN_CENTER) })
        add(fmt("⇥", Typeface.NORMAL, 0) { align(Layout.Alignment.ALIGN_OPPOSITE) })
        add(fmt("A●", Typeface.BOLD, 0) { pickTextColor() })
        sizeBtn = fmt("", Typeface.BOLD, 0) { pickTextSize() }
        sizeBtn.minWidth = dp(58)
        add(sizeBtn)
        add(fmt("•", Typeface.NORMAL, 0) { RichText.toggleList(bodyEt.text, selS(), selE(), false) })
        add(fmt("1.", Typeface.NORMAL, 0) { RichText.toggleList(bodyEt.text, selS(), selE(), true) })
        fontBtn = button("") { pickFont() }
        add(fontBtn)
        add(button("Лист ●") {
            pickColor("Цвет листа", note.bg) { c ->
                note.bg = c
                note.fg = contrast(c)
                applyAppearance()
            }
        })
        add(button("Копировать") {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("note", bodyEt.text.toString()))
            Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show()
        })
        add(button("Удалить", C.RED) {
            confirm("Удалить заметку?") { store.deleteNote(note.id); deleted = true; finish() }
        })
        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        hs.addView(bar)
        root.addView(hs, LinearLayout.LayoutParams(MATCH, WRAP))

        sheet = LinearLayout(this)
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(dp(16), dp(12), dp(16), dp(12))
        titleEt = EditText(this)
        titleEt.hint = "Название"
        titleEt.textSize = 24f
        titleEt.setTypeface(titleEt.typeface, Typeface.BOLD)
        titleEt.setBackgroundColor(Color.TRANSPARENT)
        titleEt.setText(note.title)
        titleEt.setSingleLine(true)
        sheet.addView(titleEt, lp())

        bodyEt = NoteEditText(this)
        bodyEt.hint = "Пишите здесь…"
        bodyEt.gravity = Gravity.TOP
        bodyEt.setBackgroundColor(Color.TRANSPARENT)
        bodyEt.setText(RichText.fromJson(note.text, note.spans))
        bodyEt.onSelectionChangeListener = { updateSizeBtn() }
        sheet.addView(bodyEt, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(sheet, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(root)
        applyAppearance()
    }

    private fun fmt(text: String, style: Int, flags: Int, act: () -> Unit): TextView {
        val b = button(text, C.SURFACE2, C.TEXT, act)
        b.setTypeface(null, style)
        b.minWidth = dp(44)
        if (flags != 0) b.paintFlags = b.paintFlags or flags
        return b
    }

    private fun selS(): Int = maxOf(0, minOf(bodyEt.selectionStart, bodyEt.selectionEnd))
    private fun selE(): Int = maxOf(0, maxOf(bodyEt.selectionStart, bodyEt.selectionEnd))

    private fun withSel(act: (Editable, Int, Int) -> Unit) {
        val s = selS()
        val e = selE()
        if (s == e) {
            Toast.makeText(this, "Сначала выделите текст", Toast.LENGTH_SHORT).show()
            return
        }
        act(bodyEt.text, s, e)
    }

    private fun align(a: Layout.Alignment) {
        RichText.setAlign(bodyEt.text, selS(), selE(), a)
    }

    private fun pickTextColor() {
        val s = selS()
        val e = selE()
        pickColor("Цвет текста", note.fg) { c ->
            if (s != e) {
                val len = bodyEt.text.length
                val cs = s.coerceIn(0, len)
                val ce = e.coerceIn(0, len)
                if (ce > cs) RichText.setColor(bodyEt.text, cs, ce, c)
            } else {
                note.fg = c
                applyAppearance()
            }
        }
    }

    private fun currentSize(): Int {
        if (!::bodyEt.isInitialized) return note.size.toInt()
        val s = selS()
        val e = selE()
        return RichText.sizeAt(bodyEt.text, s, e, note.size.toInt())
    }

    private fun updateSizeBtn() {
        if (!::sizeBtn.isInitialized) return
        val sz = currentSize()
        sizeBtn.text = if (sz > 0) "" + sz + " ▾" else "— ▾"
    }

    private fun applySizeValue(size: Int, s: Int, e: Int, applyToAll: Boolean) {
        val clamped = size.coerceIn(MIN_SIZE, MAX_SIZE)
        if (s != e && !applyToAll) {
            val len = bodyEt.text.length
            val cs = s.coerceIn(0, len)
            val ce = e.coerceIn(0, len)
            if (ce > cs) RichText.setSize(bodyEt.text, cs, ce, clamped)
        } else {
            if (applyToAll) RichText.clearSize(bodyEt.text, 0, bodyEt.text.length)
            note.size = clamped.toFloat()
            applyAppearance()
        }
        updateSizeBtn()
    }

    private fun pickTextSize() {
        val s = selS()
        val e = selE()
        val hasSel = s != e
        val cur = currentSize()
        val initialVal = if (cur > 0) cur else note.size.toInt()

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(18), dp(8), dp(18), dp(8))

        val hintText = if (hasSel) {
            "Размер для выделенного фрагмента (в пунктах)"
        } else {
            "Размер шрифта заметки (выделите текст, чтобы менять отдельный фрагмент)"
        }
        col.addView(label(hintText, 12f, C.MUTED))

        val numEt = input("$MIN_SIZE–$MAX_SIZE", if (cur > 0) cur.toString() else "")
        numEt.inputType = InputType.TYPE_CLASS_NUMBER
        numEt.gravity = Gravity.CENTER
        numEt.setSingleLine(true)
        numEt.imeOptions = EditorInfo.IME_ACTION_DONE
        numEt.setSelection(numEt.text.length)

        val previewCard = LinearLayout(this)
        previewCard.orientation = LinearLayout.VERTICAL
        previewCard.gravity = Gravity.CENTER
        previewCard.setPadding(dp(12), dp(8), dp(12), dp(8))
        previewCard.background = rounded(note.bg, 12)
        val previewTv = TextView(this)
        previewTv.text = "АаБбВв 123"
        previewTv.setTextColor(note.fg)
        previewTv.gravity = Gravity.CENTER
        previewTv.maxLines = 1
        val tf = store.typeface(note.font)
        if (tf != null) previewTv.typeface = tf
        previewCard.addView(previewTv, lp())

        fun refreshPreview(sz: Int) {
            previewTv.textSize = sz.coerceIn(8, 48).toFloat()
        }
        refreshPreview(initialVal)

        numEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(cs: CharSequence?, st: Int, cnt: Int, aft: Int) {}
            override fun onTextChanged(cs: CharSequence?, st: Int, bef: Int, cnt: Int) {}
            override fun afterTextChanged(ed: Editable?) {
                val v = ed?.toString()?.trim()?.toIntOrNull()
                if (v != null && v in MIN_SIZE..MAX_SIZE) refreshPreview(v)
            }
        })

        fun stepNum(delta: Int) {
            val base = numEt.text.toString().trim().toIntOrNull() ?: initialVal
            val next = (base + delta).coerceIn(MIN_SIZE, MAX_SIZE)
            numEt.setText(next.toString())
            numEt.setSelection(numEt.text.length)
            refreshPreview(next)
        }

        val inputRow = LinearLayout(this)
        inputRow.gravity = Gravity.CENTER_VERTICAL
        val minusBtn = button("−") { stepNum(-1) }
        minusBtn.minWidth = dp(48)
        val plusBtn = button("+") { stepNum(1) }
        plusBtn.minWidth = dp(48)
        inputRow.addView(minusBtn, lp(WRAP, WRAP, 0f, 3))
        inputRow.addView(numEt, lp(0, WRAP, 1f, 3))
        inputRow.addView(plusBtn, lp(WRAP, WRAP, 0f, 3))
        col.addView(inputRow, lp(top = 8))

        col.addView(previewCard, lp(top = 8))
        col.addView(label("Стандартные размеры:", 13f, C.PURPLE, true), lp(top = 10))

        var dlg: AlertDialog? = null

        var i = 0
        while (i < WORD_SIZES.size) {
            val rowViews = mutableListOf<View>()
            for (j in 0 until 4) {
                if (i + j < WORD_SIZES.size) {
                    val sz = WORD_SIZES[i + j]
                    val isCur = sz == cur
                    val b = button(
                        sz.toString(),
                        if (isCur) C.PURPLE else C.SURFACE2,
                        if (isCur) C.KEY_TEXT else C.TEXT
                    ) {
                        applySizeValue(sz, s, e, false)
                        dlg?.dismiss()
                    }
                    b.textSize = 15f
                    b.setPadding(dp(6), dp(10), dp(6), dp(10))
                    rowViews.add(b)
                }
            }
            col.addView(btnRow(*rowViews.toTypedArray()), lp(top = 3))
            i += 4
        }

        fun applyFromInput(applyToAll: Boolean): Boolean {
            val raw = numEt.text.toString().trim()
            val parsed = if (raw.isEmpty() && applyToAll) initialVal else raw.toIntOrNull()
            if (parsed == null || parsed !in MIN_SIZE..MAX_SIZE) {
                Toast.makeText(this, "Введите число от $MIN_SIZE до $MAX_SIZE", Toast.LENGTH_SHORT).show()
                return false
            }
            applySizeValue(parsed, s, e, applyToAll)
            return true
        }

        numEt.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                if (applyFromInput(false)) dlg?.dismiss()
                true
            } else {
                false
            }
        }

        val sv = ScrollView(this)
        sv.addView(col)

        val builder = AlertDialog.Builder(this, C.DIALOG)
            .setTitle(if (hasSel) "Размер выделенного текста" else "Размер текста")
            .setView(sv)
            .setPositiveButton("Применить") { _, _ ->
                applyFromInput(false)
            }
            .setNegativeButton("Отмена", null)

        if (hasSel) {
            builder.setNeutralButton("Сбросить") { _, _ ->
                val len = bodyEt.text.length
                val cs = s.coerceIn(0, len)
                val ce = e.coerceIn(0, len)
                if (ce > cs) RichText.clearSize(bodyEt.text, cs, ce)
                updateSizeBtn()
            }
        } else if (RichText.hasSizeSpans(bodyEt.text)) {
            builder.setNeutralButton("Ко всему тексту") { _, _ ->
                applyFromInput(true)
            }
        }

        dlg = builder.create()
        dlg?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        dlg?.show()
    }

    private fun applyAppearance() {
        sheet.setBackgroundColor(note.bg)
        titleEt.setTextColor(note.fg)
        titleEt.setHintTextColor(withAlpha(note.fg, 45))
        bodyEt.setTextColor(note.fg)
        bodyEt.setHintTextColor(withAlpha(note.fg, 45))
        bodyEt.textSize = note.size
        fontBtn.text = "Шрифт: " + (note.font ?: "системный")
        val tf = store.typeface(note.font)
        bodyEt.typeface = tf ?: Typeface.DEFAULT
        updateSizeBtn()
    }

    private fun pickFont() {
        val names = store.fontNames()
        val items = (listOf("Системный шрифт") + names).toTypedArray()
        AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Шрифт заметки")
            .setItems(items) { _, which ->
                note.font = if (which == 0) null else names[which - 1]
                applyAppearance()
            }.show()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.enter_back, R.anim.exit_back)
    }

    override fun onPause() {
        super.onPause()
        if (!::bodyEt.isInitialized || deleted) return
        note.title = titleEt.text.toString()
        note.text = bodyEt.text.toString()
        note.spans = RichText.toJson(bodyEt.text)
        if (note.title.isBlank() && note.text.isBlank()) {
            store.deleteNote(note.id)
        } else {
            note.time = System.currentTimeMillis()
            store.saveNote(note)
        }
    }
}
