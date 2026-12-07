package app.keymaker

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Typeface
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
import kotlin.math.roundToInt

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
    private lateinit var tabBarHost: FrameLayout
    private lateinit var modeBarHost: LinearLayout
    private lateinit var previewBox: FrameLayout
    private lateinit var controls: LinearLayout
    private var styleBannerTitle: TextView? = null
    private var styleBannerSub: TextView? = null
    private var editSymbols = false
    private var letterIdx = 0
    private var symIdx = 0
    private var tab = 0 // 0 = Клавиши, 1 = Внешний вид, 2 = Поведение
    private var upperPreview = false
    private var resumedOnce = false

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
        root.setPadding(dp(8), dp(6), dp(8), dp(4))

        // Clean compact header: Back + Name + Font + Quick Menu
        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL

        val backBtn = TextView(this)
        backBtn.text = "←"
        backBtn.textSize = 18f
        backBtn.setTextColor(C.TEXT)
        backBtn.gravity = Gravity.CENTER
        backBtn.background = roundedStroke(C.SURFACE, C.BORDER, 11, 1)
        backBtn.setOnClickListener { finish() }
        backBtn.pressable(0.92f)
        head.addView(backBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(6) })

        nameInput = input(tr("Название"), kb.name)
        nameInput.textSize = 14.5f
        nameInput.setSingleLine(true)
        nameInput.setPadding(dp(10), dp(6), dp(10), dp(6))
        head.addView(nameInput, lp(0, dp(36), 1f))

        fontBtn = TextView(this)
        fontBtn.textSize = 12.5f
        fontBtn.setTypeface(fontBtn.typeface, Typeface.BOLD)
        fontBtn.setTextColor(C.BLUE)
        fontBtn.gravity = Gravity.CENTER
        fontBtn.maxLines = 1
        fontBtn.maxWidth = dp(115)
        fontBtn.ellipsize = TextUtils.TruncateAt.END
        fontBtn.setPadding(dp(9), dp(6), dp(9), dp(6))
        fontBtn.background = roundedStroke(blendColor(C.SURFACE, C.BLUE, if (C.dark) 0.20f else 0.12f), withAlpha(C.BLUE, 45), 11, 1)
        fontBtn.setOnClickListener { pickFont() }
        fontBtn.pressable(0.94f)
        head.addView(fontBtn, LinearLayout.LayoutParams(WRAP, dp(36)).apply { leftMargin = dp(6) })

        val menuBtn = TextView(this)
        menuBtn.text = "⋮"
        menuBtn.textSize = 18f
        menuBtn.setTypeface(menuBtn.typeface, Typeface.BOLD)
        menuBtn.setTextColor(C.TEXT)
        menuBtn.gravity = Gravity.CENTER
        menuBtn.background = roundedStroke(C.SURFACE, C.BORDER, 11, 1)
        menuBtn.setOnClickListener { openEditorMenu() }
        menuBtn.pressable(0.92f)
        head.addView(menuBtn, LinearLayout.LayoutParams(dp(34), dp(36)).apply { leftMargin = dp(5) })

        root.addView(head, lp())

        // 3 clear editor tabs: Клавиши | Внешний вид | Поведение
        tabBarHost = FrameLayout(this)
        root.addView(tabBarHost, lp(top = 5))

        // Compact page/mode bar (shown only on Tab 0: Клавиши)
        modeBarHost = LinearLayout(this)
        modeBarHost.orientation = LinearLayout.VERTICAL
        root.addView(modeBarHost, lp(top = 4))

        previewBox = FrameLayout(this)
        root.addView(previewBox, lp(top = 4))

        controls = LinearLayout(this)
        controls.orientation = LinearLayout.VERTICAL
        controls.setPadding(dp(2), dp(8), dp(2), dp(24))
        val sv = ScrollView(this)
        sv.isVerticalScrollBarEnabled = true
        sv.isScrollbarFadingEnabled = false
        sv.addView(controls)
        root.addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(root)
        renderAll()
    }

    private fun openEditorMenu() {
        showMenuSheet(
            title = kb.name,
            subtitle = tr("Действия с клавиатурой"),
            items = listOf(
                SheetItem("✓", C.PURPLE, tr("Сделать активной"), tr("Использовать эту клавиатуру для ввода")) {
                    save()
                    store.setActive(kb.id)
                    Toast.makeText(this, tr("Клавиатура активна"), Toast.LENGTH_SHORT).show()
                    renderAll()
                },
                SheetItem("⬆", C.CYAN, tr("Экспортировать (.kmkb)"), tr("Поделиться или сохранить файл клавиатуры")) {
                    save()
                    exportCurrentKeyboard()
                },
                SheetItem(
                    "🌐", C.BLUE,
                    if (kb.inSwitcher) tr("Скрыть из кнопки «🌐»") else tr("Добавить в кнопку «🌐»"),
                    if (kb.inSwitcher) tr("Сейчас включена в переключение") else tr("Сейчас скрыта из переключения")
                ) {
                    kb.inSwitcher = !kb.inSwitcher
                    save()
                    renderAll()
                },
                SheetItem("⚙", C.AMBER, tr("Общие настройки всех клавиатур"), tr("Цвета, размеры и поведение по умолчанию")) {
                    save()
                    startActivity(Intent(this, GlobalKeyboardSettingsActivity::class.java))
                }
            ),
            cancelText = tr("Закрыть")
        )
    }

    override fun onResume() {
        super.onResume()
        if (resumedOnce) {
            val fresh = store.keyboards().firstOrNull { it.id == kb.id }
            if (fresh != null) {
                kb.customTheme = fresh.customTheme
                kb.theme = fresh.theme
                kb.customControls = fresh.customControls
                kb.syncedLeftEdge = fresh.syncedLeftEdge
                kb.syncedRightEdge = fresh.syncedRightEdge
                kb.autoCapStartOverride = fresh.autoCapStartOverride
                kb.autoCapSentenceOverride = fresh.autoCapSentenceOverride
                kb.autoReturnSymOverride = fresh.autoReturnSymOverride
                kb.letterPages = fresh.letterPages
                kb.symbols = fresh.symbols
            }
            renderAll()
        }
        resumedOnce = true
    }

    override fun startActivity(intent: Intent?) {
        super.startActivity(intent)
        overridePendingTransition(R.anim.enter_forward, R.anim.exit_forward)
    }

    private fun activeTheme(): Theme = store.effectiveTheme(kb)

    private fun detachToCustomIfNeeded() {
        if (!kb.customTheme) {
            kb.theme = store.globalKeyboardTheme().copy()
            kb.customTheme = true
            styleBannerTitle?.text = tr("🎨 Своё оформление")
            styleBannerSub?.text = tr("Изменено для этой клавиатуры. Нажмите «Вернуть к общим», чтобы снова наследовать общий стиль.")
        }
    }

    private fun editTheme(rebuild: Boolean = true, mut: (Theme) -> Unit) {
        detachToCustomIfNeeded()
        mut(kb.theme)
        save()
        if (rebuild) renderAll() else renderPreview()
    }

    private fun ensureSymbols() {
        if (kb.letterPages.isEmpty()) kb.letterPages.add(Defaults.lettersBlank(store.globalControls(), store.newKeyboardNumberRowMode()))
        if (kb.symbols.isEmpty()) kb.symbols.addAll(Defaults.symbolPages())
        letterIdx = letterIdx.coerceIn(0, kb.letterPages.size - 1)
        symIdx = symIdx.coerceIn(0, kb.symbols.size - 1)
    }

    private fun save() {
        if (!::nameInput.isInitialized) return
        kb.name = nameInput.text.toString().ifBlank { kb.name.ifBlank { tr("Клавиатура") } }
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
        return if (editSymbols) kb.symbols[symIdx] else kb.letterPages[letterIdx]
    }

    private fun renderModeBar() {
        ensureSymbols()
        modeBarHost.removeAllViews()
        if (tab != 0) {
            modeBarHost.visibility = View.GONE
            return
        }
        modeBarHost.visibility = View.VISIBLE

        // Compact single bar: [Буквы | ?123] + scrollable page pills right beside it!
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL

        val modeSeg = segmentedControl(
            listOf(kb.abcLabel(), "?123"),
            if (editSymbols) 1 else 0,
            C.PURPLE
        ) { idx ->
            editSymbols = idx == 1
            renderAll()
        }
        bar.addView(modeSeg, LinearLayout.LayoutParams(dp(122), WRAP).apply { rightMargin = dp(6) })

        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val pagesList = if (editSymbols) kb.symbols else kb.letterPages
        val activeIdx = if (editSymbols) symIdx else letterIdx
        for (idx in pagesList.indices) {
            val selected = idx == activeIdx
            val pill = TextView(this)
            pill.text = tr("Стр. {0}", idx + 1)
            pill.textSize = 12f
            pill.setTypeface(pill.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
            pill.setTextColor(if (selected) contrast(C.BLUE) else C.TEXT)
            pill.setPadding(dp(10), dp(6), dp(10), dp(6))
            pill.background = if (selected) rounded(C.BLUE, 10) else roundedStroke(C.SURFACE, C.BORDER, 10, 1)
            pill.setOnClickListener {
                if (editSymbols) symIdx = idx else letterIdx = idx
                renderAll()
            }
            row.addView(pill, lp(WRAP, WRAP, 0f, 2))
        }
        val addPill = TextView(this)
        addPill.text = "＋"
        addPill.textSize = 14f
        addPill.setTypeface(addPill.typeface, Typeface.BOLD)
        addPill.setTextColor(C.PURPLE)
        addPill.setPadding(dp(10), dp(5), dp(10), dp(5))
        addPill.background = roundedStroke(C.SURFACE, withAlpha(C.PURPLE, 55), 10, 1)
        addPill.setOnClickListener {
            if (editSymbols) addSymbolPageDialog() else addLetterPageDialog()
        }
        row.addView(addPill, lp(WRAP, WRAP, 0f, 2))
        hs.addView(row)
        bar.addView(hs, LinearLayout.LayoutParams(0, WRAP, 1f))
        modeBarHost.addView(bar, lp())
    }

    private fun renderAll() {
        fontBtn.text = "Aa: " + (kb.font?.substringBeforeLast('.') ?: tr("Сист."))
        tabBarHost.removeAllViews()
        tabBarHost.addView(
            segmentedControl(listOf(tr("⌨ Клавиши"), tr("🎨 Вид"), tr("⚡ Поведение")), tab, C.BLUE) {
                tab = it
                renderAll()
            },
            FrameLayout.LayoutParams(MATCH, WRAP)
        )
        renderModeBar()
        renderPreview()
        controls.removeAllViews()
        styleBannerTitle = null
        styleBannerSub = null
        when (tab) {
            0 -> layoutControls()
            1 -> styleControls()
            else -> behaviorControls()
        }
    }

    private fun renderPreview() {
        val th = activeTheme()
        val p = currentPage()
        val rowCount = p.rows.size.coerceAtLeast(1)
        val scale = if (rowCount >= 5) 0.70f else 0.78f
        val pth = th.copy().apply {
            keyHeight = (th.keyHeight * scale).toInt().coerceAtLeast(24)
            rowGap = (th.rowGap * scale).toInt()
            textScale = (th.textScale * 0.88f).toInt().coerceAtLeast(55)
        }
        previewBox.removeAllViews()
        previewBox.background = keyboardBackground(kb, store.bgBitmap(pth.bgImage), pth)
        previewBox.setPadding(dp(3), dp(3), dp(3), dp(3))
        val tf = store.typeface(kb.font)
        previewBox.addView(buildPage(p, kb, tf, if (upperPreview) 1 else 0, true, pth) { key, v ->
            v.setOnClickListener { if (tab == 0) editKey(key, p) }
        })
    }

    // ---------------- вкладка «Раскладка» ----------------
    private fun clonePage(p: Page): Page =
        Page(p.rows.map { row ->
            row.map { k -> k.copy() }.toMutableList()
        }.toMutableList())

    private fun isNavRow(row: List<Key>): Boolean = isNavKeyRow(row)

    private fun splitRowEdges(row: MutableList<Key>): Triple<MutableList<Key>, MutableList<Key>, MutableList<Key>> {
        var leadEnd = 0
        while (leadEnd < row.size && Keyboard.isSpecial(row[leadEnd].lower)) leadEnd++
        var trailStart = row.size
        while (trailStart > leadEnd && Keyboard.isSpecial(row[trailStart - 1].lower)) trailStart--
        val lead = row.subList(0, leadEnd).toMutableList()
        val mid = row.subList(leadEnd, trailStart).toMutableList()
        val trail = row.subList(trailStart, row.size).toMutableList()
        return Triple(lead, mid, trail)
    }

    private fun addRowToCurrentPage() {
        val page = currentPage()
        val hasNav = page.rows.isNotEmpty() && isNavRow(page.rows.last())
        val insertAt = if (hasNav) page.rows.size - 1 else page.rows.size
        val prevIdx = insertAt - 1

        if (prevIdx >= 0) {
            val prevRow = page.rows[prevIdx]
            val (lead, mid, trail) = splitRowEdges(prevRow)
            if ((lead.isNotEmpty() || trail.isNotEmpty()) && mid.isNotEmpty()) {
                // Move Shift / Backspace (and any other edge specials) down to the newly added bottom character row!
                page.rows[prevIdx] = mid
                val newRow = mutableListOf<Key>()
                newRow.addAll(lead)
                newRow.addAll(Defaults.blankRow(mid.size.coerceIn(1, 12)))
                newRow.addAll(trail)
                page.rows.add(insertAt, newRow)
                save()
                renderAll()
                return
            }
        }

        val n = (page.rows.firstOrNull()?.size ?: 10).coerceIn(1, 12)
        page.rows.add(insertAt, Defaults.blankRow(n))
        save()
        renderAll()
    }

    private fun removeRowFromCurrentPage() {
        val page = currentPage()
        if (page.rows.size <= 1) return
        val hasNav = isNavRow(page.rows.last())
        if (hasNav && page.rows.size <= 2) {
            Toast.makeText(this, tr("Нельзя удалить последнюю строку символов"), Toast.LENGTH_SHORT).show()
            return
        }
        val removeIdx = if (hasNav) page.rows.size - 2 else page.rows.size - 1
        val removed = page.rows.removeAt(removeIdx)
        val (lead, _, trail) = splitRowEdges(removed)
        val newBottomIdx = removeIdx - 1
        if (newBottomIdx >= 0 && (lead.isNotEmpty() || trail.isNotEmpty())) {
            val target = page.rows[newBottomIdx]
            val (tLead, _, tTrail) = splitRowEdges(target)
            if (lead.isNotEmpty() && tLead.isEmpty()) target.addAll(0, lead)
            if (trail.isNotEmpty() && tTrail.isEmpty()) target.addAll(trail)
        }
        save()
        renderAll()
    }

    private fun addColumnDialog() {
        showMenuSheet(
            title = tr("Добавить столбец"),
            subtitle = tr("Функциональные клавиши (⇧, ⌫) останутся на краю"),
            items = listOf(
                SheetItem("⇤", C.BLUE, tr("Слева"), tr("Добавить пустой столбец перед символами")) {
                    addColumnToCurrentPage(left = true)
                },
                SheetItem("⇥", C.PURPLE, tr("Справа"), tr("Добавить пустой столбец после символов")) {
                    addColumnToCurrentPage(left = false)
                }
            )
        )
    }

    private fun removeColumnDialog() {
        showMenuSheet(
            title = tr("Удалить столбец"),
            subtitle = tr("Выберите, с какой стороны убрать столбец символов"),
            items = listOf(
                SheetItem("⇤", C.RED, tr("Слева"), tr("Удалить первый столбец символов"), destructive = true) {
                    removeColumnFromCurrentPage(left = true)
                },
                SheetItem("⇥", C.RED, tr("Справа"), tr("Удалить последний столбец символов"), destructive = true) {
                    removeColumnFromCurrentPage(left = false)
                }
            )
        )
    }

    private fun addColumnToCurrentPage(left: Boolean) {
        val page = currentPage()
        var changed = false
        for (row in page.rows) {
            if (isNavRow(row) || row.size >= 16) continue
            var leadEnd = 0
            while (leadEnd < row.size && Keyboard.isSpecial(row[leadEnd].lower)) leadEnd++
            var trailStart = row.size
            while (trailStart > leadEnd && Keyboard.isSpecial(row[trailStart - 1].lower)) trailStart--
            val insertIdx = if (left) leadEnd else trailStart
            row.add(insertIdx, Defaults.k(""))
            changed = true
        }
        if (changed) {
            save()
            renderAll()
        }
    }

    private fun removeColumnFromCurrentPage(left: Boolean) {
        val page = currentPage()
        var changed = false
        for (row in page.rows) {
            if (isNavRow(row)) continue
            var leadEnd = 0
            while (leadEnd < row.size && Keyboard.isSpecial(row[leadEnd].lower)) leadEnd++
            var trailStart = row.size
            while (trailStart > leadEnd && Keyboard.isSpecial(row[trailStart - 1].lower)) trailStart--
            if (trailStart - leadEnd > 1) {
                val removeIdx = if (left) leadEnd else trailStart - 1
                row.removeAt(removeIdx)
                changed = true
            }
        }
        if (changed) {
            save()
            renderAll()
        } else {
            Toast.makeText(this, tr("В строках остался минимальный 1 символ"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun addLetterPageDialog() {
        ensureSymbols()
        val gc = store.globalControls()
        val nm = store.newKeyboardNumberRowMode()
        fun addIt(p: Page) {
            kb.letterPages.add(p)
            editSymbols = false
            letterIdx = kb.letterPages.size - 1
            save()
            renderAll()
        }
        showMenuSheet(
            title = tr("Добавить страницу букв"),
            subtitle = tr("Справа вверху клавиатуры появятся стрелочки ◀ ▶"),
            items = listOf(
                SheetItem("⌨", C.BLUE, tr("Пустая страница (с ⇧ и ⌫)"), tr("Стандартная сетка с нижними и боковыми кнопками")) {
                    addIt(Defaults.lettersBlank(gc, nm))
                },
                SheetItem("📋", C.PURPLE, tr("Копия текущей страницы"), tr("Скопировать все клавиши и структуру")) {
                    addIt(clonePage(kb.letterPages[letterIdx]))
                },
                SheetItem("⊞", C.AMBER, tr("Чистая сетка без ⇧ и ⌫"), tr("Удобно для дополнительных символов и знаков")) {
                    addIt(Defaults.blankLettersPageNoShift(gc, nm))
                }
            )
        )
    }

    private fun moveLetterPage(delta: Int) {
        ensureSymbols()
        val target = letterIdx + delta
        if (target !in kb.letterPages.indices) return
        val tmp = kb.letterPages[letterIdx]
        kb.letterPages[letterIdx] = kb.letterPages[target]
        kb.letterPages[target] = tmp
        letterIdx = target
        save()
        renderAll()
    }

    private fun addSymbolPageDialog() {
        ensureSymbols()
        fun addIt(p: Page) {
            kb.symbols.add(p)
            editSymbols = true
            symIdx = kb.symbols.size - 1
            save()
            renderAll()
        }
        showMenuSheet(
            title = tr("Добавить страницу ?123"),
            items = listOf(
                SheetItem("⊞", C.BLUE, tr("Пустая страница ?123"), tr("Пустые ячейки с навигацией внизу")) {
                    addIt(Defaults.blankSymbolsPage())
                },
                SheetItem("📋", C.PURPLE, tr("Копия текущей страницы ?123"), tr("Дублировать текущие символы")) {
                    addIt(clonePage(kb.symbols[symIdx]))
                },
                SheetItem("123", C.AMBER, tr("Стандартная страница"), tr("Цифры 1–0 и основные знаки"), badgeTextSizeSp = 12f) {
                    addIt(Defaults.symbolPages().first())
                }
            )
        )
    }

    private fun moveSymbolPage(delta: Int) {
        ensureSymbols()
        val target = symIdx + delta
        if (target !in kb.symbols.indices) return
        val tmp = kb.symbols[symIdx]
        kb.symbols[symIdx] = kb.symbols[target]
        kb.symbols[target] = tmp
        symIdx = target
        save()
        renderAll()
    }

    private fun clearPageSymbols(page: Page) {
        confirm(tr("Очистить все символы на этой странице? Функциональные клавиши (ABC, ⌫, Пробел, Ввод и др.) останутся на месте.")) {
            for (row in page.rows) {
                for (k in row) {
                    if (!Keyboard.isSpecial(k.lower)) {
                        k.lower = ""
                        k.upper = ""
                        k.hold.clear()
                        k.upperHold.clear()
                        k.customUpperHold = false
                    }
                }
            }
            save()
            renderAll()
        }
    }

    private fun bulkEditPage(page: Page) {
        val editingUpper = upperPreview
        val tf = store.typeface(kb.font)
        val editableIndices = page.rows.indices.filter { !isNavRow(page.rows[it]) }
        if (editableIndices.isEmpty()) {
            Toast.makeText(this, tr("На странице нет строк с символами для быстрого редактирования"), Toast.LENGTH_SHORT).show()
            return
        }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(18), dp(8), dp(18), dp(8))
        col.addView(
            label(
                tr("Введите символы для каждой строки через пробел (или слитно по буквам). Оставьте поле пустым, чтобы очистить строку. Функциональные клавиши (Shift, ⌫, ▶, нижний ряд) сохранятся."),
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
            val initial = middle
                .map { if (editingUpper) it.effUpper() else it.lower }
                .filter { it.isNotEmpty() }
                .joinToString(" ")

            col.addView(label(tr("Строка {0}", visualIdx + 1), 13f, C.PURPLE, true), lp(top = 8))
            val et = input(tr("Символы через пробел"), initial)
            if (tf != null) et.typeface = tf
            col.addView(et, lp(top = 2))
            specs.add(RowSpec(rowIdx, leading, middle, trailing, et))
        }

        col.setPadding(0, dp(2), 0, dp(4))
        val regTag = if (editingUpper) tr("верхний регистр ABC") else tr("нижний регистр abc")
        showBottomSheet(
            title = if (!editSymbols) tr("Правка букв (Стр. {0})", letterIdx + 1) else tr("Правка ?123 (Стр. {0})", symIdx + 1),
            subtitle = regTag,
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Отмена"), outline = true),
                SheetAction(tr("Сохранить"), C.BLUE) {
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
                                if (!editingUpper) {
                                    if (existing != null && existing.lower == tok) {
                                        newMiddle.add(existing)
                                    } else {
                                        val w = if (sameCount && existing != null) existing.weight else 1f
                                        newMiddle.add(Key(tok, "", mutableListOf(), w))
                                    }
                                } else {
                                    if (existing != null && existing.effUpper() == tok) {
                                        newMiddle.add(existing)
                                    } else if (existing != null && existing.lower.isNotEmpty()) {
                                        val oldEffU = existing.effUpper()
                                        existing.upper = tok
                                        if (existing.lower.uppercase() == oldEffU) {
                                            existing.lower = tok.lowercase()
                                        }
                                        newMiddle.add(existing)
                                    } else {
                                        val w = if (sameCount && existing != null) existing.weight else 1f
                                        newMiddle.add(Key(tok.lowercase(), tok, mutableListOf(), w))
                                    }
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
            ),
            scrollableBody = true
        )
    }

    private fun layoutControls() {
        val page = currentPage()
        val totalPages = if (editSymbols) kb.symbols.size else kb.letterPages.size
        val pageIndex = if (editSymbols) symIdx else letterIdx

        controls.addView(
            label(tr("Нажмите на любую клавишу на клавиатуре выше, чтобы изменить её символ, зажатие, ширину или скругление."), 12f, C.MUTED)
                .apply { setPadding(dp(4), 0, dp(4), 0) },
            lp()
        )

        // 1. Register & quick text editing
        controls.addView(sectionHeader(tr("Редактирование символов")), lp(top = 10))
        controls.addView(settingsGroup {
            val regBox = LinearLayout(this@KeyboardEditorActivity)
            regBox.orientation = LinearLayout.VERTICAL
            regBox.setPadding(dp(12), dp(10), dp(12), dp(10))
            regBox.addView(label(tr("Редактируемый регистр"), 12.5f, C.MUTED))
            regBox.addView(
                segmentedControl(
                    listOf(tr("abc  (нижний)"), "ABC  (Shift)"),
                    if (upperPreview) 1 else 0,
                    C.PURPLE
                ) { idx ->
                    upperPreview = idx == 1
                    renderAll()
                },
                lp(top = 6)
            )
            addView(regBox, lp())
            addView(groupDivider())

            val actBox = LinearLayout(this@KeyboardEditorActivity)
            actBox.orientation = LinearLayout.VERTICAL
            actBox.setPadding(dp(12), dp(10), dp(12), dp(10))
            actBox.addView(btnRow(
                softButton(tr("✎  Изменить строками"), C.BLUE) { bulkEditPage(page) },
                outlineButton(tr("Очистить символы"), withAlpha(C.RED, 55), C.RED) { clearPageSymbols(page) }
            ))
            addView(actBox, lp())
        }, lp(top = 6))

        // 2. Rows, columns & pages
        controls.addView(sectionHeader(tr("Сетка и страницы"), tr("Стр. {0} из {1}", pageIndex + 1, totalPages)), lp(top = 14))
        controls.addView(settingsGroup {
            val gridBox = LinearLayout(this@KeyboardEditorActivity)
            gridBox.orientation = LinearLayout.VERTICAL
            gridBox.setPadding(dp(12), dp(10), dp(12), dp(10))
            gridBox.addView(btnRow(
                button(tr("＋ Строка")) { addRowToCurrentPage() },
                outlineButton(tr("− Строка"), withAlpha(C.RED, 55), C.RED) { removeRowFromCurrentPage() }
            ))
            gridBox.addView(btnRow(
                button(tr("＋ Столбец")) { addColumnDialog() },
                outlineButton(tr("− Столбец"), withAlpha(C.RED, 55), C.RED) { removeColumnDialog() }
            ), lp(top = 6))
            addView(gridBox, lp())

            addView(groupDivider())
            val pageBox = LinearLayout(this@KeyboardEditorActivity)
            pageBox.orientation = LinearLayout.VERTICAL
            pageBox.setPadding(dp(12), dp(10), dp(12), dp(10))
            pageBox.addView(btnRow(
                outlineButton(tr("◀ Сдвиг"), C.BORDER, C.TEXT) {
                    if (editSymbols) moveSymbolPage(-1) else moveLetterPage(-1)
                },
                outlineButton(tr("▶ Сдвиг"), C.BORDER, C.TEXT) {
                    if (editSymbols) moveSymbolPage(1) else moveLetterPage(1)
                },
                softButton(tr("＋ Стр."), C.BLUE) {
                    if (editSymbols) addSymbolPageDialog() else addLetterPageDialog()
                },
                outlineButton("🗑", withAlpha(C.RED, 55), C.RED) {
                    if (editSymbols) {
                        if (kb.symbols.size <= 1) {
                            Toast.makeText(this@KeyboardEditorActivity, tr("Должна остаться хотя бы 1 страница ?123"), Toast.LENGTH_SHORT).show()
                        } else {
                            confirm(tr("Удалить страницу символов {0}?", symIdx + 1)) {
                                kb.symbols.removeAt(symIdx)
                                symIdx = symIdx.coerceIn(0, kb.symbols.size - 1)
                                save()
                                renderAll()
                            }
                        }
                    } else {
                        if (kb.letterPages.size <= 1) {
                            Toast.makeText(this@KeyboardEditorActivity, tr("Должна остаться хотя бы 1 страница букв"), Toast.LENGTH_SHORT).show()
                        } else {
                            confirm(tr("Удалить страницу букв {0}?", letterIdx + 1)) {
                                kb.letterPages.removeAt(letterIdx)
                                letterIdx = letterIdx.coerceIn(0, kb.letterPages.size - 1)
                                save()
                                renderAll()
                            }
                        }
                    }
                }
            ))
            addView(pageBox, lp())
        }, lp(top = 6))

        // 3. Layout tools (clean nav rows)
        controls.addView(sectionHeader(tr("Инструменты")), lp(top = 14))
        controls.addView(settingsGroup {
            if (!editSymbols) {
                addView(navRow("🌍", C.CYAN, tr("Заполнить готовой раскладкой"), tr("QWERTY, ЙЦУКЕН, греческая, арабская, иврит, кана, IPA…")) {
                    showScriptPresetPicker { preset ->
                        confirm(tr("Заменить текущие страницы букв раскладкой «{0}»?", preset.title)) {
                            kb.letterPages = preset.buildPages(store.globalControls(), store.newKeyboardNumberRowMode())
                            if (preset.unicameral) {
                                kb.autoCapStartOverride = 0
                                kb.autoCapSentenceOverride = 0
                            }
                            letterIdx = 0
                            editSymbols = false
                            save()
                            renderAll()
                            Toast.makeText(this@KeyboardEditorActivity, tr("Раскладка «{0}» загружена", preset.title), Toast.LENGTH_SHORT).show()
                        }
                    }
                })
                addView(groupDivider())
                addView(navRow("Aa", C.VIOLET, tr("Заполнить раскладку по шрифту"), tr("Автоматически расставить символы выбранного шрифта")) {
                    fillFromFont()
                })
                addView(groupDivider())
            }
            if (kb.customControls) {
                addView(navRow("⌨", C.AMBER, tr("Вернуть общие функц. кнопки"), tr("Синхронизировать ⇧, ⌫, пробел с общим шаблоном")) {
                    store.applyGlobalControlsToKeyboard(kb, store.globalControls(), applyToSymbols = false, resetCustom = true)
                    save()
                    renderAll()
                    Toast.makeText(this@KeyboardEditorActivity, tr("Функциональные кнопки синхронизированы с общими"), Toast.LENGTH_SHORT).show()
                })
                addView(groupDivider())
            }
            addView(navRow(
                "↺", C.RED,
                if (editSymbols) tr("Сбросить ?123 по умолчанию") else tr("Сбросить раскладку"),
                if (editSymbols) tr("Вернуть стандартные страницы символов") else tr("Очистить буквы, ?123 или всю клавиатуру")
            ) {
                if (editSymbols) {
                    confirm(tr("Вернуть стандартные страницы символов ?123? Основная раскладка букв не изменится.")) {
                        kb.symbols = Defaults.symbolPages()
                        symIdx = 0
                        save()
                        renderAll()
                    }
                } else {
                    showMenuSheet(
                        title = tr("Что сбросить?"),
                        items = listOf(
                            SheetItem("⌨", C.AMBER, tr("Только текущую страницу букв"), tr("Остальные страницы и ?123 останутся")) {
                                confirm(tr("Очистить текущую страницу букв? Остальные страницы останутся.")) {
                                    kb.letterPages[letterIdx] = Defaults.lettersBlank(store.globalControls(), store.newKeyboardNumberRowMode())
                                    save()
                                    renderAll()
                                }
                            },
                            SheetItem("123", C.BLUE, tr("Только ?123"), tr("Вернуть стандартные страницы символов"), badgeTextSizeSp = 12f) {
                                confirm(tr("Вернуть стандартные страницы ?123? Буквы не изменятся.")) {
                                    kb.symbols = Defaults.symbolPages()
                                    symIdx = 0
                                    save()
                                    renderAll()
                                }
                            },
                            SheetItem("↺", C.RED, tr("Всю клавиатуру"), tr("Сбросить и буквы, и ?123"), destructive = true) {
                                confirm(tr("Вернуть стандартную пустую раскладку и стандартные ?123? Все ваши изменения пропадут.")) {
                                    kb.letterPages = mutableListOf(Defaults.lettersBlank(store.globalControls(), store.newKeyboardNumberRowMode()))
                                    kb.symbols = Defaults.symbolPages()
                                    editSymbols = false
                                    letterIdx = 0
                                    symIdx = 0
                                    save()
                                    renderAll()
                                }
                            }
                        )
                    )
                }
            })
        }, lp(top = 6))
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
        val editingUpper = upperPreview
        val tf = store.typeface(kb.font)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(18), dp(8), dp(18), dp(8))

        var dlg: Dialog? = null
        if (key.lower == "{SYM}") {
            col.addView(button(tr("Открыть страницу ?123 для настройки →"), C.PURPLE, C.KEY_TEXT) {
                dlg?.dismiss()
                ensureSymbols()
                editSymbols = true
                renderAll()
            }, lp(top = 2))
        } else if (key.lower == "{ABC}") {
            col.addView(button(tr("Перейти к странице букв →"), C.PURPLE, C.KEY_TEXT) {
                dlg?.dismiss()
                editSymbols = false
                renderAll()
            }, lp(top = 2))
        }

        val initialSymbol = if (editingUpper) key.effUpper() else key.lower
        val symEt = input(
            if (editingUpper) tr("Символ (верхний регистр / Shift)") else tr("Символ (нижний регистр)"),
            initialSymbol
        )
        val addHoldEt = input(
            if (editingUpper) tr("Символ (напр. É, Ä, Ё)") else tr("Символ (напр. é, ä, ё)"),
            ""
        )
        if (tf != null) {
            symEt.typeface = tf
            addHoldEt.typeface = tf
        }
        col.addView(
            label(
                if (editingUpper) tr("Символ при включённом Shift (верхний регистр)") else tr("Символ при выключенном Shift (нижний регистр)"),
                13f,
                C.MUTED
            ),
            lp(top = 6)
        )
        col.addView(symEt, lp())

        val holdItems = (if (editingUpper) key.effUpperHold() else key.hold)
            .filter { it.isNotEmpty() }
            .toMutableList()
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
            val et = input(tr("Символ при зажатии"), holdItems[idx])
            if (tf != null) et.typeface = tf
            box.addView(et, lp())

            box.setPadding(0, dp(2), 0, dp(4))
            var subDlg: Dialog? = null
            if (holdItems.size > 1) {
                val moveRow = btnRow(
                    outlineButton(tr("◀ Влево"), C.BORDER, C.TEXT) {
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
                    outlineButton(tr("▶ Вправо"), C.BORDER, C.TEXT) {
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

            subDlg = showBottomSheet(
                title = tr("Символ при зажатии #{0}", idx + 1),
                bodyView = box,
                actions = listOf(
                    SheetAction(tr("Сохранить"), C.BLUE) {
                        val nv = et.text.toString()
                        if (nv.isEmpty()) holdItems.removeAt(idx) else holdItems[idx] = nv
                        renderHoldChips()
                    },
                    SheetAction(tr("Удалить символ"), C.RED, outline = true) {
                        holdItems.removeAt(idx)
                        renderHoldChips()
                    },
                    SheetAction(tr("Отмена"), outline = true)
                ),
                showKeyboard = true
            )
        }

        renderHoldChips = {
            holdListBox.removeAllViews()
            val regLabel = if (editingUpper) tr("Shift / верхний регистр") else tr("нижний регистр")
            holdTitle.text = if (holdItems.isEmpty()) {
                tr("При зажатии · {0} (пусто)", regLabel)
            } else {
                tr("При зажатии · {0} ({1})", regLabel, holdItems.size)
            }
            if (holdItems.isEmpty()) {
                holdListBox.addView(label(tr("Добавьте один или несколько символов ниже."), 12f, C.MUTED))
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
                    label(tr("В рамке — основной символ над пальцем. Нажмите на символ для правки/перемещения."), 11f, C.MUTED),
                    lp(top = 4)
                )
            }
        }
        renderHoldChips()

        col.addView(addHoldEt, lp(top = 6))
        col.addView(btnRow(
            button(tr("＋ Добавить"), C.BLUE) {
                val v = addHoldEt.text.toString()
                if (v.isNotEmpty()) {
                    holdItems.add(v)
                    addHoldEt.setText("")
                    renderHoldChips()
                }
            },
            button(tr("＋ По буквам")) {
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
            button(tr("☺ + эмодзи")) {
                holdItems.add("{EMOJI}")
                renderHoldChips()
            },
            button(tr("Очистить все"), C.RED) {
                if (holdItems.isNotEmpty()) {
                    holdItems.clear()
                    renderHoldChips()
                }
            }
        ), lp(top = 2))

        if (editingUpper && (key.upper.isNotEmpty() || key.customUpperHold)) {
            col.addView(button(tr("↺ Авто из нижнего регистра")) {
                key.upper = ""
                key.customUpperHold = false
                key.upperHold.clear()
                symEt.setText(key.effUpper())
                holdItems.clear()
                holdItems.addAll(key.effUpperHold())
                renderHoldChips()
                Toast.makeText(this, tr("Верхний регистр синхронизирован с нижним"), Toast.LENGTH_SHORT).show()
            }, lp(top = 6))
        }

        val w = floatArrayOf(key.weight)
        fun fmtW(v: Float): String {
            val r = (v * 100f).roundToInt() / 100f
            return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
        }
        val wl = label(tr("Ширина: {0}", fmtW(w[0])), 15f, C.TEXT, true)
        wl.gravity = Gravity.CENTER
        val wr = LinearLayout(this)
        wr.gravity = Gravity.CENTER_VERTICAL
        wr.addView(button("−") { if (w[0] > 0.5f) { w[0] = ((w[0] - 0.25f) * 100f).roundToInt() / 100f; wl.text = tr("Ширина: {0}", fmtW(w[0])) } }, lp(WRAP))
        wr.addView(wl, lp(0, WRAP, 1f))
        wr.addView(button("+") { if (w[0] < 8f) { w[0] = ((w[0] + 0.25f) * 100f).roundToInt() / 100f; wl.text = tr("Ширина: {0}", fmtW(w[0])) } }, lp(WRAP))
        col.addView(wr, lp(top = 10))

        val curThemeRad = activeTheme().radius
        val rad = intArrayOf(key.radius)
        val rl = label("", 15f, C.TEXT, true)
        rl.gravity = Gravity.CENTER
        fun updateRadLabel() {
            rl.text = if (rad[0] < 0) tr("Закруглённость: авто ({0} dp)", curThemeRad) else tr("Закруглённость: {0} dp", rad[0])
        }
        updateRadLabel()
        val rr = LinearLayout(this)
        rr.gravity = Gravity.CENTER_VERTICAL
        rr.addView(button("−") {
            val baseR = if (rad[0] < 0) curThemeRad else rad[0]
            rad[0] = (baseR - 2).coerceAtLeast(0)
            updateRadLabel()
        }, lp(WRAP))
        rr.addView(rl, lp(0, WRAP, 1f))
        rr.addView(button("+") {
            val baseR = if (rad[0] < 0) curThemeRad else rad[0]
            rad[0] = (baseR + 2).coerceAtMost(30)
            updateRadLabel()
        }, lp(WRAP))
        col.addView(rr, lp(top = 8))
        col.addView(
            btnRow(
                button(tr("Авто ({0} dp)", curThemeRad)) { rad[0] = -1; updateRadLabel() },
                button(tr("Круглая (28 dp)")) { rad[0] = 28; updateRadLabel() }
            ),
            lp(top = 4)
        )

        col.addView(label(tr("Или функциональная клавиша:"), 13f, C.MUTED), lp(top = 10))
        val sp = Keyboard.SPECIALS
        var i = 0
        while (i < sp.size) {
            val a = sp[i]
            val b = if (i + 1 < sp.size) sp[i + 1] else null
            val r = LinearLayout(this)
            r.addView(button(Keyboard.fullName(a)) { symEt.setText(a) }, lp(0, WRAP, 1f, 2))
            if (b != null) r.addView(button(Keyboard.fullName(b)) { symEt.setText(b) }, lp(0, WRAP, 1f, 2))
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
            val entered = symEt.text.toString()
            val inNavOrEdge = page.rows.any { row ->
                val idx = row.indexOf(key)
                idx >= 0 && (isNavRow(row) || Keyboard.isSpecial(key.lower) || Keyboard.isSpecial(entered))
            }
            if (inNavOrEdge && !editSymbols) {
                kb.customControls = true
            }

            val cleanedHolds = holdItems.filter { it.isNotEmpty() }.toMutableList()
            val oldEffUpper = key.effUpper()

            if (!editingUpper) {
                if (entered.isEmpty() || Keyboard.isSpecial(entered)) {
                    key.lower = entered
                    key.upper = ""
                    key.customUpperHold = false
                    key.upperHold.clear()
                } else {
                    if (key.upper.isNotEmpty() && key.upper == oldEffUpper) {
                        key.upper = ""
                    }
                    key.lower = entered
                }
                key.hold = cleanedHolds
            } else {
                if (entered.isEmpty() || Keyboard.isSpecial(entered)) {
                    key.lower = entered
                    key.upper = ""
                    key.customUpperHold = false
                    key.upperHold.clear()
                    key.hold = cleanedHolds
                } else {
                    key.upper = entered
                    if (key.lower.isEmpty() || key.lower.uppercase() == oldEffUpper) {
                        key.lower = entered.lowercase()
                    }
                    key.upperHold = cleanedHolds
                    key.customUpperHold = true
                    if (key.hold.isEmpty() && cleanedHolds.isNotEmpty()) {
                        key.hold = cleanedHolds
                            .map { if (Keyboard.isSpecial(it)) it else it.lowercase() }
                            .toMutableList()
                    }
                }
            }
            key.weight = w[0]
            key.radius = rad[0]
        }

        col.setPadding(0, dp(2), 0, dp(4))
        dlg = showBottomSheet(
            title = if (editingUpper) tr("Клавиша · ABC (Shift)") else tr("Клавиша · abc"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Сохранить"), C.BLUE) { applyEdits(); save(); renderAll() },
                SheetAction(tr("＋ Добавить клавишу справа"), C.PURPLE, soft = true) {
                    applyEdits()
                    for (row in page.rows) {
                        val idx = row.indexOf(key)
                        if (idx >= 0) { row.add(idx + 1, Defaults.k("")); break }
                    }
                    save()
                    renderAll()
                },
                SheetAction(tr("Удалить клавишу"), C.RED, outline = true) {
                    for (row in page.rows) {
                        if (row.remove(key)) {
                            if (row.isEmpty() && page.rows.size > 1) page.rows.remove(row)
                            break
                        }
                    }
                    save()
                    renderAll()
                }
            ),
            scrollableBody = true
        )
    }

    private fun pickFont() {
        val names = store.fontNames()
        val items = mutableListOf<SheetItem>()
        items.add(SheetItem("Aa", C.BLUE, tr("Системный шрифт"), if (kb.font == null) tr("Выбран сейчас") else null, badgeTextSizeSp = 14f) {
            kb.font = null
            save()
            renderAll()
        })
        for (n in names) {
            items.add(SheetItem("Aa", C.VIOLET, n.substringBeforeLast('.'), n, badgeTextSizeSp = 14f) {
                kb.font = n
                save()
                renderAll()
            })
        }
        showMenuSheet(tr("Шрифт клавиатуры"), null, items)
    }

    private fun fillFromFont() {
        val f = kb.font
        if (f == null) {
            Toast.makeText(this, tr("Сначала выберите шрифт (кнопка Aa вверху)"), Toast.LENGTH_SHORT).show()
            return
        }
        val scripts = store.fontScripts(f)
        val items = mutableListOf<SheetItem>()
        for (sc in scripts) {
            items.add(SheetItem("⌨", C.BLUE, FontLayout.scriptName(sc), tr("Расставить буквы автоматически")) {
                confirm(tr("Текущая раскладка будет заменена. Продолжить?")) {
                    val nk = FontLayout.build(kb.name, f, Cmap.chars(store.fontFile(f)), sc, activeTheme(), store.globalControls(), store.newKeyboardNumberRowMode())
                    kb.letterPages = nk.letterPages
                    kb.symbols = nk.symbols
                    editSymbols = false
                    letterIdx = 0
                    symIdx = 0
                    save()
                    renderAll()
                }
            })
        }
        items.add(SheetItem("⊞", C.AMBER, tr("Без раскладки (только символы)"), tr("Разместить глифы шрифта на страницах ?123")) {
            confirm(tr("Текущая раскладка будет заменена. Продолжить?")) {
                val nk = FontLayout.build(kb.name, f, Cmap.chars(store.fontFile(f)), null, activeTheme(), store.globalControls(), store.newKeyboardNumberRowMode())
                kb.letterPages = nk.letterPages
                kb.symbols = nk.symbols
                editSymbols = false
                letterIdx = 0
                symIdx = 0
                save()
                renderAll()
            }
        })
        showMenuSheet(tr("Заполнить по шрифту"), f, items)
    }

    // ---------------- вкладка «Внешний вид» ----------------
    private fun styleControls() {
        val th = activeTheme()

        // 1. Style inheritance & quick reset card
        val modeGroup = settingsGroup {
            val inner = LinearLayout(this@KeyboardEditorActivity)
            inner.orientation = LinearLayout.VERTICAL
            inner.setPadding(dp(14), dp(12), dp(14), dp(12))

            val bannerTitle = label(
                if (kb.customTheme) tr("🎨 Своё оформление") else tr("🌐 Используются общие настройки"),
                14.5f,
                if (kb.customTheme) C.BLUE else C.PURPLE,
                true
            )
            val bannerSub = label(
                if (kb.customTheme) {
                    tr("Эта клавиатура оформлена отдельно от общих настроек.")
                } else {
                    tr("Наследует общие цвета и размеры. Любая правка ниже переведёт только эту клавиатуру на свой стиль.")
                },
                12f,
                C.MUTED
            )
            styleBannerTitle = bannerTitle
            styleBannerSub = bannerSub
            inner.addView(bannerTitle)
            inner.addView(bannerSub, lp(top = 3))

            val resetFnBtn = softButton(tr("Вернуть функц. кнопки"), C.AMBER) {
                store.applyGlobalControlsToKeyboard(kb, store.globalControls(), applyToSymbols = false, resetCustom = true)
                save()
                renderAll()
                Toast.makeText(this@KeyboardEditorActivity, tr("Функциональные кнопки (⇧, ⌫, пробел и др.) возвращены к общим"), Toast.LENGTH_SHORT).show()
            }
            resetFnBtn.textSize = 12.5f

            val hasAnyOverride = kb.customTheme || kb.autoCapStartOverride != -1 || kb.autoCapSentenceOverride != -1 || kb.autoReturnSymOverride != -1
            if (hasAnyOverride) {
                val resetStyleBtn = softButton(tr("Вернуть к общим"), C.BLUE) {
                    kb.customTheme = false
                    kb.autoCapStartOverride = -1
                    kb.autoCapSentenceOverride = -1
                    kb.autoReturnSymOverride = -1
                    kb.theme = store.globalKeyboardTheme().copy()
                    save()
                    renderAll()
                    Toast.makeText(this@KeyboardEditorActivity, tr("Теперь используются общие настройки"), Toast.LENGTH_SHORT).show()
                }
                resetStyleBtn.textSize = 12.5f
                inner.addView(btnRow(resetStyleBtn, resetFnBtn), lp(top = 8))
            } else {
                val openGlobalBtn = softButton(tr("⚙ Общие настройки"), C.BLUE) {
                    save()
                    startActivity(Intent(this@KeyboardEditorActivity, GlobalKeyboardSettingsActivity::class.java))
                }
                openGlobalBtn.textSize = 12.5f
                inner.addView(btnRow(openGlobalBtn, resetFnBtn), lp(top = 8))
            }
            addView(inner, lp())
        }
        controls.addView(modeGroup, lp())

        // 2. Presets & colors
        controls.addView(sectionHeader(tr("Готовые стили и цвета")), lp(top = 14))
        controls.addView(settingsGroup {
            val inner = LinearLayout(this@KeyboardEditorActivity)
            inner.orientation = LinearLayout.VERTICAL
            inner.setPadding(dp(12), dp(12), dp(12), dp(12))

            val presets = Theme.presets()
            val hs = HorizontalScrollView(this@KeyboardEditorActivity)
            hs.isHorizontalScrollBarEnabled = false
            val grid = LinearLayout(this@KeyboardEditorActivity)
            grid.orientation = LinearLayout.VERTICAL
            val rowTop = LinearLayout(this@KeyboardEditorActivity)
            val rowBot = LinearLayout(this@KeyboardEditorActivity)
            val half = (presets.size + 1) / 2
            presets.forEachIndexed { idx, (n, p) ->
                val isMatch = th.bg == p.bg && th.key == p.key && th.fn == p.fn && th.accent == p.accent && th.text == p.text
                val chip = makePresetChip(n, p, isMatch) {
                    editTheme { it.applyColors(p) }
                }
                val target = if (idx < half) rowTop else rowBot
                target.addView(chip, lp(WRAP, WRAP, 0f, 3))
            }
            grid.addView(rowTop, lp())
            grid.addView(rowBot, lp(top = 2))
            hs.addView(grid)
            inner.addView(hs, lp())

            inner.addView(softButton(tr("🎨  Подобрать стиль по своему цвету"), C.BLUE) {
                openPaletteThemeDialog(th.accent) { gen ->
                    editTheme {
                        it.bg = gen.bg
                        it.key = gen.key
                        it.fn = gen.fn
                        it.accent = gen.accent
                        it.text = gen.text
                    }
                }
            }, lp(top = 10))

            inner.addView(label(tr("Отдельные цвета"), 12f, C.MUTED, true), lp(top = 10))
            inner.addView(btnRow(
                colorChip(tr("Фон"), th.bg) { pickColor(tr("Цвет фона"), activeTheme().bg) { c -> editTheme { it.bg = c } } },
                colorChip(tr("Клавиши"), th.key) { pickColor(tr("Цвет клавиш"), activeTheme().key) { c -> editTheme { it.key = c } } },
                colorChip(tr("Функц."), th.fn) { pickColor(tr("Цвет функц. клавиш"), activeTheme().fn) { c -> editTheme { it.fn = c } } },
                colorChip(tr("Ввод"), th.accent) { pickColor(tr("Цвет кнопки Ввод"), activeTheme().accent) { c -> editTheme { it.accent = c } } },
                colorChip(tr("Текст"), th.text) { pickColor(tr("Цвет текста"), activeTheme().text) { c -> editTheme { it.text = c } } }
            ), lp(top = 6))
            addView(inner, lp())
        }, lp(top = 6))

        // 3. Sizes & popup scale
        controls.addView(sectionHeader(tr("Размеры и форма")), lp(top = 14))
        val (popPreviewRow, updatePopPreview) = makePopupPreviewRow(th, store.typeface(kb.font))
        controls.addView(settingsGroup {
            val inner = LinearLayout(this@KeyboardEditorActivity)
            inner.orientation = LinearLayout.VERTICAL
            inner.setPadding(dp(14), dp(12), dp(14), dp(12))

            inner.addView(seek(tr("Высота клавиш"), 30, 90, th.keyHeight, " dp", { save() }) { v ->
                detachToCustomIfNeeded(); kb.theme.keyHeight = v; renderPreview()
            })
            inner.addView(seek(tr("Промежутки между клавишами"), 0, 12, th.gap, " dp", { save() }) { v ->
                detachToCustomIfNeeded(); kb.theme.gap = v; renderPreview()
            }, lp(top = 8))
            inner.addView(seek(tr("Расстояние между рядами"), 0, 24, th.rowGap, " dp", { save() }) { v ->
                detachToCustomIfNeeded(); kb.theme.rowGap = v; renderPreview()
            }, lp(top = 8))
            inner.addView(seek(tr("Скругление клавиш"), 0, 28, th.radius, " dp", { save() }) { v ->
                detachToCustomIfNeeded(); kb.theme.radius = v; renderPreview()
            }, lp(top = 8))
            inner.addView(seek(tr("Размер символов"), 60, 160, th.textScale, " %", { save() }) { v ->
                detachToCustomIfNeeded(); kb.theme.textScale = v; renderPreview(); updatePopPreview(kb.theme)
            }, lp(top = 8))
            inner.addView(seek(tr("Размер всплывающей буквы"), 50, 150, th.popupScale, " %", { save() }) { v ->
                detachToCustomIfNeeded(); kb.theme.popupScale = v; updatePopPreview(kb.theme)
            }, lp(top = 8))
            inner.addView(popPreviewRow, lp(top = 6))
            inner.addView(seek(tr("Непрозрачность клавиш"), 15, 100, th.keyAlpha, " %", { save() }) { v ->
                detachToCustomIfNeeded(); kb.theme.keyAlpha = v; renderPreview()
            }, lp(top = 10))
            addView(inner, lp())
        }, lp(top = 6))

        // 4. Background photo
        controls.addView(sectionHeader(tr("Фоновое фото")), lp(top = 14))
        controls.addView(settingsGroup {
            val inner = LinearLayout(this@KeyboardEditorActivity)
            inner.orientation = LinearLayout.VERTICAL
            inner.setPadding(dp(14), dp(12), dp(14), dp(12))
            inner.addView(btnRow(
                softButton(tr("🖼  Выбрать фото"), C.BLUE) {
                    val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                    i.addCategory(Intent.CATEGORY_OPENABLE)
                    i.type = "image/*"
                    startActivityForResult(i, 2)
                },
                outlineButton(tr("Убрать фото"), withAlpha(C.RED, 55), C.RED) { editTheme { it.bgImage = null } }
            ))
            inner.addView(
                label(tr("Чтобы фото было видно сквозь клавиши, уменьшите их непрозрачность выше."), 11.5f, C.MUTED),
                lp(top = 6)
            )
            addView(inner, lp())
        }, lp(top = 6))
    }

    // ---------------- вкладка «Поведение» ----------------
    private fun behaviorControls() {
        val th = activeTheme()
        val isActive = store.activeKeyboard()?.id == kb.id

        // 1. Input & feedback switches
        controls.addView(sectionHeader(tr("Отклик и ввод (для этой клавиатуры)")), lp())
        controls.addView(settingsGroup {
            addView(switchRow(tr("Вибрация при нажатии"), null, th.vibration) {
                editTheme { it.vibration = !th.vibration }
            })
            addView(groupDivider())
            addView(switchRow(tr("Всплывающая буква"), tr("Крупный символ над нажатой клавишей"), th.keyPopup) {
                editTheme { it.keyPopup = !th.keyPopup }
            })
            addView(groupDivider())
            addView(switchRow(
                tr("Заглавная в начале текста"),
                if (kb.autoCapStartOverride != -1) tr("Задано отдельно для этой клавиатуры") else tr("Как в общих настройках"),
                th.autoCapStart
            ) {
                val next = if (th.autoCapStart) 0 else 1
                kb.autoCapStartOverride = next
                if (kb.customTheme) kb.theme.autoCapStart = next == 1
                save()
                renderAll()
            })
            addView(groupDivider())
            addView(switchRow(
                tr("Заглавная после точки"),
                if (kb.autoCapSentenceOverride != -1) tr("Задано отдельно для этой клавиатуры") else tr("Как в общих настройках"),
                th.autoCapSentence
            ) {
                val next = if (th.autoCapSentence) 0 else 1
                kb.autoCapSentenceOverride = next
                if (kb.customTheme) kb.theme.autoCapSentence = next == 1
                save()
                renderAll()
            })
            addView(groupDivider())
            addView(switchRow(
                tr("Автовозврат из ?123"),
                tr("Возврат к буквам после символа (цифры 0–9 остаются)"),
                th.autoReturnFromSymbols
            ) {
                val next = if (th.autoReturnFromSymbols) 0 else 1
                kb.autoReturnSymOverride = next
                if (kb.customTheme) kb.theme.autoReturnFromSymbols = next == 1
                save()
                renderAll()
            })
            addView(groupDivider())
            addView(switchRow(tr("Верхняя панель (⚙ 📋 ☺)"), null, th.toolbar) {
                editTheme { it.toolbar = !th.toolbar }
            })
            addView(groupDivider())

            val hintWrap = LinearLayout(this@KeyboardEditorActivity)
            hintWrap.orientation = LinearLayout.VERTICAL
            hintWrap.setPadding(dp(14), dp(11), dp(14), dp(12))
            hintWrap.addView(label(tr("Подсказка доп. символов на клавише"), 14f, C.TEXT))
            hintWrap.addView(
                segmentedControl(listOf(tr("Выкл"), tr("Точка •"), tr("1-й символ")), th.holdHintMode, C.PURPLE) { idx ->
                    editTheme { it.holdHintMode = idx }
                },
                lp(top = 8)
            )
            addView(hintWrap, lp())
        }, lp(top = 6))

        // 2. Keyboard usage & sharing
        controls.addView(sectionHeader(tr("Переключение и экспорт")), lp(top = 14))
        controls.addView(settingsGroup {
            addView(switchRow(tr("Показывать в кнопке «🌐»"), tr("Включить эту клавиатуру в переключение глобусом"), kb.inSwitcher) {
                kb.inSwitcher = !kb.inSwitcher
                save()
                renderAll()
            })
            addView(groupDivider())
            addView(navRow("⌨", C.AMBER, tr("Вернуть общие функц. кнопки"), tr("Синхронизировать ⇧, ⌫, пробел с общим шаблоном")) {
                store.applyGlobalControlsToKeyboard(kb, store.globalControls(), applyToSymbols = false, resetCustom = true)
                save()
                renderAll()
                Toast.makeText(this@KeyboardEditorActivity, tr("Функциональные кнопки возвращены к общим"), Toast.LENGTH_SHORT).show()
            })
            addView(groupDivider())
            addView(navRow("🧠", C.VIOLET, tr("Настройки T9 и словарей"), tr("Автоисправление, самообучение и свои словари")) {
                save()
                startActivity(Intent(this@KeyboardEditorActivity, T9SettingsActivity::class.java))
            })
            addView(groupDivider())
            addView(navRow("⬆", C.CYAN, tr("Экспортировать клавиатуру (.kmkb)"), tr("Поделиться или сохранить файл")) {
                save()
                exportCurrentKeyboard()
            })
        }, lp(top = 6))

        if (!isActive) {
            controls.addView(button(tr("✓  Использовать эту клавиатуру"), C.BLUE) {
                save()
                store.setActive(kb.id)
                Toast.makeText(this, tr("Клавиатура активна"), Toast.LENGTH_SHORT).show()
                renderAll()
            }, lp(top = 14))
        }
    }

    private fun exportCurrentKeyboard() {
        val sub = if (kb.font != null) tr("Включая шрифт {0}", kb.font) else tr("Формат .kmkb")
        showMenuSheet(
            title = tr("Экспорт «{0}»", kb.name),
            subtitle = sub,
            items = listOf(
                SheetItem("↗", C.BLUE, tr("Поделиться файлом (.kmkb)"), tr("Отправить в Telegram или мессенджер")) {
                    val f = store.exportKeyboardToCache(kb)
                    if (f == null) {
                        Toast.makeText(this, tr("Не удалось подготовить файл"), Toast.LENGTH_SHORT).show()
                    } else {
                        val uri = ExportProvider.uriFor(f.name)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/octet-stream"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, kb.name)
                            clipData = ClipData.newRawUri(kb.name, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(share, tr("Поделиться клавиатурой «{0}»", kb.name)))
                    }
                },
                SheetItem("💾", C.GREEN, tr("Сохранить в файлы (.kmkb)"), tr("Сохранить в память устройства")) {
                    val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, store.exportFileName(kb))
                    }
                    startActivityForResult(i, 3)
                }
            )
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == 2) {
            val n = store.importBg(kb.id, uri)
            if (n == null) {
                Toast.makeText(this, tr("Не удалось загрузить фото"), Toast.LENGTH_SHORT).show()
            } else {
                editTheme { it.bgImage = n }
            }
        } else if (requestCode == 3) {
            val ok = store.exportKeyboardToUri(kb, uri)
            if (ok) {
                val msg = if (kb.font != null) tr("Клавиатура «{0}» сохранена (вместе со шрифтом)", kb.name) else tr("Клавиатура «{0}» сохранена", kb.name)
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, tr("Не удалось сохранить файл"), Toast.LENGTH_SHORT).show()
            }
        }
    }
}
