package app.keymaker

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.BreakIterator
import kotlin.math.roundToInt

class GlobalFunctionalKeysActivity : Activity() {
    private lateinit var store: Store
    private lateinit var cfg: GlobalControlsConfig
    private lateinit var th: Theme
    private lateinit var previewBox: FrameLayout
    private lateinit var controls: LinearLayout
    private lateinit var controlsScroll: ScrollView
    private lateinit var subtitleTv: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initTheme()
        window.statusBarColor = C.BG
        window.navigationBarColor = C.BG
        store = Store(this)
        cfg = store.globalControls()
        th = store.globalKeyboardTheme()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)
        root.setPadding(dp(10), dp(12), dp(10), dp(8))

        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL
        val backBtn = TextView(this)
        backBtn.text = "←"
        backBtn.textSize = 19f
        backBtn.setTextColor(C.TEXT)
        backBtn.gravity = Gravity.CENTER
        backBtn.background = roundedStroke(C.SURFACE, C.BORDER, 12, 1)
        backBtn.setOnClickListener { finish() }
        backBtn.pressable(0.92f)
        head.addView(backBtn, LinearLayout.LayoutParams(dp(38), dp(38)))

        val titleCol = LinearLayout(this)
        titleCol.orientation = LinearLayout.VERTICAL
        titleCol.addView(label(tr("Нижние и функц. кнопки"), 17f, C.TEXT, true))
        subtitleTv = label("", 11.5f, C.MUTED)
        titleCol.addView(subtitleTv)
        val tlp = lp(0, WRAP, 1f)
        tlp.leftMargin = dp(10)
        head.addView(titleCol, tlp)
        root.addView(head, lp())

        previewBox = FrameLayout(this)
        root.addView(previewBox, lp(top = 10))

        controls = LinearLayout(this)
        controls.orientation = LinearLayout.VERTICAL
        controls.setPadding(0, dp(10), 0, dp(20))
        controlsScroll = ScrollView(this)
        controlsScroll.addView(controls)
        root.addView(controlsScroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        setContentView(root)
        renderAll()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.enter_back, R.anim.exit_back)
    }

    private fun saveAndAutoSync() {
        store.syncGlobalControlsToDefaultKeyboards(cfg)
    }

    private fun fmtWeight(w: Float): String {
        val r = (w * 100f).roundToInt() / 100f
        return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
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

    private fun renderPreview() {
        previewBox.removeAllViews()
        val midCount = (10 - cfg.leftEdgeKeys.size - cfg.rightEdgeKeys.size).coerceAtLeast(4)
        val r1 = Defaults.blankRow(10)
        val r2 = Defaults.blankRow(10)
        val r3Mid = MutableList(midCount) { i ->
            val cue = if (i == 0 || i == midCount - 1) "＋" else ""
            Key(cue, "", mutableListOf(), 1.0f)
        }
        val r3 = mutableListOf<Key>()
        r3.addAll(cfg.leftEdgeKeys)
        r3.addAll(r3Mid)
        r3.addAll(cfg.rightEdgeKeys)

        val r4 = cfg.bottomRow
        val templatePage = Page(mutableListOf(r1, r2, r3, r4))
        val previewKb = Keyboard(
            "preview_fn",
            tr("Пробел"),
            null,
            mutableListOf(templatePage),
            Defaults.symbolPages(),
            th.copy(),
            true,
            false
        )
        previewBox.background = keyboardBackground(previewKb, store.bgBitmap(th.bgImage), th)
        previewBox.setPadding(dp(4), dp(4), dp(4), dp(4))

        val (pageView, holders) = buildPageHolders(templatePage, previewKb, null, 0, true, th)
        for (h in holders) {
            val k = h.key
            val leftIdx = cfg.leftEdgeKeys.indexOfFirst { it === k }
            val rightIdx = cfg.rightEdgeKeys.indexOfFirst { it === k }
            val botIdx = r4.indexOfFirst { it === k }
            val midIdx = r3Mid.indexOfFirst { it === k }

            when {
                leftIdx >= 0 -> {
                    h.cell.setOnClickListener { editLeftEdgeKey(leftIdx) }
                }
                rightIdx >= 0 -> {
                    h.cell.setOnClickListener { editRightEdgeKey(rightIdx) }
                }
                botIdx >= 0 -> {
                    h.cell.setOnClickListener { editBottomKey(botIdx) }
                }
                midIdx >= 0 -> {
                    // Empty slot on the Shift/BS row: style softly and allow tapping to add a functional key!
                    val keyRad = if (k.radius >= 0) k.radius else th.radius
                    h.visual.background = rounded(0x26FFFFFF, keyRad)
                    h.mainTv.setTextColor(0x77FFFFFF)
                    h.mainTv.textSize = 15f
                    h.cell.setOnClickListener {
                        val attachLeft = midIdx < midCount / 2
                        addEdgeKeyInteractive(attachLeft)
                    }
                }
                else -> {
                    // Upper blank letter slots: muted placeholders
                    h.visual.alpha = 0.45f
                    h.cell.setOnClickListener {
                        Toast.makeText(
                            this,
                            tr("Верхние ряды — это буквы каждой клавиатуры. Нажмите на нижний ряд или на «＋» возле ⇧ и ⌫"),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
        previewBox.addView(pageView, FrameLayout.LayoutParams(MATCH, WRAP))
    }

    private fun renderAll() {
        val allKbs = store.keyboards()
        val syncedCount = allKbs.count { !it.customControls }
        val customCount = allKbs.size - syncedCount

        subtitleTv.text = if (allKbs.isEmpty()) {
            tr("Нажмите на любую кнопку на клавиатуре ниже")
        } else {
            tr("Автоматически применяются к {0} из {1} клавиатур", syncedCount, allKbs.size)
        }

        val savedY = if (::controlsScroll.isInitialized) controlsScroll.scrollY else 0
        renderPreview()
        controls.removeAllViews()

        controls.addView(
            label(
                tr("Нажмите на любую кнопку на превью выше, чтобы менять её ширину, закруглённость, функцию или порядок. Нажмите «＋» рядом с ⇧ или ⌫, чтобы добавить кнопку."),
                12.5f,
                C.MUTED
            ).apply { setPadding(dp(4), 0, dp(4), 0) },
            lp()
        )

        controls.addView(
            btnRow(
                softButton(tr("＋ Кнопка в нижний ряд"), C.BLUE) { addBottomKeyInteractive() },
                outlineButton(tr("Сбросить"), withAlpha(C.RED, 55), C.RED) {
                    confirm(tr("Вернуть стандартные нижние кнопки и ⇧ / ⌫ (ширина 1)?")) {
                        cfg = GlobalControlsConfig()
                        saveAndAutoSync()
                        renderAll()
                    }
                }
            ),
            lp(top = 10)
        )

        if (::controlsScroll.isInitialized && savedY > 0) controlsScroll.restoreScrollInstant(savedY)
        if (allKbs.isNotEmpty()) {
            controls.addView(sectionHeader(tr("Синхронизация")), lp(top = 14))
            controls.addView(settingsGroup {
                val inner = LinearLayout(this@GlobalFunctionalKeysActivity)
                inner.orientation = LinearLayout.VERTICAL
                inner.setPadding(dp(14), dp(12), dp(14), dp(12))
                val msg = if (customCount > 0) {
                    tr("Изменения сразу применяются к {0} клавиатурам. У {1} настроены свои нижние кнопки.", syncedCount, customCount)
                } else {
                    tr("Все клавиатуры ({0}) синхронизированы с этим шаблоном автоматически.", allKbs.size)
                }
                inner.addView(label(msg, 12.5f, C.MUTED))
                inner.addView(
                    softButton(tr("Применить ко всем ({0})", allKbs.size), C.BLUE) {
                        if (customCount > 0) {
                            confirm(tr("Перезаписать нижние и функциональные кнопки во всех {0} клавиатурах?", allKbs.size)) {
                                store.applyGlobalControlsToAllKeyboards(cfg, applyToSymbols = false)
                                Toast.makeText(this@GlobalFunctionalKeysActivity, tr("Применено ко всем клавиатурам"), Toast.LENGTH_SHORT).show()
                                renderAll()
                            }
                        } else {
                            store.applyGlobalControlsToAllKeyboards(cfg, applyToSymbols = false)
                            Toast.makeText(this@GlobalFunctionalKeysActivity, tr("Применено ко всем клавиатурам"), Toast.LENGTH_SHORT).show()
                            renderAll()
                        }
                    },
                    lp(top = 8)
                )
                inner.addView(
                    outlineButton(tr("Применить также к страницам ?123"), C.BORDER, C.TEXT) {
                        store.applyGlobalControlsToAllKeyboards(cfg, applyToSymbols = true)
                        Toast.makeText(this@GlobalFunctionalKeysActivity, tr("Нижние кнопки обновлены везде"), Toast.LENGTH_SHORT).show()
                        renderAll()
                    },
                    lp(top = 6)
                )
                addView(inner, lp())
            }, lp(top = 6))
        }
    }

    private fun addEdgeKeyInteractive(attachLeft: Boolean) {
        val draft = Key("{EMOJI}", "", mutableListOf(), 1.0f, -1)
        openKeyEditDialog(
            title = if (attachLeft) tr("Новая кнопка возле ⇧ (слева)") else tr("Новая кнопка возле ⌫ (справа)"),
            key = draft,
            allowMove = false,
            allowAddSide = false,
            allowDelete = false,
            maxWeight = 3.0f,
            onMove = {},
            onAddLeft = {},
            onAddRight = {},
            onDelete = {},
            onSaved = {
                if (draft.lower.isNotEmpty()) {
                    if (attachLeft) cfg.leftEdgeKeys.add(draft) else cfg.rightEdgeKeys.add(0, draft)
                    saveAndAutoSync()
                    renderAll()
                }
            }
        )
    }

    private fun addBottomKeyInteractive() {
        val draft = Key("{EMOJI}", "", mutableListOf(), 1.0f, -1)
        openKeyEditDialog(
            title = tr("Новая кнопка в нижнем ряду"),
            key = draft,
            allowMove = false,
            allowAddSide = false,
            allowDelete = false,
            maxWeight = 8.0f,
            onMove = {},
            onAddLeft = {},
            onAddRight = {},
            onDelete = {},
            onSaved = {
                if (draft.lower.isNotEmpty()) {
                    val insertIdx = if (cfg.bottomRow.size >= 2) cfg.bottomRow.size - 1 else cfg.bottomRow.size
                    cfg.bottomRow.add(insertIdx, draft)
                    saveAndAutoSync()
                    renderAll()
                }
            }
        )
    }

    private fun editLeftEdgeKey(idx: Int) {
        if (idx !in cfg.leftEdgeKeys.indices) return
        val target = cfg.leftEdgeKeys[idx]
        openKeyEditDialog(
            title = tr("Функциональная кнопка (слева)"),
            key = target,
            allowMove = cfg.leftEdgeKeys.size > 1,
            allowAddSide = true,
            allowDelete = true,
            maxWeight = 3.0f,
            onMove = { delta ->
                val next = idx + delta
                if (next in cfg.leftEdgeKeys.indices) {
                    val tmp = cfg.leftEdgeKeys[idx]
                    cfg.leftEdgeKeys[idx] = cfg.leftEdgeKeys[next]
                    cfg.leftEdgeKeys[next] = tmp
                    saveAndAutoSync()
                    renderAll()
                }
            },
            onAddLeft = {
                cfg.leftEdgeKeys.add(idx, Key("{EMOJI}", "", mutableListOf(), 1.0f, -1))
                saveAndAutoSync()
                renderAll()
                editLeftEdgeKey(idx)
            },
            onAddRight = {
                cfg.leftEdgeKeys.add(idx + 1, Key("{EMOJI}", "", mutableListOf(), 1.0f, -1))
                saveAndAutoSync()
                renderAll()
                editLeftEdgeKey(idx + 1)
            },
            onDelete = {
                cfg.leftEdgeKeys.removeAt(idx)
                saveAndAutoSync()
                renderAll()
            },
            onSaved = {
                if (target.lower.isEmpty()) cfg.leftEdgeKeys.removeAt(idx)
                saveAndAutoSync()
                renderAll()
            }
        )
    }

    private fun editRightEdgeKey(idx: Int) {
        if (idx !in cfg.rightEdgeKeys.indices) return
        val target = cfg.rightEdgeKeys[idx]
        openKeyEditDialog(
            title = tr("Функциональная кнопка (справа)"),
            key = target,
            allowMove = cfg.rightEdgeKeys.size > 1,
            allowAddSide = true,
            allowDelete = true,
            maxWeight = 3.0f,
            onMove = { delta ->
                val next = idx + delta
                if (next in cfg.rightEdgeKeys.indices) {
                    val tmp = cfg.rightEdgeKeys[idx]
                    cfg.rightEdgeKeys[idx] = cfg.rightEdgeKeys[next]
                    cfg.rightEdgeKeys[next] = tmp
                    saveAndAutoSync()
                    renderAll()
                }
            },
            onAddLeft = {
                cfg.rightEdgeKeys.add(idx, Key("{EMOJI}", "", mutableListOf(), 1.0f, -1))
                saveAndAutoSync()
                renderAll()
                editRightEdgeKey(idx)
            },
            onAddRight = {
                cfg.rightEdgeKeys.add(idx + 1, Key("{EMOJI}", "", mutableListOf(), 1.0f, -1))
                saveAndAutoSync()
                renderAll()
                editRightEdgeKey(idx + 1)
            },
            onDelete = {
                cfg.rightEdgeKeys.removeAt(idx)
                saveAndAutoSync()
                renderAll()
            },
            onSaved = {
                if (target.lower.isEmpty()) cfg.rightEdgeKeys.removeAt(idx)
                saveAndAutoSync()
                renderAll()
            }
        )
    }

    private fun editBottomKey(idx: Int) {
        if (idx !in cfg.bottomRow.indices) return
        val target = cfg.bottomRow[idx]
        openKeyEditDialog(
            title = tr("Нижняя кнопка: {0}", Keyboard.caption(target.lower)),
            key = target,
            allowMove = cfg.bottomRow.size > 1,
            allowAddSide = true,
            allowDelete = cfg.bottomRow.size > 1,
            maxWeight = 8.0f,
            onMove = { delta ->
                val next = idx + delta
                if (next in cfg.bottomRow.indices) {
                    val tmp = cfg.bottomRow[idx]
                    cfg.bottomRow[idx] = cfg.bottomRow[next]
                    cfg.bottomRow[next] = tmp
                    saveAndAutoSync()
                    renderAll()
                }
            },
            onAddLeft = {
                cfg.bottomRow.add(idx, Key("{EMOJI}", "", mutableListOf(), 1.0f, -1))
                saveAndAutoSync()
                renderAll()
                editBottomKey(idx)
            },
            onAddRight = {
                cfg.bottomRow.add(idx + 1, Key("{EMOJI}", "", mutableListOf(), 1.0f, -1))
                saveAndAutoSync()
                renderAll()
                editBottomKey(idx + 1)
            },
            onDelete = {
                if (cfg.bottomRow.size > 1) {
                    cfg.bottomRow.removeAt(idx)
                    saveAndAutoSync()
                    renderAll()
                }
            },
            onSaved = {
                if (target.lower.isEmpty() && cfg.bottomRow.size > 1) cfg.bottomRow.removeAt(idx)
                saveAndAutoSync()
                renderAll()
            }
        )
    }

    private fun openKeyEditDialog(
        title: String,
        key: Key,
        allowMove: Boolean,
        allowAddSide: Boolean,
        allowDelete: Boolean,
        maxWeight: Float,
        onMove: (Int) -> Unit,
        onAddLeft: () -> Unit,
        onAddRight: () -> Unit,
        onDelete: () -> Unit,
        onSaved: () -> Unit
    ) {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(18), dp(8), dp(18), dp(8))

        val lowerEt = input(tr("Символ или код функции"), key.lower)
        col.addView(label(tr("Функция или символ"), 13f, C.MUTED))
        col.addView(lowerEt, lp(top = 4))

        // Width control
        val w = floatArrayOf(key.weight.coerceIn(0.5f, maxWeight))
        val wl = label(tr("Ширина: {0}", fmtWeight(w[0])), 15f, C.TEXT, true)
        wl.gravity = Gravity.CENTER
        val wr = LinearLayout(this)
        wr.gravity = Gravity.CENTER_VERTICAL
        wr.addView(button("−") {
            if (w[0] > 0.5f) {
                w[0] = ((w[0] - 0.25f) * 100f).roundToInt() / 100f
                wl.text = tr("Ширина: {0}", fmtWeight(w[0]))
            }
        }, lp(WRAP))
        wr.addView(wl, lp(0, WRAP, 1f))
        wr.addView(button("+") {
            if (w[0] < maxWeight) {
                w[0] = ((w[0] + 0.25f) * 100f).roundToInt() / 100f
                wl.text = tr("Ширина: {0}", fmtWeight(w[0]))
            }
        }, lp(WRAP))
        col.addView(wr, lp(top = 10))

        // Per-key corner radius control
        val rad = intArrayOf(key.radius)
        val rl = label("", 15f, C.TEXT, true)
        rl.gravity = Gravity.CENTER
        fun updateRadLabel() {
            rl.text = if (rad[0] < 0) tr("Закруглённость: авто ({0} dp)", th.radius) else tr("Закруглённость: {0} dp", rad[0])
        }
        updateRadLabel()
        val rr = LinearLayout(this)
        rr.gravity = Gravity.CENTER_VERTICAL
        rr.addView(button("−") {
            val curR = if (rad[0] < 0) th.radius else rad[0]
            rad[0] = (curR - 2).coerceAtLeast(0)
            updateRadLabel()
        }, lp(WRAP))
        rr.addView(rl, lp(0, WRAP, 1f))
        rr.addView(button("+") {
            val curR = if (rad[0] < 0) th.radius else rad[0]
            rad[0] = (curR + 2).coerceAtMost(30)
            updateRadLabel()
        }, lp(WRAP))
        col.addView(rr, lp(top = 8))
        col.addView(
            btnRow(
                button(tr("Авто ({0} dp)", th.radius)) { rad[0] = -1; updateRadLabel() },
                button(tr("Круглая (28 dp)")) { rad[0] = 28; updateRadLabel() }
            ),
            lp(top = 4)
        )

        // Hold symbols
        val holdItems = key.hold.filter { it.isNotEmpty() }.toMutableList()
        val holdTitle = label("", 13f, C.PURPLE, true)
        col.addView(holdTitle, lp(top = 10))
        val holdBox = LinearLayout(this)
        holdBox.orientation = LinearLayout.VERTICAL
        col.addView(holdBox, lp(top = 4))

        holdBox.clipChildren = false
        holdBox.clipToPadding = false
        var renderHold: () -> Unit = {}
        renderHold = {
            holdBox.removeAllViews()
            holdTitle.text = if (holdItems.isEmpty()) tr("При зажатии (пусто)") else tr("При зажатии ({0})", holdItems.size)
            if (holdItems.isEmpty()) {
                holdBox.addView(label(tr("Можно добавить символы или {EMOJI} при зажатии."), 11f, C.MUTED))
            } else {
                val chipsView = DraggableHoldChipsView(this)
                chipsView.setItems(
                    items = holdItems,
                    tf = null,
                    highlightFirst = true,
                    onTapEdit = null,
                    onChanged = { renderHold() }
                )
                holdBox.addView(chipsView, lp())
                holdBox.addView(
                    label(tr("В рамке — основной символ над пальцем. Перетащите символ, чтобы изменить порядок, или нажмите для правки."), 11f, C.MUTED),
                    lp(top = 4)
                )
            }
        }
        renderHold()

        val addHoldEt = input(tr("Символ при зажатии (напр. ! ? …)"), "")
        col.addView(addHoldEt, lp(top = 6))
        col.addView(
            btnRow(
                button(tr("＋ Добавить"), C.BLUE) {
                    val v = addHoldEt.text.toString().trim()
                    if (v.isNotEmpty()) {
                        if (v.contains(' ')) holdItems.addAll(v.split(Regex("\\s+")).filter { it.isNotEmpty() })
                        else holdItems.addAll(splitGraphemes(v))
                        addHoldEt.setText("")
                        renderHold()
                    }
                },
                button(tr("☺ + эмодзи")) {
                    holdItems.add("{EMOJI}")
                    renderHold()
                }
            ),
            lp(top = 4)
        )

        var dlg: Dialog? = null

        fun applyFields() {
            val pending = addHoldEt.text.toString().trim()
            if (pending.isNotEmpty()) {
                if (pending.contains(' ')) holdItems.addAll(pending.split(Regex("\\s+")).filter { it.isNotEmpty() })
                else holdItems.add(pending)
                addHoldEt.setText("")
            }
            key.lower = lowerEt.text.toString()
            key.upper = ""
            key.hold = holdItems.filter { it.isNotEmpty() }.toMutableList()
            key.weight = w[0]
            key.radius = rad[0]
        }

        if (allowMove) {
            col.addView(label(tr("Позиция в ряду:"), 13f, C.MUTED), lp(top = 10))
            col.addView(
                btnRow(
                    button(tr("◀ Влево")) { applyFields(); dlg?.dismiss(); onMove(-1) },
                    button(tr("▶ Вправо")) { applyFields(); dlg?.dismiss(); onMove(1) }
                ),
                lp(top = 4)
            )
        }
        if (allowAddSide) {
            col.addView(
                btnRow(
                    softButton(tr("＋ Слева"), C.PURPLE) { applyFields(); dlg?.dismiss(); onAddLeft() },
                    softButton(tr("＋ Справа"), C.PURPLE) { applyFields(); dlg?.dismiss(); onAddRight() }
                ),
                lp(top = 6)
            )
        }

        col.addView(
            softButton(tr("⚙  Назначить функциональную клавишу"), C.AMBER) {
                showFunctionalKeyPicker(lowerEt.text.toString().trim()) { code ->
                    lowerEt.setText(code)
                }
            },
            lp(top = 12)
        )

        col.setPadding(0, dp(2), 0, dp(4))
        val actions = mutableListOf<SheetAction>()
        actions.add(SheetAction(tr("Сохранить"), C.BLUE) { applyFields(); onSaved() })
        if (allowDelete) {
            actions.add(SheetAction(tr("Удалить кнопку"), C.RED, outline = true) { onDelete() })
        }
        actions.add(SheetAction(tr("Отмена"), outline = true))
        dlg = showBottomSheet(
            title = title,
            bodyView = col,
            actions = actions,
            scrollableBody = true
        )
    }
}
