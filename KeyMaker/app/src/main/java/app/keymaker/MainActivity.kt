package app.keymaker

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var content: FrameLayout
    private lateinit var tabBoxes: List<LinearLayout>
    private lateinit var tabIcons: List<TextView>
    private lateinit var tabLabels: List<TextView>
    private var tab = 0
    private var pendingExportId: String? = null
    private var currentNoteFolderId: String? = null
    private var noteSearchQuery: String = ""
    private var setupExpanded = false
    private val bgExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initTheme()
        pendingExportId = savedInstanceState?.getString("pendingExportId")
        currentNoteFolderId = savedInstanceState?.getString("currentNoteFolderId")
        noteSearchQuery = savedInstanceState?.getString("noteSearchQuery") ?: ""
        store = Store(this)
        store.ensureDefaultKeyboards()
        setupExpanded = store.keyboards().isEmpty()
        window.statusBarColor = C.BG
        window.navigationBarColor = C.SURFACE

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val navDiv = View(this)
        navDiv.setBackgroundColor(C.BORDER)
        root.addView(navDiv, LinearLayout.LayoutParams(MATCH, dp(1)))

        val nav = LinearLayout(this)
        nav.orientation = LinearLayout.HORIZONTAL
        nav.setPadding(dp(8), dp(6), dp(8), dp(8))
        nav.setBackgroundColor(C.SURFACE)
        nav.elevation = dp(8).toFloat()

        val items = listOf(
            "⌨" to tr("Клавиатуры"),
            "Aa" to tr("Шрифты"),
            "✎" to tr("Заметки"),
            "⚙" to tr("Настройки")
        )
        val boxes = mutableListOf<LinearLayout>()
        val icons = mutableListOf<TextView>()
        val labels = mutableListOf<TextView>()

        items.forEachIndexed { i, (iconTxt, titleTxt) ->
            val box = LinearLayout(this)
            box.orientation = LinearLayout.VERTICAL
            box.gravity = Gravity.CENTER
            box.setPadding(dp(4), dp(6), dp(4), dp(6))
            box.isClickable = true
            box.setOnClickListener { show(i, true) }
            box.pressable(0.93f)

            val ic = TextView(this)
            ic.text = iconTxt
            ic.textSize = 17f
            ic.gravity = Gravity.CENTER
            ic.setTypeface(ic.typeface, Typeface.BOLD)
            box.addView(ic, LinearLayout.LayoutParams(WRAP, WRAP))

            val lb = TextView(this)
            lb.text = titleTxt
            lb.textSize = 11f
            lb.gravity = Gravity.CENTER
            lb.maxLines = 1
            lb.ellipsize = TextUtils.TruncateAt.END
            box.addView(lb, lp(WRAP, WRAP, top = 2))

            nav.addView(box, lp(0, WRAP, 1f, 2))
            boxes.add(box)
            icons.add(ic)
            labels.add(lb)
        }
        tabBoxes = boxes
        tabIcons = icons
        tabLabels = labels

        root.addView(nav, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root)
        show(0, true)
        handleIncomingIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (pendingExportId != null) outState.putString("pendingExportId", pendingExportId)
        if (currentNoteFolderId != null) outState.putString("currentNoteFolderId", currentNoteFolderId)
        if (noteSearchQuery.isNotEmpty()) outState.putString("noteSearchQuery", noteSearchQuery)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (tab == 2 && noteSearchQuery.isNotEmpty()) {
            noteSearchQuery = ""
            show(2)
            return
        }
        if (tab == 2 && currentNoteFolderId != null) {
            val cur = store.noteFolder(currentNoteFolderId)
            currentNoteFolderId = cur?.parentId
            show(2)
            return
        }
        super.onBackPressed()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private var resumedOnce = false
    private var shownTab = -1
    private var animatePage = false
    private val tabScrollY = IntArray(4)
    private val noteFolderScrollY = HashMap<String, Int>()
    private var lastRenderedNoteFolderKey: String = "__ROOT__"

    override fun onDestroy() {
        bgExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (resumedOnce) show(tab)
        resumedOnce = true
    }

    override fun startActivity(intent: Intent?) {
        super.startActivity(intent)
        overridePendingTransition(R.anim.enter_forward, R.anim.exit_forward)
    }

    private fun handleIncomingIntent(i: Intent?) {
        if (i == null) return
        if (i.getBooleanExtra("openTranslatorSettings", false)) {
            i.removeExtra("openTranslatorSettings")
            show(3)
            openGeminiTranslatorSettingsDialog()
            return
        }
        val uri: Uri? = when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: i.clipData?.getItemAt(0)?.uri
            }
            else -> null
        }
        if (uri != null) {
            i.action = null
            i.data = null
            i.removeExtra(Intent.EXTRA_STREAM)
            importKeyboardFromUri(uri)
        }
    }

    private fun updateTabLabels() {
        val titles = listOf(tr("Клавиатуры"), tr("Шрифты"), tr("Заметки"), tr("Настройки"))
        tabLabels.forEachIndexed { idx, lb -> if (idx < titles.size) lb.text = titles[idx] }
    }

    private fun show(i: Int, animate: Boolean = false) {
        I18n.init(this)
        updateTabLabels()
        val prev = shownTab
        tab = i
        shownTab = i
        val activeTabColors = listOf(C.BLUE, C.VIOLET, C.ROSE, C.PURPLE)
        tabBoxes.forEachIndexed { j, box ->
            val sel = j == i
            val col = activeTabColors[j]
            val pillBg = blendColor(C.SURFACE, col, if (C.dark) 0.24f else 0.14f)
            box.background = if (sel) rounded(pillBg, 14) else null
            tabIcons[j].setTextColor(if (sel) col else C.MUTED)
            tabLabels[j].setTextColor(if (sel) col else C.MUTED)
            tabLabels[j].setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
        }
        val curSv = if (content.childCount > 0) content.getChildAt(0) as? ScrollView else null
        if (curSv != null && prev in 0..3) {
            tabScrollY[prev] = curSv.scrollY
            if (prev == 2) noteFolderScrollY[lastRenderedNoteFolderKey] = curSv.scrollY
        }

        animatePage = animate
        content.removeAllViews()
        val v = when (i) {
            0 -> keyboardsScreen()
            1 -> fontsScreen()
            2 -> notesScreen()
            else -> settingsScreen()
        }
        content.addView(v)

        val targetY = if (i == 2) {
            val fKey = currentNoteFolderId ?: "__ROOT__"
            lastRenderedNoteFolderKey = fKey
            noteFolderScrollY[fKey] ?: 0
        } else {
            tabScrollY[i]
        }
        if (targetY > 0) v.restoreScrollInstant(targetY)

        if (animate && prev >= 0 && prev != i) {
            val dir = if (i > prev) 1 else -1
            v.translationX = (dir * dp(44)).toFloat()
            v.alpha = 0f
            v.animate().translationX(0f).alpha(1f).setDuration(240).setInterpolator(DecelerateInterpolator(1.6f)).start()
        }
    }

    private fun page(title: String, subtitle: String, heroColor: Int, build: LinearLayout.() -> Unit): ScrollView {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.clipChildren = false
        col.clipToPadding = false
        col.setPadding(dp(14), dp(14), dp(14), dp(28))
        col.addView(hero(title, subtitle, heroColor), lp())
        col.build()
        if (animatePage) {
            for (k in 0 until col.childCount) col.getChildAt(k).popIn(minOf(k, 8) * 35L)
            animatePage = false
        }
        val sv = ScrollView(this)
        sv.addView(col)
        return sv
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun openEditor(id: String) {
        startActivity(Intent(this, KeyboardEditorActivity::class.java).putExtra("id", id))
    }

    private fun makeMiniThemeBadge(th: Theme): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.setPadding(dp(3), dp(3), dp(3), dp(3))
        box.background = roundedStroke(th.bg, withAlpha(contrast(th.bg), 30), 8, 1)

        val r1 = LinearLayout(this)
        r1.orientation = LinearLayout.HORIZONTAL
        repeat(3) {
            val k = View(this)
            k.background = rounded(th.key, 2)
            r1.addView(k, LinearLayout.LayoutParams(0, dp(5), 1f).apply { setMargins(dp(1), 0, dp(1), 0) })
        }
        val r2 = LinearLayout(this)
        r2.orientation = LinearLayout.HORIZONTAL
        val sp = View(this)
        sp.background = rounded(th.key, 2)
        val ent = View(this)
        ent.background = rounded(th.accent, 2)
        r2.addView(sp, LinearLayout.LayoutParams(0, dp(5), 2f).apply { setMargins(dp(1), 0, dp(1), 0) })
        r2.addView(ent, LinearLayout.LayoutParams(0, dp(5), 1f).apply { setMargins(dp(1), 0, dp(1), 0) })

        box.addView(r1, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(r2, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(2) })
        return box
    }

    // ---------------- Вкладка 1: Клавиатуры ----------------
    private fun keyboardsScreen(): ScrollView = page(tr("Клавиатуры"), tr("Создавайте, меняйте порядок и выбирайте активную"), C.BLUE) {
        val allKbs = store.keyboards()

        // Quick action row (clearly separated from keyboard cards)
        val createBtn = button(tr("＋  Новая клавиатура"), C.BLUE) {
            createNewKeyboardDialog()
        }
        val importBtn = outlineButton(tr("⬇  Импорт"), C.BORDER, C.TEXT) {
            pickImportKeyboard()
        }
        val actionRow = LinearLayout(this@MainActivity)
        actionRow.orientation = LinearLayout.HORIZONTAL
        actionRow.addView(createBtn, LinearLayout.LayoutParams(0, WRAP, 1.55f).apply { rightMargin = dp(6) })
        actionRow.addView(importBtn, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(actionRow, lp(top = 12))

        // Compact collapsible "Подключение и проверка" card
        val setupBox = settingsGroup {
            val headerRow = LinearLayout(this@MainActivity)
            headerRow.orientation = LinearLayout.HORIZONTAL
            headerRow.gravity = Gravity.CENTER_VERTICAL
            headerRow.setPadding(dp(14), dp(10), dp(14), dp(10))
            headerRow.isClickable = true
            headerRow.setOnClickListener {
                setupExpanded = !setupExpanded
                show(0)
            }
            val ic = TextView(this@MainActivity)
            ic.text = "⚡"
            ic.textSize = 14f
            ic.gravity = Gravity.CENTER
            ic.setTextColor(C.AMBER)
            ic.background = rounded(blendColor(C.SURFACE, C.AMBER, if (C.dark) 0.24f else 0.14f), 9)
            val ilp = LinearLayout.LayoutParams(dp(28), dp(28))
            ilp.rightMargin = dp(10)
            headerRow.addView(ic, ilp)

            headerRow.addView(label(tr("Подключить или проверить клавиатуру"), 13.5f, C.TEXT, true), lp(0, WRAP, 1f))
            headerRow.addView(label(if (setupExpanded) "▲" else "▼", 12f, C.MUTED), lp(WRAP, WRAP))
            addView(headerRow, lp())

            if (setupExpanded) {
                addView(groupDivider())
                val inner = LinearLayout(this@MainActivity)
                inner.orientation = LinearLayout.VERTICAL
                inner.setPadding(dp(14), dp(10), dp(14), dp(12))
                inner.addView(
                    label(tr("1. Включите Key Maker в системе  ·  2. Выберите её при вводе"), 12f, C.MUTED)
                )
                inner.addView(
                    btnRow(
                        softButton(tr("1. Включить"), C.BLUE) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
                        softButton(tr("2. Выбрать"), C.PURPLE) {
                            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
                        }
                    ),
                    lp(top = 8)
                )
                val test = input(tr("Нажмите сюда, чтобы проверить ввод"))
                inner.addView(test, lp(top = 8))
                addView(inner, lp())
            }
        }
        addView(setupBox, lp(top = 10))

        // Section header for Keyboards list (clearly demarcated!)
        val enabledCount = allKbs.count { it.inSwitcher }
        val hdrRow = LinearLayout(this@MainActivity)
        hdrRow.orientation = LinearLayout.HORIZONTAL
        hdrRow.gravity = Gravity.CENTER_VERTICAL
        hdrRow.setPadding(dp(4), 0, dp(2), 0)
        val hdrTitle = label(tr("МОИ КЛАВИАТУРЫ ({0})", allKbs.size), 11.5f, C.MUTED, true)
        hdrTitle.letterSpacing = 0.06f
        hdrRow.addView(hdrTitle, lp(0, WRAP, 1f))
        if (allKbs.isNotEmpty()) {
            val swLink = label(tr("🌐 В списке: {0}/{1} ›", enabledCount, allKbs.size), 12f, C.BLUE, true)
            swLink.setPadding(dp(6), dp(4), dp(4), dp(4))
            swLink.setOnClickListener { pickSwitcherKeyboards() }
            hdrRow.addView(swLink, lp(WRAP, WRAP))
        }
        addView(hdrRow, lp(top = 16))

        if (allKbs.isEmpty()) {
            val emptyCard = card()
            emptyCard.gravity = Gravity.CENTER_HORIZONTAL
            emptyCard.addView(label(tr("У вас пока нет клавиатур"), 16f, C.TEXT, true).apply { gravity = Gravity.CENTER })
            emptyCard.addView(
                label(tr("Нажмите «＋ Новая клавиатура» выше или загрузите шрифт во вкладке «Шрифты»."), 13f, C.MUTED).apply {
                    gravity = Gravity.CENTER
                },
                lp(top = 6)
            )
            addView(emptyCard, lp(top = 8))
            return@page
        }

        if (allKbs.size > 1) {
            addView(
                label(tr("Тяните ☰ слева, чтобы менять порядок переключения по кнопке 🌐"), 11.5f, C.MUTED).apply {
                    setPadding(dp(4), 0, dp(4), 0)
                },
                lp(top = 2)
            )
        }

        val kbListBox = LinearLayout(this@MainActivity)
        kbListBox.orientation = LinearLayout.VERTICAL
        kbListBox.clipChildren = false
        kbListBox.clipToPadding = false
        addView(kbListBox, lp())

        val orderedIds = allKbs.map { it.id }.toMutableList()
        val slotCards = ArrayList<LinearLayout>(allKbs.size)
        val activeId = store.activeKeyboard()?.id
        val dragCtrl = KeyboardCardDragController(kbListBox, slotCards, orderedIds, activeId)

        for (k in allKbs) {
            val active = k.id == activeId
            val isSpecialIth = k.isIthkuilSpecial()
            val effTheme = store.effectiveTheme(k)
            val c = LinearLayout(this@MainActivity)
            c.orientation = LinearLayout.VERTICAL
            c.setPadding(dp(12), dp(12), dp(12), dp(12))
            val cardBg = when {
                isSpecialIth && active -> blendColor(C.KB_ACTIVE_BG, C.CYAN, if (C.dark) 0.16f else 0.10f)
                isSpecialIth -> blendColor(C.KB_BG, C.CYAN, if (C.dark) 0.14f else 0.08f)
                active -> C.KB_ACTIVE_BG
                else -> C.KB_BG
            }
            val cardBorder = when {
                isSpecialIth -> C.CYAN
                active -> C.KB_ACTIVE_BORDER
                else -> C.KB_BORDER
            }
            c.background = roundedStroke(cardBg, cardBorder, 18, if (active || isSpecialIth) 2 else 1)
            c.elevation = dp(2).toFloat()
            c.tag = k.id

            val headRow = LinearLayout(this@MainActivity)
            headRow.gravity = Gravity.CENTER_VERTICAL

            if (allKbs.size > 1) {
                val handle = TextView(this@MainActivity)
                handle.text = "☰"
                handle.textSize = 18f
                handle.setTextColor(C.MUTED)
                handle.gravity = Gravity.CENTER
                handle.minWidth = dp(32)
                handle.minHeight = dp(36)
                handle.setPadding(dp(2), dp(4), dp(6), dp(4))
                dragCtrl.attach(handle, c)
                headRow.addView(handle, lp(WRAP, WRAP))
            }

            // Mini visual theme preview for instant recognition
            val badge = makeMiniThemeBadge(effTheme)
            val blp = LinearLayout.LayoutParams(dp(34), dp(24))
            blp.rightMargin = dp(10)
            headRow.addView(badge, blp)

            val titleCol = LinearLayout(this@MainActivity)
            titleCol.orientation = LinearLayout.VERTICAL
            val nameRow = LinearLayout(this@MainActivity)
            nameRow.orientation = LinearLayout.HORIZONTAL
            nameRow.gravity = Gravity.CENTER_VERTICAL

            val nameTv = label(k.name, 16f, C.TEXT, true)
            nameTv.maxLines = 1
            nameTv.ellipsize = TextUtils.TruncateAt.END
            nameRow.addView(nameTv, LinearLayout.LayoutParams(WRAP, WRAP))
            if (isSpecialIth) {
                val spChip = TextView(this@MainActivity)
                spChip.text = "✦ " + tr("Спец.")
                spChip.textSize = 10.5f
                spChip.setTypeface(null, Typeface.BOLD)
                spChip.setTextColor(C.CYAN)
                spChip.setPadding(dp(7), dp(2), dp(7), dp(2))
                spChip.background = roundedStroke(blendColor(C.SURFACE, C.CYAN, if (C.dark) 0.24f else 0.14f), withAlpha(C.CYAN, 60), 8, 1)
                nameRow.addView(spChip, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(6) })
            }
            nameRow.addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            titleCol.addView(nameRow, lp())

            val metaParts = mutableListOf<String>()
            if (active) metaParts.add(tr("● Активна"))
            if (k.letterPages.size > 1) metaParts.add(tr("{0} стр.", k.letterPages.size))
            if (k.font != null) metaParts.add(k.font!!.substringBeforeLast('.'))
            metaParts.add(if (k.customTheme) tr("свой стиль") else tr("общий стиль"))
            val metaTv = label(metaParts.joinToString(" · "), 12f, if (active) C.PURPLE else C.MUTED, active)
            metaTv.maxLines = 1
            metaTv.ellipsize = TextUtils.TruncateAt.END
            titleCol.addView(metaTv, lp(top = 1))
            headRow.addView(titleCol, lp(0, WRAP, 1f))

            // Compact switcher toggle chip
            val swChip = TextView(this@MainActivity)
            swChip.text = "🌐"
            swChip.textSize = 14f
            swChip.gravity = Gravity.CENTER
            swChip.alpha = if (k.inSwitcher) 1f else 0.35f
            swChip.background = roundedStroke(
                if (k.inSwitcher) blendColor(C.SURFACE, C.PURPLE, if (C.dark) 0.25f else 0.16f) else Color.TRANSPARENT,
                if (k.inSwitcher) C.PURPLE else C.BORDER,
                10,
                1
            )
            swChip.setOnClickListener {
                store.setInSwitcher(k.id, !k.inSwitcher)
                toast(if (!k.inSwitcher) tr("«{0}» добавлена в кнопку 🌐", k.name) else tr("«{0}» скрыта из кнопки 🌐", k.name))
                show(0)
            }
            val swLp = LinearLayout.LayoutParams(dp(34), dp(34))
            swLp.leftMargin = dp(6)
            headRow.addView(swChip, swLp)

            // Compact overflow menu (Export / Rename / Delete)
            val moreBtn = TextView(this@MainActivity)
            moreBtn.text = "⋮"
            moreBtn.textSize = 18f
            moreBtn.setTypeface(moreBtn.typeface, Typeface.BOLD)
            moreBtn.setTextColor(C.MUTED)
            moreBtn.gravity = Gravity.CENTER
            moreBtn.background = rounded(Color.TRANSPARENT, 10)
            moreBtn.setOnClickListener { openKeyboardMenu(k) }
            val mlp = LinearLayout.LayoutParams(dp(32), dp(34))
            mlp.leftMargin = dp(2)
            headRow.addView(moreBtn, mlp)

            c.addView(headRow, lp())

            // Clean 2-button bottom row
            val editBtn = softButton(tr("✎  Редактировать"), C.BLUE) { openEditor(k.id) }
            val actBtn: View = if (active) {
                val done = TextView(this@MainActivity)
                done.text = tr("✓  Активна")
                done.textSize = 13f
                done.setTypeface(done.typeface, Typeface.BOLD)
                done.setTextColor(C.PURPLE)
                done.gravity = Gravity.CENTER
                done.setPadding(dp(10), dp(9), dp(10), dp(9))
                done.background = roundedStroke(
                    blendColor(C.KB_ACTIVE_BG, C.PURPLE, if (C.dark) 0.18f else 0.12f),
                    withAlpha(C.PURPLE, 45),
                    13,
                    1
                )
                done
            } else {
                softButton(tr("Сделать активной"), C.PURPLE) {
                    store.setActive(k.id)
                    show(0)
                }
            }
            c.addView(btnRow(editBtn, actBtn), lp(top = 10))

            slotCards.add(c)
            kbListBox.addView(c, lp(top = 10))
        }
    }

    private fun createNewKeyboardDialog() {
        showMenuSheet(
            title = tr("Новая клавиатура"),
            subtitle = tr("Выберите, с чего начать"),
            items = listOf(
                SheetItem("⌨", C.BLUE, tr("Пустая клавиатура"), tr("Чистая сетка для своей раскладки с нуля")) {
                    val k = Keyboard.blank(
                        tr("Клавиатура") + " " + (store.keyboards().size + 1),
                        store.globalKeyboardTheme(),
                        store.globalControls(),
                        store.newKeyboardNumberRowMode()
                    )
                    store.saveKeyboard(k)
                    openEditor(k.id)
                },
                SheetItem("🌍", C.PURPLE, tr("Выбрать готовую раскладку"), tr("QWERTY, ЙЦУКЕН, греческая, арабская, иврит, кана, IPA…")) {
                    showScriptPresetPicker { preset ->
                        val existingNames = store.keyboards().map { it.name }.toHashSet()
                        var candidate = preset.defaultKbName
                        var n = 2
                        while (candidate in existingNames) {
                            candidate = "${preset.defaultKbName} $n"
                            n++
                        }
                        val k = ScriptPresets.buildKeyboard(
                            preset,
                            candidate,
                            store.globalKeyboardTheme(),
                            store.globalControls(),
                            store.newKeyboardNumberRowMode()
                        )
                        store.saveKeyboard(k)
                        openEditor(k.id)
                    }
                }
            )
        )
    }

    private fun openKeyboardMenu(k: Keyboard) {
        showMenuSheet(
            title = k.name,
            subtitle = if (k.font != null) tr("Шрифт: {0}", k.font) else tr("Системный шрифт"),
            items = listOf(
                SheetItem("✎", C.BLUE, tr("Редактировать клавиатуру"), tr("Клавиши, цвета, размеры и поведение")) {
                    openEditor(k.id)
                },
                SheetItem("⧉", C.PURPLE, tr("Копировать"), tr("Создать копию этой клавиатуры в списке")) {
                    store.duplicateKeyboard(k)
                    toast(tr("Создана копия клавиатуры"))
                    show(0)
                },
                SheetItem("⬆", C.CYAN, tr("Экспортировать (.kmkb)"), tr("Поделиться или сохранить файл клавиатуры")) {
                    exportKeyboardDialog(k)
                },
                SheetItem(
                    "🌐", C.PURPLE,
                    if (k.inSwitcher) tr("Скрыть из кнопки «🌐»") else tr("Добавить в кнопку «🌐»"),
                    if (k.inSwitcher) tr("Сейчас участвует в переключении") else tr("Сейчас скрыта из переключения")
                ) {
                    store.setInSwitcher(k.id, !k.inSwitcher)
                    show(0)
                },
                if (k.isIthkuilSpecial()) {
                    SheetItem("⏻", C.AMBER, tr("Отключить клавиатуру Ифкуиль"), tr("Скрыть из списка и выключить в «Специальных возможностях»"), destructive = true) {
                        store.setIthkuilKeyboardEnabled(false)
                        toast(tr("Клавиатура Ифкуиль отключена"))
                        show(0)
                    }
                } else {
                    SheetItem("✕", C.RED, tr("Удалить клавиатуру"), tr("Без возможности восстановления"), destructive = true) {
                        confirm(tr("Удалить клавиатуру «{0}»?", k.name)) {
                            store.deleteKeyboard(k.id)
                            show(0)
                        }
                    }
                }
            )
        )
    }

    private inner class KeyboardCardDragController(
        private val listBox: LinearLayout,
        private val slotCards: MutableList<LinearLayout>,
        private val orderedIds: MutableList<String>,
        private val activeId: String?
    ) {
        private val uiHandler = Handler(Looper.getMainLooper())
        private val gapPx = dp(10).toFloat()
        private var dragging = false
        private var settling = false
        private var dragCard: LinearLayout? = null
        private var dragHandle: View? = null
        private var scrollView: ScrollView? = null
        private var startSlot = 0
        private var targetSlot = 0
        private var downRawY = 0f
        private var downScrollY = 0
        private var lastRawY = 0f
        private var baseStartTop = 0f
        private var listMinTop = 0f
        private var listMaxBottom = 0f
        private val cardHeights = HashMap<LinearLayout, Float>()
        private val cardBaseTops = HashMap<LinearLayout, Float>()

        private val autoScrollTask = object : Runnable {
            override fun run() {
                if (!dragging) return
                val sv = scrollView ?: return
                val loc = IntArray(2)
                sv.getLocationOnScreen(loc)
                val relY = lastRawY - loc[1]
                val edgeZone = dp(88).toFloat()
                var scrollDelta = 0

                if (relY < edgeZone) {
                    val ratio = ((edgeZone - relY) / edgeZone).coerceIn(0f, 1f)
                    scrollDelta = -(dp(3) + (dp(15) * ratio * ratio).toInt())
                } else if (relY > sv.height - edgeZone) {
                    val distFromBot = sv.height - relY
                    val ratio = ((edgeZone - distFromBot) / edgeZone).coerceIn(0f, 1f)
                    scrollDelta = dp(3) + (dp(15) * ratio * ratio).toInt()
                }

                if (scrollDelta != 0) {
                    val before = sv.scrollY
                    sv.scrollBy(0, scrollDelta)
                    if (sv.scrollY != before) {
                        updateDrag()
                    }
                }
                uiHandler.postDelayed(this, 16L)
            }
        }

        private fun findScrollParent(v: View): ScrollView? {
            var cur: View? = v.parent as? View
            while (cur != null) {
                if (cur is ScrollView) return cur
                cur = cur.parent as? View
            }
            return null
        }

        private fun normalCardBg(cardView: LinearLayout): GradientDrawable {
            val idStr = cardView.tag as? String
            val isAct = idStr == activeId
            val isSpec = idStr == Keyboard.ITHKUIL_SPECIAL_ID
            val bg = when {
                isSpec && isAct -> blendColor(C.KB_ACTIVE_BG, C.CYAN, if (C.dark) 0.16f else 0.10f)
                isSpec -> blendColor(C.KB_BG, C.CYAN, if (C.dark) 0.14f else 0.08f)
                isAct -> C.KB_ACTIVE_BG
                else -> C.KB_BG
            }
            val border = if (isSpec) C.CYAN else if (isAct) C.KB_ACTIVE_BORDER else C.KB_BORDER
            return roundedStroke(bg, border, 18, if (isAct || isSpec) 2 else 1)
        }

        private fun computeSlotTops(forTarget: Int): LinkedHashMap<LinearLayout, Float> {
            val dc = dragCard!!
            val virt = ArrayList<LinearLayout>(slotCards.size)
            for (v in slotCards) if (v !== dc) virt.add(v)
            val safeTarget = forTarget.coerceIn(0, virt.size)
            virt.add(safeTarget, dc)

            val tops = LinkedHashMap<LinearLayout, Float>(virt.size)
            var y = baseStartTop
            for (v in virt) {
                tops[v] = y
                y += (cardHeights[v] ?: v.height.toFloat()) + gapPx
            }
            return tops
        }

        private fun updateDrag() {
            val dc = dragCard ?: return
            val sv = scrollView
            val curScrollY = sv?.scrollY ?: 0
            val rawDy = (lastRawY - downRawY) + (curScrollY - downScrollY)

            val baseTop = cardBaseTops[dc] ?: dc.top.toFloat()
            val dcH = cardHeights[dc] ?: dc.height.toFloat()
            val cushion = dp(24).toFloat()
            val minTrans = (listMinTop - cushion) - baseTop
            val maxTrans = (listMaxBottom + cushion) - (baseTop + dcH)
            val clampedTrans = rawDy.coerceIn(minTrans, maxTrans)
            dc.translationY = clampedTrans

            val dragCenterY = baseTop + dcH / 2f + clampedTrans

            val others = ArrayList<LinearLayout>(slotCards.size - 1)
            for (v in slotCards) if (v !== dc) others.add(v)

            var newTarget = 0
            var y = baseStartTop
            for (other in others) {
                val oh = cardHeights[other] ?: other.height.toFloat()
                val slotCenter = y + oh / 2f
                if (dragCenterY > slotCenter) {
                    newTarget++
                }
                y += oh + gapPx
            }

            if (newTarget != targetSlot) {
                targetSlot = newTarget
                val desiredTops = computeSlotTops(targetSlot)
                for (v in slotCards) {
                    if (v === dc) continue
                    val targetTop = desiredTops[v] ?: continue
                    val origTop = cardBaseTops[v] ?: v.top.toFloat()
                    v.animate()
                        .translationY(targetTop - origTop)
                        .setDuration(190L)
                        .setInterpolator(DecelerateInterpolator(1.6f))
                        .start()
                }
                dragHandle?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
        }

        private fun finishDrag() {
            uiHandler.removeCallbacks(autoScrollTask)
            val dc = dragCard ?: return
            dragging = false
            settling = true
            scrollView?.requestDisallowInterceptTouchEvent(false)

            val finalTops = computeSlotTops(targetSlot)
            val destTop = finalTops[dc] ?: (cardBaseTops[dc] ?: dc.top.toFloat())
            val origTop = cardBaseTops[dc] ?: dc.top.toFloat()
            val finalTransY = destTop - origTop
            val fromSlot = startSlot
            val toSlot = targetSlot

            dc.animate()
                .translationY(finalTransY)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(170L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .withEndAction {
                    dc.translationZ = 0f
                    dc.elevation = dp(2).toFloat()
                    dc.background = normalCardBg(dc)
                    for (v in slotCards) {
                        v.animate().cancel()
                        v.translationY = 0f
                    }
                    if (toSlot != fromSlot && fromSlot in slotCards.indices && toSlot in slotCards.indices) {
                        val movedCard = slotCards.removeAt(fromSlot)
                        slotCards.add(toSlot, movedCard)
                        val movedId = orderedIds.removeAt(fromSlot)
                        orderedIds.add(toSlot, movedId)
                        store.reorderKeyboards(orderedIds)

                        listBox.removeAllViews()
                        for (v in slotCards) {
                            listBox.addView(v, lp(top = 10))
                        }
                    }
                    dragCard = null
                    dragHandle = null
                    settling = false
                }
                .start()
        }

        @SuppressLint("ClickableViewAccessibility")
        fun attach(handle: View, cardView: LinearLayout) {
            handle.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (dragging || settling) return@setOnTouchListener false
                        val idx = slotCards.indexOf(cardView)
                        if (idx < 0) return@setOnTouchListener false

                        dragging = true
                        dragCard = cardView
                        dragHandle = handle
                        scrollView = findScrollParent(listBox)
                        startSlot = idx
                        targetSlot = idx
                        downRawY = e.rawY
                        lastRawY = e.rawY
                        downScrollY = scrollView?.scrollY ?: 0

                        cardHeights.clear()
                        cardBaseTops.clear()
                        for (v in slotCards) {
                            v.animate().cancel()
                            v.translationY = 0f
                            cardHeights[v] = v.height.toFloat()
                            cardBaseTops[v] = v.top.toFloat()
                        }
                        baseStartTop = slotCards.first().top.toFloat()
                        listMinTop = baseStartTop
                        val last = slotCards.last()
                        listMaxBottom = last.top.toFloat() + last.height.toFloat()

                        scrollView?.requestDisallowInterceptTouchEvent(true)
                        handle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        cardView.translationZ = dp(18).toFloat()
                        cardView.elevation = dp(12).toFloat()
                        val isAct = (cardView.tag as? String) == activeId
                        cardView.background = roundedStroke(
                            if (isAct) C.KB_ACTIVE_BG else C.KB_BG,
                            C.BLUE,
                            18,
                            2
                        )
                        cardView.animate()
                            .scaleX(1.02f)
                            .scaleY(1.02f)
                            .alpha(0.96f)
                            .setDuration(110L)
                            .start()

                        uiHandler.removeCallbacks(autoScrollTask)
                        uiHandler.postDelayed(autoScrollTask, 16L)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!dragging || dragCard !== cardView) return@setOnTouchListener false
                        lastRawY = e.rawY
                        updateDrag()
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!dragging || dragCard !== cardView) return@setOnTouchListener false
                        finishDrag()
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun pickSwitcherKeyboards() {
        val all = store.keyboards()
        if (all.isEmpty()) {
            toast(tr("Сначала создайте хотя бы одну клавиатуру"))
            return
        }
        val names = all.map { it.name }
        val checked = BooleanArray(all.size) { all[it].inSwitcher }
        showMultiChoiceSheet(
            title = tr("Клавиатуры для кнопки «🌐»"),
            subtitle = tr("Выберите, какие раскладки будут переключаться по нажатию глобуса"),
            labels = names,
            checked = checked,
            onSave = { res ->
                val selected = HashSet<String>()
                for (i in all.indices) {
                    if (res[i]) selected.add(all[i].id)
                }
                store.setSwitcherIds(selected)
                if (selected.isEmpty()) {
                    toast(tr("Ни одна не выбрана — кнопка 🌐 откроет системные клавиатуры"))
                }
                show(tab)
            },
            onSelectAll = {
                store.setSwitcherIds(all.map { it.id }.toSet())
                show(tab)
            }
        )
    }

    private fun exportKeyboardDialog(k: Keyboard) {
        val sub = if (k.font != null) tr("Включая шрифт {0}", k.font) else tr("Формат .kmkb")
        showMenuSheet(
            title = tr("Экспорт «{0}»", k.name),
            subtitle = sub,
            items = listOf(
                SheetItem("↗", C.BLUE, tr("Поделиться файлом (.kmkb)"), tr("Отправить в Telegram или мессенджер")) {
                    shareKeyboardFile(k)
                },
                SheetItem("💾", C.GREEN, tr("Сохранить в файлы (.kmkb)"), tr("Сохранить в память устройства")) {
                    saveKeyboardFile(k)
                }
            )
        )
    }

    private fun shareKeyboardFile(k: Keyboard) {
        val f = store.exportKeyboardToCache(k)
        if (f == null) {
            toast(tr("Не удалось подготовить файл для экспорта"))
            return
        }
        val uri = ExportProvider.uriFor(f.name)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, k.name)
            clipData = ClipData.newRawUri(k.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(share, tr("Поделиться клавиатурой «{0}»", k.name)))
    }

    private fun saveKeyboardFile(k: Keyboard) {
        pendingExportId = k.id
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, store.exportFileName(k))
        }
        startActivityForResult(i, 3)
    }

    private fun pickImportKeyboard() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(i, 2)
    }

    private fun exportAllBackupDialog() {
        showMenuSheet(
            title = tr("Экспорт всех данных"),
            subtitle = tr("Все клавиатуры, настройки, шрифты, словари T9 и заметки"),
            items = listOf(
                SheetItem("↗", C.BLUE, tr("Поделиться резервной копией (.kmbak)"), tr("Отправить в Telegram, мессенджер или облако")) {
                    bgExecutor.execute {
                        val f = store.exportAllToCache()
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            if (f == null) {
                                toast(tr("Не удалось подготовить резервную копию"))
                            } else {
                                val uri = ExportProvider.uriFor(f.name)
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/octet-stream"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    putExtra(Intent.EXTRA_SUBJECT, f.name)
                                    clipData = ClipData.newRawUri(f.name, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(Intent.createChooser(share, tr("Поделиться резервной копией Key Maker")))
                            }
                        }
                    }
                },
                SheetItem("💾", C.GREEN, tr("Сохранить в файлы (.kmbak)"), tr("Выбрать папку на устройстве")) {
                    val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, store.backupFileName())
                    }
                    startActivityForResult(i, 4)
                }
            )
        )
    }

    private fun pickImportBackup() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(i, 5)
    }

    private fun importBackupFromUri(uri: Uri, allowKeyboardFallback: Boolean = false) {
        bgExecutor.execute {
            val preview = store.inspectBackup(uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (preview == null) {
                    if (allowKeyboardFallback) {
                        importSingleKeyboardFromUri(uri)
                    } else {
                        toast(tr("Не удалось открыть резервную копию. Выберите файл .kmbak."))
                    }
                    return@runOnUiThread
                }
                val details = buildString {
                    append(tr("В файле найдено:")).append("\n")
                    append("• ").append(tr("Клавиатур: {0}", preview.keyboardsCount)).append("\n")
                    append("• ").append(tr("Шрифтов: {0}", preview.fontsCount)).append("\n")
                    append("• ").append(tr("Словарей T9: {0}", preview.customDictsCount))
                    if (preview.learnedWordsCount > 0) append(" (").append(tr("выучено слов: {0}", preview.learnedWordsCount)).append(")")
                    append("\n• ").append(tr("Заметок: {0}", preview.notesCount))
                    append("\n• ").append(tr("Все общие настройки, функц. кнопки и настройки T9"))
                }
                showMessageSheet(
                    title = tr("Импорт всех данных"),
                    message = details,
                    actions = listOf(
                        SheetAction(tr("Заменить всё"), C.BLUE) { applyBackupImport(uri, replaceExisting = true) },
                        SheetAction(tr("Добавить к текущим"), C.PURPLE, soft = true) { applyBackupImport(uri, replaceExisting = false) },
                        SheetAction(tr("Отмена"), outline = true)
                    )
                )
            }
        }
    }

    private fun applyBackupImport(uri: Uri, replaceExisting: Boolean) {
        bgExecutor.execute {
            val res = store.importBackup(uri, replaceExisting)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (res == null) {
                    toast(tr("Не удалось восстановить резервную копию"))
                    return@runOnUiThread
                }
                show(0)
                val title = if (res.replaced) tr("Резервная копия восстановлена") else tr("Данные добавлены")
                val msg = buildString {
                    append(tr("Клавиатур: {0}", res.keyboardsCount)).append("\n")
                    append(tr("Шрифтов: {0}", res.fontsCount)).append("\n")
                    append(tr("Словарей T9: {0}", res.dictsCount)).append("\n")
                    append(tr("Заметок: {0}", res.notesCount)).append("\n")
                    append(tr("Все общие настройки и функциональные кнопки применены."))
                }
                showMessageSheet(
                    title = title,
                    message = msg,
                    actions = listOf(SheetAction(tr("Готово"), C.BLUE))
                )
            }
        }
    }

    private fun importKeyboardFromUri(uri: Uri) {
        importBackupFromUri(uri, allowKeyboardFallback = true)
    }

    private fun importSingleKeyboardFromUri(uri: Uri) {
        val res = store.importKeyboard(uri)
        if (res == null) {
            toast(tr("Не удалось импортировать файл. Выберите .kmkb (клавиатура) или .kmbak (резервная копия)."))
            return
        }
        show(0)
        val lines = mutableListOf<String>()
        lines.add(tr("Клавиатура «{0}» добавлена.", res.keyboard.name))
        if (res.importedFont != null) {
            if (res.fontReused) {
                lines.add(tr("Шрифт «{0}» уже установлен и подключён.", res.importedFont))
            } else {
                lines.add(tr("Шрифт «{0}» импортирован вместе с клавиатурой.", res.importedFont))
            }
        } else if (res.missingFont != null) {
            lines.add(tr("Внимание: шрифт «{0}» не был вложен в файл, использован системный.", res.missingFont))
        }
        if (res.hasBg) {
            lines.add(tr("Фоновое изображение также восстановлено."))
        }
        showMessageSheet(
            title = tr("Импорт выполнен"),
            message = lines.joinToString("\n"),
            actions = listOf(
                SheetAction(tr("Сделать активной"), C.BLUE) {
                    store.setActive(res.keyboard.id)
                    show(0)
                    toast(tr("Клавиатура «{0}» активна", res.keyboard.name))
                },
                SheetAction(tr("Редактировать"), C.PURPLE, soft = true) {
                    openEditor(res.keyboard.id)
                },
                SheetAction(tr("Готово"), outline = true)
            )
        )
    }

    // ---------------- Вкладка 2: Шрифты ----------------
    private fun fontsScreen(): ScrollView = page(tr("Шрифты"), tr("Загрузите .ttf / .otf для создания своих клавиатур"), C.VIOLET) {
        addView(button(tr("＋  Добавить шрифт (.ttf / .otf)"), C.BLUE) { pickFont() }, lp(top = 12))
        val names = store.fontNames()
        addView(sectionHeader(tr("Установленные шрифты"), "${names.size}"), lp(top = 16))
        if (names.isEmpty()) {
            val emptyCard = card()
            emptyCard.addView(
                label(tr("Пока нет шрифтов. Добавьте .ttf или .otf файл — и сразу сможете создать клавиатуру с его символами."), 13.5f, C.MUTED)
            )
            addView(emptyCard, lp(top = 8))
        }
        for (n in names) {
            val c = card()
            val topR = LinearLayout(this@MainActivity)
            topR.gravity = Gravity.CENTER_VERTICAL
            topR.addView(label(n, 13f, C.MUTED, true), lp(0, WRAP, 1f))
            val delBtn = outlineButton("✕", withAlpha(C.RED, 55), C.RED) {
                confirm(tr("Удалить шрифт «{0}»?", n)) { store.deleteFont(n); show(1) }
            }
            delBtn.setPadding(dp(10), dp(4), dp(10), dp(4))
            delBtn.textSize = 12f
            topR.addView(delBtn, lp(WRAP, WRAP))
            c.addView(topR, lp())

            val sample = label(tr("Съешь ещё этих мягких булок AaBbCc 123 ★"), 21f, C.TEXT)
            val tf = store.typeface(n)
            if (tf != null) sample.typeface = tf
            c.addView(sample, lp(top = 8))

            c.addView(softButton(tr("⌨  Создать клавиатуру из шрифта"), C.BLUE) { makeFromFont(n) }, lp(top = 10))
            addView(c, lp(top = 10))
        }
    }

    private fun pickFont() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        startActivityForResult(i, 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            1 -> {
                val name = try { store.importFont(uri) } catch (e: Exception) { null }
                if (name == null) {
                    toast(tr("Не удалось добавить шрифт. Нужен корректный .ttf или .otf файл."))
                } else {
                    show(1)
                    showMessageSheet(
                        title = tr("Шрифт добавлен"),
                        message = tr("Шрифт «{0}» установлен. Создать клавиатуру с его символами прямо сейчас?", name),
                        actions = listOf(
                            SheetAction(tr("Позже"), outline = true),
                            SheetAction(tr("Создать"), C.BLUE) { makeFromFont(name) }
                        )
                    )
                }
            }
            2 -> importKeyboardFromUri(uri)
            3 -> {
                val id = pendingExportId
                pendingExportId = null
                val k = if (id != null) store.keyboards().firstOrNull { it.id == id } else null
                if (k == null) {
                    toast(tr("Клавиатура не найдена"))
                    return
                }
                val ok = store.exportKeyboardToUri(k, uri)
                if (ok) {
                    toast(if (k.font != null) tr("Клавиатура «{0}» сохранена (вместе со шрифтом)", k.name) else tr("Клавиатура «{0}» сохранена", k.name))
                } else {
                    toast(tr("Не удалось сохранить файл"))
                }
            }
            4 -> {
                bgExecutor.execute {
                    val ok = store.exportAllToUri(uri)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (ok) {
                            toast(tr("Резервная копия всех клавиатур и настроек сохранена"))
                        } else {
                            toast(tr("Не удалось сохранить резервную копию"))
                        }
                    }
                }
            }
            5 -> importBackupFromUri(uri, allowKeyboardFallback = true)
        }
    }

    private fun makeFromFont(name: String) {
        val sc = store.fontScripts(name)
        if (sc.size <= 1) {
            openEditor(store.keyboardFromFont(name, sc.firstOrNull()).id)
            return
        }
        showMenuSheet(
            title = tr("Выберите раскладку"),
            subtitle = tr("Шрифт {0} поддерживает несколько раскладок", name),
            items = sc.map { scriptCode ->
                SheetItem("⌨", C.BLUE, FontLayout.scriptName(scriptCode), tr("Создать клавиатуру с этой раскладкой")) {
                    openEditor(store.keyboardFromFont(name, scriptCode).id)
                }
            }
        )
    }

    // ---------------- Вкладка 3: Заметки ----------------
    private fun pluralNotes(n: Int): String = I18n.pluralNotes(n)

    private fun pluralFolders(n: Int): String = I18n.pluralFolders(n)

    private fun folderStatsLabel(subCount: Int, noteCount: Int): String = when {
        subCount > 0 && noteCount > 0 -> "${pluralFolders(subCount)} · ${pluralNotes(noteCount)}"
        subCount > 0 -> pluralFolders(subCount)
        noteCount > 0 -> pluralNotes(noteCount)
        else -> tr("Пусто")
    }

    private fun buildSearchSnippet(text: String, tokens: List<String>): String {
        val clean = text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty() || tokens.isEmpty()) return clean
        val low = clean.lowercase()
        var firstHit = -1
        for (tok in tokens) {
            val idx = low.indexOf(tok)
            if (idx >= 0 && (firstHit < 0 || idx < firstHit)) firstHit = idx
        }
        if (firstHit <= 24) return clean
        val start = (firstHit - 20).coerceAtLeast(0)
        return "…" + clean.substring(start)
    }

    private fun notesScreen(): ScrollView {
        val allFolders = store.noteFolders()
        val activeFolder = currentNoteFolderId?.let { fid -> allFolders.firstOrNull { it.id == fid } }
        if (currentNoteFolderId != null && activeFolder == null) {
            currentNoteFolderId = null
        }

        val path = if (activeFolder != null) store.noteFolderPath(activeFolder.id, allFolders) else emptyList()
        val heroTitle = if (activeFolder != null) "📁  ${activeFolder.name}" else tr("Заметки")
        val heroSub = if (activeFolder != null) {
            if (path.size > 1) path.dropLast(1).joinToString(" › ") { it.name } else tr("Внутри папки")
        } else {
            tr("Пишите любым шрифтом и раскладывайте по папкам")
        }
        val heroColor = activeFolder?.color ?: C.ROSE

        return page(heroTitle, heroSub, heroColor) {
            val allNotes = store.notes()

            if (activeFolder != null) {
                val parentFolder = activeFolder.parentId?.let { pid -> allFolders.firstOrNull { it.id == pid } }
                val backLabel = if (parentFolder != null) "←  ${parentFolder.name}" else tr("←  Все заметки")

                val navBar = LinearLayout(this@MainActivity)
                navBar.orientation = LinearLayout.HORIZONTAL
                navBar.gravity = Gravity.CENTER_VERTICAL

                val backBtn = outlineButton(backLabel, C.BORDER, C.TEXT) {
                    noteSearchQuery = ""
                    currentNoteFolderId = activeFolder.parentId
                    show(2)
                }
                val folderMenuBtn = outlineButton("⋮", C.BORDER, C.TEXT) {
                    openFolderMenu(activeFolder)
                }
                folderMenuBtn.setPadding(dp(14), dp(9), dp(14), dp(9))
                navBar.addView(backBtn, LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(6) })
                navBar.addView(folderMenuBtn, lp(WRAP, WRAP))
                addView(navBar, lp(top = 10))

                if (path.size > 1) {
                    val bcScroll = HorizontalScrollView(this@MainActivity)
                    bcScroll.isHorizontalScrollBarEnabled = false
                    val bcRow = LinearLayout(this@MainActivity)
                    bcRow.orientation = LinearLayout.HORIZONTAL
                    bcRow.gravity = Gravity.CENTER_VERTICAL
                    bcRow.setPadding(dp(2), dp(2), dp(2), dp(2))

                    val rootCrumb = label(tr("Заметки"), 12f, C.BLUE, true)
                    rootCrumb.setPadding(dp(4), dp(4), dp(4), dp(4))
                    rootCrumb.setOnClickListener {
                        noteSearchQuery = ""
                        currentNoteFolderId = null
                        show(2)
                    }
                    bcRow.addView(rootCrumb, lp(WRAP, WRAP))

                    path.forEachIndexed { idx, f ->
                        bcRow.addView(label("›", 12f, C.MUTED).apply { setPadding(dp(3), 0, dp(3), 0) }, lp(WRAP, WRAP))
                        val isLast = idx == path.lastIndex
                        val crumb = label(f.name, 12f, if (isLast) C.TEXT else C.BLUE, true)
                        crumb.setPadding(dp(4), dp(4), dp(4), dp(4))
                        if (!isLast) {
                            crumb.setOnClickListener {
                                noteSearchQuery = ""
                                currentNoteFolderId = f.id
                                show(2)
                            }
                        }
                        bcRow.addView(crumb, lp(WRAP, WRAP))
                    }
                    bcScroll.addView(bcRow)
                    addView(bcScroll, lp(top = 4))
                }
            }

            // Top action buttons: Create Note, Create Folder/Subfolder, Global Note Style
            val newBtn = button(tr("＋  Заметка"), C.BLUE) {
                createNewNoteFlow(activeFolder?.id)
            }
            val folderBtn = softButton(tr("📁 ＋ Папка"), C.AMBER) {
                openFolderEditDialog(null, parentId = activeFolder?.id)
            }
            val styleBtn = outlineButton("🎨", C.BORDER, C.TEXT) {
                openGlobalNoteSettingsDialog()
            }
            styleBtn.setPadding(dp(12), dp(9), dp(12), dp(9))

            val topRow = LinearLayout(this@MainActivity)
            topRow.orientation = LinearLayout.HORIZONTAL
            topRow.addView(newBtn, LinearLayout.LayoutParams(0, WRAP, 1.3f).apply { rightMargin = dp(6) })
            topRow.addView(folderBtn, LinearLayout.LayoutParams(0, WRAP, 1.05f).apply { rightMargin = dp(6) })
            topRow.addView(styleBtn, lp(WRAP, WRAP))
            addView(topRow, lp(top = 10))

            // Global live search bar across ALL notes & folders
            val searchBar = LinearLayout(this@MainActivity)
            searchBar.orientation = LinearLayout.HORIZONTAL
            searchBar.gravity = Gravity.CENTER_VERTICAL
            searchBar.background = roundedStroke(C.SURFACE, C.BORDER, 14, 1)
            searchBar.setPadding(dp(12), dp(2), dp(6), dp(2))

            val searchIcon = TextView(this@MainActivity)
            searchIcon.text = "🔍"
            searchIcon.textSize = 15f
            searchIcon.setTextColor(C.MUTED)
            searchBar.addView(searchIcon, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) })

            val searchEt = EditText(this@MainActivity)
            searchEt.hint = tr("Поиск по всем заметкам…")
            searchEt.setText(noteSearchQuery)
            searchEt.setTextColor(C.TEXT)
            searchEt.setHintTextColor(C.MUTED)
            searchEt.textSize = 14.5f
            searchEt.setSingleLine(true)
            searchEt.background = null
            searchEt.setPadding(0, dp(9), 0, dp(9))
            searchBar.addView(searchEt, LinearLayout.LayoutParams(0, WRAP, 1f))

            val clearSearchBtn = TextView(this@MainActivity)
            clearSearchBtn.text = "✕"
            clearSearchBtn.textSize = 14f
            clearSearchBtn.setTextColor(C.MUTED)
            clearSearchBtn.gravity = Gravity.CENTER
            clearSearchBtn.visibility = if (noteSearchQuery.isNotEmpty()) View.VISIBLE else View.GONE
            clearSearchBtn.setOnClickListener {
                searchEt.setText("")
            }
            searchBar.addView(clearSearchBtn, LinearLayout.LayoutParams(dp(34), dp(34)))
            addView(searchBar, lp(top = 10))

            // Dynamic body container updated live on search without losing EditText focus
            val bodyBox = LinearLayout(this@MainActivity)
            bodyBox.orientation = LinearLayout.VERTICAL
            addView(bodyBox, lp())

            val validFolderIds = allFolders.map { it.id }.toHashSet()
            val folderPathCache = HashMap<String, String>()
            for (f in allFolders) {
                folderPathCache[f.id] = store.noteFolderPath(f.id, allFolders).joinToString(" › ") { it.name }
            }

            fun makeNoteCard(n: Note, showLocation: Boolean, searchTokens: List<String>): LinearLayout {
                val st = store.effectiveNoteStyle(n)
                val c = card()
                c.background = roundedStroke(st.bg, withAlpha(contrast(st.bg), 22), 18, 1)

                val nHead = LinearLayout(this@MainActivity)
                nHead.orientation = LinearLayout.HORIZONTAL
                nHead.gravity = Gravity.CENTER_VERTICAL

                val titleTv = label(if (n.title.isBlank()) tr("Без названия") else n.title, 16.5f, st.fg, true)
                titleTv.maxLines = 1
                titleTv.ellipsize = TextUtils.TruncateAt.END
                nHead.addView(titleTv, lp(0, WRAP, 1f))

                val nMore = TextView(this@MainActivity)
                nMore.text = "⋮"
                nMore.textSize = 18f
                nMore.setTypeface(nMore.typeface, Typeface.BOLD)
                nMore.setTextColor(withAlpha(st.fg, 65))
                nMore.gravity = Gravity.CENTER
                nMore.setOnClickListener { openNoteMenu(n) }
                nHead.addView(nMore, LinearLayout.LayoutParams(dp(30), dp(30)))
                c.addView(nHead, lp())

                if (showLocation) {
                    val fPath = n.folderId?.let { folderPathCache[it] }
                    val locText = if (!fPath.isNullOrEmpty()) "📁 $fPath" else "📝 " + tr("Без папки")
                    val locTv = label(locText, 11.5f, withAlpha(st.fg, 68), true)
                    locTv.maxLines = 1
                    locTv.ellipsize = TextUtils.TruncateAt.END
                    c.addView(locTv, lp(top = 2))
                }

                val tags = mutableListOf<String>()
                if (n.pagedMode) tags.add("📄 " + tr("Страницы"))
                if (n.docJson.contains("\"k\":\"tbl\"")) tags.add("⊞ " + tr("Таблица"))
                if (n.docJson.contains("\"k\":\"img\"")) tags.add("🖼 " + tr("Фото"))
                if (tags.isNotEmpty()) {
                    val tagTv = label(tags.joinToString(" · "), 11f, withAlpha(st.fg, 60), true)
                    c.addView(tagTv, lp(top = 2))
                }

                val prev = label("", 17f, st.fg)
                if (searchTokens.isNotEmpty()) {
                    prev.text = buildSearchSnippet(n.text, searchTokens)
                } else {
                    val sp = RichText.fromJson(n.text, n.spans, n.lineSpacing) { store.typeface(it) }
                    RichText.refreshTaskSpans(sp, C.PURPLE, st.fg)
                    prev.text = sp
                }
                prev.maxLines = 2
                prev.ellipsize = TextUtils.TruncateAt.END
                val tf = store.typeface(st.font)
                if (tf != null) prev.typeface = tf
                if (prev.text.isNotEmpty()) c.addView(prev, lp(top = 4))

                c.setOnClickListener {
                    startActivity(Intent(this@MainActivity, NoteEditorActivity::class.java).putExtra("id", n.id))
                }
                c.pressable(0.97f)
                c.setOnLongClickListener {
                    openNoteMenu(n)
                    true
                }
                return c
            }

            fun makeFolderRow(f: NoteFolder, subText: String): LinearLayout {
                val row = LinearLayout(this@MainActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(14), dp(11), dp(8), dp(11))
                row.isClickable = true
                row.setOnClickListener {
                    noteSearchQuery = ""
                    currentNoteFolderId = f.id
                    show(2)
                }

                val ic = TextView(this@MainActivity)
                ic.text = "📁"
                ic.textSize = 16f
                ic.gravity = Gravity.CENTER
                ic.setTextColor(f.color)
                ic.background = rounded(blendColor(C.SURFACE, f.color, if (C.dark) 0.28f else 0.17f), 11)
                row.addView(ic, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(12) })

                val infoCol = LinearLayout(this@MainActivity)
                infoCol.orientation = LinearLayout.VERTICAL
                val nameTv = label(f.name, 15f, C.TEXT, true)
                nameTv.maxLines = 1
                nameTv.ellipsize = TextUtils.TruncateAt.END
                infoCol.addView(nameTv)
                val sTv = label(subText, 12f, C.MUTED)
                sTv.maxLines = 1
                sTv.ellipsize = TextUtils.TruncateAt.END
                infoCol.addView(sTv, lp(top = 1))
                row.addView(infoCol, lp(0, WRAP, 1f))

                val moreBtn = TextView(this@MainActivity)
                moreBtn.text = "⋮"
                moreBtn.textSize = 18f
                moreBtn.setTypeface(moreBtn.typeface, Typeface.BOLD)
                moreBtn.setTextColor(C.MUTED)
                moreBtn.gravity = Gravity.CENTER
                moreBtn.setOnClickListener { openFolderMenu(f) }
                row.addView(moreBtn, LinearLayout.LayoutParams(dp(34), dp(36)))

                val chev = label("›", 20f, C.MUTED)
                chev.setPadding(dp(2), 0, dp(4), 0)
                row.addView(chev, lp(WRAP, WRAP))

                row.setOnLongClickListener {
                    openFolderMenu(f)
                    true
                }
                return row
            }

            fun renderBody(rawQuery: String) {
                bodyBox.removeAllViews()
                val q = rawQuery.trim()
                if (q.isNotEmpty()) {
                    val tokens = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }

                    // 1. Matching folders anywhere in the tree
                    val matchedFolders = allFolders.filter { f ->
                        val fPath = (folderPathCache[f.id] ?: f.name).lowercase()
                        tokens.all { fPath.contains(it) }
                    }
                    if (matchedFolders.isNotEmpty()) {
                        bodyBox.addView(sectionHeader(tr("Найденные папки"), "${matchedFolders.size}"), lp(top = 14))
                        bodyBox.addView(settingsGroup {
                            matchedFolders.forEachIndexed { idx, f ->
                                if (idx > 0) addView(groupDivider())
                                val (subCnt, noteCnt) = store.folderStats(f.id, allFolders, allNotes)
                                val pStr = folderPathCache[f.id] ?: f.name
                                val sub = if (pStr != f.name) "$pStr · ${folderStatsLabel(subCnt, noteCnt)}" else folderStatsLabel(subCnt, noteCnt)
                                addView(makeFolderRow(f, sub), lp())
                            }
                        }, lp(top = 6))
                    }

                    // 2. Matching notes across ALL folders & root (title matches ranked first)
                    val matchedNotes = allNotes.mapNotNull { n ->
                        val titleLow = n.title.lowercase()
                        val textLow = n.text.lowercase()
                        val locLow = (n.folderId?.let { folderPathCache[it] } ?: "").lowercase()
                        val combined = "$titleLow\n$textLow\n$locLow"
                        if (tokens.all { combined.contains(it) }) {
                            val titleHit = tokens.all { titleLow.contains(it) }
                            n to titleHit
                        } else {
                            null
                        }
                    }.sortedWith(
                        compareByDescending<Pair<Note, Boolean>> { it.second }
                            .thenByDescending { it.first.time }
                    ).map { it.first }

                    bodyBox.addView(sectionHeader(tr("Найденные заметки"), "${matchedNotes.size}"), lp(top = 14))
                    if (matchedNotes.isEmpty() && matchedFolders.isEmpty()) {
                        val emptyCard = card()
                        emptyCard.addView(label(tr("По запросу «{0}» ничего не найдено", q), 13.5f, C.MUTED))
                        bodyBox.addView(emptyCard, lp(top = 8))
                    } else if (matchedNotes.isEmpty()) {
                        val emptyCard = card()
                        emptyCard.addView(label(tr("По запросу «{0}» ничего не найдено", q), 13.5f, C.MUTED))
                        bodyBox.addView(emptyCard, lp(top = 8))
                    } else {
                        for (n in matchedNotes) {
                            bodyBox.addView(makeNoteCard(n, showLocation = true, searchTokens = tokens), lp(top = 10))
                        }
                    }
                    return
                }

                // Default (non-search) folder + notes view
                val childFolders = store.childNoteFolders(activeFolder?.id, allFolders)
                if (childFolders.isNotEmpty()) {
                    val folderSectionTitle = if (activeFolder == null) tr("Папки") else tr("Подпапки")
                    bodyBox.addView(sectionHeader(folderSectionTitle, "${childFolders.size}"), lp(top = 16))
                    bodyBox.addView(settingsGroup {
                        childFolders.forEachIndexed { idx, f ->
                            if (idx > 0) addView(groupDivider())
                            val (subCnt, noteCnt) = store.folderStats(f.id, allFolders, allNotes)
                            addView(makeFolderRow(f, folderStatsLabel(subCnt, noteCnt)), lp())
                        }
                    }, lp(top = 6))
                }

                val visibleNotes = if (activeFolder != null) {
                    allNotes.filter { it.folderId == activeFolder.id }
                } else {
                    allNotes.filter { it.folderId == null || it.folderId !in validFolderIds }
                }

                val notesTitle = when {
                    activeFolder != null -> tr("Заметки в папке")
                    childFolders.isNotEmpty() -> tr("Заметки без папки")
                    else -> tr("Мои заметки")
                }
                bodyBox.addView(sectionHeader(notesTitle, "${visibleNotes.size}"), lp(top = 16))

                if (visibleNotes.isEmpty()) {
                    val emptyCard = card()
                    val emptyText = when {
                        activeFolder != null && childFolders.isNotEmpty() -> tr("Прямых заметок в этой папке нет — откройте подпапку или создайте заметку выше.")
                        activeFolder != null -> tr("В этой папке пока пусто. Создайте заметку или подпапку выше.")
                        childFolders.isNotEmpty() -> tr("Все заметки разложены по папкам.")
                        else -> tr("Заметок пока нет. Создайте первую заметку или папку выше.")
                    }
                    emptyCard.addView(label(emptyText, 13.5f, C.MUTED))
                    bodyBox.addView(emptyCard, lp(top = 8))
                }

                for (n in visibleNotes) {
                    bodyBox.addView(makeNoteCard(n, showLocation = false, searchTokens = emptyList()), lp(top = 10))
                }
                if (visibleNotes.isNotEmpty()) {
                    bodyBox.addView(
                        label(tr("Нажмите ⋮ на заметке, чтобы переместить её в папку или удалить"), 11.5f, C.MUTED)
                            .apply { setPadding(dp(4), 0, 0, 0) },
                        lp(top = 8)
                    )
                }
            }

            renderBody(noteSearchQuery)
            searchEt.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(cs: CharSequence?, s: Int, c: Int, a: Int) {}
                override fun onTextChanged(cs: CharSequence?, s: Int, b: Int, c: Int) {}
                override fun afterTextChanged(ed: android.text.Editable?) {
                    val v = ed?.toString() ?: ""
                    noteSearchQuery = v
                    clearSearchBtn.visibility = if (v.isNotEmpty()) View.VISIBLE else View.GONE
                    renderBody(v)
                }
            })
        }
    }

    private fun createNewNoteFlow(folderId: String?) {
        fun launch(paged: Boolean) {
            val i = Intent(this, NoteEditorActivity::class.java)
                .putExtra("id", UUID.randomUUID().toString())
                .putExtra("pagedMode", paged)
            if (folderId != null) i.putExtra("folderId", folderId)
            startActivity(i)
        }
        when (store.globalNoteStyle().defaultLayoutMode) {
            0 -> launch(false)
            1 -> launch(true)
            else -> showMenuSheet(
                title = tr("Новая заметка"),
                subtitle = tr("Выберите формат заметки"),
                items = listOf(
                    SheetItem("📜", C.BLUE, tr("Сплошной лист"), tr("Одно большое бесконечное пространство для записей")) {
                        launch(false)
                    },
                    SheetItem("📄", C.PURPLE, tr("По страницам"), tr("Разделена на отдельные страницы, удобно для PDF и печати")) {
                        launch(true)
                    }
                )
            )
        }
    }

    private fun openNoteMenu(n: Note) {
        val curFolderName = store.noteFolder(n.folderId)?.name
        showMenuSheet(
            title = if (n.title.isBlank()) tr("Заметка") else n.title,
            subtitle = if (curFolderName != null) tr("В папке «{0}»", curFolderName) else tr("Без папки"),
            items = listOf(
                SheetItem("✎", C.BLUE, tr("Открыть заметку"), tr("Перейти к редактированию")) {
                    startActivity(Intent(this, NoteEditorActivity::class.java).putExtra("id", n.id))
                },
                SheetItem("⧉", C.PURPLE, tr("Дублировать заметку"), tr("Создать вторую такую же заметку в этой же папке")) {
                    store.duplicateNote(n)
                    toast(tr("Создана копия заметки"))
                    show(2)
                },
                SheetItem("📁", C.AMBER, tr("Переместить в папку…"), tr("Выбрать папку или создать новую")) {
                    pickFolderForNote(n)
                },
                SheetItem("✕", C.RED, tr("Удалить заметку"), tr("Без возможности восстановления"), destructive = true) {
                    confirm(tr("Удалить заметку?")) { store.deleteNote(n.id); show(2) }
                }
            )
        )
    }

    private fun pickFolderForNote(n: Note) {
        val flat = store.flattenedNoteFolders()
        val items = mutableListOf<SheetItem>()
        items.add(SheetItem("📝", C.MUTED, tr("Без папки"), tr("Перенести в общий список")) {
            store.moveNoteToFolder(n.id, null)
            toast(tr("Заметка перенесена в общий список"))
            show(2)
        })
        for ((f, depth) in flat) {
            val prefix = if (depth == 0) "" else "   ".repeat(depth) + "↳ "
            items.add(SheetItem("📁", f.color, prefix + f.name, if (f.id == n.folderId) tr("Текущая папка") else null) {
                store.moveNoteToFolder(n.id, f.id)
                toast(tr("Заметка перемещена в «{0}»", f.name))
                show(2)
            })
        }
        items.add(SheetItem("＋", C.BLUE, tr("Создать новую папку"), tr("И сразу перенести туда эту заметку")) {
            openFolderEditDialog(null, parentId = currentNoteFolderId) { created ->
                store.moveNoteToFolder(n.id, created.id)
                toast(tr("Заметка перемещена в «{0}»", created.name))
                show(2)
            }
        })
        showMenuSheet(tr("Переместить в папку"), null, items)
    }

    private fun openFolderMenu(f: NoteFolder) {
        val (subCnt, noteCnt) = store.folderStats(f.id)
        showMenuSheet(
            title = "📁  ${f.name}",
            subtitle = folderStatsLabel(subCnt, noteCnt),
            items = listOf(
                SheetItem("🎨", f.color, tr("Изменить название и цвет"), tr("Выбрать оттенок из набора или палитры")) {
                    openFolderEditDialog(f)
                },
                SheetItem("📁", C.BLUE, tr("Создать подпапку внутри"), tr("Добавить вложенную папку в «{0}»", f.name)) {
                    openFolderEditDialog(null, parentId = f.id)
                },
                SheetItem("↗", C.PURPLE, tr("Переместить папку…"), tr("Поместить в другую папку или в корень")) {
                    pickParentForFolder(f)
                },
                SheetItem("✕", C.RED, tr("Удалить папку"), tr("Можно оставить или удалить содержимое"), destructive = true) {
                    deleteFolderDialog(f)
                }
            )
        )
    }

    private fun pickParentForFolder(f: NoteFolder) {
        val flat = store.flattenedNoteFolders(excludeSubtreeOf = f.id)
        val items = mutableListOf<SheetItem>()
        items.add(SheetItem("🏠", C.MUTED, tr("В корень (раздел «Заметки»)"), if (f.parentId == null) tr("Текущее расположение") else null) {
            store.moveNoteFolder(f.id, null)
            toast(tr("Папка «{0}» перенесена в корень", f.name))
            show(2)
        })
        for ((dest, depth) in flat) {
            val prefix = if (depth == 0) "" else "   ".repeat(depth) + "↳ "
            items.add(SheetItem("📁", dest.color, prefix + dest.name, if (dest.id == f.parentId) tr("Текущая родительская папка") else null) {
                store.moveNoteFolder(f.id, dest.id)
                toast(tr("Папка «{0}» перемещена в «{1}»", f.name, dest.name))
                show(2)
            })
        }
        showMenuSheet(tr("Переместить «{0}»", f.name), tr("Выберите родительскую папку"), items)
    }

    private fun deleteFolderDialog(f: NoteFolder) {
        val (subCnt, noteCnt) = store.folderStats(f.id)
        if (subCnt == 0 && noteCnt == 0) {
            confirm(tr("Удалить пустую папку «{0}»?", f.name)) {
                val up = f.parentId
                store.deleteNoteFolder(f.id, deleteNotesInside = false)
                if (currentNoteFolderId == f.id) currentNoteFolderId = up
                show(2)
            }
            return
        }
        val insideTxt = folderStatsLabel(subCnt, noteCnt)
        showMessageSheet(
            title = tr("Удалить папку «{0}»?", f.name),
            message = tr("Внутри находится: {0}.\nЧто сделать с содержимым?", insideTxt),
            actions = listOf(
                SheetAction(tr("Оставить содержимое"), C.BLUE) {
                    val up = f.parentId
                    store.deleteNoteFolder(f.id, deleteNotesInside = false)
                    if (currentNoteFolderId == f.id) currentNoteFolderId = up
                    toast(tr("Папка удалена, содержимое поднято на уровень выше"))
                    show(2)
                },
                SheetAction(tr("Удалить папку и всё внутри"), C.RED, outline = true) {
                    val up = f.parentId
                    store.deleteNoteFolder(f.id, deleteNotesInside = true)
                    if (currentNoteFolderId == f.id) currentNoteFolderId = up
                    toast(tr("Папка и всё содержимое удалены"))
                    show(2)
                },
                SheetAction(tr("Отмена"), outline = true)
            )
        )
    }

    private fun openFolderEditDialog(
        existing: NoteFolder?,
        parentId: String? = null,
        onCreated: ((NoteFolder) -> Unit)? = null
    ) {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        var selectedColor = existing?.color ?: NoteFolder.palette().first().second

        // Live preview header card inside sheet
        val prevRow = LinearLayout(this)
        prevRow.orientation = LinearLayout.HORIZONTAL
        prevRow.gravity = Gravity.CENTER_VERTICAL
        prevRow.setPadding(dp(12), dp(10), dp(12), dp(10))
        prevRow.background = roundedStroke(C.BG, C.BORDER, 14, 1)

        val prevIcon = TextView(this)
        prevIcon.text = "📁"
        prevIcon.textSize = 18f
        prevIcon.gravity = Gravity.CENTER
        prevRow.addView(prevIcon, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) })

        val prevTitle = label(existing?.name?.ifBlank { tr("Новая папка") } ?: tr("Новая папка"), 15.5f, C.TEXT, true)
        prevRow.addView(prevTitle, lp(0, WRAP, 1f))
        col.addView(prevRow, lp())

        val et = input(tr("Название папки"), existing?.name ?: "")
        et.setSingleLine(true)
        col.addView(label(tr("Название"), 13f, C.MUTED), lp(top = 10))
        col.addView(et, lp(top = 4))

        et.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(cs: CharSequence?, s: Int, c: Int, a: Int) {}
            override fun onTextChanged(cs: CharSequence?, s: Int, b: Int, c: Int) {}
            override fun afterTextChanged(ed: android.text.Editable?) {
                val txt = ed?.toString()?.trim().orEmpty()
                prevTitle.text = if (txt.isEmpty()) tr("Новая папка") else txt
            }
        })

        col.addView(label(tr("Цвет папки"), 13f, C.MUTED), lp(top = 12))
        val colorRow = LinearLayout(this)
        colorRow.orientation = LinearLayout.HORIZONTAL
        colorRow.gravity = Gravity.CENTER_VERTICAL
        val swatches = mutableListOf<Pair<View, Int>>()
        val customSwatch = View(this)

        fun refreshSwatches() {
            prevIcon.setTextColor(selectedColor)
            prevIcon.background = rounded(blendColor(C.SURFACE, selectedColor, if (C.dark) 0.30f else 0.18f), 11)
            for ((v, c) in swatches) {
                val sel = c == selectedColor
                v.background = roundedStroke(
                    c,
                    if (sel) C.TEXT else withAlpha(contrast(c), 25),
                    16,
                    if (sel) 3 else 1
                )
            }
            customSwatch.background = roundedStroke(selectedColor, C.TEXT, 10, 2)
        }

        for ((_, c) in NoteFolder.palette()) {
            val sw = View(this)
            sw.setOnClickListener {
                selectedColor = c
                refreshSwatches()
            }
            swatches.add(sw to c)
            colorRow.addView(sw, lp(0, dp(32), 1f, 3))
        }
        col.addView(colorRow, lp(top = 6))

        // Full color palette button!
        val palRow = LinearLayout(this)
        palRow.orientation = LinearLayout.HORIZONTAL
        palRow.gravity = Gravity.CENTER_VERTICAL
        palRow.addView(customSwatch, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(8) })
        palRow.addView(softButton(tr("🎨  Выбрать из палитры"), C.BLUE) {
            pickColor(tr("Цвет папки"), selectedColor) { c ->
                selectedColor = c
                refreshSwatches()
            }
        }, lp(0, WRAP, 1f))
        col.addView(palRow, lp(top = 8))
        refreshSwatches()

        val parentName = if (existing == null && parentId != null) store.noteFolder(parentId)?.name else null
        val subTxt = when {
            existing != null -> tr("Измените название или оттенок папки")
            parentName != null -> tr("Будет создана внутри папки «{0}»", parentName)
            else -> tr("Будет создана в разделе «Заметки»")
        }

        showBottomSheet(
            title = if (existing == null) tr("Новая папка") else tr("Настройка папки"),
            subtitle = subTxt,
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Отмена"), outline = true),
                SheetAction(if (existing == null) tr("Создать") else tr("Сохранить"), C.BLUE) {
                    val name = et.text.toString().trim()
                    if (name.isEmpty()) {
                        toast(tr("Введите название папки"))
                    } else if (existing == null) {
                        val f = NoteFolder(UUID.randomUUID().toString(), name, selectedColor, System.currentTimeMillis(), parentId)
                        store.saveNoteFolder(f)
                        if (onCreated != null) onCreated(f) else show(2)
                    } else {
                        existing.name = name
                        existing.color = selectedColor
                        store.saveNoteFolder(existing)
                        show(2)
                    }
                }
            ),
            showKeyboard = true
        )
    }

    // ---------------- Вкладка 4: Настройки (единый центр!) ----------------
    private fun settingsScreen(): ScrollView = page(tr("Настройки"), tr("Все общие параметры приложения в одном месте"), C.PURPLE) {
        val allKbs = store.keyboards()
        val enabledSw = allKbs.count { it.inSwitcher }
        val t9 = store.t9Config()
        val dictsCount = store.customDicts().size
        val learnedCount = store.learnedWordCount()
        val noteStyle = store.globalNoteStyle()
        val numModeLabel = when (store.newKeyboardNumberRowMode()) {
            0 -> tr("без цифр")
            2 -> tr("отдельный ряд")
            else -> tr("при зажатии")
        }

        // 0. Language switcher at the very top of Settings!
        val curLang = I18n.currentLang()
        val langSub = if (I18n.isAutoMode()) {
            tr("Авто (язык системы: {0})", curLang.nativeName)
        } else {
            curLang.nativeName
        }
        addView(sectionHeader(tr("Язык")), lp(top = 14))
        addView(settingsGroup {
            addView(navRow(
                curLang.badge, curLang.accentColor,
                tr("Язык приложения"),
                langSub,
                curLang.nativeName
            ) {
                openLanguagePicker()
            })
        }, lp(top = 6))

        // 1. Keyboards global settings
        addView(sectionHeader(tr("Клавиатуры (для всех)")), lp(top = 16))
        addView(settingsGroup {
            addView(navRow(
                "🎨", C.BLUE,
                tr("Оформление и размеры"),
                tr("Стили, цвета, высота, отступы, размер всплывающей буквы, фото")
            ) {
                startActivity(Intent(this@MainActivity, GlobalKeyboardSettingsActivity::class.java).putExtra("tab", 0))
            })
            addView(groupDivider())
            addView(navRow(
                "⚡", C.PURPLE,
                tr("Поведение и ввод"),
                tr("Вибрация, автозаглавные, ?123, подсказки, цифры ({0})", numModeLabel)
            ) {
                startActivity(Intent(this@MainActivity, GlobalKeyboardSettingsActivity::class.java).putExtra("tab", 1))
            })
            addView(groupDivider())
            addView(navRow(
                "⌨", C.AMBER,
                tr("Нижние и функц. кнопки"),
                tr("Настройка пробела, ⇧, ⌫, ?123 и доп. кнопок для всех клавиатур")
            ) {
                startActivity(Intent(this@MainActivity, GlobalFunctionalKeysActivity::class.java))
            })
            addView(groupDivider())
            addView(navRow(
                "🌐", C.CYAN,
                tr("Кнопка переключения «🌐»"),
                tr("Какие клавиатуры листаются по кнопке глобуса"),
                if (allKbs.isEmpty()) "0" else "$enabledSw/${allKbs.size}"
            ) {
                pickSwitcherKeyboards()
            })
        }, lp(top = 6))

        // 2. T9 & Dictionaries
        addView(sectionHeader(tr("Умный ввод и словари")), lp(top = 16))
        val t9Sub = if (t9.enabled) {
            buildList {
                add(tr("Вкл"))
                if (t9.autoCorrect) add(tr("автоисправление"))
                if (dictsCount > 0) add(tr("словарей: {0}", dictsCount))
                if (learnedCount > 0) add(tr("выучено: {0}", learnedCount))
            }.joinToString(" · ")
        } else {
            tr("Выключен")
        }
        addView(settingsGroup {
            addView(navRow(
                "🧠", C.VIOLET,
                tr("T9, автоисправление и словари"),
                t9Sub
            ) {
                startActivity(Intent(this@MainActivity, T9SettingsActivity::class.java))
            })
            addView(groupDivider())
            val hasGemKey = store.geminiApiKey().isNotEmpty()
            val trSub = if (hasGemKey) {
                tr("Подключён · {0}", store.geminiModel())
            } else {
                tr("Укажите API-ключ Gemini для нейроперевода в клавиатуре")
            }
            addView(navRow(
                "文A", C.CYAN,
                tr("Переводчик в клавиатуре (Gemini AI)"),
                trSub
            ) {
                openGeminiTranslatorSettingsDialog()
            })
        }, lp(top = 6))

        // 2b. Special Features (Специальные возможности)
        addView(sectionHeader(tr("Специальные возможности")), lp(top = 16))
        val ithEnabled = store.isIthkuilKeyboardEnabled()
        addView(settingsGroup {
            addView(navRow(
                "✦", C.CYAN,
                tr("Специальные возможности"),
                if (ithEnabled) tr("Клавиатура Ифкуиль (Iţkuil): включена") else tr("Особые языковые клавиатуры и модули (Iţkuil)"),
                if (ithEnabled) tr("Вкл") else null
            ) {
                openSpecialFeaturesDialog()
            })
        }, lp(top = 6))

        // 3. Notes
        addView(sectionHeader(tr("Заметки")), lp(top = 16))
        val noteSub = tr("Шрифт: {0} · размер {1} пт", noteStyle.font ?: tr("системный"), noteStyle.size.toInt())
        addView(settingsGroup {
            addView(navRow(
                "✎", C.ROSE,
                tr("Стиль заметок по умолчанию"),
                noteSub
            ) {
                openGlobalNoteSettingsDialog()
            })
        }, lp(top = 6))

        // 4. Backup & Transfer
        addView(sectionHeader(tr("Резервная копия и перенос")), lp(top = 16))
        addView(settingsGroup {
            addView(navRow(
                "⬆", C.GREEN,
                tr("Экспорт всех клавиатур и настроек"),
                tr("Сохранить или отправить всё одним файлом .kmbak")
            ) {
                exportAllBackupDialog()
            })
            addView(groupDivider())
            addView(navRow(
                "⬇", C.CYAN,
                tr("Импорт резервной копии"),
                tr("Восстановить из .kmbak (или добавить клавиатуру .kmkb)")
            ) {
                pickImportBackup()
            })
        }, lp(top = 6))

        // 5. System integration & test input
        addView(sectionHeader(tr("Подключение к Android")), lp(top = 16))
        addView(settingsGroup {
            addView(navRow(
                "🔧", C.AMBER,
                tr("Включить Key Maker в системе"),
                tr("Системные настройки экранных клавиатур")
            ) {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            })
            addView(groupDivider())
            addView(navRow(
                "⌨", C.BLUE,
                tr("Выбрать активную клавиатуру"),
                tr("Переключиться на Key Maker")
            ) {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            })
        }, lp(top = 6))

        val testField = input(tr("Поле для проверки клавиатуры"))
        addView(testField, lp(top = 10))
    }

    private fun openLanguagePicker() {
        var dlgRef: Dialog? = null
        val curCode = I18n.currentCode()
        val isAuto = I18n.isAutoMode()
        val sysLang = I18n.LANGUAGES.firstOrNull { it.code == I18n.resolveSystemLang() } ?: I18n.LANGUAGES.first()

        val listBox = settingsGroup {
            I18n.LANGUAGES.forEachIndexed { idx, lang ->
                if (idx > 0) addView(groupDivider())
                val selected = !isAuto && curCode == lang.code
                val row = LinearLayout(this@MainActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(12), dp(10), dp(12), dp(10))
                row.isClickable = true
                row.setOnClickListener {
                    I18n.setSavedPref(this@MainActivity, lang.code)
                    dlgRef?.dismiss()
                    show(tab)
                }

                val badge = TextView(this@MainActivity)
                badge.text = lang.badge
                badge.textSize = 13f
                badge.setTypeface(badge.typeface, Typeface.BOLD)
                badge.gravity = Gravity.CENTER
                badge.setTextColor(lang.accentColor)
                badge.background = rounded(blendColor(C.SURFACE, lang.accentColor, if (C.dark) 0.24f else 0.14f), 10)
                row.addView(badge, LinearLayout.LayoutParams(dp(40), dp(34)).apply { rightMargin = dp(12) })

                val nameTv = label(lang.nativeName, 15f, if (selected) C.PURPLE else C.TEXT, selected)
                row.addView(nameTv, lp(0, WRAP, 1f))

                if (selected) {
                    row.addView(label("✓", 17f, C.PURPLE, true), lp(WRAP, WRAP))
                }
                addView(row, lp())
            }
        }

        dlgRef = showBottomSheet(
            title = tr("Язык приложения"),
            subtitle = if (isAuto) tr("Сейчас: Авто ({0})", sysLang.nativeName) else tr("Выберите язык интерфейса"),
            bodyView = listBox,
            actions = listOf(
                SheetAction(
                    tr("Авто (язык устройства: {0})", sysLang.nativeName),
                    C.PURPLE,
                    soft = true
                ) {
                    I18n.setSavedPref(this@MainActivity, "auto")
                    show(tab)
                },
                SheetAction(tr("Отмена"), outline = true)
            ),
            scrollableBody = true
        )
    }

    private fun openSpecialFeaturesDialog() {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        var dlgRef: Dialog? = null

        fun renderContent() {
            col.preserveParentScroll {
                col.removeAllViews()
                col.addView(
                    label(
                        tr("Узкоспециализированные модули и клавиатуры для особых систем письма."),
                        12.5f,
                        C.MUTED
                    ),
                    lp()
                )
                val enabled = store.isIthkuilKeyboardEnabled()
                col.addView(settingsGroup {
                    addView(switchRow(
                        tr("Клавиатура Ифкуиль (Iţkuil)"),
                        tr("Латинский ввод на основной раскладке + символы Ифкуиля в ?123 и верхней панели"),
                        enabled
                    ) {
                        val next = !enabled
                        store.setIthkuilKeyboardEnabled(next)
                        toast(if (next) tr("Клавиатура Ифкуиль добавлена в список") else tr("Клавиатура Ифкуиль отключена"))
                        renderContent()
                        show(tab)
                    })
                    if (enabled) {
                        addView(groupDivider())
                        addView(navRow("✎", C.BLUE, tr("Настроить клавиатуру Ифкуиль"), tr("Редактировать клавиши, вид и поведение")) {
                            dlgRef?.dismiss()
                            openEditor(Keyboard.ITHKUIL_SPECIAL_ID)
                        })
                    }
                }, lp(top = 10))
            }
        }
        renderContent()

        dlgRef = showBottomSheet(
            title = tr("Специальные возможности"),
            bodyView = col,
            actions = listOf(SheetAction(tr("Готово"), C.BLUE)),
            scrollableBody = true
        )
    }

    private fun openGeminiTranslatorSettingsDialog() {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        val curKey = store.geminiApiKey()
        val curModel = store.geminiModel()

        col.addView(
            label(
                tr("Нейропереводчик работает прямо в верхней панели клавиатуры (кнопка «文A») на 200+ языках через Gemini API."),
                12.5f,
                C.MUTED
            ),
            lp()
        )

        col.addView(label(tr("API-ключ Gemini"), 13f, C.BLUE, true), lp(top = 12))
        val keyEt = input(tr("Вставьте ключ (AIza…)"), curKey)
        keyEt.setSingleLine(true)
        col.addView(keyEt, lp(top = 4))

        col.addView(
            softButton("🌐  " + tr("Получить бесплатный ключ (AI Studio)"), C.CYAN) {
                openAiStudioUrl()
            },
            lp(top = 8)
        )
        col.addView(
            outlineButton("❓  " + tr("Как получить и активировать ключ?"), C.BORDER, C.TEXT) {
                openGeminiSetupGuideDialog()
            },
            lp(top = 6)
        )

        col.addView(label(tr("Модель Gemini (авто-обновление)"), 13f, C.PURPLE, true), lp(top = 12))
        val modelEt = input(GeminiTranslator.DEFAULT_MODEL, curModel)
        modelEt.setSingleLine(true)

        val presetHost = FrameLayout(this)
        val modelDescTv = label("", 11.5f, C.MUTED)
        fun renderModelPresets() {
            presetHost.removeAllViews()
            val curM = modelEt.text.toString().trim()
            val selIdx = GeminiTranslator.MODEL_PRESETS.indexOfFirst { it.first == curM }
            presetHost.addView(
                segmentedControl(
                    listOf("Flash-Lite", "Flash", "Pro"),
                    selIdx,
                    C.PURPLE
                ) { idx ->
                    modelEt.setText(GeminiTranslator.MODEL_PRESETS[idx].first)
                    modelEt.setSelection(modelEt.text.length)
                    renderModelPresets()
                },
                FrameLayout.LayoutParams(MATCH, WRAP)
            )
            modelDescTv.text = when (selIdx) {
                0 -> tr("Flash-Lite — самая быстрая, оптимальна для печати (всегда последняя версия).")
                1 -> tr("Flash — баланс скорости и точности перевода (всегда последняя версия).")
                2 -> tr("Pro — максимальное качество для сложных текстов (всегда последняя версия).")
                else -> tr("Указана своя модель вручную.")
            }
        }
        renderModelPresets()
        col.addView(presetHost, lp(top = 6))
        col.addView(modelDescTv, lp(top = 5))
        col.addView(modelEt, lp(top = 6))

        val statusTv = label("", 12.5f, C.MUTED, true)
        statusTv.visibility = View.GONE
        col.addView(statusTv, lp(top = 8))

        val testBtn = outlineButton("⚡  " + tr("Проверить подключение"), C.BORDER, C.TEXT) {
            val k = keyEt.text.toString().trim()
            val m = modelEt.text.toString().trim().ifEmpty { GeminiTranslator.DEFAULT_MODEL }
            if (k.isEmpty()) {
                statusTv.visibility = View.VISIBLE
                statusTv.setTextColor(C.RED)
                statusTv.text = tr("Сначала вставьте API-ключ Gemini")
                return@outlineButton
            }
            statusTv.visibility = View.VISIBLE
            statusTv.setTextColor(C.BLUE)
            statusTv.text = tr("Проверяем подключение к Gemini…")
            bgExecutor.execute {
                val res = GeminiTranslator.translate(k, m, "Hello, world!", "en", "ru")
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (res.text != null) {
                        statusTv.setTextColor(C.GREEN)
                        statusTv.text = "✓ " + tr("Работает! Пример: {0}", res.text)
                    } else {
                        statusTv.setTextColor(C.RED)
                        statusTv.text = "✕ " + (res.error ?: tr("Ошибка подключения"))
                    }
                }
            }
        }
        col.addView(testBtn, lp(top = 8))

        showBottomSheet(
            title = tr("Переводчик (Gemini AI)"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Отмена"), outline = true),
                SheetAction(tr("Сохранить"), C.BLUE) {
                    store.setGeminiApiKey(keyEt.text.toString().trim())
                    store.setGeminiModel(modelEt.text.toString().trim())
                    toast(tr("Настройки переводчика сохранены"))
                    show(tab)
                }
            ),
            scrollableBody = true,
            showKeyboard = curKey.isEmpty()
        )
    }

    private fun openAiStudioUrl() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
        } catch (_: Exception) {
            toast("https://aistudio.google.com/apikey")
        }
    }

    private fun openGeminiSetupGuideDialog() {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        col.addView(
            label(
                tr("Чтобы нейропереводчик заработал в клавиатуре, нужно один раз получить бесплатный личный API-ключ Google AI Studio:"),
                12.5f,
                C.MUTED
            ),
            lp()
        )

        val steps = listOf(
            Triple(
                "1",
                tr("Откройте Google AI Studio"),
                tr("Нажмите кнопку «Открыть Google AI Studio» ниже и войдите в свой аккаунт Google.")
            ),
            Triple(
                "2",
                tr("Создайте API-ключ"),
                tr("Нажмите «Create API key» (Создать ключ API), выберите проект или создайте новый и подтвердите.")
            ),
            Triple(
                "3",
                tr("Скопируйте ключ"),
                tr("Скопируйте сгенерированную строку (она начинается с «AIza…»). Храните ключ в секрете и никому его не отправляйте.")
            ),
            Triple(
                "4",
                tr("Вставьте ключ и проверьте"),
                tr("Вернитесь в настройки Key Maker, вставьте ключ в поле «API-ключ Gemini», нажмите «Проверить подключение» и затем «Сохранить».")
            ),
            Triple(
                "5",
                tr("Пользуйтесь в любой программе"),
                tr("Откройте любой чат или заметку, нажмите кнопку «文A» на верхней панели клавиатуры, выберите языки и начните печатать — перевод сразу появится в тексте.")
            )
        )

        val stepsCard = settingsGroup {
            steps.forEachIndexed { idx, (num, titleTxt, descTxt) ->
                if (idx > 0) addView(groupDivider())
                val row = LinearLayout(this@MainActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.TOP
                row.setPadding(dp(12), dp(10), dp(12), dp(10))

                val badge = TextView(this@MainActivity)
                badge.text = num
                badge.textSize = 13f
                badge.setTypeface(null, Typeface.BOLD)
                badge.gravity = Gravity.CENTER
                badge.setTextColor(contrast(C.BLUE))
                badge.background = rounded(C.BLUE, 13)
                row.addView(badge, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                    rightMargin = dp(10)
                    topMargin = dp(1)
                })

                val textCol = LinearLayout(this@MainActivity)
                textCol.orientation = LinearLayout.VERTICAL
                textCol.addView(label(titleTxt, 14f, C.TEXT, true))
                textCol.addView(label(descTxt, 12f, C.MUTED), lp(top = 2))
                row.addView(textCol, lp(0, WRAP, 1f))
                addView(row, lp())
            }
        }
        col.addView(stepsCard, lp(top = 10))

        val tipBox = LinearLayout(this)
        tipBox.orientation = LinearLayout.VERTICAL
        tipBox.setPadding(dp(12), dp(10), dp(12), dp(10))
        tipBox.background = roundedStroke(blendColor(C.SURFACE, C.PURPLE, if (C.dark) 0.16f else 0.08f), withAlpha(C.PURPLE, 40), 14, 1)
        tipBox.addView(label("💡  " + tr("Какую модель выбрать?"), 13f, C.PURPLE, true))
        tipBox.addView(
            label(
                tr("Рекомендуем оставить Flash-Lite — она отвечает быстрее всего и имеет самый большой бесплатный лимит. Все три кнопки автоматически используют последние версии моделей, менять их вручную не придётся."),
                12f,
                C.MUTED
            ),
            lp(top = 4)
        )
        col.addView(tipBox, lp(top = 10))

        showBottomSheet(
            title = tr("Как подключить переводчик"),
            bodyView = col,
            actions = listOf(
                SheetAction("🌐 " + tr("Открыть AI Studio"), C.CYAN, soft = true) {
                    openAiStudioUrl()
                },
                SheetAction(tr("Понятно"), C.BLUE)
            ),
            scrollableBody = true
        )
    }

    private fun openGlobalNoteSettingsDialog() {
        val st = store.globalNoteStyle().copy()
        val existingNotes = store.notes()

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(8), dp(16), dp(8))

        val previewCard = LinearLayout(this)
        previewCard.orientation = LinearLayout.VERTICAL
        previewCard.setPadding(dp(16), dp(14), dp(16), dp(14))
        val prevTitle = label(tr("Заголовок заметки"), 18f, st.fg, true)
        val prevBody = label(tr("Пример текста новой заметки AaBb 123"), st.size.coerceIn(10f, 36f), st.fg)
        previewCard.addView(prevTitle)
        previewCard.addView(prevBody, lp(top = 4))
        col.addView(previewCard, lp())

        val leafColorBtn = button(tr("Лист ●")) {}
        val textColorBtn = button(tr("Текст A●")) {}
        val sizeLabel = label("", 16f, C.TEXT, true)
        sizeLabel.gravity = Gravity.CENTER
        val fontBtn = button("") {}
        val presetRow = LinearLayout(this)
        val layoutHost = LinearLayout(this)
        layoutHost.orientation = LinearLayout.VERTICAL
        val spacingHost = LinearLayout(this)
        spacingHost.orientation = LinearLayout.VERTICAL

        var refreshUi: () -> Unit = {}

        fun saveStyle() {
            store.saveGlobalNoteStyle(st)
            refreshUi()
        }

        refreshUi = {
            val bgD = rounded(st.bg, 16)
            bgD.setStroke(dp(1), 0x44FFFFFF)
            previewCard.background = bgD
            prevTitle.setTextColor(st.fg)
            prevBody.setTextColor(st.fg)
            prevBody.textSize = st.size.coerceIn(10f, 36f)
            val tf = store.typeface(st.font)
            prevBody.typeface = tf ?: Typeface.DEFAULT

            val lb = rounded(st.bg, 14)
            lb.setStroke(dp(1), 0x55FFFFFF)
            leafColorBtn.background = lb
            leafColorBtn.setTextColor(contrast(st.bg))

            val tb = rounded(st.fg, 14)
            tb.setStroke(dp(1), 0x55FFFFFF)
            textColorBtn.background = tb
            textColorBtn.setTextColor(contrast(st.fg))

            sizeLabel.text = tr("{0} пт", st.size.toInt())
            fontBtn.text = tr("Шрифт по умолчанию: {0}", st.font ?: tr("системный"))

            spacingHost.removeAllViews()
            val spOpts = floatArrayOf(1.0f, 1.15f, 1.3f, 1.5f, 1.75f, 2.0f)
            val spIdx = spOpts.indices.minByOrNull { kotlin.math.abs(spOpts[it] - st.lineSpacing) } ?: 1
            spacingHost.addView(
                segmentedControl(
                    listOf("1×", "1.15×", "1.3×", "1.5×", "1.75×", "2×"),
                    spIdx,
                    C.PURPLE
                ) { idx ->
                    st.lineSpacing = spOpts[idx]
                    saveStyle()
                },
                lp()
            )

            layoutHost.removeAllViews()
            layoutHost.addView(
                segmentedControl(
                    listOf(tr("Сплошной"), tr("Страницы"), tr("Спрашивать")),
                    st.defaultLayoutMode.coerceIn(0, 2),
                    C.PURPLE
                ) { idx ->
                    st.defaultLayoutMode = idx
                    saveStyle()
                },
                lp()
            )

            val savedPresetX = (presetRow.parent as? HorizontalScrollView)?.scrollX ?: 0
            presetRow.removeAllViews()
            for ((name, colors) in NoteStyle.presets()) {
                val (pBg, pFg) = colors
                val chip = TextView(this)
                chip.text = name
                chip.textSize = 13f
                chip.setTextColor(pFg)
                chip.setPadding(dp(12), dp(8), dp(12), dp(8))
                val cd = rounded(pBg, 12)
                val sel = st.bg == pBg && st.fg == pFg
                cd.setStroke(dp(if (sel) 2 else 1), if (sel) C.PURPLE else 0x55FFFFFF)
                chip.background = cd
                chip.setOnClickListener {
                    st.bg = pBg
                    st.fg = pFg
                    saveStyle()
                }
                presetRow.addView(chip, lp(WRAP, WRAP, 0f, 3))
            }
            (presetRow.parent as? HorizontalScrollView)?.restoreScrollInstant(savedPresetX)
        }

        col.addView(label(tr("Готовые цвета листа"), 13f, C.PURPLE, true), lp(top = 10))
        val hsPresets = HorizontalScrollView(this)
        hsPresets.isHorizontalScrollBarEnabled = false
        hsPresets.addView(presetRow)
        col.addView(hsPresets, lp(top = 4))

        leafColorBtn.setOnClickListener {
            pickColor(tr("Цвет листа по умолчанию"), st.bg) { c ->
                st.bg = c
                st.fg = contrast(c)
                saveStyle()
            }
        }
        textColorBtn.setOnClickListener {
            pickColor(tr("Цвет текста по умолчанию"), st.fg) { c ->
                st.fg = c
                saveStyle()
            }
        }
        col.addView(label(tr("Свои цвета (палитра)"), 13f, C.PURPLE, true), lp(top = 10))
        col.addView(btnRow(leafColorBtn, textColorBtn), lp(top = 4))

        col.addView(label(tr("Размер шрифта по умолчанию"), 13f, C.PURPLE, true), lp(top = 10))
        val sizeCtrl = LinearLayout(this)
        sizeCtrl.gravity = Gravity.CENTER_VERTICAL
        sizeCtrl.addView(button("−") {
            st.size = (st.size - 2f).coerceAtLeast(6f)
            saveStyle()
        }, lp(WRAP))
        sizeCtrl.addView(sizeLabel, lp(0, WRAP, 1f))
        sizeCtrl.addView(button("+") {
            st.size = (st.size + 2f).coerceAtMost(120f)
            saveStyle()
        }, lp(WRAP))
        col.addView(sizeCtrl, lp(top = 4))

        val quickSizes = intArrayOf(14, 18, 22, 26, 32)
        val qsViews = quickSizes.map { sz ->
            val b = button(sz.toString()) {
                st.size = sz.toFloat()
                saveStyle()
            }
            b.textSize = 13f
            b.setPadding(dp(4), dp(8), dp(4), dp(8))
            b
        }
        col.addView(btnRow(*qsViews.toTypedArray()), lp(top = 4))

        fontBtn.setOnClickListener {
            val names = store.fontNames()
            val fItems = mutableListOf<SheetItem>()
            fItems.add(SheetItem("Aa", C.BLUE, tr("Системный шрифт"), if (st.font == null) tr("Выбран сейчас") else null, badgeTextSizeSp = 14f) {
                st.font = null
                saveStyle()
            })
            for (n in names) {
                fItems.add(SheetItem("Aa", C.VIOLET, n.substringBeforeLast('.'), n, badgeTextSizeSp = 14f) {
                    st.font = n
                    saveStyle()
                })
            }
            showMenuSheet(tr("Шрифт заметок по умолчанию"), null, fItems)
        }
        col.addView(fontBtn, lp(top = 10))

        col.addView(label(tr("Межстрочный интервал по умолчанию"), 13f, C.PURPLE, true), lp(top = 12))
        col.addView(spacingHost, lp(top = 4))

        col.addView(label(tr("Формат новых заметок по умолчанию"), 13f, C.PURPLE, true), lp(top = 12))
        col.addView(layoutHost, lp(top = 4))

        var dlg: Dialog? = null
        if (existingNotes.isNotEmpty()) {
            col.addView(
                softButton(tr("Применить ко всем заметкам ({0})", existingNotes.size), C.BLUE) {
                    store.applyGlobalNoteStyleToAllNotes(st)
                    toast(tr("Общие настройки применены ко всем заметкам"))
                    dlg?.dismiss()
                },
                lp(top = 12)
            )
        }
        col.addView(
            label(tr("Все новые заметки создаются с этим стилем. Каждую заметку всё равно можно настроить отдельно."), 12f, C.MUTED),
            lp(top = 8)
        )

        refreshUi()
        col.setPadding(0, dp(2), 0, dp(4))
        dlg = showBottomSheet(
            title = tr("Общий стиль заметок"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Готово"), C.BLUE) { store.saveGlobalNoteStyle(st) }
            ),
            scrollableBody = true,
            onDismiss = { show(tab) }
        )
    }
}
