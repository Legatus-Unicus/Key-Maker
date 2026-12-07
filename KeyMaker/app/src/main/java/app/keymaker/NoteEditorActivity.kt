package app.keymaker

import android.app.Activity
import android.app.Dialog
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
    private lateinit var folderBtn: TextView
    private lateinit var sizeBtn: TextView
    private lateinit var resetStyleBtn: TextView
    private var deleted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initTheme()
        window.statusBarColor = C.BG
        window.navigationBarColor = C.BG
        store = Store(this)
        val id = intent.getStringExtra("id") ?: run { finish(); return }
        val initFolderId = intent.getStringExtra("folderId")?.ifEmpty { null }
        val globalStyle = store.globalNoteStyle()
        val existing = store.note(id)
        note = if (existing != null) {
            if (!existing.customStyle) {
                existing.bg = globalStyle.bg
                existing.fg = globalStyle.fg
                existing.size = globalStyle.size
                existing.font = globalStyle.font
            }
            existing
        } else {
            Note(
                id = id,
                title = "",
                text = "",
                font = globalStyle.font,
                time = System.currentTimeMillis(),
                bg = globalStyle.bg,
                fg = globalStyle.fg,
                size = globalStyle.size,
                spans = "[]",
                customStyle = false,
                folderId = initFolderId
            )
        }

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
        folderBtn = button("") { pickFolder() }
        add(folderBtn)
        add(button(tr("Лист ●")) {
            pickColor(tr("Цвет листа"), note.bg) { c ->
                note.customStyle = true
                note.bg = c
                note.fg = contrast(c)
                applyAppearance()
            }
        })
        resetStyleBtn = button(tr("🌐 Общий стиль"), C.BLUE) {
            val gs = store.globalNoteStyle()
            note.customStyle = false
            note.bg = gs.bg
            note.fg = gs.fg
            note.size = gs.size
            note.font = gs.font
            applyAppearance()
            Toast.makeText(this, tr("Применены общие настройки заметок"), Toast.LENGTH_SHORT).show()
        }
        add(resetStyleBtn)
        add(button(tr("Копировать")) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("note", bodyEt.text.toString()))
            Toast.makeText(this, tr("Скопировано"), Toast.LENGTH_SHORT).show()
        })
        add(button(tr("Удалить"), C.RED) {
            confirm(tr("Удалить заметку?")) { store.deleteNote(note.id); deleted = true; finish() }
        })
        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        hs.addView(bar)
        root.addView(hs, LinearLayout.LayoutParams(MATCH, WRAP))

        sheet = LinearLayout(this)
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(dp(16), dp(12), dp(16), dp(12))
        titleEt = EditText(this)
        titleEt.hint = tr("Название")
        titleEt.textSize = 24f
        titleEt.setTypeface(titleEt.typeface, Typeface.BOLD)
        titleEt.setBackgroundColor(Color.TRANSPARENT)
        titleEt.setText(note.title)
        titleEt.setSingleLine(true)
        titleEt.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        sheet.addView(titleEt, lp())

        bodyEt = NoteEditText(this)
        bodyEt.hint = tr("Пишите здесь…")
        bodyEt.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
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
            Toast.makeText(this, tr("Сначала выделите текст"), Toast.LENGTH_SHORT).show()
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
        pickColor(tr("Цвет текста"), note.fg) { c ->
            if (s != e) {
                val len = bodyEt.text.length
                val cs = s.coerceIn(0, len)
                val ce = e.coerceIn(0, len)
                if (ce > cs) RichText.setColor(bodyEt.text, cs, ce, c)
            } else {
                note.customStyle = true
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
            note.customStyle = true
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
            tr("Размер для выделенного фрагмента (в пунктах)")
        } else {
            tr("Размер шрифта заметки (выделите текст, чтобы менять отдельный фрагмент)")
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
        col.addView(label(tr("Стандартные размеры:"), 13f, C.PURPLE, true), lp(top = 10))

        var dlg: Dialog? = null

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
                Toast.makeText(this, tr("Введите число от {0} до {1}", MIN_SIZE, MAX_SIZE), Toast.LENGTH_SHORT).show()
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

        col.setPadding(0, dp(2), 0, dp(4))
        val actions = mutableListOf<SheetAction>()
        actions.add(SheetAction(tr("Применить"), C.BLUE) { applyFromInput(false) })
        if (hasSel) {
            actions.add(SheetAction(tr("Сбросить размер"), C.RED, outline = true) {
                val len = bodyEt.text.length
                val cs = s.coerceIn(0, len)
                val ce = e.coerceIn(0, len)
                if (ce > cs) RichText.clearSize(bodyEt.text, cs, ce)
                updateSizeBtn()
            })
        } else if (RichText.hasSizeSpans(bodyEt.text)) {
            actions.add(SheetAction(tr("Ко всему тексту"), C.PURPLE, soft = true) { applyFromInput(true) })
        }
        actions.add(SheetAction(tr("Отмена"), outline = true))
        dlg = showBottomSheet(
            title = if (hasSel) tr("Размер выделенного текста") else tr("Размер текста"),
            bodyView = col,
            actions = actions,
            scrollableBody = true
        )
    }

    private fun applyAppearance() {
        sheet.setBackgroundColor(note.bg)
        titleEt.setTextColor(note.fg)
        titleEt.setHintTextColor(withAlpha(note.fg, 45))
        bodyEt.setTextColor(note.fg)
        bodyEt.setHintTextColor(withAlpha(note.fg, 45))
        bodyEt.textSize = note.size
        fontBtn.text = tr("Шрифт: {0}", note.font ?: tr("системный"))
        val folder = store.noteFolder(note.folderId)
        folderBtn.text = "📁 " + (folder?.name ?: tr("Без папки"))
        val tf = store.typeface(note.font)
        bodyEt.typeface = tf ?: Typeface.DEFAULT
        resetStyleBtn.visibility = if (note.customStyle) View.VISIBLE else View.GONE
        updateSizeBtn()
    }

    private fun pickFolder() {
        val flat = store.flattenedNoteFolders()
        val items = mutableListOf<SheetItem>()
        items.add(SheetItem("📝", C.MUTED, tr("Без папки"), tr("В общем списке заметок")) {
            note.folderId = null
            applyAppearance()
        })
        for ((f, depth) in flat) {
            val prefix = if (depth == 0) "" else "   ".repeat(depth) + "↳ "
            items.add(SheetItem("📁", f.color, prefix + f.name, if (f.id == note.folderId) tr("Текущая папка") else null) {
                note.folderId = f.id
                applyAppearance()
            })
        }
        items.add(SheetItem("＋", C.BLUE, tr("Создать новую папку"), tr("В корне или внутри текущей папки")) {
            createFolderInline()
        })
        showMenuSheet(tr("Папка для заметки"), null, items)
    }

    private fun createFolderInline() {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        val et = input(tr("Название папки"), "")
        et.setSingleLine(true)
        col.addView(label(tr("Название"), 13f, C.MUTED))
        col.addView(et, lp(top = 4))

        var selectedColor = NoteFolder.palette().first().second
        col.addView(label(tr("Цвет папки"), 13f, C.MUTED), lp(top = 12))

        val colorRow = LinearLayout(this)
        colorRow.orientation = LinearLayout.HORIZONTAL
        colorRow.gravity = Gravity.CENTER_VERTICAL
        val swatches = mutableListOf<Pair<View, Int>>()
        val customSwatch = View(this)

        fun refreshColors() {
            for ((v, c) in swatches) {
                val sel = c == selectedColor
                v.background = roundedStroke(c, if (sel) C.TEXT else withAlpha(contrast(c), 25), 16, if (sel) 3 else 1)
            }
            val d = roundedStroke(selectedColor, C.TEXT, 10, 2)
            customSwatch.background = d
        }

        for ((_, c) in NoteFolder.palette()) {
            val sw = View(this)
            sw.setOnClickListener {
                selectedColor = c
                refreshColors()
            }
            swatches.add(sw to c)
            colorRow.addView(sw, lp(0, dp(32), 1f, 3))
        }
        col.addView(colorRow, lp(top = 6))

        val palRow = LinearLayout(this)
        palRow.orientation = LinearLayout.HORIZONTAL
        palRow.gravity = Gravity.CENTER_VERTICAL
        palRow.addView(customSwatch, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(8) })
        palRow.addView(softButton(tr("🎨  Выбрать любой цвет из палитры"), C.BLUE) {
            pickColor(tr("Цвет папки"), selectedColor) { c ->
                selectedColor = c
                refreshColors()
            }
        }, lp(0, WRAP, 1f))
        col.addView(palRow, lp(top = 8))
        refreshColors()

        showBottomSheet(
            title = tr("Новая папка"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Отмена"), outline = true),
                SheetAction(tr("Создать"), C.BLUE) {
                    val name = et.text.toString().trim()
                    if (name.isEmpty()) {
                        Toast.makeText(this, tr("Введите название папки"), Toast.LENGTH_SHORT).show()
                    } else {
                        val f = NoteFolder(java.util.UUID.randomUUID().toString(), name, selectedColor, System.currentTimeMillis(), note.folderId)
                        store.saveNoteFolder(f)
                        note.folderId = f.id
                        applyAppearance()
                        Toast.makeText(this, tr("Папка «{0}» создана", name), Toast.LENGTH_SHORT).show()
                    }
                }
            ),
            showKeyboard = true
        )
    }

    private fun pickFont() {
        val names = store.fontNames()
        val items = mutableListOf<SheetItem>()
        items.add(SheetItem("Aa", C.BLUE, tr("Системный шрифт"), if (note.font == null) tr("Выбран сейчас") else null, badgeTextSizeSp = 14f) {
            note.customStyle = true
            note.font = null
            applyAppearance()
        })
        for (n in names) {
            items.add(SheetItem("Aa", C.VIOLET, n.substringBeforeLast('.'), n, badgeTextSizeSp = 14f) {
                note.customStyle = true
                note.font = n
                applyAppearance()
            })
        }
        showMenuSheet(tr("Шрифт заметки"), null, items)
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
