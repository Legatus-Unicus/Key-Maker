package app.keymaker

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.textservice.SentenceSuggestionsInfo
import android.view.textservice.SpellCheckerSession
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import android.view.textservice.TextServicesManager
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.hypot

class KeyboardService : InputMethodService(), SpellCheckerSession.SpellCheckerSessionListener {
    private class Pop(
        val pw: View,
        val items: List<String>,
        val views: List<TextView>,
        val rects: List<RectF>,
        val scrollable: Boolean,
        val normalFg: Int,
        var selected: Int = 0
    )

    private class AutoCorrectUndo(
        val original: String,
        val replacementWithSpace: String,
        val prevWord: String = ""
    )

    private class PointerState(
        val pointerId: Int,
        val holder: KeyViewHolder,
        val capturedText: String,
        val capturedHolds: List<String>,
        val downLocalX: Float,
        val downLocalY: Float,
        var downRawX: Float,
        var downRawY: Float,
        var lastRawX: Float,
        var lastRawY: Float,
        var moved: Boolean = false,
        var committed: Boolean = false,
        var longTriggered: Boolean = false,
        var longR: Runnable? = null,
        var repeatR: Runnable? = null,
        var pop: Pop? = null
    )

    private inner class TouchKeyboardSurface(ctx: Context) : FrameLayout(ctx) {
        private val holders = ArrayList<KeyViewHolder>()
        private val pointers = LinkedHashMap<Int, PointerState>()
        private val moveSlop = dp(12).toFloat()
        private var avgKeyW = dp(36).toFloat()
        private var avgKeyH = dp(50).toFloat()

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            syncExactKeyMetrics()
        }

        private fun syncExactKeyMetrics() {
            if (holders.isEmpty() || mode != 0 || width <= 0 || height <= 0) return
            val surfW = width.toFloat().coerceAtLeast(1f)
            val surfH = height.toFloat().coerceAtLeast(1f)
            val centers = HashMap<Char, Pair<Float, Float>>(holders.size * 2)
            for (h in holders) {
                val low = h.key.lower.lowercase()
                if (low.length == 1 && !Keyboard.isSpecial(low) && h.cell.width > 0 && h.cell.height > 0) {
                    val r = rectInSurface(h.cell)
                    centers[low[0]] = (r.centerX() / surfW) to (r.centerY() / surfH)
                }
            }
            if (centers.isNotEmpty()) t9.updateExactKeyCenters(centers)
        }

        private fun makeTapFor(text: String, localX: Float, localY: Float): TouchTap? {
            if (text.length != 1 || Keyboard.isSpecial(text) || width <= 0 || height <= 0) return null
            val ch = text[0].lowercaseChar()
            return TouchTap(ch, localX / width.toFloat(), localY / height.toFloat())
        }

        fun hasActiveBackspaceRepeat(): Boolean =
            pointers.values.any { it.capturedText == "{BS}" && it.repeatR != null }

        fun cancelNonBackspacePointers() {
            val it = pointers.entries.iterator()
            while (it.hasNext()) {
                val st = it.next().value
                if (st.capturedText == "{BS}" && st.repeatR != null) continue
                st.longR?.let { r -> handler.removeCallbacks(r) }
                st.repeatR?.let { r -> handler.removeCallbacks(r) }
                st.holder.visual.alpha = 1f
                it.remove()
            }
        }

        fun setContent(pageView: View, keyHolders: List<KeyViewHolder>) {
            cancelAllPointers()
            removeAllViews()
            holders.clear()
            holders.addAll(keyHolders)
            addView(pageView, LayoutParams(MATCH, WRAP))
        }

        fun refreshShiftLabels(k: Keyboard, currentShift: Int, th: Theme) {
            for (h in holders) {
                updateKeyHolderForShift(h, k, currentShift, th)
            }
        }

        fun cancelAllPointers() {
            for (st in pointers.values) {
                st.longR?.let { handler.removeCallbacks(it) }
                st.repeatR?.let { handler.removeCallbacks(it) }
                st.holder.visual.alpha = 1f
            }
            pointers.clear()
        }

        private fun rectInSurface(v: View): RectF {
            var left = 0f
            var top = 0f
            var cur: View? = v
            while (cur != null && cur !== this) {
                left += cur.left.toFloat()
                top += cur.top.toFloat()
                cur = cur.parent as? View
            }
            return RectF(left, top, left + v.width, top + v.height)
        }

        private fun findBestHolder(x: Float, y: Float): KeyViewHolder? {
            var best: KeyViewHolder? = null
            var bestScore = Float.MAX_VALUE

            for (h in holders) {
                val t = if (shift != 0) h.key.effUpper() else h.key.lower
                if (t.isEmpty() || h.visual.visibility != View.VISIBLE) continue
                val r = rectInSurface(h.visual)
                if (r.width() <= 0f || r.height() <= 0f) continue

                if (r.contains(x, y)) return h

                val dx = when {
                    x < r.left -> r.left - x
                    x > r.right -> x - r.right
                    else -> 0f
                }
                val dy = when {
                    y < r.top -> r.top - y
                    y > r.bottom -> y - r.bottom
                    else -> 0f
                }
                val edgeDist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                val centerDist = hypot((x - r.centerX()).toDouble(), (y - r.centerY()).toDouble()).toFloat()
                val special = Keyboard.isSpecial(t)
                val weight = when {
                    !special -> 1.0f
                    t == "{SPACE}" -> 1.05f
                    else -> 1.32f
                }
                val score = (edgeDist + centerDist * 0.12f) * weight
                if (score < bestScore) {
                    bestScore = score
                    best = h
                }
            }
            return best
        }

