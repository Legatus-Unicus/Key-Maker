package app.keymaker

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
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
    private lateinit var controlsScroll: ScrollView
    private var styleBannerTitle: TextView? = null
    private var styleBannerSub: TextView? = null
    private var pageBarScroll: HorizontalScrollView? = null
    private var presetScroll: HorizontalScrollView? = null
    private val tabScrollY = IntArray(3)
    private var lastTab = 0
    private var letterPageScrollX = 0
    private var symPageScrollX = 0
    private var presetScrollX = 0
    private var lastPageBarEditSymbols = false
    private val dragHandler = Handler(Looper.getMainLooper())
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
        controlsScroll = ScrollView(this)
        controlsScroll.isVerticalScrollBarEnabled = true
        controlsScroll.isScrollbarFadingEnabled = false
        controlsScroll.addView(controls)
        root.addView(controlsScroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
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
            ) + if (kb.isIthkuilSpecial()) {
                listOf(
                    SheetItem("↺", C.RED, tr("Сбросить до изначальных настроек"), tr("Вернуть исходную раскладку и параметры Iţkuil"), destructive = true) {
                        confirmResetIthkuilToDefaults()
                    }
                )
            } else emptyList(),
            cancelText = tr("Закрыть")
        )
    }

    private fun confirmResetIthkuilToDefaults() {
        confirm(tr("Сбросить клавиатуру Ифкуиль до изначальных настроек? Все ваши правки раскладки и стиля будут сброшены.")) {
            val fresh = store.resetIthkuilKeyboardToDefaults()
            kb.name = fresh.name
            kb.font = fresh.font
            kb.letterPages = fresh.letterPages
            kb.symbols = fresh.symbols
            kb.theme = fresh.theme
            kb.customTheme = fresh.customTheme
            kb.customControls = fresh.customControls
            kb.inSwitcher = fresh.inSwitcher
            kb.autoCapStartOverride = fresh.autoCapStartOverride
            kb.autoCapSentenceOverride = fresh.autoCapSentenceOverride
            kb.autoReturnSymOverride = fresh.autoReturnSymOverride
            kb.t9EnabledOverride = fresh.t9EnabledOverride
            kb.t9AutoCorrectOverride = fresh.t9AutoCorrectOverride
            kb.t9DictMode = fresh.t9DictMode
            kb.t9DictIds = fresh.t9DictIds
            kb.holdHintModeOverride = fresh.holdHintModeOverride
            kb.t9UndoAutoCorrectOverride = fresh.t9UndoAutoCorrectOverride
            kb.longPressDelayOverride = fresh.longPressDelayOverride
            editSymbols = false
            letterIdx = 0
            symIdx = 0
            nameInput.setText(kb.name)
            renderAll()
            Toast.makeText(this, tr("Клавиатура Ифкуиль сброшена до изначальных настроек"), Toast.LENGTH_SHORT).show()
        }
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
                kb.t9EnabledOverride = fresh.t9EnabledOverride
                kb.t9AutoCorrectOverride = fresh.t9AutoCorrectOverride
                kb.t9DictMode = fresh.t9DictMode
                kb.t9DictIds = fresh.t9DictIds
                kb.holdHintModeOverride = fresh.holdHintModeOverride
                kb.t9UndoAutoCorrectOverride = fresh.t9UndoAutoCorrectOverride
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

    override fun onDestroy() {
        dragHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    private fun currentPage(): Page {
        ensureSymbols()
        return if (editSymbols) kb.symbols[symIdx] else kb.letterPages[letterIdx]
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun renderModeBar() {
        ensureSymbols()
        pageBarScroll?.let {
            if (lastPageBarEditSymbols) symPageScrollX = it.scrollX else letterPageScrollX = it.scrollX
        }
        pageBarScroll = null
        modeBarHost.removeAllViews()
        if (tab != 0) {
            modeBarHost.visibility = View.GONE
            return
        }
        modeBarHost.visibility = View.VISIBLE
        lastPageBarEditSymbols = editSymbols

        // Compact single bar: [Буквы | ?123] + scrollable, finger-draggable page pills right beside it!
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
        hs.clipChildren = false
        hs.clipToPadding = false
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.clipChildren = false
        row.clipToPadding = false

        val pagesList = if (editSymbols) kb.symbols else kb.letterPages
        val activeIdx = if (editSymbols) symIdx else letterIdx
        val pillViews = ArrayList<TextView>(pagesList.size)

        fun stylePagePill(tv: TextView, idx: Int, isSel: Boolean, isDrag: Boolean = false) {
            tv.text = tr("Стр. {0}", idx + 1)
            tv.setTypeface(null, if (isSel || isDrag) Typeface.BOLD else Typeface.NORMAL)
            tv.setTextColor(if (isSel || isDrag) contrast(if (isDrag) C.PURPLE else C.BLUE) else C.TEXT)
            tv.background = when {
                isDrag -> rounded(C.PURPLE, 10)
                isSel -> rounded(C.BLUE, 10)
                else -> roundedStroke(C.SURFACE, C.BORDER, 10, 1)
            }
        }

        val slopPx = dp(8).toFloat()
        val edgeZonePx = dp(36).toFloat()
        val scrollStepPx = dp(10)

        var activeDragIdx = -1
        for (i in pagesList.indices) {
            val pill = TextView(this)
            pill.textSize = 12f
            pill.setPadding(dp(10), dp(6), dp(10), dp(6))
            stylePagePill(pill, i, i == activeIdx)
            pillViews.add(pill)
            row.addView(pill, lp(WRAP, WRAP, 0f, 2))

            // Short tap switches page without resetting scroll; long-press + drag reorders pages by finger
            // without detaching views (zero ACTION_CANCEL glitches!).
            var dragging = false
            var movedDuringDrag = false
            var downRawX = 0f
            var downRawY = 0f
            var lastRawX = 0f
            var curIdx = i
            var longPressTask: Runnable? = null
            var edgeScrollTask: Runnable? = null

            fun applyDragVisuals(fingerRawX: Float) {
                val curAct = if (editSymbols) symIdx else letterIdx
                val hsLoc = IntArray(2)
                hs.getLocationOnScreen(hsLoc)
                val xInRow = fingerRawX - hsLoc[0] + hs.scrollX
                for (k in pillViews.indices) {
                    val pv = pillViews[k]
                    val isD = dragging && k == curIdx
                    stylePagePill(pv, k, k == curAct, isDrag = isD)
                    if (isD) {
                        pv.elevation = dp(8).toFloat()
                        pv.scaleX = 1.08f
                        pv.scaleY = 1.08f
                        pv.alpha = 0.95f
                        val center = pv.left + pv.width / 2f
                        val maxShift = (pv.width * 0.45f).coerceAtLeast(dp(12).toFloat())
                        pv.translationX = (xInRow - center).coerceIn(-maxShift, maxShift)
                    } else {
                        pv.elevation = 0f
                        pv.scaleX = 1f
                        pv.scaleY = 1f
                        pv.alpha = 1f
                        if (pv.translationX != 0f) pv.translationX = 0f
                    }
                }
            }

            fun trySwapToFinger(rawX: Float) {
                val hsLoc = IntArray(2)
                hs.getLocationOnScreen(hsLoc)
                val xInRow = rawX - hsLoc[0] + hs.scrollX
                if (curIdx > 0) {
                    val leftPill = pillViews[curIdx - 1]
                    if (xInRow < leftPill.left + leftPill.width * 0.60f) {
                        val oldIdx = curIdx
                        val tmpPage = pagesList[oldIdx]
                        pagesList[oldIdx] = pagesList[oldIdx - 1]
                        pagesList[oldIdx - 1] = tmpPage

                        val wasActive = if (editSymbols) symIdx else letterIdx
                        val newActive = when (wasActive) {
                            oldIdx -> oldIdx - 1
                            oldIdx - 1 -> oldIdx
                            else -> wasActive
                        }
                        if (editSymbols) symIdx = newActive else letterIdx = newActive

                        curIdx = oldIdx - 1
                        activeDragIdx = curIdx
                        movedDuringDrag = true
                        pill.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        applyDragVisuals(rawX)
                        // Subtle slide animation on displaced neighbor
                        val displaced = pillViews[oldIdx]
                        displaced.translationX = -displaced.width.toFloat() * 0.4f
                        displaced.animate().translationX(0f).setDuration(110L).start()
                        return
                    }
                }
                if (curIdx < pillViews.size - 1) {
                    val rightPill = pillViews[curIdx + 1]
                    if (xInRow > rightPill.left + rightPill.width * 0.40f) {
                        val oldIdx = curIdx
                        val tmpPage = pagesList[oldIdx]
                        pagesList[oldIdx] = pagesList[oldIdx + 1]
                        pagesList[oldIdx + 1] = tmpPage

                        val wasActive = if (editSymbols) symIdx else letterIdx
                        val newActive = when (wasActive) {
                            oldIdx -> oldIdx + 1
                            oldIdx + 1 -> oldIdx
                            else -> wasActive
                        }
                        if (editSymbols) symIdx = newActive else letterIdx = newActive

                        curIdx = oldIdx + 1
                        activeDragIdx = curIdx
                        movedDuringDrag = true
                        pill.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        applyDragVisuals(rawX)
                        val displaced = pillViews[oldIdx]
                        displaced.translationX = displaced.width.toFloat() * 0.4f
                        displaced.animate().translationX(0f).setDuration(110L).start()
                        return
                    }
                }
                applyDragVisuals(rawX)
            }

            pill.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        curIdx = i
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        lastRawX = ev.rawX
                        dragging = false
                        movedDuringDrag = false
                        if (pagesList.size > 1) {
                            val lpTask = Runnable {
                                dragging = true
                                activeDragIdx = curIdx
                                hs.requestDisallowInterceptTouchEvent(true)
                                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                applyDragVisuals(lastRawX)

                                val autoScroll = object : Runnable {
                                    override fun run() {
                                        if (!dragging) return
                                        val hsLoc = IntArray(2)
                                        hs.getLocationOnScreen(hsLoc)
                                        val relX = lastRawX - hsLoc[0]
                                        if (relX < edgeZonePx && hs.scrollX > 0) {
                                            hs.scrollBy(-scrollStepPx, 0)
                                            trySwapToFinger(lastRawX)
                                        } else if (relX > hs.width - edgeZonePx) {
                                            hs.scrollBy(scrollStepPx, 0)
                                            trySwapToFinger(lastRawX)
                                        }
                                        dragHandler.postDelayed(this, 16L)
                                    }
                                }
                                edgeScrollTask = autoScroll
                                dragHandler.postDelayed(autoScroll, 16L)
                            }
                            longPressTask = lpTask
                            dragHandler.postDelayed(lpTask, 230L)
                        }
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        lastRawX = ev.rawX
                        if (!dragging) {
                            if (abs(ev.rawX - downRawX) > slopPx || abs(ev.rawY - downRawY) > slopPx) {
                                longPressTask?.let { dragHandler.removeCallbacks(it) }
                                longPressTask = null
                                return@setOnTouchListener false
                            }
                            return@setOnTouchListener true
                        }
                        hs.requestDisallowInterceptTouchEvent(true)
                        trySwapToFinger(ev.rawX)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        longPressTask?.let { dragHandler.removeCallbacks(it) }
                        longPressTask = null
                        edgeScrollTask?.let { dragHandler.removeCallbacks(it) }
                        edgeScrollTask = null
                        if (dragging) {
                            dragging = false
                            activeDragIdx = -1
                            hs.requestDisallowInterceptTouchEvent(false)
                            for (pv in pillViews) {
                                pv.elevation = 0f
                                pv.scaleX = 1f
                                pv.scaleY = 1f
                                pv.alpha = 1f
                                pv.translationX = 0f
                            }
                            if (editSymbols) symPageScrollX = hs.scrollX else letterPageScrollX = hs.scrollX
                            if (movedDuringDrag) {
                                save()
                                renderAll()
                            } else {
                                val curAct = if (editSymbols) symIdx else letterIdx
                                for (k in pillViews.indices) stylePagePill(pillViews[k], k, k == curAct, isDrag = false)
                            }
                            return@setOnTouchListener true
                        }
                        if (ev.actionMasked == MotionEvent.ACTION_UP &&
                            abs(ev.rawX - downRawX) <= slopPx &&
                            abs(ev.rawY - downRawY) <= slopPx
                        ) {
                            if (editSymbols) {
                                symPageScrollX = hs.scrollX
                                symIdx = i
                            } else {
                                letterPageScrollX = hs.scrollX
                                letterIdx = i
                            }
                            renderAll()
                        }
                        true
                    }
                    else -> false
                }
            }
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
        pageBarScroll = hs
        val savedBarX = if (editSymbols) symPageScrollX else letterPageScrollX
        if (savedBarX > 0) hs.restoreScrollInstant(savedBarX)

        bar.addView(hs, LinearLayout.LayoutParams(0, WRAP, 1f))
        modeBarHost.addView(bar, lp())
    }

    private fun renderAll() {
        if (::controlsScroll.isInitialized) tabScrollY[lastTab] = controlsScroll.scrollY
        presetScroll?.let { presetScrollX = it.scrollX }
        presetScroll = null
        lastTab = tab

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
        if (::controlsScroll.isInitialized) controlsScroll.restoreScrollInstant(tabScrollY[tab])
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
        val ithTf = if (kb.isIthkuilSpecial()) store.ithkuilTypeface() else null
        val keyTfRes = ithkuilKeyTypefaceResolver(kb, editSymbols, symIdx, p, tf, ithTf)
        previewBox.addView(buildPage(p, kb, tf, if (upperPreview) 1 else 0, true, pth, keyTfRes) { key, v ->
            v.setOnClickListener { if (tab == 0) editKey(key, p) }
        })
    }

    // ---------------- вкладка «Раскладка» ----------------
    private fun clonePage(p: Page): Page =
        Page(p.rows.map { row ->
            row.map { k -> k.copy() }.toMutableList()
        }.toMutableList())

    private fun keysEqual(a: Key, b: Key): Boolean =
        a.lower == b.lower &&
            a.upper == b.upper &&
            a.hold == b.hold &&
            a.upperHold == b.upperHold &&
            a.customUpperHold == b.customUpperHold &&
            a.radius == b.radius &&
            abs(a.weight - b.weight) < 0.01f

    private fun pagesEqual(a: Page, b: Page): Boolean {
        if (a.rows.size != b.rows.size) return false
        for (r in a.rows.indices) {
            val ra = a.rows[r]
            val rb = b.rows[r]
            if (ra.size != rb.size) return false
            for (c in ra.indices) {
                if (!keysEqual(ra[c], rb[c])) return false
            }
        }
        return true
    }

    private fun pickProfileKeyboardToAppend() {
        val others = store.keyboards().filter { it.id != kb.id }
        if (others.isEmpty()) {
            Toast.makeText(this, tr("В профиле пока нет других клавиатур"), Toast.LENGTH_SHORT).show()
            return
        }
        val items = others.map { src ->
            val subParts = mutableListOf(tr("Страниц: {0}", src.letterPages.size))
            if (src.font != null) subParts.add(src.font!!.substringBeforeLast('.'))
            SheetItem("⌨", C.GREEN, src.name, subParts.joinToString(" · ")) {
                ensureSymbols()
                val firstAddedIdx = kb.letterPages.size
                val addedLetters = src.letterPages.map { clonePage(it) }
                if (addedLetters.isNotEmpty()) {
                    kb.letterPages.addAll(addedLetters)
                }

                // Append edited ?123 symbol pages from src only if they differ from defaults AND aren't already in kb.symbols
                val defaultSyms = Defaults.symbolPages()
                var addedSyms = 0
                for (sp in src.symbols) {
                    val isUneditedDefault = defaultSyms.any { pagesEqual(it, sp) }
                    val alreadyPresent = kb.symbols.any { pagesEqual(it, sp) }
                    if (!isUneditedDefault && !alreadyPresent) {
                        kb.symbols.add(clonePage(sp))
                        addedSyms++
                    }
                }

                editSymbols = false
                letterIdx = firstAddedIdx.coerceIn(0, maxOf(0, kb.letterPages.size - 1))
                save()
                renderAll()
                val msg = if (addedSyms > 0) {
                    tr("Добавлено страниц: {0} и ?123: {1}", addedLetters.size, addedSyms)
                } else {
                    tr("Добавлено страниц из «{0}»: {1}", src.name, addedLetters.size)
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        showMenuSheet(
            title = tr("Выбрать клавиатуру из профиля"),
            subtitle = tr("Будут добавлены все её страницы и изменённые ?123"),
            items = items
        )
    }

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

    private fun addRowDialog() {
        showMenuSheet(
            title = tr("Добавить строку"),
            subtitle = tr("Функциональные клавиши (⇧, ⌫) останутся на нижнем ряду символов"),
            items = listOf(
                SheetItem("⤒", C.BLUE, tr("Сверху"), tr("Добавить пустую строку в начало клавиатуры")) {
                    addRowToCurrentPage(top = true)
                },
                SheetItem("⤓", C.PURPLE, tr("Снизу"), tr("Добавить пустую строку перед нижним рядом")) {
                    addRowToCurrentPage(top = false)
                }
            )
        )
    }

    private fun removeRowDialog() {
        val page = currentPage()
        val hasNav = page.rows.isNotEmpty() && isNavRow(page.rows.last())
        if (page.rows.size <= 1 || (hasNav && page.rows.size <= 2)) {
            Toast.makeText(this, tr("Нельзя удалить последнюю строку символов"), Toast.LENGTH_SHORT).show()
            return
        }
        showMenuSheet(
            title = tr("Удалить строку"),
            subtitle = tr("Выберите, с какой стороны убрать строку символов"),
            items = listOf(
                SheetItem("⤒", C.RED, tr("Сверху"), tr("Удалить самую верхнюю строку символов"), destructive = true) {
                    removeRowFromCurrentPage(top = true)
                },
                SheetItem("⤓", C.RED, tr("Снизу"), tr("Удалить самую нижнюю строку символов"), destructive = true) {
                    removeRowFromCurrentPage(top = false)
                }
            )
        )
    }

    private fun addRowToCurrentPage(top: Boolean) {
        val page = currentPage()
        if (top) {
            val firstRow = page.rows.firstOrNull { !isNavRow(it) }
            val n = (firstRow?.let { splitRowEdges(it).second.size.takeIf { sz -> sz > 0 } ?: it.size } ?: 10).coerceIn(1, 12)
            page.rows.add(0, Defaults.blankRow(n))
            save()
            renderAll()
            return
        }

        val hasNav = page.rows.isNotEmpty() && isNavRow(page.rows.last())
        val insertAt = if (hasNav) page.rows.size - 1 else page.rows.size
        val prevIdx = insertAt - 1

        if (prevIdx >= 0) {
            val prevRow = page.rows[prevIdx]
            val (lead, mid, trail) = splitRowEdges(prevRow)
            if ((lead.isNotEmpty() || trail.isNotEmpty()) && mid.isNotEmpty()) {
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

    private fun removeRowFromCurrentPage(top: Boolean) {
        val page = currentPage()
        if (page.rows.size <= 1) return
        val hasNav = isNavRow(page.rows.last())
        if (hasNav && page.rows.size <= 2) {
            Toast.makeText(this, tr("Нельзя удалить последнюю строку символов"), Toast.LENGTH_SHORT).show()
            return
        }
        if (top) {
            val removed = page.rows.removeAt(0)
            val (lead, _, trail) = splitRowEdges(removed)
            if (page.rows.isNotEmpty() && !isNavRow(page.rows[0]) && (lead.isNotEmpty() || trail.isNotEmpty())) {
                val target = page.rows[0]
                val (tLead, _, tTrail) = splitRowEdges(target)
                if (lead.isNotEmpty() && tLead.isEmpty()) target.addAll(0, lead)
                if (trail.isNotEmpty() && tTrail.isEmpty()) target.addAll(trail)
            }
            save()
            renderAll()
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
                SheetItem("📑", C.GREEN, tr("Из другой клавиатуры"), tr("Добавить все страницы из клавиатуры вашего профиля")) {
                    pickProfileKeyboardToAppend()
                },
                SheetItem("🌍", C.CYAN, tr("Выбрать готовую раскладку"), tr("QWERTY, ЙЦУКЕН, греческая, арабская, иврит, кана, IPA…")) {
                    showScriptPresetPicker { preset ->
                        val newPages = preset.buildPages(gc, nm)
                        if (newPages.isNotEmpty()) {
                            val firstAdded = kb.letterPages.size
                            kb.letterPages.addAll(newPages)
                            editSymbols = false
                            letterIdx = firstAdded
                            save()
                            renderAll()
                            Toast.makeText(this, tr("Раскладка «{0}» добавлена", preset.title), Toast.LENGTH_SHORT).show()
                        }
                    }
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
                                    if (sameCount && existing != null) {
                                        existing.lower = tok
                                        newMiddle.add(existing)
                                    } else if (existing != null && existing.lower == tok) {
                                        newMiddle.add(existing)
                                    } else {
                                        val w = if (sameCount && existing != null) existing.weight else 1f
                                        newMiddle.add(Key(tok, "", mutableListOf(), w))
                                    }
                                } else {
                                    if (existing != null) {
                                        existing.upper = tok
                                        newMiddle.add(existing)
                                    } else {
                                        val w = if (sameCount && existing != null) existing.weight else 1f
                                        newMiddle.add(Key("", tok, mutableListOf(), w))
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
                button(tr("＋ Строка")) { addRowDialog() },
                outlineButton(tr("− Строка"), withAlpha(C.RED, 55), C.RED) { removeRowDialog() }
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
                softButton(tr("＋ Стр."), C.BLUE) {
                    if (editSymbols) addSymbolPageDialog() else addLetterPageDialog()
                },
                outlineButton("🗑 " + tr("Удалить страницу"), withAlpha(C.RED, 55), C.RED) {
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
            if (totalPages > 1) {
                pageBox.addView(
                    label(tr("Чтобы поменять порядок страниц, зажмите и перетащите нужную «Стр.» пальцем вверху."), 11.5f, C.MUTED),
                    lp(top = 6)
                )
            }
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
            if (kb.isIthkuilSpecial()) {
                addView(navRow(
                    "✦", C.CYAN,
                    tr("Сбросить до изначальных настроек"),
                    tr("Вернуть исходную раскладку, ?123 и параметры Iţkuil")
                ) {
                    confirmResetIthkuilToDefaults()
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
            showBottomSheet(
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

        holdListBox.clipChildren = false
        holdListBox.clipToPadding = false
        renderHoldChips = {
            holdListBox.preserveParentScroll {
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
                val chipsView = DraggableHoldChipsView(this)
                chipsView.setItems(
                    items = holdItems,
                    tf = tf,
                    highlightFirst = true,
                    onTapEdit = { idx -> editHoldItem(idx) },
                    onChanged = { renderHoldChips() }
                )
                holdListBox.addView(chipsView, lp())
                holdListBox.addView(
                    label(tr("В рамке — основной символ над пальцем. Перетащите символ, чтобы изменить порядок, или нажмите для правки."), 11f, C.MUTED),
                    lp(top = 4)
                )
            }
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

        col.addView(
            softButton(tr("⚙  Назначить функциональную клавишу"), C.AMBER) {
                showFunctionalKeyPicker(symEt.text.toString().trim()) { code ->
                    symEt.setText(code)
                }
            },
            lp(top = 12)
        )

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

            if (Keyboard.isSpecial(entered)) {
                // Functional keys ({SHIFT}, {BS}, {SPACE}, etc.) apply to the entire key
                key.lower = entered
                key.upper = ""
                key.customUpperHold = false
                key.upperHold.clear()
                key.hold = cleanedHolds
            } else if (!editingUpper) {
                // Editing lower (non-Shift) register: NEVER overwrite or wipe custom Shift (upper) symbol/holds!
                key.lower = entered
                key.hold = cleanedHolds
            } else {
                // Editing upper (Shift) register: completely independent from lower register!
                // Any symbol (even lowercase, digit, punctuation, or font glyph) can be assigned without touching key.lower.
                key.upper = entered
                key.upperHold = cleanedHolds
                key.customUpperHold = true
            }
            key.weight = w[0]
            key.radius = rad[0]
        }

        col.setPadding(0, dp(2), 0, dp(4))
        val addSideRow = btnRow(
            softButton(tr("＋ Слева"), C.PURPLE) {
                applyEdits()
                for (row in page.rows) {
                    val idx = row.indexOf(key)
                    if (idx >= 0) { row.add(idx, Defaults.k("")); break }
                }
                save()
                renderAll()
                dlg?.dismiss()
            },
            softButton(tr("＋ Справа"), C.PURPLE) {
                applyEdits()
                for (row in page.rows) {
                    val idx = row.indexOf(key)
                    if (idx >= 0) { row.add(idx + 1, Defaults.k("")); break }
                }
                save()
                renderAll()
                dlg?.dismiss()
            }
        )
        dlg = showBottomSheet(
            title = if (editingUpper) tr("Клавиша · ABC (Shift)") else tr("Клавиша · abc"),
            bodyView = col,
            extraFooter = addSideRow,
            actions = listOf(
                SheetAction(tr("Удалить клавишу"), C.RED, outline = true) {
                    for (row in page.rows) {
                        if (row.remove(key)) {
                            if (row.isEmpty() && page.rows.size > 1) page.rows.remove(row)
                            break
                        }
                    }
                    save()
                    renderAll()
                },
                SheetAction(tr("Сохранить"), C.BLUE) { applyEdits(); save(); renderAll() }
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

            val hasAnyOverride = kb.customTheme || kb.autoCapStartOverride != -1 || kb.autoCapSentenceOverride != -1 || kb.autoReturnSymOverride != -1 || kb.holdHintModeOverride != -1 || kb.longPressDelayOverride != -1
            if (hasAnyOverride) {
                val resetStyleBtn = softButton(tr("Вернуть к общим"), C.BLUE) {
                    kb.customTheme = false
                    kb.autoCapStartOverride = -1
                    kb.autoCapSentenceOverride = -1
                    kb.autoReturnSymOverride = -1
                    kb.holdHintModeOverride = -1
                    kb.longPressDelayOverride = -1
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
            presetScroll = hs
            hs.restoreScrollInstant(presetScrollX)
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
                tr("Возврат к буквам из ?123 после нажатия пробела"),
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
                label(
                    if (kb.holdHintModeOverride != -1) tr("Задано отдельно для этой клавиатуры") else tr("Как в общих настройках"),
                    12f,
                    C.MUTED
                ),
                lp(top = 2)
            )
            val hintSelIdx = if (kb.holdHintModeOverride in 0..2) kb.holdHintModeOverride + 1 else 0
            hintWrap.addView(
                segmentedControl(listOf(tr("Общие"), tr("Выкл"), tr("Точка •"), tr("1-й символ")), hintSelIdx, C.PURPLE) { idx ->
                    val next = if (idx == 0) -1 else idx - 1
                    kb.holdHintModeOverride = next
                    if (kb.customTheme && next >= 0) kb.theme.holdHintMode = next
                    save()
                    renderAll()
                },
                lp(top = 8)
            )
            addView(hintWrap, lp())
            addView(groupDivider())

            val lpWrap = LinearLayout(this@KeyboardEditorActivity)
            lpWrap.orientation = LinearLayout.VERTICAL
            lpWrap.setPadding(dp(14), dp(11), dp(14), dp(12))
            val curDelay = th.longPressDelayMs.coerceIn(150, 800)
            val isDelayCustom = kb.longPressDelayOverride != -1
            lpWrap.addView(
                seek(tr("Время зажатия клавиш"), 150, 800, curDelay, " " + tr("мс"), { v ->
                    val snapped = (((v + 5) / 10) * 10).coerceIn(150, 800)
                    kb.longPressDelayOverride = snapped
                    if (kb.customTheme) kb.theme.longPressDelayMs = snapped
                    save()
                    renderAll()
                }) { v ->
                    val snapped = (((v + 5) / 10) * 10).coerceIn(150, 800)
                    kb.longPressDelayOverride = snapped
                    if (kb.customTheme) kb.theme.longPressDelayMs = snapped
                }
            )
            lpWrap.addView(
                label(
                    if (isDelayCustom) tr("Задано отдельно для этой клавиатуры") else tr("Как в общих настройках"),
                    12f,
                    C.MUTED
                ),
                lp(top = 2)
            )
            val delayPresets = intArrayOf(200, 300, 350, 500)
            val lpSelIdx = if (!isDelayCustom) 0 else {
                val pi = delayPresets.indexOf(curDelay)
                if (pi >= 0) pi + 1 else -1
            }
            val lpLabels = mutableListOf(tr("Общие"))
            for (ms in delayPresets) lpLabels.add("$ms")
            lpWrap.addView(
                segmentedControl(lpLabels, lpSelIdx, C.PURPLE) { idx ->
                    if (idx == 0) {
                        kb.longPressDelayOverride = -1
                        if (kb.customTheme) kb.theme.longPressDelayMs = store.globalKeyboardTheme().longPressDelayMs
                    } else {
                        val ms = delayPresets[idx - 1]
                        kb.longPressDelayOverride = ms
                        if (kb.customTheme) kb.theme.longPressDelayMs = ms
                    }
                    save()
                    renderAll()
                },
                lp(top = 8)
            )
            addView(lpWrap, lp())
        }, lp(top = 6))

        // 1b. Per-keyboard T9 settings
        controls.addView(sectionHeader(tr("Умный ввод T9 (для этой клавиатуры)")), lp(top = 14))
        controls.addView(settingsGroup {
            val t9Wrap = LinearLayout(this@KeyboardEditorActivity)
            t9Wrap.orientation = LinearLayout.VERTICAL
            t9Wrap.setPadding(dp(14), dp(11), dp(14), dp(12))
            t9Wrap.addView(label(tr("Подсказки слов (T9)"), 14f, C.TEXT))
            val enIdx = when (kb.t9EnabledOverride) {
                0 -> 1
                1 -> 2
                else -> 0
            }
            t9Wrap.addView(
                segmentedControl(listOf(tr("Общие"), tr("Выкл"), tr("Вкл")), enIdx, C.PURPLE) { idx ->
                    kb.t9EnabledOverride = when (idx) {
                        1 -> 0
                        2 -> 1
                        else -> -1
                    }
                    save()
                    renderAll()
                },
                lp(top = 8)
            )
            addView(t9Wrap, lp())
            addView(groupDivider())

            val acWrap = LinearLayout(this@KeyboardEditorActivity)
            acWrap.orientation = LinearLayout.VERTICAL
            acWrap.setPadding(dp(14), dp(11), dp(14), dp(12))
            acWrap.addView(label(tr("Автоисправление по пробелу"), 14f, C.TEXT))
            val acIdx = when (kb.t9AutoCorrectOverride) {
                0 -> 1
                1 -> 2
                else -> 0
            }
            acWrap.addView(
                segmentedControl(listOf(tr("Общие"), tr("Выкл"), tr("Вкл")), acIdx, C.PURPLE) { idx ->
                    kb.t9AutoCorrectOverride = when (idx) {
                        1 -> 0
                        2 -> 1
                        else -> -1
                    }
                    save()
                    renderAll()
                },
                lp(top = 8)
            )
            addView(acWrap, lp())
            addView(groupDivider())

            val uacWrap = LinearLayout(this@KeyboardEditorActivity)
            uacWrap.orientation = LinearLayout.VERTICAL
            uacWrap.setPadding(dp(14), dp(11), dp(14), dp(12))
            uacWrap.addView(label(tr("Отмена автозамены по ⌫"), 14f, C.TEXT))
            val uacIdx = when (kb.t9UndoAutoCorrectOverride) {
                0 -> 1
                1 -> 2
                else -> 0
            }
            uacWrap.addView(
                segmentedControl(listOf(tr("Общие"), tr("Выкл"), tr("Вкл")), uacIdx, C.PURPLE) { idx ->
                    kb.t9UndoAutoCorrectOverride = when (idx) {
                        1 -> 0
                        2 -> 1
                        else -> -1
                    }
                    save()
                    renderAll()
                },
                lp(top = 8)
            )
            addView(uacWrap, lp())
            addView(groupDivider())

            val dictModeDesc = when (kb.t9DictMode) {
                1 -> tr("Только свои словари и самообучение")
                2 -> tr("Выбрано словарей: {0}", kb.t9DictIds.size)
                else -> tr("Авто (все активные словари)")
            }
            addView(navRow("📚", C.VIOLET, tr("Словари для этой клавиатуры"), dictModeDesc) {
                openKeyboardT9DictPicker()
            })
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

    private fun openKeyboardT9DictPicker() {
        showMenuSheet(
            title = tr("Словари для «{0}»", kb.name),
            subtitle = tr("Выберите, какие словари T9 использовать на этой клавиатуре"),
            items = listOf(
                SheetItem("✨", C.PURPLE, tr("Авто (все активные словари)"), tr("Движок сам определяет язык по раскладке и тексту")) {
                    kb.t9DictMode = 0
                    save()
                    renderAll()
                },
                SheetItem("✎", C.BLUE, tr("Только свои словари и самообучение"), tr("Идеально для выдуманных и редких языков — без чужих автозамен")) {
                    kb.t9DictMode = 1
                    save()
                    renderAll()
                },
                SheetItem("📚", C.AMBER, tr("Выбрать конкретные словари…"), tr("Включить только нужные языки или словари для этой клавиатуры")) {
                    openSpecificDictsMultiPicker()
                }
            )
        )
    }

    private fun openSpecificDictsMultiPicker() {
        val allDicts = store.customDicts()
        val ids = mutableListOf("base")
        val labels = mutableListOf(tr("Встроенный словарь (RU / EN / DE)"))
        for (d in allDicts) {
            ids.add(d.id)
            labels.add("${d.name} (${d.wordCount})")
        }
        val curSel = if (kb.t9DictMode == 2) kb.t9DictIds.toHashSet() else ids.toHashSet()
        val checked = BooleanArray(ids.size) { ids[it] in curSel }

        showMultiChoiceSheet(
            title = tr("Словари для «{0}»", kb.name),
            subtitle = tr("Отметьте нужные словари (самообучение останется активным)"),
            labels = labels,
            checked = checked,
            onSave = { res ->
                val chosen = mutableListOf<String>()
                for (i in ids.indices) {
                    if (res[i]) chosen.add(ids[i])
                }
                kb.t9DictMode = 2
                kb.t9DictIds = chosen
                save()
                renderAll()
            },
            onSelectAll = {
                kb.t9DictMode = 2
                kb.t9DictIds = ids.toMutableList()
                save()
                renderAll()
            }
        )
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
