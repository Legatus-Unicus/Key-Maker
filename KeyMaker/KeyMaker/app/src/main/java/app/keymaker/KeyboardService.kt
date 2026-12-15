package app.keymaker

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.hypot

private val EMOJI: List<String> = buildList {
    val extra = intArrayOf(
        0x2764, 0x1F494, 0x1F495, 0x1F496, 0x1F44D, 0x1F44E, 0x1F44F, 0x1F64F, 0x1F525, 0x2728,
        0x1F389, 0x1F381, 0x1F37B, 0x1F31F, 0x1F4A9, 0x1F480, 0x1F47B, 0x1F680, 0x1F308, 0x1F319,
        0x1F355, 0x1F354, 0x2615
    )
    for (c in extra) add(String(Character.toChars(c)))
    for (c in 0x1F600..0x1F64F) add(String(Character.toChars(c)))
    for (c in 0x1F910..0x1F92F) add(String(Character.toChars(c)))
}

class KeyboardService : InputMethodService() {
    private class Pop(
        val pw: View,
        val items: List<String>,
        val views: List<TextView>,
        val rects: List<RectF>,
        val scrollable: Boolean,
        var selected: Int = 0
    )

    private lateinit var store: Store
    private lateinit var root: LinearLayout
    private lateinit var frame: FrameLayout
    private lateinit var overlay: FrameLayout
    private lateinit var cm: ClipboardManager
    private var kb: Keyboard? = null
    private var tf: Typeface? = null
    private var shift = 0
    private var lastShift = 0L
    private var mode = 0
    private var symPage = 0
    private var panel = 0
    private val clips = ArrayList<String>()
    private val handler = Handler(Looper.getMainLooper())
    private var activePop: View? = null

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.addPrimaryClipChangedListener { grabClip() }
    }

    override fun onDestroy() {
        dismissPop()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // Всплывающее окно рисуется внутри самого окна клавиатуры (поверх клавиш),
    // поэтому оно всегда видно. x, y, w, h: экранные координаты и размеры.
    private fun showPopView(v: View, x: Int, y: Int, w: Int, h: Int, modal: Boolean) {
        val fl = IntArray(2)
        frame.getLocationOnScreen(fl)
        val p = FrameLayout.LayoutParams(w, h)
        p.leftMargin = x - fl[0]
        p.topMargin = y - fl[1]
        v.elevation = dp(8).toFloat()
        overlay.addView(v, p)
        activePop = v
        if (modal) {
            overlay.setOnClickListener { dismissPop() }
            overlay.isClickable = true
        }
    }

    private fun dismissPop() {
        try {
            val v = activePop
            if (v != null && ::overlay.isInitialized) overlay.removeView(v)
        } catch (_: Exception) {
        }
        activePop = null
        if (::overlay.isInitialized) {
            overlay.setOnClickListener(null)
            overlay.isClickable = false
        }
    }

    private fun grabClip() {
        try {
            val t = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
            if (!t.isNullOrBlank()) {
                clips.remove(t)
                clips.add(0, t)
                if (clips.size > 30) clips.removeAt(30)
            }
        } catch (e: Exception) {
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(4), dp(4), dp(4), dp(6))
        overlay = FrameLayout(this)
        frame = FrameLayout(this)
        frame.addView(root, FrameLayout.LayoutParams(MATCH, WRAP))
        frame.addView(overlay, FrameLayout.LayoutParams(MATCH, MATCH))
        load()
        render()
        return frame
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        dismissPop()
        if (::root.isInitialized) {
            panel = 0
            mode = 0
            shift = 0
            load()
            render()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        dismissPop()
        super.onFinishInputView(finishingInput)
    }

    private fun load() {
        kb = store.activeKeyboard()
        tf = store.typeface(kb?.font)
    }

    private fun render() {
        dismissPop()
        root.removeAllViews()
        val k = kb
        if (k == null) {
            root.setBackgroundColor(C.BG)
            val t = label("Создайте клавиатуру в приложении Key Maker", 16f, C.TEXT)
            t.gravity = Gravity.CENTER
            t.setPadding(dp(16), dp(28), dp(16), dp(28))
            root.addView(t, lp())
            return
        }
        root.background = keyboardBackground(k, store.bgBitmap(k.theme.bgImage))
        if (k.theme.toolbar) root.addView(toolbar(k), lp(MATCH, dp(40)))
        when (panel) {
            1 -> root.addView(emojiPanel(k))
            2 -> root.addView(clipPanel(k))
            else -> {
                val p = if (mode == 1 && k.symbols.isNotEmpty()) k.symbols[symPage.coerceIn(0, k.symbols.size - 1)] else k.letters
                root.addView(buildPage(p, k, tf, shift, false) { key, v -> attachKey(key, v) })
            }
        }
    }

    private fun toolbar(k: Keyboard): View {
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        val fg = if (k.theme.bgImage != null) 0xFFFFFFFF.toInt() else contrast(k.theme.bg)
        fun ic(s: String, act: () -> Unit): TextView {
            val t = TextView(this)
            t.text = s
            t.textSize = 20f
            t.gravity = Gravity.CENTER
            t.setTextColor(fg)
            t.setOnClickListener { act() }
            return t
        }
        row.addView(ic("⚙") {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, lp(dp(44), dp(40)))
        row.addView(ic("📋") { panel = if (panel == 2) 0 else 2; render() }, lp(dp(44), dp(40)))
        row.addView(ic("☺") { panel = if (panel == 1) 0 else 1; render() }, lp(dp(44), dp(40)))
        if (mode == 1 && panel == 0 && k.symbols.size > 1) {
            val spacer = View(this)
            row.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
            row.addView(ic("◀") { movePage(-1) }, lp(dp(38), dp(40)))
            val pageNum = TextView(this)
            pageNum.text = "" + (symPage.coerceIn(0, k.symbols.size - 1) + 1) + "/" + k.symbols.size
            pageNum.textSize = 13f
            pageNum.gravity = Gravity.CENTER
            pageNum.setTextColor(fg)
            pageNum.alpha = 0.8f
            row.addView(pageNum, lp(WRAP, dp(40)))
            row.addView(ic("▶") { movePage(1) }, lp(dp(38), dp(40)))
        }
        return row
    }

    private fun panelHeight(k: Keyboard): Int = (dp(k.theme.keyHeight) + dp(k.theme.gap)) * 4

    private fun panelBottom(k: Keyboard): View {
        val row = LinearLayout(this)
        val back = Key("{ABC}", "", mutableListOf(), 2f)
        val bs = Key("{BS}", "", mutableListOf(), 1f)
        val g = dp(k.theme.gap) / 2
        val v1 = makeKey(back, k, null, 0, false)
        val v2 = makeKey(bs, k, null, 0, false)
        v1.setOnClickListener { exec("{ABC}") }
        touch(v2, true) { exec("{BS}") }
        val a = LinearLayout.LayoutParams(0, dp(k.theme.keyHeight), 2f)
        a.setMargins(g, g, g, g)
        val b = LinearLayout.LayoutParams(0, dp(k.theme.keyHeight), 1f)
        b.setMargins(g, g, g, g)
        row.addView(v1, a)
        row.addView(v2, b)
        return row
    }

    private fun emojiPanel(k: Keyboard): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        var i = 0
        while (i < EMOJI.size) {
            val r = LinearLayout(this)
            for (j in 0 until 8) {
                val e = if (i + j < EMOJI.size) EMOJI[i + j] else ""
                val tv = TextView(this)
                tv.text = e
                tv.textSize = 26f
                tv.gravity = Gravity.CENTER
                if (e.isNotEmpty()) tv.setOnClickListener { currentInputConnection?.commitText(e, 1) }
                r.addView(tv, lp(0, dp(46), 1f))
            }
            col.addView(r, lp())
            i += 8
        }
        val sv = ScrollView(this)
        sv.addView(col)
        box.addView(sv, LinearLayout.LayoutParams(MATCH, panelHeight(k)))
        box.addView(panelBottom(k))
        return box
    }

    private fun clipPanel(k: Keyboard): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        grabClip()
        if (clips.isEmpty()) {
            val t = label("Буфер пуст. Скопируйте текст, и он появится здесь.", 14f, contrast(k.theme.bg))
            t.setPadding(dp(8), dp(12), dp(8), dp(12))
            col.addView(t, lp())
        }
        for (c in clips) {
            val tv = TextView(this)
            tv.text = c
            tv.maxLines = 2
            tv.ellipsize = TextUtils.TruncateAt.END
            tv.textSize = 15f
            tv.setTextColor(k.theme.text)
            tv.setPadding(dp(12), dp(10), dp(12), dp(10))
            tv.background = rounded(withAlpha(k.theme.key, k.theme.keyAlpha), k.theme.radius)
            tv.setOnClickListener { currentInputConnection?.commitText(c, 1) }
            col.addView(tv, lp(top = 4))
        }
        val sv = ScrollView(this)
        sv.addView(col)
        box.addView(sv, LinearLayout.LayoutParams(MATCH, panelHeight(k)))
        box.addView(panelBottom(k))
        return box
    }

    // ---------- keys ----------
    private fun attachKey(key: Key, v: View) {
        val t = if (shift != 0) key.effUpper() else key.lower
        if (t.isEmpty()) return
        if (Keyboard.isSpecial(t)) {
            when (t) {
                "{BS}" -> touch(v, true) { exec("{BS}") }
                "{NEXT}" -> {
                    v.setOnClickListener { exec(t) }
                    v.setOnLongClickListener { movePage(10); true }
                }
                "{PREV}" -> {
                    v.setOnClickListener { exec(t) }
                    v.setOnLongClickListener { movePage(-10); true }
                }
                "{SWITCH}", "{KB}" -> {
                    v.setOnClickListener {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        cycleKeyboard()
                    }
                    v.setOnLongClickListener {
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        showKeyboardPicker(v)
                        true
                    }
                }
                else -> v.setOnClickListener { exec(t) }
            }
        } else {
            val holds = key.hold
                .filter { it.isNotEmpty() }
                .map { if (shift != 0 && !Keyboard.isSpecial(it)) it.uppercase() else it }
            attachChar(v, t, holds)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun touch(v: View, repeat: Boolean, act: () -> Unit) {
        var rep: Runnable? = null
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dismissPop()
                    view.alpha = 0.6f
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    act()
                    if (repeat) {
                        val r = object : Runnable {
                            override fun run() {
                                act()
                                handler.postDelayed(this, 45)
                            }
                        }
                        rep = r
                        handler.postDelayed(r, 400)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.alpha = 1f
                    rep?.let { handler.removeCallbacks(it) }
                    rep = null
                }
            }
            true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachChar(v: View, t: String, holds: List<String>) {
        var pop: Pop? = null
        var longR: Runnable? = null
        var downX = 0f
        var downY = 0f
        var lastX = 0f
        var lastY = 0f
        var moved = false
        val moveSlop = dp(12).toFloat()
        v.setOnTouchListener { view, e ->
            lastX = e.rawX
            lastY = e.rawY
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dismissPop()
                    downX = e.rawX
                    downY = e.rawY
                    moved = false
                    view.alpha = 0.6f
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (holds.isEmpty()) {
                        commit(t)
                    } else {
                        val r = Runnable {
                            downX = lastX
                            downY = lastY
                            moved = false
                            val p = showPop(view, holds)
                            pop = p
                            highlight(p, if (p.scrollable) hitVisibleCell(p, lastX, lastY) else 0)
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                        longR = r
                        handler.postDelayed(r, 350)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val p = pop
                    if (p != null) {
                        if (!moved && hypot((e.rawX - downX).toDouble(), (e.rawY - downY).toDouble()) > moveSlop) {
                            moved = true
                        }
                        if (p.scrollable) {
                            highlight(p, hitVisibleCell(p, e.rawX, e.rawY))
                        } else if (moved) {
                            highlight(p, pickIndex(p, e.rawX, e.rawY))
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    view.alpha = 1f
                    longR?.let { handler.removeCallbacks(it) }
                    longR = null
                    val p = pop
                    pop = null
                    if (p != null) {
                        if (p.scrollable) {
                            val idx = hitVisibleCell(p, e.rawX, e.rawY)
                            if (idx >= 0) {
                                dismissPop()
                                commit(p.items[idx])
                            }
                        } else {
                            val idx = if (moved) pickIndex(p, e.rawX, e.rawY) else 0
                            dismissPop()
                            commit(p.items[idx])
                        }
                    } else if (holds.isNotEmpty()) {
                        commit(t)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.alpha = 1f
                    longR?.let { handler.removeCallbacks(it) }
                    longR = null
                    if (pop != null) {
                        dismissPop()
                        pop = null
                    }
                }
            }
            true
        }
    }

    private fun showPop(anchor: View, items: List<String>): Pop {
        dismissPop()
        val unspec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val tvs = ArrayList<TextView>(items.size)
        var maxItemW = 0
        for (s in items) {
            val tv = TextView(this)
            tv.text = Keyboard.caption(s)
            val cpCount = if (Keyboard.isSpecial(s)) 1 else s.codePointCount(0, s.length)
            tv.textSize = if (cpCount > 2) 16f else 22f
            tv.setTextColor(0xFFFFFFFF.toInt())
            tv.gravity = Gravity.CENTER
            tv.maxLines = 1
            tv.ellipsize = TextUtils.TruncateAt.END
            tv.setPadding(dp(8), dp(6), dp(8), dp(6))
            if (!Keyboard.isSpecial(s) && tf != null) tv.typeface = tf
            tv.measure(unspec, unspec)
            if (tv.measuredWidth > maxItemW) maxItemW = tv.measuredWidth
            tvs.add(tv)
        }

        val sw = resources.displayMetrics.widthPixels
        val pad = dp(6)
        val maxGridW = maxOf(dp(120), sw - dp(16) - pad * 2)
        val cellW = maxOf(dp(46), maxItemW).coerceAtMost(maxOf(dp(72), maxGridW / 4))
        val maxCols = maxOf(2, maxGridW / cellW).coerceAtMost(8)
        val cols = minOf(items.size, maxCols)
        val cellH = dp(46)
        val rowsCount = (items.size + cols - 1) / cols

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val fl0 = IntArray(2)
        frame.getLocationOnScreen(fl0)
        val minY = fl0[1] + dp(2)
        val availAbove = loc[1] - fl0[1] - dp(6)
        val maxVisibleRows = maxOf(2, minOf(4, availAbove / cellH))
        val scrollable = rowsCount > maxVisibleRows

        val gridW = cols * cellW
        val headerH = if (scrollable) dp(34) else 0
        val bodyH = (if (scrollable) maxVisibleRows else rowsCount) * cellH
        val w = gridW + pad * 2
        val h = headerH + bodyH + pad * 2

        var x = loc[0] + anchor.width / 2 - w / 2
        x = x.coerceIn(dp(4), maxOf(dp(4), sw - w - dp(4)))
        var y = loc[1] - h - dp(6)
        if (y < minY) y = minY

        val container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        container.setPadding(pad, pad, pad, pad)
        container.background = rounded(0xFF2B2F3A.toInt(), 14)

        val rects = MutableList(items.size) { RectF() }

        if (scrollable) {
            val head = LinearLayout(this)
            head.orientation = LinearLayout.HORIZONTAL
            head.gravity = Gravity.CENTER_VERTICAL

            val title = TextView(this)
            title.text = "Символы (" + items.size + ")"
            title.textSize = 12f
            title.setTextColor(0xFFAEB6C8.toInt())
            title.setPadding(dp(8), 0, dp(4), 0)
            head.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))

            val close = TextView(this)
            close.text = "✕"
            close.textSize = 15f
            close.setTextColor(0xFFFFFFFF.toInt())
            close.gravity = Gravity.CENTER
            close.setOnClickListener { dismissPop() }
            head.addView(close, LinearLayout.LayoutParams(dp(34), headerH))
            container.addView(head, LinearLayout.LayoutParams(gridW, headerH))

            val grid = LinearLayout(this)
            grid.orientation = LinearLayout.VERTICAL
            for (r in 0 until rowsCount) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                for (c in 0 until cols) {
                    val idx = r * cols + c
                    if (idx < items.size) {
                        val sym = items[idx]
                        val tv = tvs[idx]
                        tv.setOnClickListener {
                            dismissPop()
                            commit(sym)
                        }
                        row.addView(tv, LinearLayout.LayoutParams(cellW, cellH))
                        if (r < maxVisibleRows) {
                            val left = (x + pad + c * cellW).toFloat()
                            val top = (y + pad + headerH + r * cellH).toFloat()
                            rects[idx] = RectF(left, top, left + cellW, top + cellH)
                        }
                    }
                }
                grid.addView(row, LinearLayout.LayoutParams(gridW, cellH))
            }
            val sv = ScrollView(this)
            sv.isVerticalScrollBarEnabled = true
            sv.addView(grid, LinearLayout.LayoutParams(gridW, WRAP))
            container.addView(sv, LinearLayout.LayoutParams(gridW, bodyH))
        } else {
            for (visRow in 0 until rowsCount) {
                val logicalRow = (rowsCount - 1) - visRow
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                for (c in 0 until cols) {
                    val idx = logicalRow * cols + c
                    if (idx < items.size) {
                        row.addView(tvs[idx], LinearLayout.LayoutParams(cellW, cellH))
                        val left = (x + pad + c * cellW).toFloat()
                        val top = (y + pad + visRow * cellH).toFloat()
                        rects[idx] = RectF(left, top, left + cellW, top + cellH)
                    }
                }
                container.addView(row, LinearLayout.LayoutParams(gridW, cellH))
            }
        }

        showPopView(container, x, y, w, h, scrollable)
        return Pop(container, items, tvs, rects, scrollable, if (scrollable) -1 else 0)
    }

    private fun hitVisibleCell(p: Pop, rawX: Float, rawY: Float): Int {
        for (i in p.rects.indices) {
            val r = p.rects[i]
            if (!r.isEmpty && r.contains(rawX, rawY)) return i
        }
        return -1
    }

    private fun pickIndex(p: Pop, rawX: Float, rawY: Float): Int {
        for (i in p.rects.indices) {
            if (p.rects[i].contains(rawX, rawY)) return i
        }
        var best = 0
        var bestDist = Float.MAX_VALUE
        for (i in p.rects.indices) {
            val r = p.rects[i]
            val dx = when {
                rawX < r.left -> r.left - rawX
                rawX > r.right -> rawX - r.right
                else -> 0f
            }
            val dy = when {
                rawY < r.top -> r.top - rawY
                rawY > r.bottom -> rawY - r.bottom
                else -> 0f
            }
            val d = dx * dx + dy * dy
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        return best
    }

    private fun highlight(p: Pop, idx: Int) {
        p.selected = idx
        val acc = kb?.theme?.accent ?: C.PURPLE
        val accFg = contrast(acc)
        for (i in p.views.indices) {
            if (i == idx) {
                p.views[i].background = rounded(acc, 10)
                p.views[i].setTextColor(accFg)
            } else {
                p.views[i].background = null
                p.views[i].setTextColor(0xFFFFFFFF.toInt())
            }
        }
    }

    private fun commit(t: String) {
        if (Keyboard.isSpecial(t)) {
            exec(t)
            return
        }
        currentInputConnection?.commitText(t, 1)
        if (shift == 1) {
            shift = 0
            render()
        }
    }


    private fun switchToKeyboard(id: String) {
        dismissPop()
        store.setActive(id)
        mode = 0
        symPage = 0
        panel = 0
        shift = 0
        load()
        render()
    }

    private fun cycleKeyboard() {
        dismissPop()
        val list = store.switchableKeyboards()
        if (list.isEmpty()) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            return
        }
        val curId = kb?.id
        val idx = list.indexOfFirst { it.id == curId }
        if (list.size == 1 && idx == 0) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            return
        }
        val next = list[(idx + 1) % list.size]
        switchToKeyboard(next.id)
    }

    private fun showKeyboardPicker(anchor: View) {
        dismissPop()
        val enabled = store.switchableKeyboards()
        val list = if (enabled.isNotEmpty()) enabled else store.keyboards()
        if (list.isEmpty()) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            return
        }

        val sw = resources.displayMetrics.widthPixels
        val pad = dp(8)
        val w = minOf(dp(260), maxOf(dp(180), sw - dp(16)))
        val innerW = w - pad * 2
        val wSpec = View.MeasureSpec.makeMeasureSpec(innerW, View.MeasureSpec.EXACTLY)
        val unspec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

        val container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        container.setPadding(pad, pad, pad, pad)
        container.background = rounded(0xFF2B2F3A.toInt(), 14)

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(this)
        title.text = if (enabled.isNotEmpty()) "Клавиатуры (" + list.size + ")" else "Все клавиатуры (" + list.size + ")"
        title.textSize = 13f
        title.setTextColor(0xFFAEB6C8.toInt())
        title.setPadding(dp(6), 0, dp(4), 0)
        head.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))

        val close = TextView(this)
        close.text = "✕"
        close.textSize = 15f
        close.setTextColor(0xFFFFFFFF.toInt())
        close.gravity = Gravity.CENTER
        close.setOnClickListener { dismissPop() }
        val headerH = dp(34)
        head.addView(close, LinearLayout.LayoutParams(dp(34), headerH))
        container.addView(head, LinearLayout.LayoutParams(innerW, headerH))

        val listCol = LinearLayout(this)
        listCol.orientation = LinearLayout.VERTICAL
        val curId = kb?.id
        val acc = kb?.theme?.accent ?: C.PURPLE
        val accFg = contrast(acc)

        for (item in list) {
            val isCurrent = item.id == curId
            val row = LinearLayout(this)
            row.orientation = LinearLayout.VERTICAL
            row.setPadding(dp(12), dp(9), dp(12), dp(9))
            row.background = rounded(if (isCurrent) acc else 0xFF383D4C.toInt(), 10)

            val nameTv = TextView(this)
            nameTv.text = (if (isCurrent) "● " else "") + item.name
            nameTv.textSize = 15f
            nameTv.setTextColor(if (isCurrent) accFg else 0xFFFFFFFF.toInt())
            if (isCurrent) nameTv.setTypeface(nameTv.typeface, Typeface.BOLD)
            nameTv.maxLines = 1
            nameTv.ellipsize = TextUtils.TruncateAt.END
            row.addView(nameTv, LinearLayout.LayoutParams(MATCH, WRAP))

            if (item.font != null) {
                val sub = TextView(this)
                sub.text = item.font
                sub.textSize = 11f
                sub.setTextColor(if (isCurrent) withAlpha(accFg, 75) else 0xFFAEB6C8.toInt())
                sub.maxLines = 1
                sub.ellipsize = TextUtils.TruncateAt.END
                row.addView(sub, LinearLayout.LayoutParams(MATCH, WRAP))
            }

            row.setOnClickListener { switchToKeyboard(item.id) }
            listCol.addView(row, lp(MATCH, WRAP, 0f, 0, 4))
        }
        listCol.measure(wSpec, unspec)

        val footerBox = LinearLayout(this)
        footerBox.orientation = LinearLayout.VERTICAL
        val div = View(this)
        div.setBackgroundColor(0x33FFFFFF)
        val divLp = LinearLayout.LayoutParams(MATCH, dp(1))
        divLp.setMargins(0, dp(6), 0, dp(6))
        footerBox.addView(div, divLp)

        val sysBtn = TextView(this)
        sysBtn.text = "⌨  Системная клавиатура"
        sysBtn.textSize = 14f
        sysBtn.setTextColor(0xFFD6DCEB.toInt())
        sysBtn.gravity = Gravity.CENTER
        sysBtn.setPadding(dp(10), dp(10), dp(10), dp(10))
        sysBtn.background = rounded(0xFF20242E.toInt(), 10)
        sysBtn.setOnClickListener {
            dismissPop()
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
        footerBox.addView(sysBtn, LinearLayout.LayoutParams(MATCH, WRAP))
        footerBox.measure(wSpec, unspec)
        val footerH = footerBox.measuredHeight

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val fl0 = IntArray(2)
        frame.getLocationOnScreen(fl0)
        val minY = fl0[1] + dp(2)
        val availAbove = maxOf(dp(100), loc[1] - fl0[1] - dp(8))
        val maxSvH = maxOf(dp(72), minOf(dp(260), availAbove - headerH - footerH - pad * 2))
        val svH = minOf(listCol.measuredHeight, maxSvH)

        val sv = ScrollView(this)
        sv.isVerticalScrollBarEnabled = true
        sv.addView(listCol, LinearLayout.LayoutParams(innerW, WRAP))
        container.addView(sv, LinearLayout.LayoutParams(innerW, svH))
        container.addView(footerBox, LinearLayout.LayoutParams(innerW, footerH))

        val h = headerH + svH + footerH + pad * 2
        val x = (loc[0] + anchor.width / 2 - w / 2).coerceIn(dp(8), maxOf(dp(8), sw - w - dp(8)))
        val y = maxOf(minY, loc[1] - h - dp(6))

        showPopView(container, x, y, w, h, true)
    }

    private fun movePage(delta: Int) {
        val k = kb ?: return
        if (mode != 1 || k.symbols.isEmpty()) return
        val n = k.symbols.size
        symPage = ((symPage + delta) % n + n) % n
        render()
    }

    private fun exec(t: String) {
        dismissPop()
        val ic = currentInputConnection ?: return
        when (t) {
            "{BS}" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            "{SPACE}" -> ic.commitText(" ", 1)
            "{ENTER}" -> {
                val ei = currentInputEditorInfo
                val action = if (ei != null) ei.imeOptions and EditorInfo.IME_MASK_ACTION else EditorInfo.IME_ACTION_NONE
                val noAction = ei == null || (ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0 ||
                        action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED
                if (noAction) ic.commitText("\n", 1) else ic.performEditorAction(action)
            }
            "{SHIFT}" -> {
                val now = SystemClock.uptimeMillis()
                shift = if (shift == 0) 1 else if (shift == 1 && now - lastShift < 400) 2 else 0
                lastShift = now
                render()
            }
            "{SYM}" -> {
                if (kb?.symbols?.isNotEmpty() == true) {
                    mode = 1
                    panel = 0
                    symPage = 0
                    shift = 0
                    render()
                }
            }
            "{ABC}" -> { mode = 0; panel = 0; shift = 0; render() }
            "{NEXT}" -> movePage(1)
            "{PREV}" -> movePage(-1)
            "{EMOJI}" -> { panel = 1; render() }
            "{CLIP}" -> { panel = 2; render() }
            "{KB}", "{SWITCH}" -> cycleKeyboard()
        }
    }
}
