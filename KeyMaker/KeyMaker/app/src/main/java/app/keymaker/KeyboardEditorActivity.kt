package app.keymaker

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.BreakIterator

class KeyboardEditorActivity : Activity() {
    private class RowSpec(
        val rowIdx: Int,
        val leading: List<Key>,
        val middle: List<Key>,
        val trailing: List<Key>,
        val input: EditText
    )

    private lateinit var store: Store
    private lateinit var kb: Keyboard
    private lateinit var nameInput: EditText
    private lateinit var fontBtn: TextView
    private lateinit var tabLayoutBtn: TextView
    private lateinit var tabStyleBtn: TextView
    private lateinit var modeLettersBtn: TextView
    private lateinit var modeSymbolsBtn: TextView
    private lateinit var symBarHost: LinearLayout
    private lateinit var previewBox: FrameLayout
    private lateinit var controls: LinearLayout
    private var cur = 0
    private var lastSymCur = 1
    private var tab = 0
    private var upperPreview = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initTheme()
        window.statusBarColor = C.BG
        window.navigationBarColor = C.BG
        store = Store(this)
        val id = intent.getStringExtra("id") ?: run { finish(); return }
        kb = store.keyboards().firstOrNull { it.id == id } ?: run { finish(); return }
        ensureSymbols()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)
        root.setPadding(dp(10), dp(12), dp(10), dp(8))

        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL
        nameInput = input("Название", kb.name)
        nameInput.textSize = 16f
        fontBtn = button("") { pickFont() }
        fontBtn.maxLines = 1
        fontBtn.maxWidth = dp(150)
        fontBtn.ellipsize = TextUtils.TruncateAt.END
        head.addView(nameInput, lp(0, WRAP, 1f))
        val fp = lp(WRAP, WRAP)
        fp.leftMargin = dp(6)
        head.addView(fontBtn, fp)
        root.addView(head, lp())

        tabLayoutBtn = button("Раскладка") { tab = 0; renderAll() }
        tabStyleBtn = button("Оформление") { tab = 1; renderAll() }
        root.addView(btnRow(tabLayoutBtn, tabStyleBtn), lp(top = 6))

        modeLettersBtn = button("ABC  Буквы") {
            cur = 0
            renderAll()
        }
        modeSymbolsBtn = button("?123  Символы") {
            ensureSymbols()
            cur = lastSymCur.coerceIn(1, kb.symbols.size)
            renderAll()
        }
        root.addView(btnRow(modeLettersBtn, modeSymbolsBtn), lp(top = 4))

        symBarHost = LinearLayout(this)
        symBarHost.orientation = LinearLayout.VERTICAL
        root.addView(symBarHost, lp(top = 2))

        previewBox = FrameLayout(this)
        root.addView(previewBox, lp(top = 6))

        controls = LinearLayout(this)
        controls.orientation = LinearLayout.VERTICAL
        controls.setPadding(0, dp(8), 0, dp(16))
        val sv = ScrollView(this)
        sv.addView(controls)
        root.addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(root)
        renderAll()
    }

    private fun ensureSymbols() {
        if (kb.symbols.isEmpty()) kb.symbols.addAll(Defaults.symbolPages())
    }

    private fun save() {
        if (!::nameInput.isInitialized) return
        kb.name = nameInput.text.toString().ifBlank { kb.name.ifBlank { "Клавиатура" } }
        store.saveKeyboard(kb)
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.enter_back, R.anim.exit_back)
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    private fun currentPage(): Page {
        ensureSymbols()
        if (cur > kb.symbols.size) cur = kb.symbols.size
        if (cur < 0) cur = 0
        if (cur > 0) lastSymCur = cur
        return if (cur == 0) kb.letters else kb.symbols[cur - 1]
    }

    private fun renderModeBar() {
        ensureSymbols()
        if (cur > kb.symbols.size) cur = kb.symbols.size
        if (cur > 0) lastSymCur = cur

        val inSym = cur > 0
        modeLettersBtn.text = kb.abcLabel() + "  Буквы"
        modeLettersBtn.background = rounded(if (!inSym) C.PURPLE else C.SURFACE2, 12)
        modeLettersBtn.setTextColor(if (!inSym) C.KEY_TEXT else C.TEXT)

        modeSymbolsBtn.text = "?123  Символы (" + kb.symbols.size + ")"
        modeSymbolsBtn.background = rounded(if (inSym) C.PURPLE else C.SURFACE2, 12)
        modeSymbolsBtn.setTextColor(if (inSym) C.KEY_TEXT else C.TEXT)

        symBarHost.removeAllViews()
        if (!inSym) {
            symBarHost.visibility = View.GONE
            return
        }
        symBarHost.visibility = View.VISIBLE
        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        for (idx in kb.symbols.indices) {
            val pageNum = idx + 1
            val selected = cur == pageNum
            val pill = button("Стр. " + pageNum, if (selected) C.BLUE else C.SURFACE2, C.TEXT) {
                cur = pageNum
                lastSymCur = pageNum
                renderAll()
            }
            pill.textSize = 13f
            pill.setPadding(dp(12), dp(6), dp(12), dp(6))
            row.addView(pill, lp(WRAP, WRAP, 0f, 3))
        }
        val addPill = button("＋", C.SURFACE2, C.PURPLE) { addSymbolPageDialog() }
        addPill.textSize = 14f
        addPill.setPadding(dp(14), dp(6), dp(14), dp(6))
        row.addView(addPill, lp(WRAP, WRAP, 0f, 3))
        hs.addView(row)
        symBarHost.addView(hs, lp())
    }

    private fun renderAll() {
        fontBtn.text = "Aa: " + (kb.font ?: "системный")
        tabLayoutBtn.background = rounded(if (tab == 0) C.BLUE else C.SURFACE2, 12)
        tabStyleBtn.background = rounded(if (tab == 1) C.BLUE else C.SURFACE2, 12)
        renderModeBar()
        renderPreview()
        controls.removeAllViews()
        if (tab == 0) layoutControls() else styleControls()
    }

    private fun renderPreview() {
        previewBox.removeAllViews()
        previewBox.background = keyboardBackground(kb, store.bgBitmap(kb.theme.bgImage))
        previewBox.setPadding(dp(4), dp(4), dp(4), dp(4))
        val tf = store.typeface(kb.font)
        val p = currentPage()
        previewBox.addView(buildPage(p, kb, tf, if (upperPreview) 1 else 0, true) { key, v ->
            v.setOnClickListener { if (tab == 0) editKey(key, p) }
        })
    }

    // ---------------- вкладка «Раскладка» ----------------
    private fun clonePage(p: Page): Page =
        Page(p.rows.map { row ->
            row.map { k -> Key(k.lower, k.upper, k.hold.toMutableList(), k.weight) }.toMutableList()
        }.toMutableList())

    private fun isNavRow(row: List<Key>): Boolean =
        row.any { it.lower == "{SPACE}" || it.lower == "{ENTER}" }

    private fun addRowToCurrentPage() {
        val page = currentPage()
        val n = (page.rows.firstOrNull()?.size ?: 10).coerceIn(1, 12)
        val insertAt = if (page.rows.isNotEmpty() && isNavRow(page.rows.last())) page.rows.size - 1 else page.rows.size
        page.rows.add(insertAt, Defaults.blankRow(n))
        save()
        renderAll()
    }

    private fun removeRowFromCurrentPage() {
        val page = currentPage()
        if (page.rows.size <= 1) return
        if (isNavRow(page.rows.last())) {
            if (page.rows.size <= 2) {
                Toast.makeText(this, "Нельзя удалить последнюю строку символов", Toast.LENGTH_SHORT).show()
                return
            }
            page.rows.removeAt(page.rows.size - 2)
        } else {
            page.rows.removeAt(page.rows.size - 1)
        }
        save()
        renderAll()
    }

    private fun addSymbolPageDialog() {
        ensureSymbols()
        val opts = arrayOf(
            "Пустая страница ?123",
            "Копия текущей страницы ?123",
            "Стандартная страница (цифры и знаки)"
        )
        AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Добавить страницу ?123")
            .setItems(opts) { _, which ->
                val newPage = when (which) {
                    0 -> Defaults.blankSymbolsPage()
                    1 -> clonePage(if (cur > 0) kb.symbols[cur - 1] else kb.symbols.first())
                    else -> Defaults.symbolPages().first()
                }
                kb.symbols.add(newPage)
                cur = kb.symbols.size
                lastSymCur = cur
                save()
                renderAll()
            }
            .show()
    }

    private fun moveSymbolPage(delta: Int) {
        if (cur <= 0) return
        val idx = cur - 1
        val target = idx + delta
        if (target !in kb.symbols.indices) return
        val tmp = kb.symbols[idx]
        kb.symbols[idx] = kb.symbols[target]
        kb.symbols[target] = tmp
        cur = target + 1
        lastSymCur = cur
        save()
        renderAll()
    }

    private fun clearPageSymbols(page: Page) {
        confirm("Очистить все символы на этой странице? Функциональные клавиши (ABC, ⌫, Пробел, Ввод и др.) останутся на месте.") {
            for (row in page.rows) {
                for (k in row) {
                    if (!Keyboard.isSpecial(k.lower)) {
                        k.lower = ""
                        k.upper = ""
                        k.hold.clear()
                    }
                }
            }
            save()
            renderAll()
        }
    }

    private fun bulkEditPage(page: Page) {
        val tf = store.typeface(kb.font)
        val editableIndices = page.rows.indices.filter { !isNavRow(page.rows[it]) }
        if (editableIndices.isEmpty()) {
            Toast.makeText(this, "На странице нет строк с символами для быстрого редактирования", Toast.LENGTH_SHORT).show()
            return
        }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(18), dp(8), dp(18), dp(8))
        col.addView(
            label(
                "Введите символы для каждой строки через пробел (или слитно по буквам). Оставьте поле пустым, чтобы очистить строку. Функциональные клавиши (Shift, ⌫, ▶, нижний ряд) сохранятся.",
                12f,
                C.MUTED
            )
        )

        val specs = mutableListOf<RowSpec>()
        editableIndices.forEachIndexed { visualIdx, rowIdx ->
            val row = page.rows[rowIdx]
            var start = 0
            while (start < row.size && Keyboard.isSpecial(row[start].lower)) start++
            var end = row.size
            while (end > start && Keyboard.isSpecial(row[end - 1].lower)) end--
            val leading = row.subList(0, start).toList()
            val middle = row.subList(start, end).toList()
            val trailing = row.subList(end, row.size).toList()
            val initial = middle.filter { it.lower.isNotEmpty() }.joinToString(" ") { it.lower }

            col.addView(label("Строка " + (visualIdx + 1), 13f, C.PURPLE, true), lp(top = 8))
            val et = input("Символы через пробел", initial)
            if (tf != null) et.typeface = tf
            col.addView(et, lp(top = 2))
            specs.add(RowSpec(rowIdx, leading, middle, trailing, et))
        }

        val sv = ScrollView(this)
        sv.addView(col)
        val dlg = AlertDialog.Builder(this, C.DIALOG)
            .setTitle(if (cur == 0) "Быстрая правка букв" else "Быстрая правка ?123 (Стр. " + cur + ")")
            .setView(sv)
            .setPositiveButton("Сохранить") { _, _ ->
                for (sp in specs) {
                    val raw = sp.input.text.toString().trim()
                    val newMiddle = mutableListOf<Key>()
                    if (raw.isEmpty()) {
                        val count = maxOf(1, sp.middle.size)
                        repeat(count) { newMiddle.add(Defaults.k("")) }
                    } else {
                        val tokens = if (raw.contains(' ')) {
                            raw.split(Regex("\\s+")).filter { it.isNotEmpty() }
                        } else {
                            splitGraphemes(raw)
                        }
                        val sameCount = tokens.size == sp.middle.size
                        tokens.forEachIndexed { idx, tok ->
                            val existing = if (idx < sp.middle.size) sp.middle[idx] else null
                            if (existing != null && existing.lower == tok) {
                                newMiddle.add(existing)
                            } else {
                                val w = if (sameCount && existing != null) existing.weight else 1f
                                newMiddle.add(Key(tok, "", mutableListOf(), w))
                            }
                        }
                    }
                    val rebuilt = mutableListOf<Key>()
                    rebuilt.addAll(sp.leading)
                    rebuilt.addAll(newMiddle)
                    rebuilt.addAll(sp.trailing)
                    page.rows[sp.rowIdx] = rebuilt
                }
                save()
                renderAll()
            }
            .setNegativeButton("Отмена", null)
            .create()
        dlg?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        dlg?.show()
    }

    private fun layoutControls() {
        val page = currentPage()
        if (cur > 0) {
            val suffix = if (cur == 1) " (открывается по ?123)" else ""
            controls.addView(label("Страница ?123: " + cur + " из " + kb.symbols.size + suffix, 15f, C.PURPLE, true))
            controls.addView(btnRow(
                button("◀ Сдвиг") { moveSymbolPage(-1) },
                button("▶ Сдвиг") { moveSymbolPage(1) },
                button("＋ стр.", C.BLUE) { addSymbolPageDialog() },
                button("🗑", C.RED) {
                    if (kb.symbols.size <= 1) {
                        Toast.makeText(this, "Должна остаться хотя бы 1 страница ?123", Toast.LENGTH_SHORT).show()
                    } else {
                        confirm("Удалить страницу символов " + cur + "?") {
                            kb.symbols.removeAt(cur - 1)
                            cur = cur.coerceAtMost(kb.symbols.size)
                            lastSymCur = cur
                            save()
                            renderAll()
                        }
                    }
                }
            ), lp(top = 6))
            controls.addView(btnRow(
                button(if (upperPreview) "Показано: ABC (Shift)" else "Показано: abc") { upperPreview = !upperPreview; renderAll() },
                button("＋ строка") { addRowToCurrentPage() },
                button("− строка", C.RED) { removeRowFromCurrentPage() }
            ), lp(top = 6))
            controls.addView(btnRow(
                button("Изменить строками", C.BLUE) { bulkEditPage(page) },
                button("Очистить символы", C.RED) { clearPageSymbols(page) }
            ), lp(top = 6))
            controls.addView(
                label("Нажмите на любую клавишу на превью выше, чтобы изменить её символ, символы при зажатии, Shift или ширину.", 13f, C.MUTED),
                lp(top = 8)
            )
            controls.addView(button("Сбросить ?123 по умолчанию", C.RED) {
                confirm("Вернуть стандартные страницы символов ?123? Основная раскладка букв не изменится.") {
                    kb.symbols = Defaults.symbolPages()
                    cur = 1
                    lastSymCur = 1
                    save()
                    renderAll()
                }
            }, lp(top = 10))
            controls.addView(button(
                if (kb.inSwitcher) "🌐 В списке переключения (🌐): Вкл" else "🌐 В списке переключения (🌐): Выкл",
                if (kb.inSwitcher) C.SURFACE2 else C.SURFACE
            ) {
                kb.inSwitcher = !kb.inSwitcher
                save()
                renderAll()
            }, lp(top = 8))
            controls.addView(button("⬆ Экспортировать клавиатуру (.kmkb)") {
                save()
                exportCurrentKeyboard()
            }, lp(top = 8))
            controls.addView(button("Использовать эту клавиатуру", C.PURPLE, C.KEY_TEXT) {
                save()
                store.setActive(kb.id)
                Toast.makeText(this, "Клавиатура активна", Toast.LENGTH_SHORT).show()
            }, lp(top = 8))
        } else {
            controls.addView(label("Страница: Буквы (основная)", 15f, C.PURPLE, true))
            controls.addView(btnRow(
                button(if (upperPreview) "Показано: ABC (Shift)" else "Показано: abc") { upperPreview = !upperPreview; renderAll() },
                button("＋ строка") { addRowToCurrentPage() },
                button("− строка", C.RED) { removeRowFromCurrentPage() }
            ), lp(top = 6))
            controls.addView(btnRow(
                button("Изменить строками", C.BLUE) { bulkEditPage(page) },
                button("Очистить символы", C.RED) { clearPageSymbols(page) }
            ), lp(top = 6))
            controls.addView(
                label("Нажмите на клавишу для настройки. Чтобы настроить страницу ?123, выберите вкладку «?123 Символы» над превью.", 13f, C.MUTED),
                lp(top = 8)
            )
            controls.addView(button("Заполнить по шрифту", C.BLUE) { fillFromFont() }, lp(top = 10))
            controls.addView(button("Сбросить раскладку", C.RED) {
                val opts = arrayOf(
                    "Только буквы (сделать пустыми)",
                    "Только ?123 (вернуть стандартные)",
                    "Всю клавиатуру (буквы и ?123)"
                )
                AlertDialog.Builder(this, C.DIALOG)
                    .setTitle("Что сбросить?")
                    .setItems(opts) { _, which ->
                        when (which) {
                            0 -> confirm("Очистить основную страницу букв? Страницы ?123 останутся.") {
                                kb.letters = Defaults.lettersBlank()
                                save()
                                renderAll()
                            }
                            1 -> confirm("Вернуть стандартные страницы ?123? Буквы не изменятся.") {
                                kb.symbols = Defaults.symbolPages()
                                lastSymCur = 1
                                save()
                                renderAll()
                            }
                            else -> confirm("Вернуть стандартную пустую раскладку и стандартные ?123? Все ваши изменения пропадут.") {
                                kb.letters = Defaults.lettersBlank()
                                kb.symbols = Defaults.symbolPages()
                                cur = 0
                                lastSymCur = 1
                                save()
                                renderAll()
                            }
                        }
                    }
                    .show()
            }, lp(top = 8))
            controls.addView(button(
                if (kb.inSwitcher) "🌐 В списке переключения (🌐): Вкл" else "🌐 В списке переключения (🌐): Выкл",
                if (kb.inSwitcher) C.SURFACE2 else C.SURFACE
            ) {
                kb.inSwitcher = !kb.inSwitcher
                save()
                renderAll()
            }, lp(top = 8))
            controls.addView(button("⬆ Экспортировать клавиатуру (.kmkb)") {
                save()
                exportCurrentKeyboard()
            }, lp(top = 8))
            controls.addView(button("Использовать эту клавиатуру", C.PURPLE, C.KEY_TEXT) {
                save()
                store.setActive(kb.id)
                Toast.makeText(this, "Клавиатура активна", Toast.LENGTH_SHORT).show()
            }, lp(top = 8))
        }
    }

    private fun splitGraphemes(s: String): List<String> {
        val out = mutableListOf<String>()
        val bi = BreakIterator.getCharacterInstance()
        bi.setText(s)
        var start = bi.first()
        var end = bi.next()
        while (end != BreakIterator.DONE) {
            val part = s.substring(start, end)
            if (part.isNotBlank()) out.add(part)
            start = end
            end = bi.next()
        }
        return out
    }

    private fun editKey(key: Key, page: Page) {
        val tf = store.typeface(kb.font)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(18), dp(8), dp(18), dp(8))

        var dlg: AlertDialog? = null
        if (key.lower == "{SYM}") {
            col.addView(button("Открыть страницу ?123 для настройки →", C.PURPLE, C.KEY_TEXT) {
                dlg?.dismiss()
                ensureSymbols()
                cur = lastSymCur.coerceIn(1, kb.symbols.size)
                renderAll()
            }, lp(top = 2))
        } else if (key.lower == "{ABC}") {
            col.addView(button("Перейти к странице букв →", C.PURPLE, C.KEY_TEXT) {
                dlg?.dismiss()
                cur = 0
                renderAll()
            }, lp(top = 2))
        }

        val lowerEt = input("Символ (обычный)", key.lower)
        val upperEt = input("Заглавный для Shift (пусто = авто)", key.upper)
        val addHoldEt = input("Символ (напр. ё, е́, ѣ)", "")
        if (tf != null) {
            lowerEt.typeface = tf
            upperEt.typeface = tf
            addHoldEt.typeface = tf
        }
        col.addView(label("Обычный символ", 13f, C.MUTED), lp(top = 6))
        col.addView(lowerEt, lp())
        col.addView(label("Заглавный (Shift)", 13f, C.MUTED), lp(top = 8))
        col.addView(upperEt, lp())

        val holdItems = key.hold.filter { it.isNotEmpty() }.toMutableList()
        val holdTitle = label("", 13f, C.PURPLE, true)
        col.addView(holdTitle, lp(top = 10))

        val holdListBox = LinearLayout(this)
        holdListBox.orientation = LinearLayout.VERTICAL
        col.addView(holdListBox, lp(top = 4))

        var renderHoldChips: () -> Unit = {}

        fun editHoldItem(idx: Int) {
            if (idx !in holdItems.indices) return
            val box = LinearLayout(this)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding(dp(18), dp(8), dp(18), dp(8))
            val et = input("Символ при зажатии", holdItems[idx])
            if (tf != null) et.typeface = tf
            box.addView(et, lp())

            var subDlg: AlertDialog? = null
            if (holdItems.size > 1) {
                val moveRow = btnRow(
                    button("◀ Влево") {
                        val nv = et.text.toString()
                        if (nv.isNotEmpty()) holdItems[idx] = nv
                        if (idx > 0) {
                            val tmp = holdItems[idx - 1]
                            holdItems[idx - 1] = holdItems[idx]
                            holdItems[idx] = tmp
                            renderHoldChips()
                        }
                        subDlg?.dismiss()
                    },
                    button("▶ Вправо") {
                        val nv = et.text.toString()
                        if (nv.isNotEmpty()) holdItems[idx] = nv
                        if (idx < holdItems.size - 1) {
                            val tmp = holdItems[idx + 1]
                            holdItems[idx + 1] = holdItems[idx]
                            holdItems[idx] = tmp
                            renderHoldChips()
                        }
                        subDlg?.dismiss()
                    }
                )
                box.addView(moveRow, lp(top = 8))
            }

            subDlg = AlertDialog.Builder(this, C.DIALOG)
                .setTitle("Символ #" + (idx + 1))
                .setView(box)
                .setPositiveButton("OK") { _, _ ->
                    val nv = et.text.toString()
                    if (nv.isEmpty()) holdItems.removeAt(idx) else holdItems[idx] = nv
                    renderHoldChips()
                }
                .setNegativeButton("Удалить") { _, _ ->
                    holdItems.removeAt(idx)
                    renderHoldChips()
                }
                .setNeutralButton("Отмена", null)
                .create()
            subDlg?.show()
        }

        renderHoldChips = {
            holdListBox.removeAllViews()
            holdTitle.text = if (holdItems.isEmpty()) {
                "При зажатии (пока пусто)"
            } else {
                "При зажатии (" + holdItems.size + ") — можно сколько угодно"
            }
            if (holdItems.isEmpty()) {
                holdListBox.addView(label("Добавьте один или несколько символов ниже.", 12f, C.MUTED))
            } else {
                var row: LinearLayout? = null
                var rowWeight = 0
                for (idx in holdItems.indices) {
                    val item = holdItems[idx]
                    val cap = Keyboard.caption(item)
                    val units = if (cap.length > 3) 2 else 1
                    if (row == null || rowWeight + units > 4) {
                        row = LinearLayout(this)
                        row.orientation = LinearLayout.HORIZONTAL
                        holdListBox.addView(row, lp(top = 4))
                        rowWeight = 0
                    }
                    val chip = LinearLayout(this)
                    chip.orientation = LinearLayout.HORIZONTAL
                    chip.gravity = Gravity.CENTER_VERTICAL
                    val bg = rounded(C.SURFACE2, 10)
                    if (idx == 0) bg.setStroke(dp(1), C.PURPLE)
                    chip.background = bg

                    val tv = TextView(this)
                    tv.text = cap
                    tv.textSize = 18f
                    tv.setTextColor(C.TEXT)
                    tv.gravity = Gravity.CENTER
                    tv.maxLines = 1
                    tv.ellipsize = TextUtils.TruncateAt.END
                    tv.minWidth = dp(26)
                    tv.maxWidth = dp(110)
                    tv.setPadding(dp(10), dp(6), dp(4), dp(6))
                    if (!Keyboard.isSpecial(item) && tf != null) tv.typeface = tf
                    tv.setOnClickListener { editHoldItem(idx) }

                    val del = TextView(this)
                    del.text = "✕"
                    del.textSize = 12f
                    del.setTextColor(C.MUTED)
                    del.gravity = Gravity.CENTER
                    del.setPadding(dp(4), dp(6), dp(8), dp(6))
                    del.setOnClickListener {
                        holdItems.removeAt(idx)
                        renderHoldChips()
                    }

                    chip.addView(tv, LinearLayout.LayoutParams(WRAP, WRAP))
                    chip.addView(del, LinearLayout.LayoutParams(WRAP, WRAP))
                    row.addView(chip, lp(WRAP, WRAP, 0f, 3))
                    rowWeight += units
                }
                holdListBox.addView(
                    label("В рамке — подсказка в углу клавиши. Нажмите на символ для правки/перемещения.", 11f, C.MUTED),
                    lp(top = 4)
                )
            }
        }
        renderHoldChips()

        col.addView(addHoldEt, lp(top = 6))
        col.addView(btnRow(
            button("＋ Добавить", C.BLUE) {
                val v = addHoldEt.text.toString()
                if (v.isNotEmpty()) {
                    holdItems.add(v)
                    addHoldEt.setText("")
                    renderHoldChips()
                }
            },
            button("＋ По буквам") {
                val v = addHoldEt.text.toString().trim()
                if (v.isNotEmpty()) {
                    val parts = if (v.contains(' ')) {
                        v.split(Regex("\\s+")).filter { it.isNotEmpty() }
                    } else {
                        splitGraphemes(v)
                    }
                    holdItems.addAll(parts)
                    addHoldEt.setText("")
                    renderHoldChips()
                }
            }
        ), lp(top = 4))
        col.addView(btnRow(
            button("☺ + эмодзи") {
                holdItems.add("{EMOJI}")
                renderHoldChips()
            },
            button("Очистить все", C.RED) {
                if (holdItems.isNotEmpty()) {
                    holdItems.clear()
                    renderHoldChips()
                }
            }
        ), lp(top = 2))
        col.addView(
            label("«＋ Добавить» — как 1 вариант (удобно для е́ или связок). «＋ По буквам» — разобьёт строку на отдельные символы.", 11f, C.MUTED),
            lp(top = 4)
        )

        val w = floatArrayOf(key.weight)
        val wl = label("Ширина: " + w[0], 15f, C.TEXT, true)
        wl.gravity = Gravity.CENTER
        val wr = LinearLayout(this)
        wr.gravity = Gravity.CENTER_VERTICAL
        wr.addView(button("−") { if (w[0] > 0.5f) { w[0] -= 0.5f; wl.text = "Ширина: " + w[0] } }, lp(WRAP))
        wr.addView(wl, lp(0, WRAP, 1f))
        wr.addView(button("+") { if (w[0] < 8f) { w[0] += 0.5f; wl.text = "Ширина: " + w[0] } }, lp(WRAP))
        col.addView(wr, lp(top = 10))

        col.addView(label("Или функциональная клавиша (в «обычный символ»):", 13f, C.MUTED), lp(top = 10))
        val sp = Keyboard.SPECIALS
        var i = 0
        while (i < sp.size) {
            val a = sp[i]
            val b = if (i + 1 < sp.size) sp[i + 1] else null
            val r = LinearLayout(this)
            r.addView(button(Keyboard.fullName(a)) { lowerEt.setText(a); upperEt.setText("") }, lp(0, WRAP, 1f, 2))
            if (b != null) r.addView(button(Keyboard.fullName(b)) { lowerEt.setText(b); upperEt.setText("") }, lp(0, WRAP, 1f, 2))
            col.addView(r, lp())
            i += 2
        }

        fun applyEdits() {
            val pending = addHoldEt.text.toString().trim()
            if (pending.isNotEmpty()) {
                if (pending.contains(' ')) {
                    holdItems.addAll(pending.split(Regex("\\s+")).filter { it.isNotEmpty() })
                } else {
                    holdItems.add(pending)
                }
                addHoldEt.setText("")
            }
            key.lower = lowerEt.text.toString()
            key.upper = upperEt.text.toString()
            key.hold = holdItems.filter { it.isNotEmpty() }.toMutableList()
            key.weight = w[0]
        }

        val sv = ScrollView(this)
        sv.addView(col)
        dlg = AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Клавиша")
            .setView(sv)
            .setPositiveButton("OK") { _, _ -> applyEdits(); save(); renderAll() }
            .setNeutralButton("＋ справа") { _, _ ->
                applyEdits()
                for (row in page.rows) {
                    val idx = row.indexOf(key)
                    if (idx >= 0) { row.add(idx + 1, Defaults.k("")); break }
                }
                save()
                renderAll()
            }
            .setNegativeButton("Удалить") { _, _ ->
                for (row in page.rows) {
                    if (row.remove(key)) {
                        if (row.isEmpty() && page.rows.size > 1) page.rows.remove(row)
                        break
                    }
                }
                save()
                renderAll()
            }
            .create()
        dlg?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        dlg?.show()
    }

    private fun pickFont() {
        val names = store.fontNames()
        val items = (listOf("Системный шрифт") + names).toTypedArray()
        AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Шрифт клавиатуры")
            .setItems(items) { _, which ->
                kb.font = if (which == 0) null else names[which - 1]
                save()
                renderAll()
            }.show()
    }

    private fun fillFromFont() {
        val f = kb.font
        if (f == null) {
            Toast.makeText(this, "Сначала выберите шрифт (кнопка Aa вверху)", Toast.LENGTH_SHORT).show()
            return
        }
        val scripts = store.fontScripts(f)
        val opts = scripts.map { FontLayout.scriptName(it) } + "Без раскладки (только символы)"
        AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Заполнить по шрифту")
            .setItems(opts.toTypedArray()) { _, which ->
                val script = if (which < scripts.size) scripts[which] else null
                confirm("Текущая раскладка будет заменена. Продолжить?") {
                    val nk = FontLayout.build(kb.name, f, Cmap.chars(store.fontFile(f)), script)
                    kb.letters = nk.letters
                    kb.symbols = nk.symbols
                    cur = 0
                    lastSymCur = 1
                    save()
                    renderAll()
                }
            }.show()
    }

    // ---------------- вкладка «Оформление» ----------------
    private fun colorBtn(title: String, get: () -> Int, set: (Int) -> Unit): TextView =
        button(title, get(), contrast(get())) {
            pickColor(title, get()) { c -> set(c); save(); renderAll() }
        }

    private fun makePresetChip(name: String, preset: Theme, active: Boolean, onClick: () -> Unit): LinearLayout {
        val chip = LinearLayout(this)
        chip.orientation = LinearLayout.HORIZONTAL
        chip.gravity = Gravity.CENTER_VERTICAL
        chip.setPadding(dp(10), dp(8), dp(12), dp(8))
        val bg = rounded(preset.bg, 12)
        bg.setStroke(dp(if (active) 2 else 1), if (active) C.PURPLE else 0x55FFFFFF)
        chip.background = bg

        fun dot(color: Int, marginRight: Int): View {
            val v = View(this)
            val d = rounded(color, 6)
            d.setStroke(dp(1), 0x44FFFFFF)
            v.background = d
            val p = LinearLayout.LayoutParams(dp(12), dp(12))
            p.rightMargin = dp(marginRight)
            v.layoutParams = p
            return v
        }

        chip.addView(dot(preset.key, 3))
        chip.addView(dot(preset.accent, 7))

        val tv = TextView(this)
        tv.text = name
        tv.textSize = 14f
        tv.setTextColor(contrast(preset.bg))
        tv.maxLines = 1
        chip.addView(tv, LinearLayout.LayoutParams(WRAP, WRAP))
        chip.isClickable = true
        chip.setOnClickListener { onClick() }
        return chip
    }

    private fun openPaletteThemeDialog() {
        val th = kb.theme
        var baseColor = th.accent
        var variant = 0

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(8), dp(16), dp(8))

        val miniPreview = LinearLayout(this)
        miniPreview.orientation = LinearLayout.HORIZONTAL
        miniPreview.gravity = Gravity.CENTER_VERTICAL
        miniPreview.setPadding(dp(6), dp(8), dp(6), dp(8))
        col.addView(miniPreview, lp())

        val varNames = listOf("Тёмный", "Светлый", "Яркий", "Контраст")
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

        val sv = ScrollView(this)
        sv.addView(col)
        val dlg = AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Свой цвет клавиатуры")
            .setView(sv)
            .setPositiveButton("Применить") { _, _ ->
                val gen = Theme.fromBaseColor(palette.getColor(), variant)
                th.bg = gen.bg
                th.key = gen.key
                th.fn = gen.fn
                th.accent = gen.accent
                th.text = gen.text
                save()
                renderAll()
            }
            .setNegativeButton("Отмена", null)
            .create()
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        dlg.show()
    }

    private fun styleControls() {
        val th = kb.theme
        val presets = Theme.presets()
        controls.addView(label("Готовые стили (" + presets.size + ")", 15f, C.PURPLE, true))

        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        val grid = LinearLayout(this)
        grid.orientation = LinearLayout.VERTICAL
        val rowTop = LinearLayout(this)
        val rowBot = LinearLayout(this)
        val half = (presets.size + 1) / 2
        presets.forEachIndexed { idx, (n, p) ->
            val isMatch = th.bg == p.bg && th.key == p.key && th.fn == p.fn && th.accent == p.accent && th.text == p.text
            val chip = makePresetChip(n, p, isMatch) {
                th.applyColors(p)
                save()
                renderAll()
            }
            val target = if (idx < half) rowTop else rowBot
            target.addView(chip, lp(WRAP, WRAP, 0f, 3))
        }
        grid.addView(rowTop, lp())
        grid.addView(rowBot, lp(top = 2))
        hs.addView(grid)
        controls.addView(hs, lp(top = 4))

        controls.addView(button("🎨  Свой цвет клавиатуры (палитра)", C.BLUE) {
            openPaletteThemeDialog()
        }, lp(top = 10))

        controls.addView(label("Настройка отдельных цветов (палитра)", 15f, C.PURPLE, true), lp(top = 12))
        controls.addView(btnRow(
            colorBtn("Фон", { th.bg }, { th.bg = it }),
            colorBtn("Клавиши", { th.key }, { th.key = it }),
            colorBtn("Функц.", { th.fn }, { th.fn = it })
        ), lp(top = 4))
        controls.addView(btnRow(
            colorBtn("Ввод", { th.accent }, { th.accent = it }),
            colorBtn("Текст", { th.text }, { th.text = it })
        ), lp())

        controls.addView(label("Размеры", 15f, C.PURPLE, true), lp(top = 12))
        controls.addView(seek("Высота клавиш", 30, 90, th.keyHeight, " dp") { th.keyHeight = it; renderPreview() }, lp(top = 4))
        controls.addView(seek("Промежутки", 0, 12, th.gap, " dp") { th.gap = it; renderPreview() }, lp(top = 4))
        controls.addView(seek("Скругление", 0, 28, th.radius, " dp") { th.radius = it; renderPreview() }, lp(top = 4))
        controls.addView(seek("Размер символов", 60, 160, th.textScale, " %") { th.textScale = it; renderPreview() }, lp(top = 4))
        controls.addView(seek("Непрозрачность клавиш", 15, 100, th.keyAlpha, " %") { th.keyAlpha = it; renderPreview() }, lp(top = 4))

        controls.addView(label("Фоновое фото", 15f, C.PURPLE, true), lp(top = 12))
        controls.addView(btnRow(
            button("Выбрать фото", C.BLUE) {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                i.addCategory(Intent.CATEGORY_OPENABLE)
                i.type = "image/*"
                startActivityForResult(i, 2)
            },
            button("Убрать фото", C.RED) { th.bgImage = null; save(); renderAll() }
        ), lp(top = 4))
        controls.addView(button(if (th.toolbar) "Верхняя панель (⚙ 📋 ☺): включена" else "Верхняя панель (⚙ 📋 ☺): выключена") {
            th.toolbar = !th.toolbar
            save()
            renderAll()
        }, lp(top = 12))
        controls.addView(label("Совет: чтобы фото было видно сквозь клавиши, уменьшите непрозрачность клавиш.", 13f, C.MUTED), lp(top = 8))
    }

    private fun exportCurrentKeyboard() {
        val fontNote = if (kb.font != null) " (со шрифтом " + kb.font + ")" else ""
        val opts = arrayOf(
            "Поделиться файлом (.kmkb)",
            "Сохранить в файлы (.kmkb)"
        )
        AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Экспорт «" + kb.name + "»" + fontNote)
            .setItems(opts) { _, which ->
                if (which == 0) {
                    val f = store.exportKeyboardToCache(kb)
                    if (f == null) {
                        Toast.makeText(this, "Не удалось подготовить файл", Toast.LENGTH_SHORT).show()
                    } else {
                        val uri = ExportProvider.uriFor(f.name)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/octet-stream"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, kb.name)
                            clipData = ClipData.newRawUri(kb.name, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(share, "Поделиться клавиатурой «" + kb.name + "»"))
                    }
                } else {
                    val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, store.exportFileName(kb))
                    }
                    startActivityForResult(i, 3)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == 2) {
            val n = store.importBg(kb.id, uri)
            if (n == null) {
                Toast.makeText(this, "Не удалось загрузить фото", Toast.LENGTH_SHORT).show()
            } else {
                kb.theme.bgImage = n
                save()
                renderAll()
            }
        } else if (requestCode == 3) {
            val ok = store.exportKeyboardToUri(kb, uri)
            if (ok) {
                val fontMsg = if (kb.font != null) " (вместе со шрифтом)" else ""
                Toast.makeText(this, "Клавиатура «" + kb.name + "» сохранена" + fontMsg, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Не удалось сохранить файл", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