        private fun flushPendingRollover(exceptPointerId: Int) {
            val snapshot = pointers.values.toList()
            for (st in snapshot) {
                if (st.pointerId == exceptPointerId) continue
                if (st.committed || st.pop != null || st.longTriggered) continue
                val t = st.capturedText
                if (t == "{BS}") continue

                st.longR?.let { handler.removeCallbacks(it) }
                st.longR = null
                st.committed = true
                st.holder.visual.alpha = 1f
                hideKeyPreview(0L)

                if (Keyboard.isSpecial(t)) {
                    exec(t)
                } else {
                    commit(t, makeTapFor(t, st.downLocalX, st.downLocalY))
                }
            }
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val idx = e.actionIndex
                    val pid = e.getPointerId(idx)
                    val x = e.getX(idx)
                    val y = e.getY(idx)
                    val rawX = if (idx == 0) e.rawX else screenXOf(x)
                    val rawY = if (idx == 0) e.rawY else screenYOf(y)

                    dismissPop()
                    // Rollover: commit any earlier pending finger BEFORE resolving this new finger
                    // so fast two-thumb typing never swaps letter order or breaks auto-shift!
                    flushPendingRollover(pid)
                    if (touchSurface !== this) return true

                    val holder = findBestHolder(x, y) ?: return true
                    val t = if (shift != 0) holder.key.effUpper() else holder.key.lower
                    if (t.isEmpty()) return true
                    val holds = if (Keyboard.isSpecial(t)) {
                        emptyList()
                    } else if (shift != 0) {
                        holder.key.effUpperHold().filter { it.isNotEmpty() }
                    } else {
                        holder.key.hold.filter { it.isNotEmpty() }
                    }

                    val st = PointerState(
                        pointerId = pid,
                        holder = holder,
                        capturedText = t,
                        capturedHolds = holds,
                        downLocalX = x,
                        downLocalY = y,
                        downRawX = rawX,
                        downRawY = rawY,
                        lastRawX = rawX,
                        lastRawY = rawY
                    )
                    pointers[pid] = st
                    holder.visual.alpha = 0.6f
                    vibrate(holder.visual)

                    if (Keyboard.isSpecial(t)) {
                        hideKeyPreview(0L)
                        when (t) {
                            "{BS}" -> {
                                st.committed = true
                                handleBackspace()
                                val r = object : Runnable {
                                    override fun run() {
                                        handleBackspace(repeating = true)
                                        handler.postDelayed(this, 45L)
                                    }
                                }
                                st.repeatR = r
                                handler.postDelayed(r, 400L)
                            }
                            "{SWITCH}", "{KB}" -> {
                                val r = Runnable {
                                    st.longTriggered = true
                                    st.committed = true
                                    holder.visual.alpha = 1f
                                    vibrate(holder.visual, true)
                                    showKeyboardPicker(holder.visual)
                                }
                                st.longR = r
                                handler.postDelayed(r, 380L)
                            }
                            "{NEXT}" -> {
                                val r = Runnable {
                                    st.longTriggered = true
                                    st.committed = true
                                    holder.visual.alpha = 1f
                                    vibrate(holder.visual, true)
                                    movePage(10)
                                }
                                st.longR = r
                                handler.postDelayed(r, 380L)
                            }
                            "{PREV}" -> {
                                val r = Runnable {
                                    st.longTriggered = true
                                    st.committed = true
                                    holder.visual.alpha = 1f
                                    vibrate(holder.visual, true)
                                    movePage(-10)
                                }
                                st.longR = r
                                handler.postDelayed(r, 380L)
                            }
                            else -> {
                                // {SPACE}, {ENTER}, {SHIFT}, {SYM}, {ABC}, {EMOJI}, {CLIP}
                                st.committed = true
                                exec(t)
                            }
                        }
                    } else {
                        showKeyPreview(holder.visual, t, holder.effectiveTf, holder.isScriptLigatureFont)
                        if (holds.isNotEmpty()) {
                            val r = Runnable {
                                if (st.committed) return@Runnable
                                st.downRawX = st.lastRawX
                                st.downRawY = st.lastRawY
                                st.moved = false
                                st.longTriggered = true
                                hideKeyPreview(0L)
                                val p = showPop(holder.visual, holds, holder.effectiveTf)
                                st.pop = p
                                highlight(p, if (p.scrollable) hitVisibleCell(p, st.lastRawX, st.lastRawY) else 0)
                                vibrate(holder.visual, true)
                            }
                            st.longR = r
                            handler.postDelayed(r, activeTheme.longPressDelayMs.coerceIn(150, 800).toLong())
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    for (i in 0 until e.pointerCount) {
                        val pid = e.getPointerId(i)
                        val st = pointers[pid] ?: continue
                        val rawX = if (i == 0) e.rawX else screenXOf(e.getX(i))
                        val rawY = if (i == 0) e.rawY else screenYOf(e.getY(i))
                        st.lastRawX = rawX
                        st.lastRawY = rawY

                        val p = st.pop
                        if (p != null) {
                            if (!st.moved && hypot((rawX - st.downRawX).toDouble(), (rawY - st.downRawY).toDouble()) > moveSlop) {
                                st.moved = true
                            }
                            if (p.scrollable) {
                                highlight(p, hitVisibleCell(p, rawX, rawY))
                            } else if (st.moved) {
                                highlight(p, pickIndex(p, rawX, rawY))
                            }
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    val idx = e.actionIndex
                    val pid = e.getPointerId(idx)
                    val st = pointers.remove(pid) ?: return true
                    val rawX = if (idx == 0) e.rawX else screenXOf(e.getX(idx))
                    val rawY = if (idx == 0) e.rawY else screenYOf(e.getY(idx))

                    st.holder.visual.alpha = 1f
                    st.longR?.let { handler.removeCallbacks(it) }
                    st.longR = null
                    st.repeatR?.let { handler.removeCallbacks(it) }
                    st.repeatR = null

                    val p = st.pop
                    st.pop = null
                    if (p != null) {
                        hideKeyPreview(0L)
                        if (p.scrollable) {
                            val hit = hitVisibleCell(p, rawX, rawY)
                            if (hit >= 0) {
                                dismissPop()
                                commit(p.items[hit])
                            }
                        } else {
                            val pick = if (st.moved) pickIndex(p, rawX, rawY) else 0
                            dismissPop()
                            commit(p.items[pick])
                        }
                    } else if (!st.committed) {
                        st.committed = true
                        if (Keyboard.isSpecial(st.capturedText)) {
                            exec(st.capturedText)
                        } else {
                            hideKeyPreview(65L)
                            commit(st.capturedText, makeTapFor(st.capturedText, st.downLocalX, st.downLocalY))
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    cancelAllPointers()
                    dismissPop()
                    hideKeyPreview(0L)
                    return true
                }
            }
            return true
        }

        private fun screenXOf(localX: Float): Float {
            val loc = IntArray(2)
            getLocationOnScreen(loc)
            return loc[0] + localX
        }

        private fun screenYOf(localY: Float): Float {
            val loc = IntArray(2)
            getLocationOnScreen(loc)
            return loc[1] + localY
        }
    }

    private lateinit var store: Store
    private lateinit var t9: T9Engine
    private lateinit var root: LinearLayout
    private lateinit var frame: FrameLayout
    private lateinit var overlay: FrameLayout
    private lateinit var topStrip: FrameLayout
    private lateinit var bodyHost: FrameLayout
    private lateinit var cm: ClipboardManager

    private var touchSurface: TouchKeyboardSurface? = null
    private var kb: Keyboard? = null
    private var loadedT9Ver: Long = -1L
    private var activeTheme: Theme = Theme()
    private var t9Cfg: T9Config = T9Config()
    private var tf: Typeface? = null
    private var ithkuilTf: Typeface? = null

    private var shift = 0
    private var lastShift = 0L
    private var manualShiftOff = false
    private var mode = 0
    private var letterPage = 0
    private var symPage = 0
    private var panel = 0
    private var emojiCat = -1

    private val handler = Handler(Looper.getMainLooper())
    private var activePop: View? = null
    private var previewPop: View? = null
    private var hidePreviewR: Runnable? = null
    private var headroomPx: Int = 0
    private var quickPasteText: String? = null
    private var quickPasteTimeMs: Long = 0L
    private var lastSeenClipText: String? = null
    private var lastSeenClipTs: Long = 0L
    private var clipPanelScrollY: Int = 0
    private var emojiSearchMode: Boolean = false
    private var emojiSearchQuery: String = ""
    private var translateMode: Boolean = false
    private var translateQuery: String = ""
    private var translateAppliedText: String = ""
    private var translateAppliedLen: Int = 0
    private var translateBusy: Boolean = false
    private var translateError: String? = null
    private val translateExecutor = Executors.newSingleThreadExecutor()
    private val translateGen = AtomicLong(0L)
    private var translateDebounceR: Runnable? = null
    private var ithkuilQuery: String = ""
    private var ithkuilAlphabeticMode: Boolean = false
    private val listNumPrefixRe = Regex("^\\d+[.)]\\s+$")

    // Smart MRU globe cycling state
    private var mruCycleSnapshot: List<String> = emptyList()
    private var mruCyclePos: Int = 0
    private var mruCycleLastTapMs: Long = 0L
    private var mruPendingCommitId: String? = null
    private val mruCommitTask = Runnable { commitPendingMruKeyboard() }

    // T9 state
    private var currentWord = ""
    private var currentPrevWord = ""
    private var currentPrev2Word = ""
    private var currentSuggestions: List<String> = emptyList()
    private var currentAutoCorrect: String? = null
    private var currentLiteralTyped: String? = null
    private var currentReplacePrevWord: String? = null
    private var currentSnippetTrigger: String? = null
    private var currentSnippetExpansion: String? = null
    private var currentIsNextWord: Boolean = false
    private var toolbarForcedOnNextWord: Boolean = false
    private var currentWordTaps = ArrayList<TouchTap>(16)
    private var lastAutoCorrect: AutoCorrectUndo? = null
    private var spellSession: SpellCheckerSession? = null
    private var spellWordRequested: String = ""
    private var systemSpellCacheWord: String = ""
    private var systemSpellCache: List<String> = emptyList()
    private var systemSpellCacheKnown: Boolean = false
    private val predictExecutor = Executors.newSingleThreadExecutor()
    private val predictGen = AtomicLong(0L)
    @Volatile private var cachedPredKey: String = ""
    @Volatile private var cachedPredResult: T9Result? = null

    override fun onCreate() {
        super.onCreate()
        I18n.init(this)
        store = Store(this)
        store.ensureDefaultKeyboards()
        t9 = T9Engine(this, store)
        headroomPx = dp(86)
        cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.addPrimaryClipChangedListener { grabClip(triggerQuickPaste = true, forceQuickPaste = true) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            val aggressive = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE
            Store.trimMemory(aggressive)
            T9Engine.trimSharedCaches(aggressive)
            EmojiCatalog.trimSearchCache(aggressive)
            GeminiTranslator.trimCache(aggressive)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        Store.trimMemory(aggressive = true)
        T9Engine.trimSharedCaches(aggressive = true)
        EmojiCatalog.trimSearchCache(aggressive = true)
        GeminiTranslator.trimCache(aggressive = true)
    }

    private fun commitPendingMruKeyboard() {
        handler.removeCallbacks(mruCommitTask)
        val pending = mruPendingCommitId
        mruPendingCommitId = null
        mruCycleSnapshot = emptyList()
        mruCyclePos = 0
        if (pending != null) {
            store.recordKeyboardUsed(pending)
        }
    }

    override fun onDestroy() {
        commitPendingMruKeyboard()
        dismissPop()
        hideKeyPreview(0L)
        closeSpellSession()
        t9.flushLearned()
        predictGen.incrementAndGet()
        predictExecutor.shutdownNow()
        translateGen.incrementAndGet()
        translateExecutor.shutdownNow()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun openSpellSessionIfNeeded() {
        if (!t9Cfg.enabled || !t9Cfg.useSystemSpell) {
            closeSpellSession()
            return
        }
        if (spellSession != null) return
        try {
            val tsm = getSystemService(TEXT_SERVICES_MANAGER_SERVICE) as? TextServicesManager ?: return
            spellSession = tsm.newSpellCheckerSession(null, null, this, true)
        } catch (_: Exception) {
            spellSession = null
        }
    }

    private fun closeSpellSession() {
        try {
            spellSession?.close()
        } catch (_: Exception) {
        }
        spellSession = null
    }

    override fun onGetSuggestions(results: Array<out SuggestionsInfo>?) {
        if (results.isNullOrEmpty()) return
        val first = results[0] ?: return
        val attrs = first.suggestionsAttributes
        val inSysDict = (attrs and SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY) != 0
        val list = ArrayList<String>()
        val n = minOf(first.suggestionsCount, 5)
        for (i in 0 until n) {
            val s = first.getSuggestionAt(i)
            if (!s.isNullOrBlank()) list.add(s)
        }
        val reqWord = spellWordRequested
        if (reqWord.isNotEmpty() && (inSysDict || list.isNotEmpty())) {
            handler.post {
                systemSpellCacheWord = reqWord
                systemSpellCache = list
                systemSpellCacheKnown = inSysDict
                if (currentWord.equals(reqWord, ignoreCase = true) && t9Cfg.enabled) {
                    applyT9Prediction(reqWord, list, inSysDict)
                }
            }
        }
    }

    override fun onGetSentenceSuggestions(results: Array<out SentenceSuggestionsInfo>?) {
        if (results.isNullOrEmpty()) return
        val ssi = results[0] ?: return
        if (ssi.suggestionsCount <= 0) return
        val info = ssi.getSuggestionsInfoAt(0) ?: return
        onGetSuggestions(arrayOf(info))
    }

    private fun vibrate(v: View, longPress: Boolean = false) {
        if (!activeTheme.vibration) return
        val type = if (longPress) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.KEYBOARD_TAP
        v.performHapticFeedback(type)
    }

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

    private fun showKeyPreview(
        anchor: View,
        text: String,
        overrideTf: Typeface? = null,
        isScriptLigatureFont: Boolean = false
    ) {
        if (!activeTheme.keyPopup) return
        if (text.isEmpty() || Keyboard.isSpecial(text)) return
        if (!::overlay.isInitialized || !::frame.isInitialized || frame.width <= 0) return

        hideKeyPreview(0L)

        val th = activeTheme
        val keyCol = th.key or 0xFF000000.toInt()
        val lum = 0.299 * Color.red(keyCol) + 0.587 * Color.green(keyCol) + 0.114 * Color.blue(keyCol)
        val bubbleBg = if (lum <= 185.0) {
            blendColor(keyCol, Color.WHITE, 0.28f)
        } else {
            blendColor(keyCol, th.accent or 0xFF000000.toInt(), 0.14f)
        }
        val bubbleFg = if (lum <= 185.0) contrast(bubbleBg) else th.text

        val tv = TextView(this)
        tv.text = text
        tv.gravity = Gravity.CENTER
        tv.maxLines = 1
        tv.includeFontPadding = false
        tv.setTextColor(bubbleFg)
        val popScale = th.popupScale.coerceIn(50, 150) / 100f
        val cpCount = text.codePointCount(0, text.length)
        val baseSp = if (isScriptLigatureFont) 28f else if (cpCount > 2) 18f else 28f
        tv.textSize = baseSp * (th.textScale / 100f) * popScale
        val previewTf = overrideTf ?: tf
        if (previewTf != null) tv.typeface = previewTf

        val unspec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        tv.measure(unspec, unspec)

        val bubbleH = maxOf(dp(28), (dp(50) * popScale).toInt()).coerceAtMost(dp(82))
        val padX = maxOf(dp(12), (dp(20) * popScale).toInt())
        val bubbleW = maxOf(bubbleH, tv.measuredWidth + padX).coerceAtMost(maxOf(bubbleH, frame.width - dp(8)))

        val bg = GradientDrawable()
        bg.setColor(bubbleBg)
        bg.cornerRadius = bubbleH / 2f
        bg.setStroke(dp(1), withAlpha(bubbleFg, 20))
        tv.background = bg
        tv.elevation = dp(10).toFloat()
        tv.isClickable = false
        tv.isFocusable = false

        val fl = IntArray(2)
        frame.getLocationOnScreen(fl)
        val al = IntArray(2)
        anchor.getLocationOnScreen(al)

        val anchorLeft = al[0] - fl[0]
        val anchorTop = al[1] - fl[1]
        val left = (anchorLeft + anchor.width / 2 - bubbleW / 2)
            .coerceIn(dp(4), maxOf(dp(4), frame.width - bubbleW - dp(4)))
        val top = (anchorTop - bubbleH - dp(2)).coerceAtLeast(dp(2))

        val lpPop = FrameLayout.LayoutParams(bubbleW, bubbleH)
        lpPop.leftMargin = left
        lpPop.topMargin = top
        tv.scaleX = 0.86f
        tv.scaleY = 0.86f
        overlay.addView(tv, lpPop)
        previewPop = tv
        tv.animate().scaleX(1f).scaleY(1f).setDuration(45L).start()
    }

    private fun hideKeyPreview(delayMs: Long = 0L) {
        hidePreviewR?.let { handler.removeCallbacks(it) }
        hidePreviewR = null
        if (delayMs <= 0L) {
            try {
                val v = previewPop
                if (v != null && ::overlay.isInitialized) overlay.removeView(v)
            } catch (_: Exception) {
            }
            previewPop = null
        } else {
            val target = previewPop ?: return
            val r = Runnable {
                try {
                    if (::overlay.isInitialized) overlay.removeView(target)
                } catch (_: Exception) {
                }
                if (previewPop === target) previewPop = null
                hidePreviewR = null
            }
            hidePreviewR = r
            handler.postDelayed(r, delayMs)
        }
    }

    private fun grabClip(triggerQuickPaste: Boolean = false, forceQuickPaste: Boolean = false) {
        try {
            val clip = cm.primaryClip ?: return
            if (clip.itemCount <= 0) return
            val t = clip.getItemAt(0)?.coerceToText(this)?.toString()
            if (t.isNullOrBlank()) return
            val ts = if (Build.VERSION.SDK_INT >= 26) clip.description?.timestamp ?: 0L else 0L
            val isNew = forceQuickPaste || (t != lastSeenClipText) || (ts > 0L && ts != lastSeenClipTs)
            if (isNew) {
                lastSeenClipText = t
                if (ts > 0L) lastSeenClipTs = ts
                store.addClipEntry(t)
                if (triggerQuickPaste) {
                    quickPasteText = t
                    quickPasteTimeMs = SystemClock.uptimeMillis()
                    handler.post {
                        if (::topStrip.isInitialized && panel == 0) renderTopStrip()
                        if (::bodyHost.isInitialized && panel == 2) render()
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun hasActiveQuickPaste(): Boolean {
        val qp = quickPasteText ?: return false
        if (qp.isBlank()) return false
        if (SystemClock.uptimeMillis() - quickPasteTimeMs > 1_800_000L) {
            quickPasteText = null
            return false
        }
        return true
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (::root.isInitialized && root.visibility == View.VISIBLE && root.height > 0) {
            val loc = IntArray(2)
            root.getLocationInWindow(loc)
            if (loc[1] > 0) {
                outInsets.contentTopInsets = loc[1]
                outInsets.visibleTopInsets = loc[1]
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
            }
        }
    }

    override fun onCreateInputView(): View {
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(2), dp(2), dp(2), dp(6))

        topStrip = FrameLayout(this)
        bodyHost = FrameLayout(this)
        root.addView(topStrip, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(bodyHost, LinearLayout.LayoutParams(MATCH, WRAP))

        overlay = FrameLayout(this)
        frame = FrameLayout(this)
        val rootLp = FrameLayout.LayoutParams(MATCH, WRAP)
        rootLp.topMargin = headroomPx
        frame.addView(root, rootLp)
        frame.addView(overlay, FrameLayout.LayoutParams(MATCH, MATCH))

        load()
        grabClip(triggerQuickPaste = true)
        updateAutoCaps(renderIfChanged = false)
        render()
        refreshT9()
        return frame
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lastAutoCorrect = null
        manualShiftOff = false
        currentWordTaps.clear()
        toolbarForcedOnNextWord = false
        grabClip(triggerQuickPaste = true)
        val isNoteFastSwitch = info?.extras?.getBoolean("km_note_editor", false) == true
        if (::root.isInitialized && isNoteFastSwitch && touchSurface != null && panel == 0 && kb != null &&
            store.t9Version() == loadedT9Ver
        ) {
            // Instant zero-rebuild path when switching pages/cells inside NoteEditorActivity:
            // NEVER destroy TouchKeyboardSurface or cancel active fingers mid-typing!
            kb?.let { curKb ->
                store.keyboards().firstOrNull { it.id == curKb.id }?.let { freshKb ->
                    kb = freshKb
                    activeTheme = store.effectiveTheme(freshKb)
                }
            }
            updateAutoCaps(renderIfChanged = false)
            refreshShiftInPlace()
            refreshT9()
            return
        }
        dismissPop()
        hideKeyPreview(0L)
        emojiSearchMode = false
        emojiSearchQuery = ""
        ithkuilQuery = ""
        exitTranslateMode(rerender = false)
        if (::root.isInitialized) {
            panel = 0
            mode = 0
            letterPage = 0
            symPage = 0
            shift = 0
            load()
            updateAutoCaps(renderIfChanged = false)
            render()
            refreshT9()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        dismissPop()
        hideKeyPreview(0L)
        val keepBsAcrossPage = finishingInput &&
            currentInputEditorInfo?.extras?.getBoolean("km_note_editor", false) == true &&
            touchSurface?.hasActiveBackspaceRepeat() == true
        if (keepBsAcrossPage) {
            touchSurface?.cancelNonBackspacePointers()
        } else {
            touchSurface?.cancelAllPointers()
        }
        commitPendingMruKeyboard()
        t9.flushLearned()
        lastAutoCorrect = null
        super.onFinishInputView(finishingInput)
    }

    override fun onWindowHidden() {
        emojiSearchMode = false
        emojiSearchQuery = ""
        ithkuilQuery = ""
        exitTranslateMode(rerender = false)
        commitPendingMruKeyboard()
        dismissPop()
        hideKeyPreview(0L)
        touchSurface?.cancelAllPointers()
        t9.flushLearned()
        super.onWindowHidden()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (!::root.isInitialized || kb == null) return
        // Cursor moved explicitly (e.g. tapped into empty field or start of note)
        if (newSelStart == newSelEnd && (oldSelStart != newSelStart || oldSelEnd != newSelEnd)) {
            manualShiftOff = false
            if (kotlin.math.abs(newSelStart - oldSelStart) > 1) {
                currentWordTaps.clear()
            }
            updateAutoCaps(renderIfChanged = true)
            refreshT9()
        }
    }

    private fun load() {
        I18n.init(this)
        kb = store.activeKeyboard()
        loadedT9Ver = store.t9Version()
        activeTheme = kb?.let { store.effectiveTheme(it) } ?: store.globalKeyboardTheme()
        t9Cfg = store.effectiveT9Config(kb)
        tf = store.typeface(kb?.font)
        ithkuilTf = if (kb?.isIthkuilSpecial() == true) store.ithkuilTypeface() else null
        t9.setKeyboard(kb)
        t9.ensureLoaded()
        openSpellSessionIfNeeded()
    }

    // ---------- Auto-Capitalization ----------
    private fun isAutoCapEligibleField(): Boolean {
        val ei = currentInputEditorInfo ?: return true
        val it = ei.inputType
        if (it == InputType.TYPE_NULL) return true
        val cls = it and InputType.TYPE_MASK_CLASS
        if (cls != InputType.TYPE_CLASS_TEXT) return false
        val variation = it and InputType.TYPE_MASK_VARIATION
        return variation != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_URI
    }

    private fun isIthkuilPanelActive(): Boolean =
        kb?.isIthkuilSpecial() == true && panel == 0 && !translateMode && !emojiSearchMode

    private fun shouldAutoCapitalize(): Boolean {
        if (emojiSearchMode || isIthkuilPanelActive()) return false
        if (translateMode) {
            if (!activeTheme.autoCapStart && !activeTheme.autoCapSentence) return false
            if (mode != 0 || panel != 0) return false
            if (translateQuery.isEmpty()) return activeTheme.autoCapStart
            val tq = translateQuery
            if (tq.endsWith("\n")) return activeTheme.autoCapStart || activeTheme.autoCapSentence
            if (activeTheme.autoCapSentence && tq.endsWith(" ")) {
                var i = tq.length - 1
                while (i >= 0 && tq[i] == ' ') i--
                if (i >= 0 && (tq[i] == '.' || tq[i] == '!' || tq[i] == '?' || tq[i] == '…')) return true
            }
            return false
        }
        if (!activeTheme.autoCapStart && !activeTheme.autoCapSentence) return false
        if (mode != 0 || panel != 0) return false
        if (!isAutoCapEligibleField()) return false
        val ic = currentInputConnection ?: return activeTheme.autoCapStart
        val before = try { ic.getTextBeforeCursor(48, 0)?.toString() ?: "" } catch (_: Exception) { "" }
        val noCapStart = currentInputEditorInfo?.extras?.getBoolean("km_no_auto_cap_start", false) == true

        // Start of text (empty field or only whitespace/newlines before cursor)
        if (before.isEmpty() || before.all { it == ' ' || it == '\t' || it == '\n' }) {
            if (noCapStart && !before.contains('\n')) return false
            return activeTheme.autoCapStart
        }

        // Start of a new line after Enter (including indented empty lines)
        val lineBefore = before.substringAfterLast('\n')
        if (lineBefore.isEmpty() || lineBefore.all { it == ' ' || it == '\t' }) {
            return activeTheme.autoCapStart || activeTheme.autoCapSentence
        }

        // Start of a list item (bullet "• ", checklist "☐ " / "☑ ", dash "- ", or numbered "1. " / "2) ")
        val lineTrim = lineBefore.trimStart(' ', '\t')
        if (lineTrim == "• " || lineTrim == "- " || lineTrim == "— " || lineTrim == "– " ||
            lineTrim == "☐ " || lineTrim == "☑ " ||
            (lineTrim.endsWith(" ") && listNumPrefixRe.matches(lineTrim))
        ) {
            return activeTheme.autoCapStart || activeTheme.autoCapSentence
        }

        // After sentence-ending punctuation + at least one space (". ", "! ", "? ", "… ")
        if (activeTheme.autoCapSentence && (before.endsWith(" ") || before.endsWith("\t"))) {
            var i = before.length - 1
            while (i >= 0 && (before[i] == ' ' || before[i] == '\t')) i--
            // Allow closing quotes/brackets between punctuation and space, e.g. «Привет.»
            while (i >= 0 && (before[i] == '"' || before[i] == '»' || before[i] == ')' || before[i] == '\'')) i--
            if (i >= 0 && (before[i] == '.' || before[i] == '!' || before[i] == '?' || before[i] == '…')) {
                return true
            }
        }
        return false
    }

    private fun updateAutoCaps(renderIfChanged: Boolean) {
        if (shift == 2) return // Never override Caps Lock
        val want = if (manualShiftOff) 0 else if (shouldAutoCapitalize()) 1 else 0
        if (want != shift) {
            shift = want
            if (renderIfChanged) refreshShiftInPlace()
        }
    }

    private fun refreshShiftInPlace() {
        val k = kb ?: return
        val surf = touchSurface
        if (surf != null && panel == 0) {
            surf.refreshShiftLabels(k, shift, activeTheme)
        }
    }

    // ---------- T9 Prediction & Suggestion Bar ----------
    private fun activeTapsFor(word: String): List<TouchTap>? {
        if (currentWordTaps.size != word.length) return null
        val low = word.lowercase()
        for (i in low.indices) {
            if (currentWordTaps[i].ch != low[i]) return null
        }
        return currentWordTaps
    }

    private fun findActiveSnippet(before: String): Pair<String, String>? {
        val rawTok = t9.extractTrailingToken(before)
        if (rawTok.isNotEmpty()) {
            store.lookupSnippet(rawTok)?.let { return rawTok to it }
        }
        val word = t9.extractTrailingWord(before)
        if (word.isNotEmpty() && word != rawTok) {
            store.lookupSnippet(word)?.let { return word to it }
        }
        return null
    }

    private fun refreshT9() {
        if (!::topStrip.isInitialized) return
        if (panel != 0 || kb == null || translateMode || isIthkuilPanelActive()) {
            currentWord = ""
            currentPrevWord = ""
            currentPrev2Word = ""
            currentSuggestions = emptyList()
            currentAutoCorrect = null
            currentLiteralTyped = null
            currentReplacePrevWord = null
            currentSnippetTrigger = null
            currentSnippetExpansion = null
            currentIsNextWord = false
            renderTopStrip()
            return
        }

        val ic = currentInputConnection
        val before = try { ic?.getTextBeforeCursor(128, 0)?.toString() ?: "" } catch (_: Exception) { "" }
        val after = try { ic?.getTextAfterCursor(1, 0)?.toString() ?: "" } catch (_: Exception) { "" }
        val midToken = after.isNotEmpty() && !Character.isWhitespace(after.codePointAt(0))

        // 1. Instant 0ms Snippet detection (works in BOTH abc and ?123, with letters/symbols/digits, even if T9 is off!)
        val snipMatch = if (!midToken) findActiveSnippet(before) else null
        if (snipMatch != null) {
            predictGen.incrementAndGet()
            cachedPredKey = ""
            cachedPredResult = null
            currentSnippetTrigger = snipMatch.first
            currentSnippetExpansion = snipMatch.second
            currentWord = snipMatch.first
            currentPrevWord = ""
            currentPrev2Word = ""
            currentSuggestions = listOf(snipMatch.second)
            currentAutoCorrect = snipMatch.second
            currentLiteralTyped = snipMatch.first
            currentReplacePrevWord = null
            currentIsNextWord = false
            toolbarForcedOnNextWord = false
            renderTopStrip()
            return
        }
        currentSnippetTrigger = null
        currentSnippetExpansion = null

        if (!t9Cfg.enabled || mode != 0) {
            currentWord = ""
            currentPrevWord = ""
            currentPrev2Word = ""
            currentSuggestions = emptyList()
            currentAutoCorrect = null
            currentLiteralTyped = null
            currentReplacePrevWord = null
            currentIsNextWord = false
            renderTopStrip()
            return
        }

        val midWord = after.isNotEmpty() && t9.isWordChar(after.codePointAt(0))
        val word = if (midWord) "" else t9.extractTrailingWord(before)
        val (prev2, prev) = if (midWord) ("" to "") else t9.extractPreviousTwoWords(before)

        currentWord = word
        currentPrevWord = prev
        currentPrev2Word = prev2

        if (word.isEmpty()) {
            predictGen.incrementAndGet()
            cachedPredKey = ""
            cachedPredResult = null
            currentWordTaps.clear()
            currentAutoCorrect = null
            currentLiteralTyped = null
            currentReplacePrevWord = null
            if (t9Cfg.nextWordPredict && !toolbarForcedOnNextWord && prev.isNotEmpty() &&
                (before.endsWith(" ") || before.endsWith("\t"))
            ) {
                val nextWords = t9.predictNextWords(prev, capitalizeFirst = shift != 0, prev2Word = prev2)
                if (nextWords.isNotEmpty()) {
                    currentSuggestions = nextWords
                    currentIsNextWord = true
                    renderTopStrip()
                    return
                }
            }
            currentSuggestions = emptyList()
            currentIsNextWord = false
            renderTopStrip()
            return
        }

        toolbarForcedOnNextWord = false
        currentIsNextWord = false
        val cacheMatch = word.equals(systemSpellCacheWord, ignoreCase = true)
        val cachedSys = if (cacheMatch) systemSpellCache else emptyList()
        val cachedKnown = cacheMatch && systemSpellCacheKnown
        applyT9Prediction(word, cachedSys, cachedKnown)

        if (t9Cfg.useSystemSpell && word.length >= 2 && !word.equals(spellWordRequested, ignoreCase = true)) {
            spellWordRequested = word
            try {
                spellSession?.getSentenceSuggestions(arrayOf(TextInfo(word)), 4)
            } catch (_: Exception) {
                try {
                    @Suppress("DEPRECATION")
                    spellSession?.getSuggestions(TextInfo(word), 4)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun applyT9Prediction(word: String, sysExtras: List<String>, sysKnown: Boolean = false) {
        val gen = predictGen.incrementAndGet()
        val prevSnap = currentPrevWord
        val prev2Snap = currentPrev2Word
        val tapsSnap = activeTapsFor(word)?.toList()
        val cfgSnap = t9Cfg.copy()
        val extrasSnap = if (sysExtras.isEmpty()) emptyList() else sysExtras.toList()
        val predKey = "$word\u0000$prevSnap\u0000$prev2Snap"

        if (predictExecutor.isShutdown) return
        try {
            predictExecutor.execute {
                if (predictGen.get() != gen) return@execute
                val res = try {
                    t9.predict(
                        rawWord = word,
                        prevWord = prevSnap,
                        taps = tapsSnap,
                        systemExtras = extrasSnap,
                        systemKnown = sysKnown,
                        prev2Word = prev2Snap,
                        cfg = cfgSnap
                    )
                } catch (_: Throwable) {
                    T9Result(emptyList())
                }
                if (predictGen.get() != gen) return@execute
                cachedPredKey = predKey
                cachedPredResult = res
                handler.post {
                    if (predictGen.get() != gen) return@post
                    currentSuggestions = res.suggestions
                    currentAutoCorrect = if (t9Cfg.autoCorrect) res.autoCorrect else null
                    currentLiteralTyped = res.literalTyped
                    currentReplacePrevWord = res.replacePrevWord
                    currentIsNextWord = false
                    renderTopStrip()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun applySuggestion(suggestion: String, appendSpace: Boolean = true, isLiteralKeep: Boolean = false) {
        commitPendingMruKeyboard()
        quickPasteText = null
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(128, 0)?.toString() ?: ""
        val snipTrig = currentSnippetTrigger
        val snipExp = currentSnippetExpansion
        val isSnippetApply = snipTrig != null && snipExp != null &&
            before.endsWith(snipTrig, ignoreCase = true) &&
            (suggestion == snipExp || isLiteralKeep)

        val word = t9.extractTrailingWord(before)
        val (prev2, prev) = t9.extractPreviousTwoWords(before)
        val tapsSnap = activeTapsFor(word)?.toList()
        val isPairReplace = !isSnippetApply && !isLiteralKeep &&
            currentReplacePrevWord != null &&
            suggestion.equals(currentReplacePrevWord, ignoreCase = true) &&
            prev.isNotEmpty()

        val toCommit = if (appendSpace) "$suggestion " else suggestion
        if (isSnippetApply) {
            ic.deleteSurroundingText(snipTrig!!.length, 0)
            ic.commitText(toCommit, 1)
            lastAutoCorrect = if (!isLiteralKeep && t9Cfg.undoAutoCorrectOnBackspace) AutoCorrectUndo(snipTrig, toCommit, prev) else null
        } else if (isPairReplace) {
            var delLen = word.length
            var idx = before.length - word.length
            while (idx > 0 && !t9.isWordChar(before.codePointBefore(idx))) {
                val step = Character.charCount(before.codePointBefore(idx))
                idx -= step
                delLen += step
            }
            delLen += prev.length
            val origSpan = before.takeLast(delLen.coerceAtMost(before.length))
            if (delLen > 0) ic.deleteSurroundingText(delLen, 0)
            ic.commitText(toCommit, 1)
            lastAutoCorrect = if (t9Cfg.undoAutoCorrectOnBackspace) AutoCorrectUndo(origSpan, toCommit, prev2) else null
        } else {
            if (word.isNotEmpty()) {
                ic.deleteSurroundingText(word.length, 0)
            }
            ic.commitText(toCommit, 1)
            lastAutoCorrect = null
        }

        currentSnippetTrigger = null
        currentSnippetExpansion = null
        manualShiftOff = false
        currentWordTaps.clear()
        toolbarForcedOnNextWord = false
        if (isSnippetApply) {
            // Snippets never pollute learned words or rejection list
        } else if (isLiteralKeep) {
            t9.markRejected(suggestion, prev)
            if (t9Cfg.learn) {
                t9.learnWord(
                    rawWord = suggestion,
                    prevWord = prev,
                    weight = 2,
                    explicit = true,
                    prev2Word = prev2,
                    taps = tapsSnap,
                    calibrateTouch = t9Cfg.touchCalibration
                )
            }
        } else if (t9Cfg.learn) {
            if (suggestion.contains(' ')) {
                val parts = suggestion.split(' ').filter { it.isNotEmpty() }
                if (parts.size == 2) {
                    val basePrev = if (isPairReplace) prev2 else prev
                    t9.learnWord(parts[0], basePrev, 1, explicit = true)
                    t9.learnWord(parts[1], parts[0], 2, explicit = true, prev2Word = basePrev)
                }
            } else {
                t9.learnWord(
                    rawWord = suggestion,
                    prevWord = if (isPairReplace) prev2 else prev,
                    weight = 2,
                    explicit = true,
                    prev2Word = if (isPairReplace) "" else prev2,
                    taps = if (isPairReplace) null else tapsSnap,
                    calibrateTouch = t9Cfg.touchCalibration
                )
            }
        }
        if (shift == 1) {
            shift = 0
            refreshShiftInPlace()
        }
        updateAutoCaps(renderIfChanged = true)
        refreshT9()
    }

    // ---------- Rendering ----------
    private fun render() {
        dismissPop()
        hideKeyPreview(0L)
        touchSurface?.cancelAllPointers()
        touchSurface = null
        bodyHost.removeAllViews()

        val k = kb
        if (k == null) {
            topStrip.removeAllViews()
            topStrip.visibility = View.GONE
            root.setBackgroundColor(C.BG)
            val t = label(tr("Создайте клавиатуру в приложении Key Maker"), 16f, C.TEXT)
            t.gravity = Gravity.CENTER
            t.setPadding(dp(16), dp(28), dp(16), dp(28))
            bodyHost.addView(t, lp())
            return
        }

        val th = activeTheme
        root.background = keyboardBackground(k, store.bgBitmap(th.bgImage), th)
        renderTopStrip()

        when (panel) {
            1 -> bodyHost.addView(emojiPanel(k, th))
            2 -> bodyHost.addView(clipPanel(k, th))
            else -> {
                val p = if (mode == 1 && k.symbols.isNotEmpty()) {
                    k.symbols[symPage.coerceIn(0, k.symbols.size - 1)]
                } else {
                    k.letterPages[letterPage.coerceIn(0, maxOf(0, k.letterPages.size - 1))]
                }
                val curSymIdx = symPage.coerceIn(0, maxOf(0, k.symbols.size - 1))
                val keyTfRes = ithkuilKeyTypefaceResolver(k, mode == 1, curSymIdx, p, tf, ithkuilTf)
                val (pageView, holders) = buildPageHolders(p, k, tf, shift, false, th, keyTfRes)
                val surf = TouchKeyboardSurface(this)
                surf.setContent(pageView, holders)
                touchSurface = surf
                bodyHost.addView(surf, FrameLayout.LayoutParams(MATCH, WRAP))
            }
        }
    }

    private fun renderTopStrip() {
        if (!::topStrip.isInitialized) return
        topStrip.removeAllViews()
        val k = kb ?: run {
            topStrip.visibility = View.GONE
            return
        }
        if (panel == 1) {
            topStrip.visibility = View.GONE
            return
        }
        val th = activeTheme
        if (translateMode && panel == 0) {
            topStrip.visibility = View.VISIBLE
            topStrip.addView(translateBar(k, th), FrameLayout.LayoutParams(MATCH, WRAP))
            return
        }
        if (emojiSearchMode && panel == 0) {
            topStrip.visibility = View.VISIBLE
            topStrip.addView(emojiSearchBar(k, th), FrameLayout.LayoutParams(MATCH, WRAP))
            return
        }
        if (isIthkuilPanelActive()) {
            topStrip.visibility = View.VISIBLE
            topStrip.addView(ithkuilBar(k, th), FrameLayout.LayoutParams(MATCH, WRAP))
            return
        }
        val hasSnippet = panel == 0 && currentSnippetExpansion != null
        val showQuickPaste = !hasSnippet && panel == 0 && hasActiveQuickPaste()
        val showSuggestions = hasSnippet || (!showQuickPaste && t9Cfg.enabled && panel == 0 && mode == 0 &&
            (currentSuggestions.isNotEmpty() || currentLiteralTyped != null))
        val hasMultiPages = panel == 0 && ((mode == 0 && k.letterPages.size > 1) || (mode == 1 && k.symbols.size > 1))

        if (!th.toolbar && !showQuickPaste && !showSuggestions && !hasMultiPages) {
            topStrip.visibility = View.GONE
            return
        }
        topStrip.visibility = View.VISIBLE
        if (showSuggestions) {
            topStrip.addView(suggestionBar(k, th), FrameLayout.LayoutParams(MATCH, dp(40)))
        } else {
            topStrip.addView(toolbar(k, th, showQuickPaste), FrameLayout.LayoutParams(MATCH, dp(40)))
        }
    }

    private fun suggestionBar(k: Keyboard, th: Theme): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(4), dp(3), dp(4), dp(3))
        if (th.bgImage != null) {
            row.setBackgroundColor(0x33000000)
        }

        val fg = if (th.bgImage != null) 0xFFFFFFFF.toInt() else contrast(th.bg)

        if (currentIsNextWord && th.toolbar) {
            val tbBtn = TextView(this)
            tbBtn.text = "≡"
            tbBtn.textSize = 18f
            tbBtn.gravity = Gravity.CENTER
            tbBtn.setTextColor(fg)
            tbBtn.alpha = 0.72f
            tbBtn.setOnClickListener {
                vibrate(tbBtn)
                toolbarForcedOnNextWord = true
                currentSuggestions = emptyList()
                currentIsNextWord = false
                renderTopStrip()
            }
            row.addView(tbBtn, LinearLayout.LayoutParams(dp(34), MATCH))
            val div = View(this)
            div.setBackgroundColor(withAlpha(fg, 22))
            val dlp = LinearLayout.LayoutParams(dp(1), dp(18))
            dlp.setMargins(dp(1), 0, dp(2), 0)
            row.addView(div, dlp)
        }

        val slots = ArrayList<Triple<String, String, Int>>()
        val lit = currentLiteralTyped
        val autoTarget = currentAutoCorrect

        fun dispLabel(w: String): String =
            if (currentSnippetExpansion != null && w == currentSnippetExpansion) "⚡ $w" else w

        if (lit != null) {
            slots.add(Triple("«$lit»", lit, 1))
            if (currentSuggestions.isNotEmpty()) {
                val primary = currentSuggestions[0]
                val isAuto = autoTarget != null && primary.equals(autoTarget, ignoreCase = true)
                slots.add(Triple(dispLabel(primary), primary, if (isAuto) 2 else 0))
            }
            if (currentSuggestions.size >= 2) {
                val second = currentSuggestions[1]
                slots.add(Triple(dispLabel(second), second, 0))
            }
        } else {
            val ordered = ArrayList<String>()
            if (currentSuggestions.size >= 2) {
                ordered.add(currentSuggestions[1])
                ordered.add(currentSuggestions[0])
                if (currentSuggestions.size >= 3) ordered.add(currentSuggestions[2])
            } else {
                ordered.addAll(currentSuggestions)
            }
            for (w in ordered) {
                val isAuto = autoTarget != null && w.equals(autoTarget, ignoreCase = true)
                slots.add(Triple(dispLabel(w), w, if (isAuto) 2 else 0))
            }
        }

        slots.forEachIndexed { idx, (displayTxt, word, flags) ->
            if (idx > 0) {
                val div = View(this)
                div.setBackgroundColor(withAlpha(fg, 22))
                val dlp = LinearLayout.LayoutParams(dp(1), dp(18))
                dlp.setMargins(dp(2), 0, dp(2), 0)
                row.addView(div, dlp)
            }
            val isLiteral = flags == 1
            val isAuto = flags == 2
            val tv = TextView(this)
            tv.text = displayTxt
            tv.gravity = Gravity.CENTER
            tv.maxLines = 1
            tv.ellipsize = TextUtils.TruncateAt.END
            tv.textSize = if (isLiteral) 14.5f else 15.5f
            tv.setPadding(dp(6), dp(4), dp(6), dp(4))
            tv.setTextColor(fg)
            tv.alpha = when {
                isAuto -> 1f
                isLiteral -> 0.78f
                else -> 0.86f
            }
            tv.background = null
            tv.setTypeface(tf ?: Typeface.DEFAULT, if (isAuto) Typeface.BOLD else Typeface.NORMAL)
            tv.setOnClickListener {
                vibrate(tv)
                applySuggestion(word, appendSpace = true, isLiteralKeep = isLiteral)
            }
            if (!isLiteral) {
                tv.setOnLongClickListener {
                    vibrate(tv, true)
                    t9.unlearnWord(word)
                    Toast.makeText(this, tr("Удалено из выученных: {0}", word), Toast.LENGTH_SHORT).show()
                    refreshT9()
                    true
                }
            }
            row.addView(tv, LinearLayout.LayoutParams(0, MATCH, 1f))
        }
        if (mode == 0 && k.letterPages.size > 1) {
            fun navBtn(sym: String, delta: Int): TextView {
                val b = TextView(this)
                b.text = sym
                b.textSize = 16f
                b.gravity = Gravity.CENTER
                b.setTextColor(fg)
                b.alpha = 0.85f
                b.setOnClickListener {
                    vibrate(b)
                    movePage(delta)
                }
                return b
            }
            val div = View(this)
            div.setBackgroundColor(withAlpha(fg, 22))
            val dlp = LinearLayout.LayoutParams(dp(1), dp(18))
            dlp.setMargins(dp(2), 0, dp(2), 0)
            row.addView(div, dlp)
            row.addView(navBtn("◀", -1), LinearLayout.LayoutParams(dp(30), MATCH))
            row.addView(navBtn("▶", 1), LinearLayout.LayoutParams(dp(30), MATCH))
        }
        return row
    }

    private fun toolbar(k: Keyboard, th: Theme, showQuickPaste: Boolean = false): View {
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        val fg = if (th.bgImage != null) 0xFFFFFFFF.toInt() else contrast(th.bg)
        fun ic(s: String, act: () -> Unit): TextView {
            val t = TextView(this)
            t.text = s
            t.textSize = if (showQuickPaste) 18f else 20f
            t.gravity = Gravity.CENTER
            t.setTextColor(fg)
            t.setOnClickListener {
                vibrate(t)
                act()
            }
            return t
        }
        val iconW = if (showQuickPaste) dp(34) else dp(44)
        if (th.toolbar) {
            row.addView(ic("⚙") {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }, lp(iconW, dp(40)))
            row.addView(ic("📋") { panel = if (panel == 2) 0 else 2; render() }, lp(iconW, dp(40)))
            row.addView(ic("☺") { panel = if (panel == 1) 0 else 1; render() }, lp(iconW, dp(40)))
            val trIcon = TextView(this)
            trIcon.text = "文A"
            trIcon.textSize = if (showQuickPaste) 14f else 15.5f
            trIcon.setTypeface(null, Typeface.BOLD)
            trIcon.gravity = Gravity.CENTER
            trIcon.setTextColor(fg)
            trIcon.setOnClickListener {
                vibrate(trIcon)
                enterTranslateMode()
            }
            row.addView(trIcon, lp(iconW, dp(40)))
        }

        val qp = if (showQuickPaste) quickPasteText else null
        if (!qp.isNullOrBlank()) {
            val chip = LinearLayout(this)
            chip.orientation = LinearLayout.HORIZONTAL
            chip.gravity = Gravity.CENTER_VERTICAL
            chip.setPadding(dp(8), dp(3), dp(4), dp(3))
            val chipBg = blendColor(th.bg, th.accent, 0.22f)
            val chipStroke = withAlpha(th.accent, 65)
            chip.background = roundedStroke(chipBg, chipStroke, 14, 1)

            val preview = qp.replace('\n', ' ').replace('\r', ' ').trim()
            val pasteTv = TextView(this)
            pasteTv.text = "📋 $preview"
            pasteTv.textSize = 13f
            pasteTv.maxLines = 1
            pasteTv.ellipsize = TextUtils.TruncateAt.END
            pasteTv.setTextColor(fg)
            pasteTv.setTypeface(null, Typeface.BOLD)
            pasteTv.setPadding(0, dp(2), dp(4), dp(2))
            pasteTv.setOnClickListener {
                vibrate(pasteTv)
                currentInputConnection?.commitText(qp, 1)
                quickPasteText = null
                manualShiftOff = false
                if (shift == 1) {
                    shift = 0
                    refreshShiftInPlace()
                }
                updateAutoCaps(renderIfChanged = true)
                refreshT9()
            }
            chip.addView(pasteTv, LinearLayout.LayoutParams(0, WRAP, 1f))

            val closeBtn = TextView(this)
            closeBtn.text = "✕"
            closeBtn.textSize = 12f
            closeBtn.gravity = Gravity.CENTER
            closeBtn.setTextColor(fg)
            closeBtn.alpha = 0.65f
            closeBtn.setPadding(dp(5), dp(2), dp(5), dp(2))
            closeBtn.setOnClickListener {
                vibrate(closeBtn)
                quickPasteText = null
                renderTopStrip()
            }
            chip.addView(closeBtn, LinearLayout.LayoutParams(WRAP, MATCH))

            val clp = LinearLayout.LayoutParams(0, dp(32), 1f)
            clp.leftMargin = dp(4)
            clp.rightMargin = dp(4)
            row.addView(chip, clp)
        }

        val pageCount = if (mode == 1) k.symbols.size else k.letterPages.size
        val pageIdx = if (mode == 1) symPage else letterPage
        if (panel == 0 && pageCount > 1) {
            if (qp.isNullOrBlank()) {
                val spacer = View(this)
                row.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
            }
            row.addView(ic("◀") { movePage(-1) }, lp(if (showQuickPaste) dp(28) else dp(38), dp(40)))
            val pageNum = TextView(this)
            pageNum.text = "" + (pageIdx.coerceIn(0, pageCount - 1) + 1) + "/" + pageCount
            pageNum.textSize = if (showQuickPaste) 11.5f else 13f
            pageNum.gravity = Gravity.CENTER
            pageNum.setTextColor(fg)
            pageNum.alpha = 0.8f
            row.addView(pageNum, lp(WRAP, dp(40)))
            row.addView(ic("▶") { movePage(1) }, lp(if (showQuickPaste) dp(28) else dp(38), dp(40)))
        }
        return row
    }

    // ---------- Special Ithkuil Script Panel ----------
    private fun commitIthkuilScriptText() {
        val raw = ithkuilQuery
        if (raw.isBlank()) return
        val converted = IthkuilScriptRenderer.convertToScript(raw, ithkuilAlphabeticMode)
        if (converted.isEmpty()) return
        val toCommit = if (raw.endsWith(" ") && !converted.endsWith(" ")) "$converted " else converted
        currentInputConnection?.commitText(toCommit, 1)
        ithkuilQuery = ""
        renderTopStrip()
    }

    private fun commitIthkuilLatinText() {
        val raw = ithkuilQuery
        if (raw.isBlank()) {
            Toast.makeText(this, tr("Сначала введите текст"), Toast.LENGTH_SHORT).show()
            return
        }
        currentInputConnection?.commitText(raw, 1)
        ithkuilQuery = ""
        renderTopStrip()
    }

    private fun sendIthkuilAsImage() {
        val raw = ithkuilQuery.trim()
        if (raw.isEmpty()) {
            Toast.makeText(this, tr("Сначала введите текст"), Toast.LENGTH_SHORT).show()
            return
        }
        val scriptText = IthkuilScriptRenderer.convertToScript(raw, ithkuilAlphabeticMode)
        val file = IthkuilScriptRenderer.renderToPngFile(this, scriptText, ithkuilTf)
        if (file == null) {
            Toast.makeText(this, tr("Не удалось создать изображение"), Toast.LENGTH_SHORT).show()
            return
        }
        val uri = ExportProvider.uriFor(file.name)
        val committed = IthkuilScriptRenderer.tryCommitPng(this, currentInputConnection, currentInputEditorInfo, uri)
        if (committed) {
            ithkuilQuery = ""
            renderTopStrip()
            return
        }
        val shared = IthkuilScriptRenderer.sharePngFallback(this, file.name, uri)
        if (shared) {
            ithkuilQuery = ""
            renderTopStrip()
        } else {
            Toast.makeText(this, tr("Это поле не поддерживает вставку изображений"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun ithkuilBar(k: Keyboard, th: Theme): View {
        val outer = LinearLayout(this)
        outer.orientation = LinearLayout.HORIZONTAL
        outer.gravity = Gravity.CENTER_VERTICAL
        outer.setPadding(dp(6), dp(4), dp(6), dp(4))
        if (th.bgImage != null) outer.setBackgroundColor(0x44000000)

        val fg = if (th.bgImage != null) 0xFFFFFFFF.toInt() else contrast(th.bg)
        val hasText = ithkuilQuery.isNotBlank()
        val scriptText = if (hasText) IthkuilScriptRenderer.convertToScript(ithkuilQuery, ithkuilAlphabeticMode) else ""

        // Left column: Row 1 = Ithkuil rendered script preview; Row 2 = Latin input text field
        val leftCol = LinearLayout(this)
        leftCol.orientation = LinearLayout.VERTICAL

        // Row 1: Ithkuil script preview above the text field
        val previewBox = FrameLayout(this)
        val prevBg = blendColor(th.bg, fg, 0.08f)
        previewBox.background = roundedStroke(prevBg, withAlpha(th.accent, if (hasText) 55 else 24), 12, 1)
        previewBox.setPadding(dp(10), dp(2), dp(10), dp(2))

        if (!hasText) {
            val phTv = TextView(this)
            phTv.text = tr("Здесь появится надпись на Ифкуиле…")
            phTv.textSize = 12.5f
            phTv.setTextColor(withAlpha(fg, 52))
            phTv.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            phTv.maxLines = 1
            phTv.ellipsize = TextUtils.TruncateAt.END
            previewBox.addView(phTv, FrameLayout.LayoutParams(MATCH, MATCH))
        } else {
            val hs = HorizontalScrollView(this)
            hs.isHorizontalScrollBarEnabled = false
            hs.isFillViewport = true
            val scriptTv = TextView(this)
            scriptTv.text = scriptText.replace('\n', ' ')
            scriptTv.textSize = 24f
            scriptTv.setTextColor(fg)
            scriptTv.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            scriptTv.maxLines = 1
            scriptTv.includeFontPadding = true
            if (ithkuilTf != null) scriptTv.typeface = ithkuilTf
            scriptTv.setOnClickListener {
                vibrate(scriptTv)
                commitIthkuilScriptText()
            }
            hs.addView(scriptTv, FrameLayout.LayoutParams(WRAP, MATCH))
            hs.post { hs.fullScroll(View.FOCUS_RIGHT) }
            previewBox.addView(hs, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        leftCol.addView(previewBox, LinearLayout.LayoutParams(MATCH, dp(42)))

        // Row 2: Text input field (like translator) + compact Morph/Alpha toggle
        val pill = LinearLayout(this)
        pill.orientation = LinearLayout.HORIZONTAL
        pill.gravity = Gravity.CENTER_VERTICAL
        pill.setPadding(dp(4), dp(2), dp(4), dp(2))
        val pillBg = blendColor(th.bg, fg, 0.13f)
        pill.background = roundedStroke(pillBg, withAlpha(th.accent, 65), 12, 1)

        val modeChip = TextView(this)
        modeChip.text = if (ithkuilAlphabeticMode) tr("Алф") else tr("Скрипт")
        modeChip.textSize = 10.5f
        modeChip.setTypeface(null, Typeface.BOLD)
        modeChip.gravity = Gravity.CENTER
        modeChip.setPadding(dp(7), dp(2), dp(7), dp(2))
        if (ithkuilAlphabeticMode) {
            modeChip.setTextColor(contrast(th.accent))
            modeChip.background = rounded(th.accent, 8)
        } else {
            modeChip.setTextColor(fg)
            modeChip.background = roundedStroke(blendColor(th.bg, fg, 0.16f), withAlpha(fg, 28), 8, 1)
        }
        modeChip.setOnClickListener {
            vibrate(modeChip)
            ithkuilAlphabeticMode = !ithkuilAlphabeticMode
            renderTopStrip()
        }
        pill.addView(modeChip, LinearLayout.LayoutParams(WRAP, dp(24)).apply { rightMargin = dp(6) })

        val qTv = TextView(this)
        if (ithkuilQuery.isEmpty()) {
            qTv.text = if (ithkuilAlphabeticMode) tr("Алфавитный ввод (имена)…") else tr("Введите текст на латинице…")
            qTv.setTextColor(withAlpha(fg, 56))
        } else {
            qTv.text = ithkuilQuery.replace('\n', '↵') + "|"
            qTv.setTextColor(fg)
            qTv.setTypeface(null, Typeface.BOLD)
        }
        qTv.textSize = 14f
        qTv.maxLines = 1
        qTv.ellipsize = TextUtils.TruncateAt.START
        pill.addView(qTv, LinearLayout.LayoutParams(0, WRAP, 1f))

        if (ithkuilQuery.isNotEmpty()) {
            val clr = TextView(this)
            clr.text = "✕"
            clr.textSize = 13.5f
            clr.gravity = Gravity.CENTER
            clr.setTextColor(fg)
            clr.alpha = 0.70f
            clr.setPadding(dp(6), dp(2), dp(6), dp(2))
            clr.setOnClickListener {
                vibrate(clr)
                ithkuilQuery = ""
                renderTopStrip()
            }
            pill.addView(clr, LinearLayout.LayoutParams(WRAP, MATCH))
        }
        leftCol.addView(pill, LinearLayout.LayoutParams(MATCH, dp(34)).apply { topMargin = dp(4) })

        outer.addView(leftCol, LinearLayout.LayoutParams(0, WRAP, 1f))

        // Right column: Top = Send as HD PNG image (🖼); Bottom = Send as typed Latin text (Abc)
        val rightCol = LinearLayout(this)
        rightCol.orientation = LinearLayout.VERTICAL

        val imgBtn = TextView(this)
        imgBtn.text = "🖼"
        imgBtn.textSize = 19f
        imgBtn.gravity = Gravity.CENTER
        if (hasText) {
            imgBtn.setTextColor(contrast(th.accent))
            imgBtn.background = rounded(th.accent, 12)
            imgBtn.alpha = 1f
        } else {
            imgBtn.setTextColor(fg)
            imgBtn.background = roundedStroke(blendColor(th.bg, fg, 0.12f), withAlpha(fg, 25), 12, 1)
            imgBtn.alpha = 0.55f
        }
        imgBtn.setOnClickListener {
            vibrate(imgBtn)
            sendIthkuilAsImage()
        }
        rightCol.addView(imgBtn, LinearLayout.LayoutParams(dp(50), dp(42)))

        val latinBtn = TextView(this)
        latinBtn.text = "Abc"
        latinBtn.textSize = 12.5f
        latinBtn.setTypeface(null, Typeface.BOLD)
        latinBtn.gravity = Gravity.CENTER
        if (hasText) {
            latinBtn.setTextColor(fg)
            latinBtn.background = roundedStroke(blendColor(th.bg, th.accent, 0.24f), withAlpha(th.accent, 75), 12, 1)
            latinBtn.alpha = 1f
        } else {
            latinBtn.setTextColor(fg)
            latinBtn.background = roundedStroke(blendColor(th.bg, fg, 0.12f), withAlpha(fg, 25), 12, 1)
            latinBtn.alpha = 0.55f
        }
        latinBtn.setOnClickListener {
            vibrate(latinBtn)
            commitIthkuilLatinText()
        }
        rightCol.addView(latinBtn, LinearLayout.LayoutParams(dp(50), dp(34)).apply { topMargin = dp(4) })

        outer.addView(rightCol, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(6) })
        return outer
    }

    // ---------- Inline Gemini Neural Translator ----------
    private fun enterTranslateMode() {
        dismissPop()
        emojiSearchMode = false
        emojiSearchQuery = ""
        translateMode = true
        translateQuery = ""
        translateAppliedText = ""
        translateAppliedLen = 0
        translateBusy = false
        translateError = null
        panel = 0
        updateAutoCaps(renderIfChanged = false)
        render()
    }

    private fun exitTranslateMode(rerender: Boolean = true) {
        translateDebounceR?.let { handler.removeCallbacks(it) }
        translateDebounceR = null
        translateGen.incrementAndGet()
        translateMode = false
        translateQuery = ""
        translateAppliedText = ""
        translateAppliedLen = 0
        translateBusy = false
        translateError = null
        if (rerender && ::root.isInitialized) {
            updateAutoCaps(renderIfChanged = false)
            render()
            refreshT9()
        }
    }

    private fun openTranslatorSettingsActivity() {
        dismissPop()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("openTranslatorSettings", true)
        }
        startActivity(intent)
    }

    private fun replaceLiveTranslationAtCursor(newText: String) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        try {
            if (translateAppliedLen > 0) {
                val before = try { ic.getTextBeforeCursor(translateAppliedLen, 0)?.toString() ?: "" } catch (_: Exception) { "" }
                if (before == translateAppliedText) {
                    ic.deleteSurroundingText(translateAppliedLen, 0)
                }
            }
            if (newText.isNotEmpty()) {
                ic.commitText(newText, 1)
            }
            translateAppliedText = newText
            translateAppliedLen = newText.length
        } finally {
            ic.endBatchEdit()
        }
    }

    private fun clearLiveTranslation() {
        translateDebounceR?.let { handler.removeCallbacks(it) }
        translateDebounceR = null
        translateGen.incrementAndGet()
        replaceLiveTranslationAtCursor("")
        translateQuery = ""
        translateBusy = false
        translateError = null
        updateAutoCaps(renderIfChanged = true)
        renderTopStrip()
    }

    private fun scheduleLiveTranslation(delayMs: Long = 460L, commitAfter: Boolean = false) {
        translateDebounceR?.let { handler.removeCallbacks(it) }
        translateDebounceR = null
        val q = translateQuery.trim()
        if (q.isEmpty()) {
            translateGen.incrementAndGet()
            translateBusy = false
            translateError = null
            if (translateAppliedLen > 0) replaceLiveTranslationAtCursor("")
            renderTopStrip()
            return
        }
        val key = store.geminiApiKey()
        if (key.isEmpty()) {
            translateBusy = false
            translateError = tr("Укажите API-ключ Gemini")
            renderTopStrip()
            return
        }
        val gen = translateGen.incrementAndGet()
        val srcCode = store.translateSourceLang()
        val tgtCode = store.translateTargetLang()
        val mdl = store.geminiModel()

        val task = Runnable {
            translateDebounceR = null
            if (!translateMode || translateGen.get() != gen) return@Runnable
            translateBusy = true
            translateError = null
            renderTopStrip()
            if (translateExecutor.isShutdown) return@Runnable
            try {
                translateExecutor.execute {
                    if (translateGen.get() != gen) return@execute
                    val res = GeminiTranslator.translate(key, mdl, q, srcCode, tgtCode)
                    handler.post {
                        if (!translateMode || translateGen.get() != gen) return@post
                        translateBusy = false
                        if (res.text != null) {
                            translateError = null
                            replaceLiveTranslationAtCursor(res.text)
                            if (commitAfter) {
                                translateAppliedText = ""
                                translateAppliedLen = 0
                                translateQuery = ""
                                updateAutoCaps(renderIfChanged = true)
                            }
                        } else {
                            translateError = res.error ?: tr("Ошибка перевода")
                        }
                        renderTopStrip()
                    }
                }
            } catch (_: Exception) {
            }
        }
        translateDebounceR = task
        if (delayMs <= 0L) {
            handler.post(task)
        } else {
            handler.postDelayed(task, delayMs)
        }
    }

    private fun finishCurrentTranslatedSentence(appendNewline: Boolean = false) {
        val q = translateQuery.trim()
        if (q.isEmpty()) {
            if (appendNewline) currentInputConnection?.commitText("\n", 1)
            return
        }
        if (translateBusy || translateAppliedText.isEmpty() || translateDebounceR != null) {
            scheduleLiveTranslation(delayMs = 0L, commitAfter = true)
            return
        }
        if (appendNewline) {
            currentInputConnection?.commitText("\n", 1)
        }
        translateAppliedText = ""
        translateAppliedLen = 0
        translateQuery = ""
        translateError = null
        updateAutoCaps(renderIfChanged = true)
        renderTopStrip()
    }

    private fun translateBar(k: Keyboard, th: Theme): View {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        if (th.bgImage != null) wrap.setBackgroundColor(0x44000000)
        val fg = if (th.bgImage != null) 0xFFFFFFFF.toInt() else contrast(th.bg)
        val appLang = I18n.currentCode()
        val srcCode = store.translateSourceLang()
        val tgtCode = store.translateTargetLang()
        val hasKey = store.geminiApiKey().isNotEmpty()

        // Row 1: [←]  [ Source ▾ ]  [ ⇄ ]  [ Target ▾ ]  [ ⚙ ]
        val langRow = LinearLayout(this)
        langRow.orientation = LinearLayout.HORIZONTAL
        langRow.gravity = Gravity.CENTER_VERTICAL
        langRow.setPadding(dp(4), dp(3), dp(4), dp(2))

        val backBtn = TextView(this)
        backBtn.text = "←"
        backBtn.textSize = 20f
        backBtn.gravity = Gravity.CENTER
        backBtn.setTextColor(fg)
        backBtn.setOnClickListener {
            vibrate(backBtn)
            exitTranslateMode(rerender = true)
        }
        langRow.addView(backBtn, LinearLayout.LayoutParams(dp(34), dp(32)))

        fun langPill(code: String, isSource: Boolean): TextView {
            val tv = TextView(this)
            tv.text = GeminiTranslator.labelFor(code, appLang) + " ▾"
            tv.textSize = 12.5f
            tv.setTypeface(null, Typeface.BOLD)
            tv.maxLines = 1
            tv.ellipsize = TextUtils.TruncateAt.END
            tv.gravity = Gravity.CENTER
            tv.setTextColor(fg)
            tv.setPadding(dp(8), dp(4), dp(8), dp(4))
            tv.background = roundedStroke(blendColor(th.bg, fg, 0.11f), withAlpha(fg, 22), 11, 1)
            tv.setOnClickListener {
                vibrate(tv)
                showTranslateLangPicker(tv, isSource)
            }
            return tv
        }

        val srcPill = langPill(srcCode, isSource = true)
        val swapBtn = TextView(this)
        swapBtn.text = "⇄"
        swapBtn.textSize = 17f
        swapBtn.setTypeface(null, Typeface.BOLD)
        swapBtn.gravity = Gravity.CENTER
        swapBtn.setTextColor(th.accent)
        swapBtn.setOnClickListener {
            vibrate(swapBtn)
            val newSrc = tgtCode
            val newTgt = if (srcCode == GeminiTranslator.AUTO_CODE) {
                if (tgtCode == "ru") "en" else "ru"
            } else {
                srcCode
            }
            store.setTranslateSourceLang(newSrc)
            store.setTranslateTargetLang(newTgt)
            renderTopStrip()
            if (translateQuery.isNotBlank()) scheduleLiveTranslation(delayMs = 50L)
        }
        val tgtPill = langPill(tgtCode, isSource = false)

        val cfgBtn = TextView(this)
        cfgBtn.text = "⚙"
        cfgBtn.textSize = 17f
        cfgBtn.gravity = Gravity.CENTER
        cfgBtn.setTextColor(fg)
        cfgBtn.alpha = 0.80f
        cfgBtn.setOnClickListener {
            vibrate(cfgBtn)
            openTranslatorSettingsActivity()
        }

        langRow.addView(srcPill, LinearLayout.LayoutParams(0, dp(30), 1f).apply { leftMargin = dp(2) })
        langRow.addView(swapBtn, LinearLayout.LayoutParams(dp(34), dp(30)))
        langRow.addView(tgtPill, LinearLayout.LayoutParams(0, dp(30), 1f))
        langRow.addView(cfgBtn, LinearLayout.LayoutParams(dp(34), dp(32)))
        wrap.addView(langRow, LinearLayout.LayoutParams(MATCH, dp(36)))

        // Row 2: Source input box (or Gemini API key setup prompt if not configured yet)
        val inputRow = LinearLayout(this)
        inputRow.orientation = LinearLayout.HORIZONTAL
        inputRow.gravity = Gravity.CENTER_VERTICAL
        inputRow.setPadding(dp(6), dp(2), dp(6), dp(4))

        if (!hasKey) {
            val setupPill = TextView(this)
            setupPill.text = "🔑  " + tr("Нажмите, чтобы указать API-ключ Gemini")
            setupPill.textSize = 13f
            setupPill.setTypeface(null, Typeface.BOLD)
            setupPill.gravity = Gravity.CENTER
            setupPill.setTextColor(contrast(th.accent))
            setupPill.background = rounded(th.accent, 13)
            setupPill.setPadding(dp(10), dp(6), dp(10), dp(6))
            setupPill.setOnClickListener {
                vibrate(setupPill)
                openTranslatorSettingsActivity()
            }
            inputRow.addView(setupPill, LinearLayout.LayoutParams(MATCH, dp(34)))
        } else {
            val pill = LinearLayout(this)
            pill.orientation = LinearLayout.HORIZONTAL
            pill.gravity = Gravity.CENTER_VERTICAL
            pill.setPadding(dp(10), dp(3), dp(4), dp(3))
            val pillBg = blendColor(th.bg, fg, 0.12f)
            val strokeCol = if (translateError != null) 0xFFE53935.toInt() else withAlpha(th.accent, 65)
            pill.background = roundedStroke(pillBg, strokeCol, 14, 1)

            val qTv = TextView(this)
            when {
                translateError != null -> {
                    qTv.text = "⚠ $translateError"
                    qTv.setTextColor(0xFFFF8A80.toInt())
                    qTv.setOnClickListener {
                        vibrate(qTv)
                        if (translateError?.contains("API") == true || translateError?.contains("ключ") == true) {
                            openTranslatorSettingsActivity()
                        } else {
                            scheduleLiveTranslation(delayMs = 0L)
                        }
                    }
                }
                translateQuery.isEmpty() -> {
                    qTv.text = tr("Введите текст для перевода…")
                    qTv.setTextColor(withAlpha(fg, 58))
                }
                else -> {
                    val tail = if (translateBusy) " ⏳" else "|"
                    qTv.text = "$translateQuery$tail"
                    qTv.setTextColor(fg)
                    qTv.setTypeface(null, Typeface.BOLD)
                }
            }
            qTv.textSize = 14f
            qTv.maxLines = 1
            qTv.ellipsize = TextUtils.TruncateAt.START
            pill.addView(qTv, LinearLayout.LayoutParams(0, WRAP, 1f))

            if (translateQuery.isNotEmpty()) {
                val clr = TextView(this)
                clr.text = "✕"
                clr.textSize = 13.5f
                clr.gravity = Gravity.CENTER
                clr.setTextColor(fg)
                clr.alpha = 0.70f
                clr.setPadding(dp(6), dp(2), dp(6), dp(2))
                clr.setOnClickListener {
                    vibrate(clr)
                    clearLiveTranslation()
                }
                pill.addView(clr, LinearLayout.LayoutParams(WRAP, MATCH))

                val doneBtn = TextView(this)
                doneBtn.text = "✓"
                doneBtn.textSize = 15f
                doneBtn.setTypeface(null, Typeface.BOLD)
                doneBtn.gravity = Gravity.CENTER
                doneBtn.setTextColor(contrast(th.accent))
                doneBtn.background = rounded(th.accent, 10)
                doneBtn.setPadding(dp(9), dp(2), dp(9), dp(2))
                doneBtn.setOnClickListener {
                    vibrate(doneBtn)
                    finishCurrentTranslatedSentence(appendNewline = false)
                }
                pill.addView(doneBtn, LinearLayout.LayoutParams(WRAP, dp(26)).apply { leftMargin = dp(2) })
            }
            inputRow.addView(pill, LinearLayout.LayoutParams(MATCH, dp(34)))
        }
        wrap.addView(inputRow, LinearLayout.LayoutParams(MATCH, dp(40)))
        return wrap
    }

    private fun showTranslateLangPicker(anchor: View, isSource: Boolean) {
        dismissPop()
        hideKeyPreview(0L)

        val appLang = I18n.currentCode()
        val currentCode = if (isSource) store.translateSourceLang() else store.translateTargetLang()
        val sortedLangs = GeminiTranslator.sortedAlphabetically(appLang)
        val recents = store.recentTranslateLangs().mapNotNull { GeminiTranslator.findLang(it) }

        val sw = resources.displayMetrics.widthPixels
        val pad = dp(8)
        val w = minOf(dp(310), maxOf(dp(220), sw - dp(16)))
        val innerW = w - pad * 2

        val container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        container.setPadding(pad, pad, pad, pad)
        container.background = rounded(0xFF232732.toInt(), 16)
        container.isClickable = true

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(this)
        title.text = (if (isSource) tr("Язык ввода") else tr("Язык перевода")) + " (${sortedLangs.size})"
        title.textSize = 13.5f
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(0xFFFFFFFF.toInt())
        title.setPadding(dp(6), 0, dp(4), 0)
        head.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))

        val close = TextView(this)
        close.text = "✕"
        close.textSize = 16f
        close.setTextColor(0xFFAEB6C8.toInt())
        close.gravity = Gravity.CENTER
        close.setOnClickListener { dismissPop() }
        head.addView(close, LinearLayout.LayoutParams(dp(32), dp(32)))
        container.addView(head, LinearLayout.LayoutParams(innerW, dp(34)))

        fun pickLang(code: String) {
            dismissPop()
            if (isSource) {
                store.setTranslateSourceLang(code)
            } else {
                store.setTranslateTargetLang(code)
            }
            renderTopStrip()
            if (translateQuery.isNotBlank()) scheduleLiveTranslation(delayMs = 50L)
        }

        val acc = activeTheme.accent
        val accFg = contrast(acc)

        if (recents.isNotEmpty() || isSource) {
            val recHs = HorizontalScrollView(this)
            recHs.isHorizontalScrollBarEnabled = false
            val recRow = LinearLayout(this)
            recRow.orientation = LinearLayout.HORIZONTAL
            recRow.setPadding(0, dp(2), 0, dp(4))
            if (isSource) {
                val sel = currentCode == GeminiTranslator.AUTO_CODE
                val chip = TextView(this)
                chip.text = "✨ " + tr("Авто")
                chip.textSize = 12f
                chip.setTypeface(null, Typeface.BOLD)
                chip.setTextColor(if (sel) accFg else 0xFFFFFFFF.toInt())
                chip.setPadding(dp(10), dp(5), dp(10), dp(5))
                chip.background = rounded(if (sel) acc else 0xFF343947.toInt(), 10)
                chip.setOnClickListener { vibrate(chip); pickLang(GeminiTranslator.AUTO_CODE) }
                recRow.addView(chip, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(5) })
            }
            for (rl in recents.take(6)) {
                val sel = rl.code == currentCode
                val chip = TextView(this)
                chip.text = rl.displayName(appLang)
                chip.textSize = 12f
                chip.setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                chip.setTextColor(if (sel) accFg else 0xFFDDE3F2.toInt())
                chip.setPadding(dp(10), dp(5), dp(10), dp(5))
                chip.background = rounded(if (sel) acc else 0xFF343947.toInt(), 10)
                chip.setOnClickListener { vibrate(chip); pickLang(rl.code) }
                recRow.addView(chip, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(5) })
            }
            recHs.addView(recRow)
            container.addView(recHs, LinearLayout.LayoutParams(innerW, WRAP))
        }

        val sv = ScrollView(this)
        sv.isVerticalScrollBarEnabled = true
        val listCol = LinearLayout(this)
        listCol.orientation = LinearLayout.VERTICAL

        val letterAnchors = LinkedHashMap<Char, View>()
        for (lang in sortedLangs) {
            val disp = lang.displayName(appLang)
            val firstCh = disp.firstOrNull()?.uppercaseChar() ?: '#'
            val isSel = lang.code == currentCode

            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(10), dp(8), dp(10), dp(8))
            row.background = rounded(if (isSel) acc else 0xFF303543.toInt(), 9)

            val nameTv = TextView(this)
            nameTv.text = (if (isSel) "✓ " else "") + disp
            nameTv.textSize = 14f
            nameTv.setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
            nameTv.setTextColor(if (isSel) accFg else 0xFFFFFFFF.toInt())
            nameTv.maxLines = 1
            nameTv.ellipsize = TextUtils.TruncateAt.END
            row.addView(nameTv, LinearLayout.LayoutParams(0, WRAP, 1f))

            if (lang.nativeName != disp) {
                val natTv = TextView(this)
                natTv.text = lang.nativeName
                natTv.textSize = 11.5f
                natTv.setTextColor(if (isSel) withAlpha(accFg, 78) else 0xFF9AA3B8.toInt())
                natTv.maxLines = 1
                natTv.ellipsize = TextUtils.TruncateAt.END
                natTv.setPadding(dp(6), 0, 0, 0)
                row.addView(natTv, LinearLayout.LayoutParams(WRAP, WRAP))
            }

            row.setOnClickListener {
                vibrate(row)
                pickLang(lang.code)
            }
            if (!letterAnchors.containsKey(firstCh)) {
                letterAnchors[firstCh] = row
            }
            listCol.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        }

        val azHs = HorizontalScrollView(this)
        azHs.isHorizontalScrollBarEnabled = false
        val azRow = LinearLayout(this)
        azRow.orientation = LinearLayout.HORIZONTAL
        azRow.setPadding(0, dp(2), 0, dp(4))
        for ((ch, targetView) in letterAnchors) {
            val lb = TextView(this)
            lb.text = ch.toString()
            lb.textSize = 12f
            lb.setTypeface(null, Typeface.BOLD)
            lb.gravity = Gravity.CENTER
            lb.setTextColor(0xFFD6DCEB.toInt())
            lb.background = rounded(0xFF2E3342.toInt(), 7)
            lb.setOnClickListener {
                vibrate(lb)
                sv.smoothScrollTo(0, targetView.top)
            }
            azRow.addView(lb, LinearLayout.LayoutParams(dp(26), dp(26)).apply { rightMargin = dp(4) })
        }
        azHs.addView(azRow)
        container.addView(azHs, LinearLayout.LayoutParams(innerW, WRAP))

        sv.addView(listCol, LinearLayout.LayoutParams(innerW, WRAP))
        val maxListH = (panelHeight(activeTheme) - dp(16)).coerceIn(dp(170), dp(280))
        container.addView(sv, LinearLayout.LayoutParams(innerW, maxListH))

        val unspec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val wSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
        container.measure(wSpec, unspec)
        val h = container.measuredHeight.coerceAtMost(frame.height - dp(12)).coerceAtLeast(dp(180))

        val fl0 = IntArray(2)
        frame.getLocationOnScreen(fl0)
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val x = (loc[0] + anchor.width / 2 - w / 2).coerceIn(dp(8), maxOf(dp(8), sw - w - dp(8)))
        val y = (fl0[1] + frame.height - h - dp(8)).coerceAtLeast(fl0[1] + dp(4))
        showPopView(container, x, y, w, h, true)
    }

    private fun emojiSearchBar(k: Keyboard, th: Theme): View {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        if (th.bgImage != null) wrap.setBackgroundColor(0x44000000)
        val fg = if (th.bgImage != null) 0xFFFFFFFF.toInt() else contrast(th.bg)

        // Row 1: [←]  [ 🔍 query |     ✕ ]
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(4), dp(3), dp(6), dp(3))

        val backBtn = TextView(this)
        backBtn.text = "←"
        backBtn.textSize = 20f
        backBtn.gravity = Gravity.CENTER
        backBtn.setTextColor(fg)
        backBtn.setOnClickListener {
            vibrate(backBtn)
            emojiSearchMode = false
            emojiSearchQuery = ""
            panel = 1
            render()
        }
        bar.addView(backBtn, LinearLayout.LayoutParams(dp(36), dp(34)))

        val pill = LinearLayout(this)
        pill.orientation = LinearLayout.HORIZONTAL
        pill.gravity = Gravity.CENTER_VERTICAL
        pill.setPadding(dp(10), dp(4), dp(6), dp(4))
        val pillBg = blendColor(th.bg, fg, 0.12f)
        pill.background = roundedStroke(pillBg, withAlpha(th.accent, 65), 14, 1)

        val qTv = TextView(this)
        if (emojiSearchQuery.isEmpty()) {
            qTv.text = "🔍 " + tr("Поиск эмодзи…")
            qTv.setTextColor(withAlpha(fg, 58))
        } else {
            qTv.text = "🔍 $emojiSearchQuery|"
            qTv.setTextColor(fg)
            qTv.setTypeface(null, Typeface.BOLD)
        }
        qTv.textSize = 14f
        qTv.maxLines = 1
        qTv.ellipsize = TextUtils.TruncateAt.START
        pill.addView(qTv, LinearLayout.LayoutParams(0, WRAP, 1f))

        if (emojiSearchQuery.isNotEmpty()) {
            val clr = TextView(this)
            clr.text = "✕"
            clr.textSize = 14f
            clr.gravity = Gravity.CENTER
            clr.setTextColor(fg)
            clr.alpha = 0.72f
            clr.setPadding(dp(6), dp(2), dp(6), dp(2))
            clr.setOnClickListener {
                vibrate(clr)
                emojiSearchQuery = ""
                renderTopStrip()
            }
            pill.addView(clr, LinearLayout.LayoutParams(WRAP, MATCH))
        }
        bar.addView(pill, LinearLayout.LayoutParams(0, dp(34), 1f).apply { leftMargin = dp(4) })
        wrap.addView(bar, LinearLayout.LayoutParams(MATCH, dp(40)))

        // Row 2: Horizontal scrollable matching emojis
        val results: List<String> = if (emojiSearchQuery.isBlank()) {
            val rec = store.recentEmojis()
            if (rec.isNotEmpty()) rec else EmojiCatalog.emojisFor(this, "smileys", emptyList()).take(32)
        } else {
            EmojiCatalog.search(this, emojiSearchQuery, 48)
        }

        val resBox = FrameLayout(this)
        if (results.isEmpty()) {
            val noRes = TextView(this)
            noRes.text = tr("Эмодзи не найдены")
            noRes.textSize = 13f
            noRes.setTextColor(fg)
            noRes.alpha = 0.65f
            noRes.gravity = Gravity.CENTER
            resBox.addView(noRes, FrameLayout.LayoutParams(MATCH, dp(44)))
        } else {
            val hs = HorizontalScrollView(this)
            hs.isHorizontalScrollBarEnabled = false
            val emRow = LinearLayout(this)
            emRow.orientation = LinearLayout.HORIZONTAL
            emRow.gravity = Gravity.CENTER_VERTICAL
            emRow.setPadding(dp(4), 0, dp(4), 0)
            for (em in results) {
                val tv = TextView(this)
                tv.text = em
                tv.textSize = 26f
                tv.gravity = Gravity.CENTER
                tv.setPadding(dp(8), dp(2), dp(8), dp(2))
                tv.setOnClickListener {
                    vibrate(tv)
                    dismissPop()
                    currentInputConnection?.commitText(em, 1)
                    store.addRecentEmoji(em)
                }
                tv.setOnLongClickListener {
                    val tones = EmojiCatalog.skinToneVariants(em)
                    if (tones != null) {
                        vibrate(tv, true)
                        showEmojiTonePop(tv, tones)
                        true
                    } else false
                }
                emRow.addView(tv, LinearLayout.LayoutParams(WRAP, dp(44)))
            }
            hs.addView(emRow)
            resBox.addView(hs, FrameLayout.LayoutParams(MATCH, dp(44)))
        }
        wrap.addView(resBox, LinearLayout.LayoutParams(MATCH, dp(44)))
        return wrap
    }

    private fun panelHeight(th: Theme): Int = (dp(th.keyHeight) + dp(th.rowGap)) * 4

    @SuppressLint("ClickableViewAccessibility")
    private fun touchSimple(v: View, repeat: Boolean, act: () -> Unit) {
        var rep: Runnable? = null
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dismissPop()
                    hideKeyPreview(0L)
                    view.alpha = 0.6f
                    vibrate(view)
                    act()
                    if (repeat) {
                        val r = object : Runnable {
                            override fun run() {
                                act()
                                handler.postDelayed(this, 45L)
                            }
                        }
                        rep = r
                        handler.postDelayed(r, 400L)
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

    private fun panelBottom(k: Keyboard, th: Theme): View {
        val row = LinearLayout(this)
        val back = Key("{ABC}", "", mutableListOf(), 2f)
        val bs = Key("{BS}", "", mutableListOf(), 1f)
        val gy = dp(th.rowGap) / 2
        val h1 = makeKeyHolder(back, k, null, 0, false, th)
        val h2 = makeKeyHolder(bs, k, null, 0, false, th)
        touchSimple(h1.cell, false) { exec("{ABC}") }
        touchSimple(h2.cell, true) { handleBackspace() }
        val rowH = dp(th.keyHeight) + gy * 2
        row.addView(h1.cell, LinearLayout.LayoutParams(0, rowH, 2f))
        row.addView(h2.cell, LinearLayout.LayoutParams(0, rowH, 1f))
        return row
    }

    private fun emojiPanel(k: Keyboard, th: Theme): View {
        EmojiCatalog.ensureLoaded(this)
        val recents = store.recentEmojis()
        if (emojiCat < 0 || emojiCat >= EmojiCatalog.CATEGORIES.size) {
            emojiCat = if (recents.isNotEmpty()) 0 else 1
        }

        val fg = if (th.bgImage != null) 0xFFFFFFFF.toInt() else contrast(th.bg)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL

        // Top category bar (← button + 10 category tabs across the top)
        val catBar = LinearLayout(this)
        catBar.orientation = LinearLayout.HORIZONTAL
        catBar.gravity = Gravity.CENTER_VERTICAL
        catBar.setPadding(dp(4), dp(4), dp(4), dp(4))
        if (th.bgImage != null) catBar.setBackgroundColor(0x33000000)

        val backBtn = TextView(this)
        backBtn.text = "←"
        backBtn.textSize = 20f
        backBtn.setTextColor(fg)
        backBtn.gravity = Gravity.CENTER
        backBtn.setOnClickListener {
            vibrate(backBtn)
            dismissPop()
            panel = 0
            render()
        }
        catBar.addView(backBtn, LinearLayout.LayoutParams(dp(36), dp(36)))

        val tabViews = ArrayList<TextView>(EmojiCatalog.CATEGORIES.size)
        val searchRow = LinearLayout(this)
        searchRow.orientation = LinearLayout.HORIZONTAL
        searchRow.gravity = Gravity.CENTER_VERTICAL
        searchRow.setPadding(dp(8), dp(2), dp(8), dp(4))

        val searchBtn = TextView(this)
        searchBtn.text = "🔍  " + tr("Поиск эмодзи…")
        searchBtn.textSize = 13f
        searchBtn.setTextColor(withAlpha(fg, 76))
        searchBtn.gravity = Gravity.CENTER_VERTICAL
        searchBtn.setPadding(dp(12), dp(6), dp(12), dp(6))
        searchBtn.background = roundedStroke(blendColor(th.bg, fg, 0.10f), withAlpha(fg, 22), 14, 1)
        searchBtn.setOnClickListener {
            vibrate(searchBtn)
            dismissPop()
            emojiSearchMode = true
            emojiSearchQuery = ""
            panel = 0
            mode = 0
            shift = 0
            render()
        }
        searchRow.addView(searchBtn, LinearLayout.LayoutParams(0, dp(32), 1f))

        val catTitleTv = TextView(this)
        catTitleTv.textSize = 11.5f
        catTitleTv.setTextColor(fg)
        catTitleTv.alpha = 0.65f
        catTitleTv.maxLines = 1
        catTitleTv.ellipsize = TextUtils.TruncateAt.END
        catTitleTv.setPadding(dp(8), 0, dp(2), 0)
        searchRow.addView(catTitleTv, LinearLayout.LayoutParams(WRAP, WRAP))

        val gridHost = FrameLayout(this)
        val totalEmojiH = panelHeight(th) - dp(38)

        val grid = GridView(this)
        grid.numColumns = 8
        grid.verticalSpacing = dp(2)
        grid.horizontalSpacing = 0
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.isVerticalScrollBarEnabled = true
        grid.setPadding(dp(4), 0, dp(4), dp(4))
        grid.clipToPadding = false
        grid.selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)

        val emptyTv = TextView(this)
        emptyTv.text = tr("Недавних эмодзи пока нет")
        emptyTv.textSize = 14f
        emptyTv.setTextColor(fg)
        emptyTv.alpha = 0.65f
        emptyTv.gravity = Gravity.CENTER
        emptyTv.setPadding(dp(16), dp(24), dp(16), dp(24))

        gridHost.addView(grid, FrameLayout.LayoutParams(MATCH, MATCH))
        gridHost.addView(emptyTv, FrameLayout.LayoutParams(MATCH, MATCH))

        var currentList: List<String> = emptyList()
        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = currentList.size
            override fun getItem(pos: Int): Any = currentList[pos]
            override fun getItemId(pos: Int): Long = pos.toLong()
            override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
                val tv = (convertView as? TextView) ?: TextView(this@KeyboardService).apply {
                    textSize = 25f
                    gravity = Gravity.CENTER
                    layoutParams = android.widget.AbsListView.LayoutParams(MATCH, dp(44))
                }
                val em = currentList[pos]
                tv.text = em
                tv.setOnClickListener {
                    vibrate(tv)
                    dismissPop()
                    currentInputConnection?.commitText(em, 1)
                    store.addRecentEmoji(em)
                }
                tv.setOnLongClickListener {
                    val tones = EmojiCatalog.skinToneVariants(em)
                    if (tones != null) {
                        vibrate(tv, true)
                        showEmojiTonePop(tv, tones)
                        true
                    } else {
                        false
                    }
                }
                return tv
            }
        }
        grid.adapter = adapter

        fun selectCategory(idx: Int) {
            dismissPop()
            emojiCat = idx.coerceIn(0, EmojiCatalog.CATEGORIES.size - 1)
            val cat = EmojiCatalog.CATEGORIES[emojiCat]
            catTitleTv.text = tr(cat.titleKey)

            tabViews.forEachIndexed { i, tv ->
                val sel = i == emojiCat
                if (sel) {
                    val d = rounded(withAlpha(th.accent, 42), 18)
                    d.setStroke(dp(1), withAlpha(th.accent, 80))
                    tv.background = d
                    tv.alpha = 1f
                } else {
                    tv.background = null
                    tv.alpha = 0.68f
                }
            }

            currentList = EmojiCatalog.emojisFor(this, cat.id, store.recentEmojis())
            adapter.notifyDataSetChanged()
            grid.setSelection(0)
            if (currentList.isEmpty()) {
                grid.visibility = View.GONE
                emptyTv.visibility = View.VISIBLE
            } else {
                grid.visibility = View.VISIBLE
                emptyTv.visibility = View.GONE
            }
        }

        EmojiCatalog.CATEGORIES.forEachIndexed { idx, cat ->
            val tv = TextView(this)
            tv.text = cat.icon
            tv.textSize = 16.5f
            tv.gravity = Gravity.CENTER
            tv.setOnClickListener {
                vibrate(tv)
                selectCategory(idx)
            }
            tabViews.add(tv)
            catBar.addView(tv, LinearLayout.LayoutParams(0, dp(36), 1f))
        }

        box.addView(catBar, LinearLayout.LayoutParams(MATCH, dp(44)))
        box.addView(searchRow, LinearLayout.LayoutParams(MATCH, dp(38)))
        box.addView(gridHost, LinearLayout.LayoutParams(MATCH, maxOf(dp(130), totalEmojiH)))
        box.addView(panelBottom(k, th))

        selectCategory(emojiCat)
        return box
    }

    private fun showEmojiTonePop(anchor: View, variants: List<String>) {
        dismissPop()
        val th = activeTheme
        val keyCol = th.key or 0xFF000000.toInt()
        val lum = 0.299 * Color.red(keyCol) + 0.587 * Color.green(keyCol) + 0.114 * Color.blue(keyCol)
        val popBg = if (lum <= 185.0) blendColor(keyCol, Color.WHITE, 0.20f) else blendColor(keyCol, th.bg or 0xFF000000.toInt(), 0.08f)
        val fg = if (lum <= 185.0) contrast(popBg) else th.text

        val pad = dp(6)
        val cellW = dp(44)
        val cellH = dp(46)
        val w = variants.size * cellW + pad * 2
        val h = cellH + pad * 2

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(pad, pad, pad, pad)
        val bg = rounded(popBg, 18)
        bg.setStroke(dp(1), withAlpha(fg, 20))
        row.background = bg
        row.isClickable = true

        for (v in variants) {
            val tv = TextView(this)
            tv.text = v
            tv.textSize = 25f
            tv.gravity = Gravity.CENTER
            tv.setOnClickListener {
                vibrate(tv)
                dismissPop()
                currentInputConnection?.commitText(v, 1)
                store.addRecentEmoji(v)
            }
            row.addView(tv, LinearLayout.LayoutParams(cellW, cellH))
        }

        val sw = resources.displayMetrics.widthPixels
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val fl0 = IntArray(2)
        frame.getLocationOnScreen(fl0)
        val x = (loc[0] + anchor.width / 2 - w / 2).coerceIn(dp(4), maxOf(dp(4), sw - w - dp(4)))
        val y = maxOf(fl0[1] + dp(2), loc[1] - h - dp(4))
        showPopView(row, x, y, w, h, true)
    }

    private fun clipPanel(k: Keyboard, th: Theme): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(4), dp(2), dp(4), dp(6))
        grabClip(triggerQuickPaste = false)
        val entries = store.clipEntries()
        val sv = ScrollView(this)

        if (entries.isEmpty()) {
            val t = label(tr("Буфер пуст. Скопируйте текст, и он появится здесь."), 14f, contrast(th.bg))
            t.setPadding(dp(8), dp(12), dp(8), dp(12))
            col.addView(t, lp())
        } else {
            val hint = label(tr("Зажмите элемент, чтобы закрепить или удалить"), 11.5f, contrast(th.bg))
            hint.alpha = 0.65f
            hint.setPadding(dp(6), dp(2), dp(6), dp(4))
            col.addView(hint, lp())
        }

        val itemBgCol = withAlpha(th.key, th.keyAlpha)
        val tileH = dp(88)
        val gap = dp(6)

        fun buildClipTile(entry: ClipEntry): FrameLayout {
            val card = FrameLayout(this)
            card.setPadding(dp(10), dp(9), dp(10), dp(9))
            card.background = if (entry.pinned) {
                roundedStroke(itemBgCol, th.accent, th.radius, 2)
            } else {
                roundedStroke(itemBgCol, withAlpha(th.text, 16), th.radius, 1)
            }

            val tv = TextView(this)
            tv.text = entry.text.trim()
            tv.maxLines = 4
            tv.ellipsize = TextUtils.TruncateAt.END
            tv.textSize = 13.5f
            tv.setTextColor(th.text)
            tv.gravity = Gravity.TOP or Gravity.START
            if (entry.pinned) tv.setPadding(0, 0, dp(18), 0)
            card.addView(tv, FrameLayout.LayoutParams(MATCH, MATCH))

            if (entry.pinned) {
                val pinIv = TextView(this)
                pinIv.text = "📌"
                pinIv.textSize = 12.5f
                val plp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END)
                card.addView(pinIv, plp)
            }

            card.setOnClickListener {
                vibrate(card)
                currentInputConnection?.commitText(entry.text, 1)
                manualShiftOff = false
                if (shift == 1) {
                    shift = 0
                    refreshShiftInPlace()
                }
                updateAutoCaps(renderIfChanged = true)
                refreshT9()
            }
            card.setOnLongClickListener {
                vibrate(card, true)
                clipPanelScrollY = sv.scrollY
                showClipActionPop(card, entry)
                true
            }
            return card
        }

        var idx = 0
        while (idx < entries.size) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL

            val leftTile = buildClipTile(entries[idx])
            val lLp = LinearLayout.LayoutParams(0, tileH, 1f)
            lLp.rightMargin = gap / 2
            row.addView(leftTile, lLp)

            if (idx + 1 < entries.size) {
                val rightTile = buildClipTile(entries[idx + 1])
                val rLp = LinearLayout.LayoutParams(0, tileH, 1f)
                rLp.leftMargin = gap / 2
                row.addView(rightTile, rLp)
            } else {
                val spacer = View(this)
                val sLp = LinearLayout.LayoutParams(0, tileH, 1f)
                sLp.leftMargin = gap / 2
                row.addView(spacer, sLp)
            }
            col.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap })
            idx += 2
        }
        sv.addView(col)
        if (clipPanelScrollY > 0) sv.restoreScrollInstant(clipPanelScrollY)
        box.addView(sv, LinearLayout.LayoutParams(MATCH, panelHeight(th)))
        box.addView(panelBottom(k, th))
        return box
    }

    private fun showClipActionPop(anchor: View, entry: ClipEntry) {
        dismissPop()
        hideKeyPreview(0L)

        val pad = dp(8)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(pad, pad, pad, pad)
        val bg = rounded(0xFF2B2F3A.toInt(), 14)
        bg.setStroke(dp(1), 0x44FFFFFF)
        row.background = bg

        fun actionBtn(labelTxt: String, bgCol: Int, fgCol: Int, act: () -> Unit): TextView {
            val b = TextView(this)
            b.text = labelTxt
            b.textSize = 14f
            b.setTypeface(null, Typeface.BOLD)
            b.setTextColor(fgCol)
            b.gravity = Gravity.CENTER
            b.maxLines = 1
            b.setPadding(dp(14), dp(10), dp(14), dp(10))
            b.background = rounded(bgCol, 10)
            b.setOnClickListener {
                vibrate(b)
                dismissPop()
                act()
            }
            return b
        }

        val pinLabel = if (entry.pinned) "📌 " + tr("Открепить") else "📌 " + tr("Закрепить")
        val pinBtn = actionBtn(pinLabel, activeTheme.accent, contrast(activeTheme.accent)) {
            store.togglePinClip(entry.text)
            render()
        }
        val delBtn = actionBtn("🗑 " + tr("Удалить"), 0xFFE53935.toInt(), 0xFFFFFFFF.toInt()) {
            store.deleteClipEntry(entry.text)
            if (quickPasteText == entry.text) quickPasteText = null
            render()
        }

        row.addView(pinBtn, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) })
        row.addView(delBtn, LinearLayout.LayoutParams(WRAP, WRAP))

        val unspec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        row.measure(unspec, unspec)
        val sw = resources.displayMetrics.widthPixels
        val w = row.measuredWidth.coerceAtMost(sw - dp(16))
        val h = row.measuredHeight

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val fl0 = IntArray(2)
        frame.getLocationOnScreen(fl0)
        val x = (loc[0] + anchor.width / 2 - w / 2).coerceIn(dp(8), maxOf(dp(8), sw - w - dp(8)))
        val aboveY = loc[1] - h - dp(6)
        val y = if (aboveY >= fl0[1] + dp(4)) aboveY else (loc[1] + anchor.height + dp(4)).coerceAtMost(fl0[1] + frame.height - h - dp(4))
        showPopView(row, x, y, w, h, true)
    }

    // ---------- Long-press popup ----------
    private fun showPop(anchor: View, items: List<String>, overrideTf: Typeface? = null): Pop {
        dismissPop()
        hideKeyPreview(0L)

        // Theme-coordinated surface (clean & compact)
        val th = activeTheme
        val keyCol = th.key or 0xFF000000.toInt()
        val lum = 0.299 * Color.red(keyCol) + 0.587 * Color.green(keyCol) + 0.114 * Color.blue(keyCol)
        val popBg = if (lum <= 185.0) {
            blendColor(keyCol, Color.WHITE, 0.20f)
        } else {
            blendColor(keyCol, th.bg or 0xFF000000.toInt(), 0.08f)
        }
        val normalFg = if (lum <= 185.0) contrast(popBg) else th.text

        val unspec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val tvs = ArrayList<TextView>(items.size)
        var maxItemW = 0
        for (s in items) {
            val tv = TextView(this)
            tv.text = Keyboard.caption(s)
            val cpCount = if (Keyboard.isSpecial(s)) 1 else s.codePointCount(0, s.length)
            tv.textSize = if (cpCount > 2) 16f else 22f
            tv.setTextColor(normalFg)
            tv.gravity = Gravity.CENTER
            tv.maxLines = 1
            tv.ellipsize = TextUtils.TruncateAt.END
            tv.setPadding(dp(8), dp(6), dp(8), dp(6))
            val popTf = overrideTf ?: tf
            if (!Keyboard.isSpecial(s) && popTf != null) tv.typeface = popTf
            tv.measure(unspec, unspec)
            if (tv.measuredWidth > maxItemW) maxItemW = tv.measuredWidth
            tvs.add(tv)
        }

        val sw = resources.displayMetrics.widthPixels
        val pad = dp(8)
        val maxGridW = maxOf(dp(120), sw - dp(16) - pad * 2)
        val cellW = maxOf(dp(46), maxItemW).coerceAtMost(maxOf(dp(64), maxGridW / 4))
        val maxFitCols = maxOf(2, maxGridW / cellW)

        // Compact popup grid: never stretches into a single wide strip across the whole keyboard
        val desiredCols = when {
            items.size <= 4 -> items.size
            items.size <= 6 -> 3
            items.size <= 16 -> 4
            else -> 5
        }
        val cols = minOf(desiredCols, maxFitCols)
        val cellH = dp(46)
        val rowsCount = (items.size + cols - 1) / cols

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val rl0 = IntArray(2)
        root.getLocationOnScreen(rl0)
        val fl0 = IntArray(2)
        frame.getLocationOnScreen(fl0)

        // Non-scrollable drag-release popups can smoothly rise into frame headroom above the keyboard
        val maxDragRows = maxOf(2, minOf(4, (loc[1] - fl0[1] - dp(6)) / cellH))
        val scrollable = rowsCount > maxDragRows
        val maxVisibleRows = if (scrollable) {
            maxOf(2, minOf(4, (loc[1] - rl0[1] - dp(6)) / cellH))
        } else {
            rowsCount
        }

        val gridW = cols * cellW
        val headerH = if (scrollable) dp(34) else 0
        val bodyH = maxVisibleRows * cellH
        val w = gridW + pad * 2
        val h = headerH + bodyH + pad * 2

        val anchorCenterX = loc[0] + anchor.width / 2
        val rawX = (anchorCenterX - w / 2).coerceIn(dp(4), maxOf(dp(4), sw - w - dp(4)))
        // Determine which column lies directly above the pressed key/finger
        val anchorCol = ((anchorCenterX - (rawX + pad)) / cellW).toInt().coerceIn(0, cols - 1)
        // Fine-align that column directly over the finger while keeping inside screen bounds
        val x = (anchorCenterX - pad - anchorCol * cellW - cellW / 2)
            .coerceIn(dp(4), maxOf(dp(4), sw - w - dp(4)))

        val minY = if (scrollable) rl0[1] + dp(2) else fl0[1] + dp(2)
        var y = loc[1] - h - dp(6)
        if (y < minY) y = minY

        val container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        container.setPadding(pad, pad, pad, pad)
        val contBg = rounded(popBg, 18)
        contBg.setStroke(dp(1), withAlpha(normalFg, 18))
        container.background = contBg

        val rects = MutableList(items.size) { RectF() }

        if (scrollable) {
            val head = LinearLayout(this)
            head.orientation = LinearLayout.HORIZONTAL
            head.gravity = Gravity.CENTER_VERTICAL

            val title = TextView(this)
            title.text = tr("Символы ({0})", items.size)
            title.textSize = 12f
            title.setTextColor(withAlpha(normalFg, 70))
            title.setPadding(dp(8), 0, dp(4), 0)
            head.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))

            val close = TextView(this)
            close.text = "✕"
            close.textSize = 15f
            close.setTextColor(normalFg)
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
                            vibrate(tv)
                            dismissPop()
                            commit(sym)
                        }
                        row.addView(tv, LinearLayout.LayoutParams(cellW, cellH))
                        if (r < maxVisibleRows) {
                            val left = (x + pad + c * cellW).toFloat()
                            val top = (y + pad + headerH + r * cellH).toFloat()
                            rects[idx] = RectF(left, top, left + cellW, top + cellH)
                        }
                    } else {
                        row.addView(View(this), LinearLayout.LayoutParams(cellW, cellH))
                    }
                }
                grid.addView(row, LinearLayout.LayoutParams(gridW, cellH))
            }
            val sv = ScrollView(this)
            sv.isVerticalScrollBarEnabled = true
            sv.addView(grid, LinearLayout.LayoutParams(gridW, WRAP))
            container.addView(sv, LinearLayout.LayoutParams(gridW, bodyH))
        } else {
            // Order columns radiating outward from anchorCol so items[0] sits directly above the finger
            // and surrounding rows cluster neatly over the finger.
            val colOrder = ArrayList<Int>(cols)
            colOrder.add(anchorCol)
            var step = 1
            val preferLeftFirst = anchorCol > (cols - 1) / 2
            while (colOrder.size < cols) {
                val lc = anchorCol - step
                val rc = anchorCol + step
                if (preferLeftFirst) {
                    if (lc >= 0) colOrder.add(lc)
                    if (rc < cols) colOrder.add(rc)
                } else {
                    if (rc < cols) colOrder.add(rc)
                    if (lc >= 0) colOrder.add(lc)
                }
                step++
            }

            // Fill grid[visRow][col] from bottom row (closest to finger) upward
            val gridIdx = Array(rowsCount) { IntArray(cols) { -1 } }
            var nextItem = 0
            for (logicalRow in 0 until rowsCount) {
                val visRow = (rowsCount - 1) - logicalRow
                for (c in colOrder) {
                    if (nextItem >= items.size) break
                    gridIdx[visRow][c] = nextItem++
                }
            }

            for (visRow in 0 until rowsCount) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                for (c in 0 until cols) {
                    val idx = gridIdx[visRow][c]
                    if (idx >= 0) {
                        row.addView(tvs[idx], LinearLayout.LayoutParams(cellW, cellH))
                        val left = (x + pad + c * cellW).toFloat()
                        val top = (y + pad + visRow * cellH).toFloat()
                        rects[idx] = RectF(left, top, left + cellW, top + cellH)
                    } else {
                        row.addView(View(this), LinearLayout.LayoutParams(cellW, cellH))
                    }
                }
                container.addView(row, LinearLayout.LayoutParams(gridW, cellH))
            }
        }

        showPopView(container, x, y, w, h, scrollable)
        return Pop(container, items, tvs, rects, scrollable, normalFg, if (scrollable) -1 else 0)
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
        val acc = activeTheme.accent
        val accFg = contrast(acc)
        for (i in p.views.indices) {
            if (i == idx) {
                p.views[i].background = rounded(acc, 22)
                p.views[i].setTextColor(accFg)
            } else {
                p.views[i].background = null
                p.views[i].setTextColor(p.normalFg)
            }
        }
    }

    // ---------- Input & Commands ----------
    private fun handleBackspace(repeating: Boolean = false) {
        dismissPop()
        if (translateMode) {
            if (translateQuery.isNotEmpty()) {
                val prevCp = translateQuery.codePointBefore(translateQuery.length)
                translateQuery = translateQuery.dropLast(Character.charCount(prevCp))
                translateError = null
                updateAutoCaps(renderIfChanged = true)
                if (translateQuery.isBlank()) {
                    clearLiveTranslation()
                } else {
                    renderTopStrip()
                    scheduleLiveTranslation(delayMs = 520L)
                }
            } else {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
            return
        }
        if (isIthkuilPanelActive()) {
            if (ithkuilQuery.isNotEmpty()) {
                val prevCp = ithkuilQuery.codePointBefore(ithkuilQuery.length)
                ithkuilQuery = ithkuilQuery.dropLast(Character.charCount(prevCp))
                renderTopStrip()
            } else {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
            return
        }
        if (emojiSearchMode) {
            if (emojiSearchQuery.isNotEmpty()) {
                val prevCp = emojiSearchQuery.codePointBefore(emojiSearchQuery.length)
                emojiSearchQuery = emojiSearchQuery.dropLast(Character.charCount(prevCp))
                renderTopStrip()
            } else if (!repeating) {
                emojiSearchMode = false
                panel = 1
                render()
            }
            return
        }
        val ic = currentInputConnection ?: return
        val undo = lastAutoCorrect
        if (!repeating && undo != null && t9Cfg.undoAutoCorrectOnBackspace) {
            val before = ic.getTextBeforeCursor(undo.replacementWithSpace.length + 2, 0)?.toString() ?: ""
            if (before.endsWith(undo.replacementWithSpace)) {
                ic.deleteSurroundingText(undo.replacementWithSpace.length, 0)
                ic.commitText(undo.original, 1)
                lastAutoCorrect = null
                currentWordTaps.clear()
                t9.markRejected(undo.original, undo.prevWord)
                manualShiftOff = false
                updateAutoCaps(renderIfChanged = true)
                refreshT9()
                return
            }
            lastAutoCorrect = null
        }

        lastAutoCorrect = null
        if (currentWordTaps.isNotEmpty()) currentWordTaps.removeAt(currentWordTaps.size - 1)
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        manualShiftOff = false
        handler.post {
            updateAutoCaps(renderIfChanged = true)
            refreshT9()
        }
    }

    private fun handleSpace() {
        commitPendingMruKeyboard()
        if (translateMode) {
            if (translateQuery.isNotEmpty()) {
                translateQuery += " "
                if (mode == 1 && activeTheme.autoReturnFromSymbols) {
                    mode = 0
                    shift = 0
                    updateAutoCaps(renderIfChanged = false)
                    render()
                } else {
                    if (shift == 1) {
                        shift = 0
                        refreshShiftInPlace()
                    }
                    updateAutoCaps(renderIfChanged = true)
                    renderTopStrip()
                }
                scheduleLiveTranslation(delayMs = 340L)
            } else {
                currentInputConnection?.commitText(" ", 1)
            }
            return
        }
        if (isIthkuilPanelActive()) {
            if (ithkuilQuery.isNotEmpty()) {
                if (ithkuilQuery.length < 400) ithkuilQuery += " "
                if (mode == 1 && activeTheme.autoReturnFromSymbols) {
                    mode = 0
                    shift = 0
                    render()
                } else {
                    if (shift == 1) {
                        shift = 0
                        refreshShiftInPlace()
                    }
                    renderTopStrip()
                }
            } else {
                currentInputConnection?.commitText(" ", 1)
            }
            return
        }
        if (emojiSearchMode) {
            if (emojiSearchQuery.isNotEmpty() && !emojiSearchQuery.endsWith(" ")) {
                emojiSearchQuery += " "
                renderTopStrip()
            }
            return
        }
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(128, 0)?.toString() ?: ""
        val snipMatch = findActiveSnippet(before)
        if (snipMatch != null) {
            val (trig, exp) = snipMatch
            val (_, prevW) = t9.extractPreviousTwoWords(before)
            ic.deleteSurroundingText(trig.length, 0)
            val replaced = "$exp "
            ic.commitText(replaced, 1)
            lastAutoCorrect = if (t9Cfg.undoAutoCorrectOnBackspace) AutoCorrectUndo(trig, replaced, prevW) else null
            currentSnippetTrigger = null
            currentSnippetExpansion = null
            currentWordTaps.clear()
            toolbarForcedOnNextWord = false
            manualShiftOff = false
            if (mode == 1 && activeTheme.autoReturnFromSymbols) {
                mode = 0
                panel = 0
                shift = 0
                updateAutoCaps(renderIfChanged = false)
                render()
                refreshT9()
                return
            }
            if (shift == 1) {
                shift = 0
                refreshShiftInPlace()
            }
            updateAutoCaps(renderIfChanged = true)
            refreshT9()
            return
        }

        val word = t9.extractTrailingWord(before)
        val (prev2, prev) = t9.extractPreviousTwoWords(before)
        val tapsSnap = activeTapsFor(word)?.toList()

        if (t9Cfg.enabled && word.isNotEmpty()) {
            val predKey = "$word\u0000$prev\u0000$prev2"
            val precomputed = if (cachedPredKey == predKey) cachedPredResult else null
            val res = precomputed ?: run {
                val cacheMatch = word.equals(systemSpellCacheWord, ignoreCase = true)
                val cachedSys = if (cacheMatch) systemSpellCache else emptyList()
                val cachedKnown = cacheMatch && systemSpellCacheKnown
                t9.predict(word, prev, tapsSnap, cachedSys, cachedKnown, prev2, t9Cfg)
            }
            val auto = if (t9Cfg.autoCorrect) res.autoCorrect else null
            if (auto != null && !auto.equals(word, ignoreCase = true)) {
                ic.deleteSurroundingText(word.length, 0)
                val replaced = "$auto "
                ic.commitText(replaced, 1)
                lastAutoCorrect = if (t9Cfg.undoAutoCorrectOnBackspace) AutoCorrectUndo(word, replaced, prev) else null
                if (t9Cfg.learn) {
                    if (auto.contains(' ')) {
                        val parts = auto.split(' ').filter { it.isNotEmpty() }
                        if (parts.size == 2) {
                            t9.learnWord(parts[0], prev, 1, explicit = false, prev2Word = prev2)
                            t9.learnWord(parts[1], parts[0], 1, explicit = false, prev2Word = prev)
                        }
                    } else if (!res.isSnippet) {
                        t9.learnWord(
                            rawWord = auto,
                            prevWord = prev,
                            weight = 1,
                            explicit = false,
                            prev2Word = prev2,
                            taps = tapsSnap,
                            calibrateTouch = t9Cfg.touchCalibration
                        )
                    }
                }
            } else {
                ic.commitText(" ", 1)
                lastAutoCorrect = null
                if (t9Cfg.learn && word.length >= 2) {
                    t9.learnWord(
                        rawWord = word,
                        prevWord = prev,
                        weight = 1,
                        explicit = false,
                        prev2Word = prev2,
                        taps = tapsSnap,
                        calibrateTouch = t9Cfg.touchCalibration
                    )
                }
            }
        } else {
            ic.commitText(" ", 1)
            lastAutoCorrect = null
        }

        currentWordTaps.clear()
        toolbarForcedOnNextWord = false
        manualShiftOff = false
        if (mode == 1 && activeTheme.autoReturnFromSymbols) {
            mode = 0
            panel = 0
            shift = 0
            updateAutoCaps(renderIfChanged = false)
            render()
            refreshT9()
            return
        }
        if (shift == 1) {
            shift = 0
            refreshShiftInPlace()
        }
        updateAutoCaps(renderIfChanged = true)
        refreshT9()
    }

    private fun commit(t: String, tap: TouchTap? = null) {
        if (Keyboard.isSpecial(t)) {
            exec(t)
            return
        }
        commitPendingMruKeyboard()
        if (translateMode) {
            if (translateQuery.length < 400) {
                translateQuery += t
            }
            translateError = null
            if (shift == 1) {
                shift = 0
                refreshShiftInPlace()
            }
            updateAutoCaps(renderIfChanged = true)
            renderTopStrip()
            val fastPunct = t == "." || t == "!" || t == "?" || t == "\n"
            scheduleLiveTranslation(delayMs = if (fastPunct) 180L else 480L)
            return
        }
        if (isIthkuilPanelActive()) {
            if (ithkuilQuery.length < 400) {
                ithkuilQuery += t
            }
            if (shift == 1) {
                shift = 0
                refreshShiftInPlace()
            }
            renderTopStrip()
            return
        }
        if (emojiSearchMode) {
            if (emojiSearchQuery.length < 36) {
                emojiSearchQuery += t
            }
            if (shift == 1) {
                shift = 0
                refreshShiftInPlace()
            }
            renderTopStrip()
            return
        }
        val ic = currentInputConnection ?: return
        quickPasteText = null
        lastAutoCorrect = null
        manualShiftOff = false
        toolbarForcedOnNextWord = false

        val isWordBoundaryPunct = t.length == 1 && !t9.isWordChar(t.codePointAt(0))
        if (isWordBoundaryPunct) {
            if (t9Cfg.learn && currentWord.length >= 2) {
                t9.learnWord(
                    rawWord = currentWord,
                    prevWord = currentPrevWord,
                    weight = 1,
                    explicit = false,
                    prev2Word = currentPrev2Word,
                    taps = activeTapsFor(currentWord)?.toList(),
                    calibrateTouch = t9Cfg.touchCalibration
                )
            }
            currentWordTaps.clear()
        } else if (tap != null && t.length == 1) {
            if (currentWord.isEmpty()) currentWordTaps.clear()
            if (currentWordTaps.size == currentWord.length) {
                currentWordTaps.add(tap)
            } else {
                currentWordTaps.clear()
            }
        } else {
            currentWordTaps.clear()
        }

        ic.commitText(t, 1)

        if (shift == 1) {
            shift = 0
            refreshShiftInPlace()
        }
        if (isWordBoundaryPunct) {
            updateAutoCaps(renderIfChanged = true)
        }
        refreshT9()
    }

    private fun switchToKeyboard(id: String, recordMru: Boolean = true) {
        dismissPop()
        hideKeyPreview(0L)
        handler.removeCallbacks(mruCommitTask)
        if (recordMru) {
            mruPendingCommitId = null
            mruCycleSnapshot = emptyList()
            mruCyclePos = 0
            store.setActive(id, recordMru = true)
        } else {
            store.setActive(id, recordMru = false)
            mruPendingCommitId = id
            handler.postDelayed(mruCommitTask, 2500L)
        }
        mode = 0
        letterPage = 0
        symPage = 0
        panel = 0
        shift = 0
        manualShiftOff = false
        lastAutoCorrect = null
        ithkuilQuery = ""
        load()
        updateAutoCaps(renderIfChanged = false)
        render()
        refreshT9()
    }

    private fun cycleKeyboard() {
        dismissPop()
        hideKeyPreview(0L)
        if (!store.smartGlobeSwitch()) {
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
            switchToKeyboard(next.id, recordMru = true)
            return
        }

        // Smart MRU switching:
        // - Single tap toggles between the 2 most recently used keyboards even if 50 are enabled.
        // - Rapid taps within 2.5s walk further down the MRU history (3rd, 4th, 5th...).
        // - Typing any key (or settling for 2.5s) promotes the chosen keyboard to MRU[0].
        val now = SystemClock.uptimeMillis()
        if (mruCycleSnapshot.size > 1 && mruPendingCommitId != null && now - mruCycleLastTapMs <= 2500L) {
            mruCyclePos = (mruCyclePos + 1) % mruCycleSnapshot.size
            mruCycleLastTapMs = now
            switchToKeyboard(mruCycleSnapshot[mruCyclePos], recordMru = false)
            return
        }

        val curId = kb?.id
        if (curId != null) store.recordKeyboardUsed(curId)
        val ordered = store.switchableKeyboardsInMruOrder()
        if (ordered.isEmpty()) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            return
        }
        val curIdx = ordered.indexOfFirst { it.id == curId }
        if (ordered.size == 1 && curIdx == 0) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            return
        }
        mruCycleSnapshot = ordered.map { it.id }
        mruCyclePos = if (curIdx == 0) 1 % mruCycleSnapshot.size else 0
        mruCycleLastTapMs = now
        switchToKeyboard(mruCycleSnapshot[mruCyclePos], recordMru = false)
    }

    private fun showKeyboardPicker(anchor: View) {
        dismissPop()
        hideKeyPreview(0L)
        val enabled = if (store.smartGlobeSwitch()) store.switchableKeyboardsInMruOrder() else store.switchableKeyboards()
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
        title.text = if (enabled.isNotEmpty()) tr("Клавиатуры ({0})", list.size) else tr("Все клавиатуры ({0})", list.size)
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
        val acc = activeTheme.accent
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

            row.setOnClickListener {
                vibrate(row)
                switchToKeyboard(item.id)
            }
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
        sysBtn.text = tr("⌨  Системная клавиатура")
        sysBtn.textSize = 14f
        sysBtn.setTextColor(0xFFD6DCEB.toInt())
        sysBtn.gravity = Gravity.CENTER
        sysBtn.setPadding(dp(10), dp(10), dp(10), dp(10))
        sysBtn.background = rounded(0xFF20242E.toInt(), 10)
        sysBtn.setOnClickListener {
            vibrate(sysBtn)
            dismissPop()
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
        footerBox.addView(sysBtn, LinearLayout.LayoutParams(MATCH, WRAP))
        footerBox.measure(wSpec, unspec)
        val footerH = footerBox.measuredHeight

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val rl0 = IntArray(2)
        root.getLocationOnScreen(rl0)
        val minY = rl0[1] + dp(2)
        val availAbove = maxOf(dp(100), loc[1] - rl0[1] - dp(8))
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
        if (mode == 1) {
            if (k.symbols.size <= 1) return
            val n = k.symbols.size
            symPage = ((symPage + delta) % n + n) % n
            render()
        } else {
            if (k.letterPages.size <= 1) return
            val n = k.letterPages.size
            letterPage = ((letterPage + delta) % n + n) % n
            render()
        }
    }

    private fun exec(t: String) {
        dismissPop()
        val ic = currentInputConnection
        when (t) {
            "{BS}" -> handleBackspace()
            "{SPACE}" -> handleSpace()
            "{ENTER}" -> {
                commitPendingMruKeyboard()
                if (translateMode) {
                    finishCurrentTranslatedSentence(appendNewline = translateQuery.isBlank())
                    return
                }
                if (isIthkuilPanelActive()) {
                    if (ithkuilQuery.isNotBlank()) {
                        if (ithkuilQuery.length < 400) ithkuilQuery += "\n"
                        renderTopStrip()
                        return
                    }
                }
                if (emojiSearchMode) {
                    emojiSearchMode = false
                    emojiSearchQuery = ""
                    render()
                    refreshT9()
                    return
                }
                if (ic == null) return
                lastAutoCorrect = null
                if (t9Cfg.learn && currentWord.length >= 2) t9.learnWord(currentWord, currentPrevWord, 1, explicit = false)
                currentWordTaps.clear()
                val ei = currentInputEditorInfo
                val action = if (ei != null) ei.imeOptions and EditorInfo.IME_MASK_ACTION else EditorInfo.IME_ACTION_NONE
                val noAction = ei == null || (ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0 ||
                        action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED
                if (noAction) ic.commitText("\n", 1) else ic.performEditorAction(action)
                manualShiftOff = false
                if (shift == 1) {
                    shift = 0
                    refreshShiftInPlace()
                }
                handler.post {
                    updateAutoCaps(renderIfChanged = true)
                    refreshT9()
                }
            }
            "{SHIFT}" -> {
                val now = SystemClock.uptimeMillis()
                val prev = shift
                shift = if (shift == 0) 1 else if (shift == 1 && now - lastShift < 400) 2 else 0
                lastShift = now
                manualShiftOff = (prev == 1 && shift == 0)
                refreshShiftInPlace()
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
            "{ABC}" -> {
                mode = 0
                panel = 0
                shift = 0
                manualShiftOff = false
                updateAutoCaps(renderIfChanged = false)
                render()
                refreshT9()
            }
            "{NEXT}" -> movePage(1)
            "{PREV}" -> movePage(-1)
            "{EMOJI}" -> { emojiSearchMode = false; emojiSearchQuery = ""; exitTranslateMode(rerender = false); panel = 1; render() }
            "{CLIP}" -> { emojiSearchMode = false; emojiSearchQuery = ""; exitTranslateMode(rerender = false); panel = 2; render() }
            "{KB}", "{SWITCH}" -> cycleKeyboard()
        }
    }
}
