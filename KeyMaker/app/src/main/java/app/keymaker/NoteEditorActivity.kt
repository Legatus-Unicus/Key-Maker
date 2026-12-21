package app.keymaker

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class NoteEditorActivity : Activity() {
    companion object {
        private val WORD_SIZES = intArrayOf(
            8, 9, 10, 11, 12, 14, 16, 18, 20, 22, 24, 26, 28, 32, 36, 48, 72
        )
        private val LINE_SPACINGS = floatArrayOf(0.9f, 1.0f, 1.15f, 1.3f, 1.5f, 1.75f, 2.0f, 2.5f)
        private const val MIN_SIZE = 6
        private const val MAX_SIZE = 120
        private const val MIN_ZOOM = 0.50f
        private const val MAX_ZOOM = 3.00f
        private const val MAX_UNDO = 40
        private const val MAX_UNDO_CHARS = 3_500_000
    }

    private class UndoState(
        val title: String,
        val docJson: String,
        val focusBlockId: String?,
        val selStart: Int,
        val selEnd: Int
    )

    /**
     * Strict fixed-height A4 page sheet (Word-style):
     * - ALWAYS measures to exact (pageW, pageH) and clips cleanly — never expands past A4, no red line!
     * - Measures children with UNSPECIFIED height so pagination sees exact natural bottoms without crushing views.
     * - Tapping empty paper area below the last block focuses or creates a trailing TextBlock cleanly.
     */
    private class A4PageLayout(
        ctx: Context,
        private val pageW: Int,
        private val pageH: Int
    ) : ViewGroup(ctx) {
        var onEmptyAreaTap: (() -> Unit)? = null
        private var lastChildBottom = 0
        private var downX = 0f
        private var downY = 0f
        private val tapSlop = ctx.dp(10).toFloat()

        init {
            clipChildren = true
            clipToPadding = true
        }

        override fun generateDefaultLayoutParams(): LayoutParams =
            MarginLayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

        override fun generateLayoutParams(p: LayoutParams?): LayoutParams =
            if (p is MarginLayoutParams) MarginLayoutParams(p) else MarginLayoutParams(p ?: generateDefaultLayoutParams())

        override fun checkLayoutParams(p: LayoutParams?): Boolean = p is MarginLayoutParams

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val innerW = maxOf(1, pageW - paddingLeft - paddingRight)
            val cwSpec = MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY)
            val chSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c.visibility == View.GONE) continue
                c.measure(cwSpec, chSpec)
            }
            setMeasuredDimension(pageW, pageH)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            var y = paddingTop
            val xLeft = paddingLeft
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c.visibility == View.GONE) continue
                val mlp = c.layoutParams as? MarginLayoutParams
                val topM = mlp?.topMargin ?: 0
                val botM = mlp?.bottomMargin ?: 0
                y += topM
                val cw = c.measuredWidth
                val ch = c.measuredHeight
                c.layout(xLeft, y, xLeft + cw, y + ch)
                y += ch + botM
            }
            lastChildBottom = y
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (onEmptyAreaTap == null) return super.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (hypot((ev.x - downX).toDouble(), (ev.y - downY).toDouble()) <= tapSlop &&
                        ev.y >= lastChildBottom - context.dp(6)
                    ) {
                        onEmptyAreaTap?.invoke()
                        return true
                    }
                }
            }
            return super.onTouchEvent(ev)
        }
    }

    private class ScaledContentWrapper(ctx: Context) : ViewGroup(ctx) {
        var zoomScale: Float = 1f
        var viewportWidth: Int = 0
        var viewportHeight: Int = 0
        var onScaledRectRequest: ((Rect, Boolean) -> Boolean)? = null
        private var lastMeasuredBaseW: Int = -1

        override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean {
            val cb = onScaledRectRequest ?: return false
            val scaled = Rect(
                (rectangle.left * zoomScale + child.translationX).roundToInt(),
                (rectangle.top * zoomScale + child.translationY).roundToInt(),
                (rectangle.right * zoomScale + child.translationX).roundToInt(),
                (rectangle.bottom * zoomScale + child.translationY).roundToInt()
            )
            return cb(scaled, immediate)
        }

        init {
            clipChildren = false
            clipToPadding = false
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val baseW = if (viewportWidth > 0) viewportWidth else MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
            val child = if (childCount > 0) getChildAt(0) else null
            if (child == null) {
                setMeasuredDimension(baseW, maxOf(0, viewportHeight))
                return
            }
            if (child.isLayoutRequested || lastMeasuredBaseW != baseW || child.measuredHeight == 0) {
                val cwSpec = MeasureSpec.makeMeasureSpec(baseW, MeasureSpec.EXACTLY)
                val chSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                child.measure(cwSpec, chSpec)
                lastMeasuredBaseW = baseW
            }
            val scaledW = maxOf(baseW, (child.measuredWidth * zoomScale).toInt())
            val scaledH = maxOf(viewportHeight, (child.measuredHeight * zoomScale).toInt())
            setMeasuredDimension(scaledW, scaledH)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val child = if (childCount > 0) getChildAt(0) else return
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            val scaledW = cw * zoomScale
            val hostW = r - l
            val offsetX = if (scaledW < hostW) ((hostW - scaledW) / 2f) else 0f
            child.layout(0, 0, cw, ch)
            child.pivotX = 0f
            child.pivotY = 0f
            child.scaleX = zoomScale
            child.scaleY = zoomScale
            child.translationX = offsetX
            child.translationY = 0f
        }
    }

    private inner class ZoomableWorkspace(ctx: Context) : FrameLayout(ctx) {
        private var scaleFactor = 1f
        private var pinchActive = false
        private var cancelSentForPinch = false
        private var userDragging = false
        private var allowAutoScrollUntil = 0L
        private var touchDownX = 0f
        private var touchDownY = 0f
        private val dragSlop = ctx.dp(8).toFloat()

        fun allowAutoScrollFor(durationMs: Long) {
            if (!userDragging && !pinchActive) {
                val until = SystemClock.uptimeMillis() + durationMs
                if (until > allowAutoScrollUntil) allowAutoScrollUntil = until
            }
        }

        fun canAutoScrollToCursor(): Boolean =
            !userDragging && !pinchActive && SystemClock.uptimeMillis() <= allowAutoScrollUntil

        // Always return 0 / false here so Android's unscaled ScrollView/HorizontalScrollView
        // NEVER miscalculates cursor Y/X under scaleX/scaleY and jumps to the top of the note!
        // Exact scaled cursor tracking is handled cleanly by wrapper.onScaledRectRequest below.
        val vScroll: ScrollView = object : ScrollView(ctx) {
            override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int = 0
            override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean = false
        }

        val hScroll: HorizontalScrollView = object : HorizontalScrollView(ctx) {
            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                if (scaleFactor <= 1.01f) return false
                return super.onInterceptTouchEvent(ev)
            }

            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(ev: MotionEvent): Boolean {
                if (scaleFactor <= 1.01f) return false
                return super.onTouchEvent(ev)
            }

            override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int = 0
            override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean = false
        }

        val wrapper = ScaledContentWrapper(ctx)
        val contentHost = LinearLayout(ctx)
        var onZoomChanged: ((Float) -> Unit)? = null

        private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                dismissPopup()
                pinchActive = true
                allowAutoScrollUntil = 0L
                vScroll.requestDisallowInterceptTouchEvent(true)
                hScroll.requestDisallowInterceptTouchEvent(true)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val prev = scaleFactor
                val next = (scaleFactor * detector.scaleFactor).coerceIn(MIN_ZOOM, MAX_ZOOM)
                if (abs(next - prev) > 0.002f) {
                    val ratio = next / prev
                    val fx = detector.focusX
                    val fy = detector.focusY
                    val targetScrollX = ((hScroll.scrollX + fx) * ratio - fx).toInt().coerceAtLeast(0)
                    val targetScrollY = ((vScroll.scrollY + fy) * ratio - fy).toInt().coerceAtLeast(0)
                    scaleFactor = next
                    wrapper.zoomScale = scaleFactor
                    wrapper.requestLayout()
                    hScroll.scrollTo(targetScrollX, 0)
                    vScroll.scrollTo(0, targetScrollY)
                    onZoomChanged?.invoke(scaleFactor)
                }
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                pinchActive = false
            }
        })

        init {
            contentHost.orientation = LinearLayout.VERTICAL
            contentHost.clipChildren = false
            contentHost.clipToPadding = false
            wrapper.onScaledRectRequest = { scaled, _ ->
                if (canAutoScrollToCursor()) {
                    val visH = vScroll.height
                    if (visH > 0) {
                        val curY = vScroll.scrollY
                        val padY = ctx.dp(24)
                        val edgeY = ctx.dp(8)
                        val maxY = (wrapper.height - visH).coerceAtLeast(0)
                        if (scaled.bottom > curY + visH - edgeY) {
                            val targetY = (scaled.bottom - visH + padY).coerceIn(0, maxY)
                            if (targetY != curY) vScroll.scrollTo(0, targetY)
                        } else if (scaled.top < curY + edgeY) {
                            val targetY = (scaled.top - padY).coerceIn(0, maxY)
                            if (targetY != curY) vScroll.scrollTo(0, targetY)
                        }
                    }
                    if (scaleFactor > 1.01f) {
                        val visW = hScroll.width
                        if (visW > 0) {
                            val curX = hScroll.scrollX
                            val padX = ctx.dp(28)
                            val edgeX = ctx.dp(8)
                            val maxX = (wrapper.width - visW).coerceAtLeast(0)
                            if (scaled.right > curX + visW - edgeX) {
                                val targetX = (scaled.right - visW + padX).coerceIn(0, maxX)
                                if (targetX != curX) hScroll.scrollTo(targetX, 0)
                            } else if (scaled.left < curX + edgeX) {
                                val targetX = (scaled.left - padX).coerceIn(0, maxX)
                                if (targetX != curX) hScroll.scrollTo(targetX, 0)
                            }
                        }
                    }
                }
                true
            }
            wrapper.addView(contentHost)

            hScroll.isHorizontalScrollBarEnabled = false
            hScroll.isFillViewport = false
            hScroll.overScrollMode = View.OVER_SCROLL_NEVER
            hScroll.addView(wrapper, LayoutParams(WRAP, WRAP))

            vScroll.isVerticalScrollBarEnabled = true
            vScroll.isFillViewport = false
            vScroll.addView(hScroll, LayoutParams(MATCH, WRAP))

            addView(vScroll, LayoutParams(MATCH, MATCH))
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && (wrapper.viewportWidth != w || wrapper.viewportHeight != h)) {
                wrapper.viewportWidth = w
                wrapper.viewportHeight = h
                wrapper.requestLayout()
            }
        }

        fun setZoom(z: Float) {
            allowAutoScrollUntil = 0L
            scaleFactor = z.coerceIn(MIN_ZOOM, MAX_ZOOM)
            wrapper.zoomScale = scaleFactor
            wrapper.requestLayout()
            if (scaleFactor <= 1.01f) hScroll.scrollTo(0, 0)
            onZoomChanged?.invoke(scaleFactor)
        }

        fun currentZoom(): Float = scaleFactor

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            scaleDetector.onTouchEvent(ev)
            if (ev.pointerCount >= 2 || scaleDetector.isInProgress) {
                if (!pinchActive) {
                    pinchActive = true
                    allowAutoScrollUntil = 0L
                    if (!cancelSentForPinch) {
                        cancelSentForPinch = true
                        val cancelEv = MotionEvent.obtain(ev)
                        cancelEv.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancelEv)
                        cancelEv.recycle()
                    }
                }
                return true
            }
            if (pinchActive) {
                if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                    pinchActive = false
                    cancelSentForPinch = false
                }
                return true
            }

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchDownX = ev.x
                    touchDownY = ev.y
                    userDragging = false
                    cancelSentForPinch = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!userDragging && hypot((ev.x - touchDownX).toDouble(), (ev.y - touchDownY).toDouble()) > dragSlop) {
                        // Immediately cancel any cursor auto-scroll the moment user begins scrolling with finger!
                        userDragging = true
                        allowAutoScrollUntil = 0L
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (userDragging) {
                        allowAutoScrollUntil = 0L
                    }
                    userDragging = false
                }
            }
            return super.dispatchTouchEvent(ev)
        }
    }

    private lateinit var store: Store
    private lateinit var note: Note
    private lateinit var doc: NoteDoc
    private lateinit var workspace: ZoomableWorkspace
    private lateinit var zoomPill: TextView

    // Compact single-row Top Bar (Back + Title + Read/View Mode + Undo/Redo + Menu)
    private lateinit var titleRow: LinearLayout
    private lateinit var titleEt: EditText
    private lateinit var readModeBtn: TextView
    private lateinit var undoBtn: TextView
    private lateinit var redoBtn: TextView

    // Bottom Bar (100% pure text formatting — rides above keyboard!)
    private lateinit var botDiv: View
    private lateinit var botHs: HorizontalScrollView
    private lateinit var headingBtn: TextView
    private lateinit var sizeBtn: TextView
    private lateinit var selFontBtn: TextView
    private lateinit var boldBtn: TextView
    private lateinit var italicBtn: TextView
    private lateinit var underBtn: TextView
    private lateinit var strikeBtn: TextView
    private lateinit var colorBtn: TextView
    private lateinit var lineSpacingBtn: TextView
    private lateinit var checkBtn: TextView
    private lateinit var bulletBtn: TextView
    private lateinit var numListBtn: TextView
    private lateinit var alignLeftBtn: TextView
    private lateinit var alignCenterBtn: TextView
    private lateinit var alignRightBtn: TextView

    private val textEditors = LinkedHashMap<String, NoteEditText>()
    private val editorBaseSize = HashMap<String, Int>()
    private val blockViews = HashMap<String, View>()
    private val tableGridViews = HashMap<String, TableGridView>()
    private val pageHeaders = ArrayList<LinearLayout>()
    private val pageCards = ArrayList<A4PageLayout>()
    private val pageLabels = ArrayList<TextView>()
    private var addPageBtnView: View? = null
    private val selectedTableCell = HashMap<String, Pair<Int, Int>>()
    private var resizingTableId: String? = null
    private var activeBlockId: String? = null
    private var activePageIdx: Int = 0
    private var pendingExportFormat: NoteExportFormat? = null
    private var pendingReplaceImageBlock: ImageBlock? = null
    private var activePopup: PopupWindow? = null
    private var paginating = false
    private var paginationBurstCount = 0
    private var pendingAllowPullUp = false
    private var readMode = false
    private var deleted = false

    private fun cellEditorId(tableId: String, r: Int, c: Int): String = "tbl:$tableId:$r:$c"

    private fun defaultSizeFor(ed: NoteEditText): Int {
        val id = blockIdOf(ed)
        return (if (id != null) editorBaseSize[id] else null) ?: note.size.toInt()
    }

    // Persistent per-line styles (survive erasing to empty, cursor movement, page transitions & save/reopen)
    private val blockLineStyles = HashMap<String, HashMap<Int, CursorStyle>>()
    // Mid-line cursor override (only for cursor placed inside an already non-empty line)
    private var midLineBlockId: String? = null
    private var midLineCursorPos: Int = -1
    private var midLineStyle: CursorStyle? = null
    private var applyingPendingNow = false

    // Undo / Redo history & background photo worker
    private val uiHandler = Handler(Looper.getMainLooper())
    private val imgExecutor = Executors.newSingleThreadExecutor()
    private val undoStack = ArrayDeque<UndoState>()
    private val redoStack = ArrayDeque<UndoState>()
    private var currentCommittedState: UndoState? = null
    private var suppressHistory = false
    private val typingCommitTask = Runnable { commitTypingCheckpoint() }
    private val paginationTask = Runnable {
        val allowPull = pendingAllowPullUp
        pendingAllowPullUp = false
        runFullPaginationPass(allowPullUp = allowPull)
    }

    private fun schedulePaginationPass(
        resetBurst: Boolean = true,
        delayMs: Long = 0L,
        allowPullUp: Boolean = true
    ) {
        if (readMode || !note.pagedMode || paginating) return
        if (resetBurst) paginationBurstCount = 0
        if (allowPullUp) pendingAllowPullUp = true
        uiHandler.removeCallbacks(paginationTask)
        if (delayMs > 0L) {
            uiHandler.postDelayed(paginationTask, delayMs)
        } else {
            uiHandler.post(paginationTask)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initTheme()
        window.statusBarColor = C.SURFACE
        window.navigationBarColor = C.SURFACE
        store = Store(this)
        val id = intent.getStringExtra("id") ?: run { finish(); return }
        val initFolderId = intent.getStringExtra("folderId")?.ifEmpty { null }
        val globalStyle = store.globalNoteStyle()
        val existing = store.note(id)
        val initPagedExtra = if (intent.hasExtra("pagedMode")) {
            intent.getBooleanExtra("pagedMode", false)
        } else {
            globalStyle.defaultLayoutMode == 1
        }

        note = if (existing != null) {
            if (!existing.customStyle) {
                existing.bg = globalStyle.bg
                existing.fg = globalStyle.fg
                existing.size = globalStyle.size
                existing.font = globalStyle.font
                existing.lineSpacing = globalStyle.lineSpacing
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
                folderId = initFolderId,
                pagedMode = initPagedExtra,
                docJson = "",
                lineSpacing = globalStyle.lineSpacing
            )
        }
        doc = NoteDoc.fromNote(note)
        doc.ensureNotEmpty()
        readMode = savedInstanceState?.getBoolean("readMode", false) ?: false

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)

        // ==================== 1. CLEAN SINGLE-ROW TOP BAR ====================
        titleRow = LinearLayout(this)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL
        titleRow.setBackgroundColor(C.SURFACE)
        titleRow.elevation = dp(3).toFloat()
        titleRow.setPadding(dp(8), dp(7), dp(8), dp(7))

        val backBtn = iconSquareBtn("←") { finish() }
        titleRow.addView(backBtn, LinearLayout.LayoutParams(dp(34), dp(36)).apply { rightMargin = dp(6) })

        titleEt = EditText(this)
        titleEt.hint = tr("Название заметки")
        titleEt.setText(note.title)
        titleEt.textSize = 16.5f
        titleEt.setTypeface(titleEt.typeface, Typeface.BOLD)
        titleEt.setTextColor(C.TEXT)
        titleEt.setHintTextColor(C.MUTED)
        titleEt.setSingleLine(true)
        titleEt.ellipsize = TextUtils.TruncateAt.END
        titleEt.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        titleEt.gravity = Gravity.CENTER_VERTICAL
        titleEt.includeFontPadding = false
        titleEt.background = roundedStroke(C.SURFACE2, C.BORDER, 11, 1)
        titleEt.setPadding(dp(10), 0, dp(10), 0)
        titleEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(cs: CharSequence?, s: Int, c: Int, a: Int) {}
            override fun onTextChanged(cs: CharSequence?, s: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) {
                note.title = e?.toString() ?: ""
                if (!suppressHistory) scheduleTypingCheckpoint()
            }
        })
        titleRow.addView(titleEt, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) })

        readModeBtn = iconSquareBtn("📖") { toggleReadMode() }
        readModeBtn.textSize = 16.5f
        titleRow.addView(readModeBtn, LinearLayout.LayoutParams(dp(34), dp(36)).apply { rightMargin = dp(3) })

        undoBtn = iconSquareBtn("↶") { performUndo() }
        titleRow.addView(undoBtn, LinearLayout.LayoutParams(dp(34), dp(36)).apply { rightMargin = dp(3) })

        redoBtn = iconSquareBtn("↷") { performRedo() }
        titleRow.addView(redoBtn, LinearLayout.LayoutParams(dp(34), dp(36)).apply { rightMargin = dp(3) })

        val moreBtn = iconSquareBtn("⋮") { openDocumentMenu() }
        titleRow.addView(moreBtn, LinearLayout.LayoutParams(dp(34), dp(36)))

        root.addView(titleRow, LinearLayout.LayoutParams(MATCH, dp(54)))

        val topDiv = View(this)
        topDiv.setBackgroundColor(C.BORDER)
        root.addView(topDiv, LinearLayout.LayoutParams(MATCH, dp(1)))

        // ==================== 2. ZOOMABLE WORKSPACE ====================
        val stageFrame = FrameLayout(this)
        workspace = ZoomableWorkspace(this)
        stageFrame.addView(workspace, FrameLayout.LayoutParams(MATCH, MATCH))

        zoomPill = TextView(this)
        zoomPill.textSize = 12f
        zoomPill.setTypeface(zoomPill.typeface, Typeface.BOLD)
        zoomPill.setTextColor(contrast(C.BLUE))
        zoomPill.setPadding(dp(11), dp(6), dp(11), dp(6))
        zoomPill.background = rounded(withAlpha(C.BLUE, 88), 16)
        zoomPill.elevation = dp(6).toFloat()
        zoomPill.visibility = View.GONE
        zoomPill.setOnClickListener { workspace.setZoom(1f) }
        val zlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END)
        zlp.setMargins(0, 0, dp(12), dp(12))
        stageFrame.addView(zoomPill, zlp)

        workspace.onZoomChanged = { z ->
            val pct = (z * 100f).toInt()
            if (abs(pct - 100) <= 1) {
                zoomPill.visibility = View.GONE
            } else {
                zoomPill.text = "$pct%  ↺"
                zoomPill.visibility = View.VISIBLE
            }
        }

        root.addView(stageFrame, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // ==================== 3. BOTTOM BAR: PURE TEXT FORMATTING ====================
        botDiv = View(this)
        botDiv.setBackgroundColor(C.BORDER)
        root.addView(botDiv, LinearLayout.LayoutParams(MATCH, dp(1)))

        val botBar = LinearLayout(this)
        botBar.orientation = LinearLayout.HORIZONTAL
        botBar.gravity = Gravity.CENTER_VERTICAL
        botBar.setPadding(dp(6), dp(8), dp(6), dp(8))

        fun addFmt(v: View) {
            val flp = LinearLayout.LayoutParams(WRAP, dp(38))
            flp.setMargins(dp(3), 0, dp(3), 0)
            botBar.addView(v, flp)
        }

        headingBtn = fmtBtn("H ▾", Typeface.BOLD, 0) { showHeadingPopup(headingBtn) }
        headingBtn.minWidth = dp(46)
        addFmt(headingBtn)

        sizeBtn = fmtBtn("", Typeface.BOLD, 0) { showTextSizePopup(sizeBtn) }
        sizeBtn.minWidth = dp(52)
        addFmt(sizeBtn)

        selFontBtn = fmtBtn("Aa ▾", Typeface.BOLD, 0) { pickSelectionFont() }
        selFontBtn.minWidth = dp(54)
        addFmt(selFontBtn)

        boldBtn = fmtBtn("B", Typeface.BOLD, 0) { toggleInlineStyle("b") }
        italicBtn = fmtBtn("I", Typeface.ITALIC, 0) { toggleInlineStyle("i") }
        underBtn = fmtBtn("U", Typeface.NORMAL, Paint.UNDERLINE_TEXT_FLAG) { toggleInlineStyle("u") }
        strikeBtn = fmtBtn("S", Typeface.NORMAL, Paint.STRIKE_THRU_TEXT_FLAG) { toggleInlineStyle("x") }
        addFmt(boldBtn)
        addFmt(italicBtn)
        addFmt(underBtn)
        addFmt(strikeBtn)

        colorBtn = fmtBtn("A●", Typeface.BOLD, 0) { pickTextColor() }
        addFmt(colorBtn)

        lineSpacingBtn = fmtBtn("↕ ▾", Typeface.BOLD, 0) { showLineSpacingPopup(lineSpacingBtn) }
        lineSpacingBtn.minWidth = dp(54)
        addFmt(lineSpacingBtn)

        fun runListToggle(kind: Int) {
            withActiveEditor { ed ->
                val bId = blockIdOf(ed)
                val s = selS(ed)
                val e = selE(ed)
                val wasEmpty = (s == e && isLineEmptyAt(ed.text, s))
                val emptySt = if (wasEmpty && bId != null) resolveEmptyLineStyle(ed, bId, activePageIdx, lineIndexAt(ed.text, s)) else null
                recordBeforeDiscreteChange()
                suppressHistory = true
                val inserted = when (kind) {
                    1 -> RichText.toggleChecklist(ed.text, s, e)
                    2 -> RichText.toggleList(ed.text, s, e, false)
                    else -> RichText.toggleList(ed.text, s, e, true)
                }
                if (wasEmpty && inserted != null) {
                    val (ms, me) = inserted
                    if (emptySt != null && !emptySt.isEmpty()) {
                        RichText.applyCursorStyle(ed.text, ms, me, emptySt, defaultSizeFor(ed), note.font, note.lineSpacing) { store.typeface(it) }
                    }
                    ed.setSelection(me.coerceAtMost(ed.text.length))
                }
                RichText.refreshTaskSpans(ed.text, C.PURPLE, note.fg)
                suppressHistory = false
                syncEmptyCursorAppearance(ed, bId ?: "", activePageIdx)
                finalizeDiscreteChange()
            }
        }

        checkBtn = fmtBtn("☑", Typeface.NORMAL, 0) { runListToggle(1) }
        bulletBtn = fmtBtn("•", Typeface.NORMAL, 0) { runListToggle(2) }
        numListBtn = fmtBtn("1.", Typeface.NORMAL, 0) { runListToggle(3) }
        addFmt(checkBtn)
        addFmt(bulletBtn)
        addFmt(numListBtn)

        addFmt(fmtBtn("←Tab", Typeface.BOLD, 0) {
            withActiveEditor { ed ->
                recordBeforeDiscreteChange()
                suppressHistory = true
                val (ns, ne) = RichText.outdent(ed.text, selS(ed), selE(ed))
                RichText.refreshTaskSpans(ed.text, C.PURPLE, note.fg)
                ed.setSelection(ns, ne)
                suppressHistory = false
                finalizeDiscreteChange()
            }
        })
        addFmt(fmtBtn("Tab→", Typeface.BOLD, 0) {
            withActiveEditor { ed ->
                recordBeforeDiscreteChange()
                suppressHistory = true
                val (ns, ne) = RichText.indent(ed.text, selS(ed), selE(ed))
                RichText.refreshTaskSpans(ed.text, C.PURPLE, note.fg)
                ed.setSelection(ns, ne)
                suppressHistory = false
                finalizeDiscreteChange()
            }
        })

        alignLeftBtn = fmtBtn("⇤", Typeface.NORMAL, 0) { align(Layout.Alignment.ALIGN_NORMAL) }
        alignCenterBtn = fmtBtn("↔", Typeface.NORMAL, 0) { align(Layout.Alignment.ALIGN_CENTER) }
        alignRightBtn = fmtBtn("⇥", Typeface.NORMAL, 0) { align(Layout.Alignment.ALIGN_OPPOSITE) }
        addFmt(alignLeftBtn)
        addFmt(alignCenterBtn)
        addFmt(alignRightBtn)

        botHs = HorizontalScrollView(this)
        botHs.isHorizontalScrollBarEnabled = false
        botHs.setBackgroundColor(C.SURFACE)
        botHs.elevation = dp(6).toFloat()
        botHs.addView(botBar, FrameLayout.LayoutParams(WRAP, MATCH))
        root.addView(botHs, LinearLayout.LayoutParams(MATCH, dp(54)))

        setContentView(root)
        applyReadModeChrome()
        rebuildWorkspace(preserveScroll = false)
        currentCommittedState = captureStateNow()
        updateUndoRedoButtons()
        updateFormatToolbar()
    }

    private fun iconSquareBtn(symbol: String, onClick: () -> Unit): TextView {
        val b = TextView(this)
        b.text = symbol
        b.textSize = 19f
        b.setTypeface(b.typeface, Typeface.BOLD)
        b.setTextColor(C.TEXT)
        b.gravity = Gravity.CENTER
        b.background = roundedStroke(C.SURFACE2, C.BORDER, 11, 1)
        b.setOnClickListener { onClick() }
        b.pressable(0.92f)
        return b
    }

    private fun fmtBtn(text: String, style: Int, flags: Int, act: () -> Unit): TextView {
        val b = TextView(this)
        b.text = text
        b.textSize = 13.5f
        b.setTypeface(null, style)
        b.setTextColor(C.TEXT)
        b.gravity = Gravity.CENTER
        b.includeFontPadding = false
        b.maxLines = 1
        b.minWidth = dp(38)
        b.setPadding(dp(10), 0, dp(10), 0)
        b.background = roundedStroke(C.SURFACE2, C.BORDER, 11, 1)
        if (flags != 0) b.paintFlags = b.paintFlags or flags
        b.isClickable = true
        b.setOnClickListener { act() }
        b.pressable(0.93f)
        return b
    }

    private fun setFmtHighlight(btn: TextView, active: Boolean) {
        if (btn.tag == active) return
        btn.tag = active
        if (active) {
            btn.background = rounded(C.BLUE, 11)
            btn.setTextColor(contrast(C.BLUE))
        } else {
            btn.background = roundedStroke(C.SURFACE2, C.BORDER, 11, 1)
            btn.setTextColor(C.TEXT)
        }
    }

    private fun fmtSpacing(v: Float): String {
        val s = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
        return "${s}×"
    }

    // ==================== PERSISTENT PER-LINE & CASCADING STYLE ENGINE ====================
    private fun clearPendingTyping() {
        midLineBlockId = null
        midLineCursorPos = -1
        midLineStyle = null
    }

    private fun lineIndexAt(cs: CharSequence, pos: Int): Int {
        val lim = pos.coerceIn(0, cs.length)
        var cnt = 0
        for (i in 0 until lim) if (cs[i] == '\n') cnt++
        return cnt
    }

    private fun lineBoundsAt(cs: CharSequence, pos: Int): Pair<Int, Int> {
        val p = pos.coerceIn(0, cs.length)
        var st = p
        while (st > 0 && cs[st - 1] != '\n') st--
        var en = p
        while (en < cs.length && cs[en] != '\n') en++
        return st to en
    }

    private fun isLineEmptyAt(cs: CharSequence, pos: Int): Boolean {
        val (st, en) = lineBoundsAt(cs, pos)
        return st == en
    }

    private fun lineBoundsForIndex(cs: CharSequence, lineIdx: Int): Pair<Int, Int>? {
        if (lineIdx < 0) return null
        var curLine = 0
        var start = 0
        val len = cs.length
        while (curLine < lineIdx && start <= len) {
            var nl = -1
            for (i in start until len) {
                if (cs[i] == '\n') { nl = i; break }
            }
            if (nl < 0) return null
            start = nl + 1
            curLine++
        }
        var end = start
        while (end < len && cs[end] != '\n') end++
        return start to end
    }

    private fun captureCompleteStyleAtChar(ed: Editable, charPos: Int, baseSizeSp: Int): CursorStyle {
        val st = RichText.captureCharStyle(ed, charPos, note.lineSpacing)
        if (st.size == null) st.size = baseSizeSp
        if (!st.fontSet) {
            st.fontSet = true
            st.fontName = note.font
        }
        if (st.bold == null) st.bold = false
        if (st.italic == null) st.italic = false
        if (st.under == null) st.under = false
        if (st.strike == null) st.strike = false
        if (st.align == null) st.align = Layout.Alignment.ALIGN_NORMAL
        return st
    }

    private fun getOrCreateLineStyle(editorId: String, lineIdx: Int): CursorStyle =
        blockLineStyles.getOrPut(editorId) { HashMap() }.getOrPut(lineIdx) { CursorStyle() }

    /**
     * Returns the mutable CursorStyle target for cursor position `pos` when s == e:
     * - If cursor is on an empty line -> stored permanently in blockLineStyles[editorId][lineIdx]
     *   (survives cursor moves away & back, cascades down to all empty lines below, and persists on save!).
     * - If cursor is inside a non-empty line -> stored in midLineStyle for typing right at that spot.
     */
    private fun styleTargetAtCursor(ed: NoteEditText, editorId: String, pos: Int): CursorStyle {
        return if (isLineEmptyAt(ed.text, pos)) {
            clearPendingTyping()
            getOrCreateLineStyle(editorId, lineIndexAt(ed.text, pos))
        } else {
            if (midLineBlockId != editorId || midLineCursorPos != pos || midLineStyle == null) {
                midLineBlockId = editorId
                midLineCursorPos = pos
                midLineStyle = CursorStyle()
            }
            midLineStyle!!
        }
    }

    private fun findPrecedingBlockStyle(editorId: String, pageIdx: Int, baseSizeSp: Int): CursorStyle? {
        if (editorId.startsWith("tbl:")) return null
        // Walk backwards across TextBlocks on current page and previous pages
        var foundSelf = false
        for (p in pageIdx downTo 0) {
            if (p !in doc.pages.indices) continue
            val blocks = doc.pages[p].blocks
            for (bIdx in blocks.indices.reversed()) {
                val blk = blocks[bIdx]
                if (!foundSelf) {
                    if (blk.id == editorId) foundSelf = true
                    continue
                }
                if (blk is TextBlock) {
                    val prevEd = textEditors[blk.id]
                    if (prevEd != null) {
                        val txt = prevEd.text
                        val totalLines = lineIndexAt(txt, txt.length)
                        var acc = CursorStyle()
                        for (k in totalLines downTo 0) {
                            val bounds = lineBoundsForIndex(txt, k) ?: continue
                            if (bounds.second > bounds.first) {
                                val charSt = captureCompleteStyleAtChar(txt, bounds.second - 1, baseSizeSp)
                                acc = acc.mergeFallback(charSt, includeHeading = false)
                                return acc
                            } else {
                                blockLineStyles[blk.id]?.get(k)?.let { ls ->
                                    acc = acc.mergeFallback(ls, includeHeading = false)
                                }
                            }
                        }
                        if (!acc.isEmpty()) return acc
                    }
                }
            }
        }
        return null
    }

    /**
     * Resolves the complete effective style at an empty line `lineIdx` inside `ed`:
     * 1. Explicit style set directly on `lineIdx` (including Heading)
     * 2. Cascaded style from nearest preceding empty styled line OR end of nearest non-empty line above
     * 3. Cascaded style from preceding TextBlock / previous A4 page
     */
    private fun resolveEmptyLineStyle(ed: NoteEditText, editorId: String, pageIdx: Int, lineIdx: Int): CursorStyle {
        val baseSizeSp = defaultSizeFor(ed)
        var acc = blockLineStyles[editorId]?.get(lineIdx)?.copy() ?: CursorStyle()
        val txt = ed.text
        var hitRealText = false

        for (k in (lineIdx - 1) downTo 0) {
            val bounds = lineBoundsForIndex(txt, k) ?: continue
            if (bounds.second > bounds.first) {
                val charSt = captureCompleteStyleAtChar(txt, bounds.second - 1, baseSizeSp)
                acc = acc.mergeFallback(charSt, includeHeading = false)
                hitRealText = true
                break
            } else {
                blockLineStyles[editorId]?.get(k)?.let { prevLs ->
                    acc = acc.mergeFallback(prevLs, includeHeading = false)
                }
            }
        }

        if (!hitRealText) {
            findPrecedingBlockStyle(editorId, pageIdx, baseSizeSp)?.let { prevBlkSt ->
                acc = acc.mergeFallback(prevBlkSt, includeHeading = false)
            }
        }
        return acc
    }

    /**
     * Resolves the effective CursorStyle at cursor `(s, e)` when `s == e`, combining midLineStyle or empty-line cascade.
     */
    private fun resolveActiveCursorStyle(ed: NoteEditText, editorId: String, pageIdx: Int, pos: Int): CursorStyle? {
        if (midLineBlockId == editorId && midLineCursorPos == pos && midLineStyle != null) {
            return midLineStyle
        }
        if (isLineEmptyAt(ed.text, pos)) {
            return resolveEmptyLineStyle(ed, editorId, pageIdx, lineIndexAt(ed.text, pos))
        }
        return null
    }

    private fun headingScaleFor(level: Int): Float = when (level) {
        1 -> 1.58f
        2 -> 1.35f
        3 -> 1.18f
        4 -> 1.07f
        else -> 1f
    }

    /**
     * Ensures that an empty note sheet (hint "Пишите здесь…" + cursor) AND any empty line after Enter
     * immediately match the selected text size, heading scale, and font!
     */
    private fun syncEmptyCursorAppearance(ed: NoteEditText, editorId: String, pageIdx: Int) {
        val baseSp = defaultSizeFor(ed)
        val scaledDensity = resources.displayMetrics.scaledDensity
        val basePx = baseSp * scaledDensity
        val editable = ed.text
        val curPos = selS(ed).coerceIn(0, editable.length)
        var needReflow = false

        val prevApplying = applyingPendingNow
        applyingPendingNow = true
        try {
            // 1. If cursor is on an INTERIOR empty line (its char at curPos is '\n'), stamp its exact size on that '\n'
            if (curPos < editable.length && isLineEmptyAt(editable, curPos) && editable[curPos] == '\n') {
                val lineIdx = lineIndexAt(editable, curPos)
                val eff = resolveEmptyLineStyle(ed, editorId, pageIdx, lineIdx)
                val targetSp = when {
                    eff.heading != null && eff.heading!! in 1..4 -> (baseSp * headingScaleFor(eff.heading!!)).roundToInt()
                    eff.size != null -> eff.size!!
                    else -> baseSp
                }.coerceIn(MIN_SIZE, MAX_SIZE)
                RichText.setEmptyNewlineSize(editable, curPos, targetSp)
                needReflow = true
            }

            // 2. Determine the exact size needed for ed.textSize (controls hint "Пишите здесь…" + empty-doc cursor + trailing empty line cursor after '\n')
            val isWholeEmpty = editable.isEmpty()
            val endsWithEmptyLine = editable.isNotEmpty() && editable[editable.length - 1] == '\n'

            val desiredPaintSp: Float = if (isWholeEmpty || endsWithEmptyLine) {
                val trailingLineIdx = lineIndexAt(editable, editable.length)
                val eff = resolveEmptyLineStyle(ed, editorId, pageIdx, trailingLineIdx)
                when {
                    eff.heading != null && eff.heading!! in 1..4 -> (baseSp * headingScaleFor(eff.heading!!)).coerceIn(MIN_SIZE.toFloat(), MAX_SIZE.toFloat())
                    eff.size != null -> eff.size!!.toFloat().coerceIn(MIN_SIZE.toFloat(), MAX_SIZE.toFloat())
                    else -> baseSp.toFloat()
                }
            } else {
                baseSp.toFloat()
            }

            val desiredPx = desiredPaintSp * scaledDensity
            if (abs(ed.textSize - desiredPx) > 0.5f) {
                if (editable.isNotEmpty()) {
                    // Lock existing unspanned characters & headings before altering ed.textSize so earlier lines NEVER change!
                    RichText.lockUnspannedTextAtBaseSize(editable, baseSp, basePx)
                }
                ed.textSize = desiredPaintSp
                needReflow = true
            }

            // 3. If sheet is empty and has the placeholder hint "Пишите здесь…", also reflect chosen font & alignment!
            if (isWholeEmpty && !editorId.startsWith("tbl:")) {
                val eff0 = resolveEmptyLineStyle(ed, editorId, pageIdx, 0)
                val al = eff0.align ?: Layout.Alignment.ALIGN_NORMAL
                val desiredG = Gravity.TOP or gravityForAlign(al)
                if (ed.gravity != desiredG) ed.gravity = desiredG

                val curHintStr = ed.hint?.toString() ?: ""
                if (curHintStr.isNotEmpty()) {
                    val hintSp = android.text.SpannableString(curHintStr)
                    val targetSp = desiredPaintSp.roundToInt().coerceIn(MIN_SIZE, MAX_SIZE)
                    hintSp.setSpan(android.text.style.AbsoluteSizeSpan(targetSp, true), 0, hintSp.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (eff0.fontSet) {
                        val tf = if (eff0.fontName != null) store.typeface(eff0.fontName) else Typeface.DEFAULT
                        hintSp.setSpan(CustomFontSpan(eff0.fontName, tf), 0, hintSp.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    ed.hint = hintSp
                }
            }
        } finally {
            applyingPendingNow = prevApplying
        }
        if (needReflow) forceReflow(ed)
    }

    private fun shiftLineStyles(editorId: String, editLine: Int, removedNl: Int, addedNl: Int) {
        val map = blockLineStyles[editorId] ?: return
        if (map.isEmpty() || (removedNl == 0 && addedNl == 0)) return
        val delta = addedNl - removedNl
        val next = HashMap<Int, CursorStyle>(map.size)
        for ((k, v) in map) {
            when {
                k <= editLine -> next[k] = v
                k <= editLine + removedNl -> { /* deleted line */ }
                else -> {
                    val nk = k + delta
                    if (nk >= 0) next[nk] = v
                }
            }
        }
        blockLineStyles[editorId] = next
    }

    private fun toggleInlineStyle(kind: String) {
        val ed = activeEditor() ?: return
        val s = selS(ed)
        val e = selE(ed)
        if (s != e) {
            recordBeforeDiscreteChange()
            RichText.toggle(ed.text, s, e, kind)
            ed.setSelection(s, e)
            finalizeDiscreteChange()
            return
        }
        val bId = blockIdOf(ed) ?: return
        val resolved = resolveActiveCursorStyle(ed, bId, activePageIdx, s)
        val curOn = when (kind) {
            "b" -> resolved?.bold ?: RichText.hasStyle(ed.text, s, s, "b")
            "i" -> resolved?.italic ?: RichText.hasStyle(ed.text, s, s, "i")
            "u" -> resolved?.under ?: RichText.hasStyle(ed.text, s, s, "u")
            "x" -> resolved?.strike ?: RichText.hasStyle(ed.text, s, s, "x")
            else -> false
        }
        val target = styleTargetAtCursor(ed, bId, s)
        when (kind) {
            "b" -> target.bold = !curOn
            "i" -> target.italic = !curOn
            "u" -> target.under = !curOn
            "x" -> target.strike = !curOn
        }
        updateFormatToolbar()
    }

    private fun forceReflow(ed: NoteEditText) {
        val s = selS(ed)
        val e = selE(ed)
        // Forces TextView.nullLayouts() -> DynamicLayout rebuilds line heights IMMEDIATELY without losing focus/keyboard/scroll!
        ed.setLineSpacing(0.01f, note.lineSpacing)
        ed.setLineSpacing(0f, note.lineSpacing)
        val len = ed.text.length
        ed.setSelection(s.coerceIn(0, len), e.coerceIn(0, len))
        ed.requestLayout()
        ed.invalidate()
    }

    // ==================== UNDO / REDO ENGINE ====================
    private fun captureStateNow(): UndoState {
        syncEditorsToDoc()
        val ed = activeEditor()
        val s = if (ed != null) selS(ed) else 0
        val e = if (ed != null) selE(ed) else 0
        return UndoState(note.title, doc.toJson(), activeBlockId, s, e)
    }

    private fun trimUndoStack(stack: ArrayDeque<UndoState>) {
        while (stack.size > MAX_UNDO) stack.removeFirst()
        var totalChars = 0
        for (u in stack) totalChars += u.docJson.length + u.title.length
        while (stack.size > 5 && totalChars > MAX_UNDO_CHARS) {
            val rem = stack.removeFirst()
            totalChars -= (rem.docJson.length + rem.title.length)
        }
    }

    private fun pushToUndo(st: UndoState) {
        if (undoStack.lastOrNull()?.let { it.title == st.title && it.docJson == st.docJson } == true) return
        undoStack.addLast(st)
        trimUndoStack(undoStack)
    }

    private fun commitTypingCheckpoint() {
        uiHandler.removeCallbacks(typingCommitTask)
        uiHandler.removeCallbacks(paginationTask)
        if (suppressHistory) return
        val now = captureStateNow()
        val prev = currentCommittedState
        if (prev != null && (prev.title != now.title || prev.docJson != now.docJson)) {
            pushToUndo(prev)
            redoStack.clear()
        }
        currentCommittedState = now
        updateUndoRedoButtons()
    }

    private fun scheduleTypingCheckpoint() {
        if (suppressHistory) return
        uiHandler.removeCallbacks(typingCommitTask)
        uiHandler.postDelayed(typingCommitTask, 450L)
    }

    private fun recordBeforeDiscreteChange() {
        commitTypingCheckpoint()
    }

    private fun finalizeDiscreteChange() {
        val now = captureStateNow()
        val prev = currentCommittedState
        if (prev != null && (prev.title != now.title || prev.docJson != now.docJson)) {
            pushToUndo(prev)
            redoStack.clear()
        }
        currentCommittedState = now
        updateUndoRedoButtons()
        updateFormatToolbar()
    }

    private fun updateUndoRedoButtons() {
        if (!::undoBtn.isInitialized) return
        val canUndo = undoStack.isNotEmpty()
        val canRedo = redoStack.isNotEmpty()
        undoBtn.alpha = if (canUndo) 1f else 0.34f
        undoBtn.isEnabled = canUndo
        redoBtn.alpha = if (canRedo) 1f else 0.34f
        redoBtn.isEnabled = canRedo
    }

    private fun applyUndoState(st: UndoState) {
        clearPendingTyping()
        suppressHistory = true
        uiHandler.removeCallbacks(typingCommitTask)
        note.title = st.title
        if (titleEt.text.toString() != st.title) {
            titleEt.setText(st.title)
            titleEt.setSelection(titleEt.text.length)
        }
        note.docJson = st.docJson
        doc = NoteDoc.fromNote(note)
        doc.ensureNotEmpty()
        rebuildWorkspace(focusBlockId = st.focusBlockId, focusCursorPos = st.selStart, preserveScroll = true)
        val ed = st.focusBlockId?.let { textEditors[it] } ?: activeEditor()
        if (ed != null) {
            val cs = st.selStart.coerceIn(0, ed.text.length)
            val ce = st.selEnd.coerceIn(cs, ed.text.length)
            ed.setSelection(cs, ce)
        }
        currentCommittedState = st
        suppressHistory = false
        updateUndoRedoButtons()
        updateFormatToolbar()
    }

    private fun performUndo() {
        dismissPopup()
        commitTypingCheckpoint()
        if (undoStack.isEmpty()) return
        val cur = captureStateNow()
        val target = undoStack.removeLast()
        redoStack.addLast(cur)
        trimUndoStack(redoStack)
        applyUndoState(target)
    }

    private fun performRedo() {
        dismissPopup()
        uiHandler.removeCallbacks(typingCommitTask)
        if (redoStack.isEmpty()) return
        val cur = captureStateNow()
        val target = redoStack.removeLast()
        pushToUndo(cur)
        applyUndoState(target)
    }

    // ==================== INLINE ANCHORED POPUPS (NEVER CLOSE KEYBOARD!) ====================
    private fun dismissPopup() {
        activePopup?.dismiss()
        activePopup = null
    }

    private fun showAnchorPopup(
        anchor: View,
        content: View,
        widthDp: Int,
        maxHeightDp: Int,
        preferAbove: Boolean
    ): PopupWindow {
        dismissPopup()
        val wrap = FrameLayout(this)
        wrap.background = roundedStroke(C.SURFACE, C.BORDER, 16, 1)
        wrap.elevation = dp(12).toFloat()
        wrap.setPadding(dp(4), dp(4), dp(4), dp(4))
        wrap.addView(content, FrameLayout.LayoutParams(MATCH, WRAP))

        val wPx = dp(widthDp)
        val maxHPx = dp(maxHeightDp)
        wrap.measure(
            View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHPx, View.MeasureSpec.AT_MOST)
        )
        val hPx = wrap.measuredHeight.coerceAtMost(maxHPx).coerceAtLeast(dp(48))

        val pop = PopupWindow(wrap, wPx, hPx, false)
        pop.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        pop.isOutsideTouchable = true
        pop.elevation = dp(12).toFloat()
        pop.setOnDismissListener {
            if (activePopup === pop) activePopup = null
        }

        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        val sw = resources.displayMetrics.widthPixels
        val sh = resources.displayMetrics.heightPixels

        val x = (loc[0] + anchor.width / 2 - wPx / 2).coerceIn(dp(8), maxOf(dp(8), sw - wPx - dp(8)))
        val y = if (preferAbove) {
            val aboveY = loc[1] - hPx - dp(6)
            if (aboveY >= dp(12)) aboveY else (loc[1] + anchor.height + dp(6)).coerceAtMost(sh - hPx - dp(8))
        } else {
            val belowY = loc[1] + anchor.height + dp(6)
            if (belowY + hPx <= sh - dp(8)) belowY else maxOf(dp(12), loc[1] - hPx - dp(6))
        }

        pop.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
        activePopup = pop
        return pop
    }

    private fun currentEffectiveSize(ed: NoteEditText, s: Int, e: Int): Int {
        val bId = blockIdOf(ed)
        if (s == e && bId != null) {
            resolveActiveCursorStyle(ed, bId, activePageIdx, s)?.size?.let { return it }
        }
        return RichText.sizeAt(ed.text, s, e, defaultSizeFor(ed))
    }

    private fun showTextSizePopup(anchor: View) {
        val ed = activeEditor() ?: return
        val bId = blockIdOf(ed) ?: return
        val s = selS(ed)
        val e = selE(ed)
        val hasSel = s != e
        val baseDef = defaultSizeFor(ed)
        var liveCur = currentEffectiveSize(ed, s, e)
        var curBase = if (liveCur > 0) liveCur else baseDef

        val outer = LinearLayout(this)
        outer.orientation = LinearLayout.VERTICAL

        val stepRow = LinearLayout(this)
        stepRow.orientation = LinearLayout.HORIZONTAL
        stepRow.gravity = Gravity.CENTER_VERTICAL
        stepRow.setPadding(dp(4), dp(4), dp(4), dp(6))

        val curTv = label(if (liveCur > 0) "$liveCur" else "—", 14f, C.BLUE, true).apply { gravity = Gravity.CENTER }
        val sizeItemViews = LinkedHashMap<Int, TextView>()

        fun refreshPopupHighlights() {
            curTv.text = if (liveCur > 0) "$liveCur" else "—"
            for ((sz, tv) in sizeItemViews) {
                val isCur = sz == liveCur
                tv.text = if (isCur) "$sz  ✓" else "$sz"
                tv.setTypeface(tv.typeface, if (isCur) Typeface.BOLD else Typeface.NORMAL)
                tv.setTextColor(if (isCur) C.BLUE else C.TEXT)
                tv.background = if (isCur) rounded(blendColor(C.SURFACE, C.BLUE, if (C.dark) 0.24f else 0.14f), 10) else null
            }
        }

        fun applySizeAtTarget(sz: Int) {
            val clamped = sz.coerceIn(MIN_SIZE, MAX_SIZE)
            liveCur = clamped
            curBase = clamped
            if (hasSel) {
                // Modify ONLY the selected text — NEVER rebuild views or close keyboard!
                recordBeforeDiscreteChange()
                val len = ed.text.length
                val cs = s.coerceIn(0, len)
                val ce = e.coerceIn(0, len)
                if (ce > cs) {
                    RichText.setSize(ed.text, cs, ce, clamped)
                    ed.setSelection(cs, ce)
                }
                finalizeDiscreteChange()
            } else {
                val target = styleTargetAtCursor(ed, bId, s)
                target.size = clamped
                syncEmptyCursorAppearance(ed, bId, activePageIdx)
                updateFormatToolbar()
            }
            refreshPopupHighlights()
        }

        val minusB = TextView(this).apply {
            text = "−"
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(C.TEXT)
            gravity = Gravity.CENTER
            background = roundedStroke(C.SURFACE2, C.BORDER, 10, 1)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener { applySizeAtTarget(curBase - 1) }
        }
        val plusB = TextView(this).apply {
            text = "+"
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(C.TEXT)
            gravity = Gravity.CENTER
            background = roundedStroke(C.SURFACE2, C.BORDER, 10, 1)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener { applySizeAtTarget(curBase + 1) }
        }
        stepRow.addView(minusB, LinearLayout.LayoutParams(dp(36), WRAP))
        stepRow.addView(curTv, LinearLayout.LayoutParams(0, WRAP, 1f))
        stepRow.addView(plusB, LinearLayout.LayoutParams(dp(36), WRAP))
        outer.addView(stepRow, lp())
        outer.addView(groupDivider())

        val listCol = LinearLayout(this)
        listCol.orientation = LinearLayout.VERTICAL

        if (hasSel || liveCur != baseDef) {
            val resetRow = TextView(this).apply {
                text = "↺ " + tr("Сбросить размер")
                textSize = 12.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(C.AMBER)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener {
                    dismissPopup()
                    if (hasSel) {
                        recordBeforeDiscreteChange()
                        val len = ed.text.length
                        val cs = s.coerceIn(0, len)
                        val ce = e.coerceIn(0, len)
                        if (ce > cs) {
                            RichText.clearSize(ed.text, cs, ce)
                            ed.setSelection(cs, ce)
                        }
                        finalizeDiscreteChange()
                    } else {
                        val target = styleTargetAtCursor(ed, bId, s)
                        target.size = baseDef
                        syncEmptyCursorAppearance(ed, bId, activePageIdx)
                        updateFormatToolbar()
                    }
                }
            }
            listCol.addView(resetRow, lp())
            listCol.addView(groupDivider())
        }

        var selectedChild: View? = null
        for (sz in WORD_SIZES) {
            val item = TextView(this)
            item.textSize = 14.5f
            item.gravity = Gravity.CENTER
            item.setPadding(dp(10), dp(9), dp(10), dp(9))
            item.setOnClickListener {
                dismissPopup()
                applySizeAtTarget(sz)
            }
            sizeItemViews[sz] = item
            if (sz == liveCur) selectedChild = item
            listCol.addView(item, lp())
        }
        refreshPopupHighlights()

        val sv = ScrollView(this)
        sv.isVerticalScrollBarEnabled = true
        sv.addView(listCol)
        outer.addView(sv, LinearLayout.LayoutParams(MATCH, dp(235)))

        showAnchorPopup(anchor, outer, widthDp = 128, maxHeightDp = 295, preferAbove = true)
        selectedChild?.let { target ->
            sv.post { sv.scrollTo(0, (target.top - dp(80)).coerceAtLeast(0)) }
        }
    }

    private fun showHeadingPopup(anchor: View) {
        val ed = activeEditor() ?: return
        val bId = blockIdOf(ed) ?: return
        val s = selS(ed)
        val e = selE(ed)
        val resSt = if (s == e) resolveActiveCursorStyle(ed, bId, activePageIdx, s) else null
        val curLevel = resSt?.heading ?: RichText.headingAt(ed.text, s, e)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(4), dp(4), dp(4), dp(4))

        val options = listOf(
            Triple(0, "T", tr("Обычный текст")),
            Triple(1, "H1", tr("Заголовок 1")),
            Triple(2, "H2", tr("Заголовок 2")),
            Triple(3, "H3", tr("Заголовок 3")),
            Triple(4, "H4", tr("Заголовок 4"))
        )

        options.forEachIndexed { idx, (lvl, badgeTxt, title) ->
            if (idx > 0) col.addView(groupDivider())
            val sel = lvl == curLevel
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(10), dp(9), dp(10), dp(9))
            if (sel) {
                row.background = rounded(blendColor(C.SURFACE, C.BLUE, if (C.dark) 0.24f else 0.14f), 10)
            }

            val badge = TextView(this)
            badge.text = badgeTxt
            badge.textSize = 12.5f
            badge.setTypeface(badge.typeface, Typeface.BOLD)
            badge.setTextColor(if (sel) C.BLUE else C.MUTED)
            badge.gravity = Gravity.CENTER
            badge.background = rounded(C.SURFACE2, 8)
            row.addView(badge, LinearLayout.LayoutParams(dp(32), dp(26)).apply { rightMargin = dp(10) })

            val tv = TextView(this)
            tv.text = title
            tv.textSize = when (lvl) {
                1 -> 17.5f
                2 -> 15.5f
                3 -> 14.5f
                4 -> 13.5f
                else -> 13.5f
            }
            tv.setTypeface(tv.typeface, if (lvl > 0 || sel) Typeface.BOLD else Typeface.NORMAL)
            tv.setTextColor(if (sel) C.BLUE else C.TEXT)
            row.addView(tv, lp(0, WRAP, 1f))

            if (sel) {
                row.addView(label("✓", 14f, C.BLUE, true), lp(WRAP, WRAP))
            }

            row.setOnClickListener {
                dismissPopup()
                val t = ed.text.toString()
                val cs = s.coerceIn(0, t.length)
                val ce = e.coerceIn(cs, t.length)
                val pStart = t.lastIndexOf('\n', cs - 1) + 1
                val endRef = if (ce > cs) ce - 1 else ce
                val nl = t.indexOf('\n', endRef)
                val pEnd = if (nl < 0) t.length else nl
                if (pEnd > pStart) {
                    recordBeforeDiscreteChange()
                    RichText.setHeading(ed.text, cs, ce, lvl)
                    forceReflow(ed)
                    finalizeDiscreteChange()
                } else {
                    val target = styleTargetAtCursor(ed, bId, cs)
                    target.heading = lvl
                    syncEmptyCursorAppearance(ed, bId, activePageIdx)
                    updateFormatToolbar()
                }
            }
            col.addView(row, lp())
        }

        showAnchorPopup(anchor, col, widthDp = 220, maxHeightDp = 290, preferAbove = true)
    }

    private fun showLineSpacingPopup(anchor: View) {
        val ed = activeEditor() ?: return
        val bId = blockIdOf(ed) ?: return
        val s = selS(ed)
        val e = selE(ed)
        val resSt = if (s == e) resolveActiveCursorStyle(ed, bId, activePageIdx, s) else null
        val curVal = resSt?.lineSpacing ?: RichText.lineSpacingAt(ed.text, s, e, note.lineSpacing)

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(4), dp(4), dp(4), dp(4))

        val hdr = label(tr("Интервал для строк"), 11.5f, C.MUTED, true)
        hdr.setPadding(dp(10), dp(6), dp(10), dp(6))
        col.addView(hdr, lp())
        col.addView(groupDivider())

        val listCol = LinearLayout(this)
        listCol.orientation = LinearLayout.VERTICAL

        val resetRow = TextView(this).apply {
            text = "↺ " + tr("Как в заметке") + " (${fmtSpacing(note.lineSpacing)})"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(C.AMBER)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            setOnClickListener {
                dismissPopup()
                if (s == e && isLineEmptyAt(ed.text, s)) {
                    styleTargetAtCursor(ed, bId, s).lineSpacing = note.lineSpacing
                    updateFormatToolbar()
                } else {
                    recordBeforeDiscreteChange()
                    RichText.setLineSpacing(ed.text, s, e, null, note.lineSpacing)
                    forceReflow(ed)
                    finalizeDiscreteChange()
                }
            }
        }
        listCol.addView(resetRow, lp())
        listCol.addView(groupDivider())

        for (v in LINE_SPACINGS) {
            val isCur = abs(v - curVal) < 0.02f
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(12), dp(9), dp(12), dp(9))
            if (isCur) {
                row.background = rounded(blendColor(C.SURFACE, C.PURPLE, if (C.dark) 0.24f else 0.14f), 10)
            }
            val tv = label(fmtSpacing(v), 14.5f, if (isCur) C.PURPLE else C.TEXT, isCur)
            row.addView(tv, lp(0, WRAP, 1f))
            if (isCur) row.addView(label("✓", 14f, C.PURPLE, true), lp(WRAP, WRAP))

            row.setOnClickListener {
                dismissPopup()
                if (s == e && isLineEmptyAt(ed.text, s)) {
                    styleTargetAtCursor(ed, bId, s).lineSpacing = v
                    updateFormatToolbar()
                } else {
                    recordBeforeDiscreteChange()
                    RichText.setLineSpacing(ed.text, s, e, v, note.lineSpacing)
                    forceReflow(ed)
                    finalizeDiscreteChange()
                    schedulePaginationPass(resetBurst = true)
                }
            }
            listCol.addView(row, lp())
        }

        val sv = ScrollView(this)
        sv.addView(listCol)
        col.addView(sv, LinearLayout.LayoutParams(MATCH, dp(230)))

        showAnchorPopup(anchor, col, widthDp = 185, maxHeightDp = 285, preferAbove = true)
    }

    // ==================== ACTIVE EDITOR & SELECTION HELPERS ====================
    private fun blockIdOf(ed: NoteEditText): String? =
        textEditors.entries.firstOrNull { it.value === ed }?.key

    private fun activeEditor(): NoteEditText? {
        activeBlockId?.let { textEditors[it]?.let { ed -> return ed } }
        val focused = currentFocus as? NoteEditText
        if (focused != null) return focused
        return textEditors.values.firstOrNull()
    }

    private fun withActiveEditor(act: (NoteEditText) -> Unit) {
        val ed = activeEditor() ?: return
        act(ed)
    }

    private fun selS(ed: NoteEditText): Int = maxOf(0, minOf(ed.selectionStart, ed.selectionEnd))
    private fun selE(ed: NoteEditText): Int = maxOf(0, maxOf(ed.selectionStart, ed.selectionEnd))

    private fun gravityForAlign(a: Layout.Alignment): Int = when (a) {
        Layout.Alignment.ALIGN_CENTER -> Gravity.CENTER_HORIZONTAL
        Layout.Alignment.ALIGN_OPPOSITE -> Gravity.END
        else -> Gravity.START
    }

    private fun align(a: Layout.Alignment) {
        val ed = activeEditor() ?: return
        val bId = blockIdOf(ed) ?: return
        val s = selS(ed)
        val e = selE(ed)
        val isTableCell = bId.startsWith("tbl:")

        val t = ed.text.toString()
        val cs = s.coerceIn(0, t.length)
        val ce = e.coerceIn(cs, t.length)
        val pStart = t.lastIndexOf('\n', cs - 1) + 1
        val endRef = if (ce > cs) ce - 1 else ce
        val nl = t.indexOf('\n', endRef)
        val pEnd = if (nl < 0) t.length else nl

        if (pEnd > pStart) {
            recordBeforeDiscreteChange()
            RichText.setAlign(ed.text, cs, ce, a)
            if (midLineBlockId == bId) midLineStyle?.align = null
            forceReflow(ed)
            finalizeDiscreteChange()
        } else {
            val target = styleTargetAtCursor(ed, bId, cs)
            target.align = a
            if (!isTableCell && ed.text.isEmpty()) {
                ed.gravity = Gravity.TOP or gravityForAlign(a)
            }
            updateFormatToolbar()
        }
    }

    // ==================== READ / VIEW MODE (SAMSUNG NOTES STYLE) ====================
    private fun hideSoftKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        val token = currentFocus?.windowToken ?: workspace.windowToken
        if (token != null) imm.hideSoftInputFromWindow(token, 0)
    }

    private fun applyReadModeChrome() {
        if (!::readModeBtn.isInitialized) return
        if (readMode) {
            readModeBtn.text = "✎"
            readModeBtn.textSize = 18f
            readModeBtn.background = rounded(C.BLUE, 11)
            readModeBtn.setTextColor(contrast(C.BLUE))
            undoBtn.visibility = View.GONE
            redoBtn.visibility = View.GONE
            botDiv.visibility = View.GONE
            botHs.visibility = View.GONE
            titleEt.isFocusable = false
            titleEt.isFocusableInTouchMode = false
            titleEt.isCursorVisible = false
            titleEt.isClickable = false
            titleEt.background = null
        } else {
            readModeBtn.text = "📖"
            readModeBtn.textSize = 16.5f
            readModeBtn.background = roundedStroke(C.SURFACE2, C.BORDER, 11, 1)
            readModeBtn.setTextColor(C.TEXT)
            undoBtn.visibility = View.VISIBLE
            redoBtn.visibility = View.VISIBLE
            botDiv.visibility = View.VISIBLE
            botHs.visibility = View.VISIBLE
            titleEt.isFocusable = true
            titleEt.isFocusableInTouchMode = true
            titleEt.isCursorVisible = true
            titleEt.isClickable = true
            titleEt.background = roundedStroke(C.SURFACE2, C.BORDER, 11, 1)
            updateUndoRedoButtons()
        }
    }

    private fun toggleReadMode() {
        dismissPopup()
        if (!readMode) {
            commitTypingCheckpoint()
            clearPendingTyping()
            syncEditorsToDoc()
            hideSoftKeyboard()
            currentFocus?.clearFocus()
            workspace.clearFocus()
            resizingTableId = null
            readMode = true
            applyReadModeChrome()
            rebuildWorkspace(focusBlockId = null, focusCursorPos = -1, preserveScroll = true)
            Toast.makeText(this, tr("Режим просмотра"), Toast.LENGTH_SHORT).show()
        } else {
            readMode = false
            applyReadModeChrome()
            rebuildWorkspace(focusBlockId = null, focusCursorPos = -1, preserveScroll = true)
            Toast.makeText(this, tr("Режим редактирования"), Toast.LENGTH_SHORT).show()
        }
    }

    // ==================== DOCUMENT STATE SYNC ====================
    private fun syncEditorsToDoc() {
        if (readMode) return
        if (::titleEt.isInitialized) note.title = titleEt.text.toString()
        for (p in doc.pages) {
            for (b in p.blocks) {
                when (b) {
                    is TextBlock -> {
                        textEditors[b.id]?.let { ed ->
                            b.text = ed.text.toString()
                            b.spans = RichText.toJson(ed.text)
                        }
                        b.lineStyles = blockLineStyles[b.id]?.let { CursorStyle.mapToJson(it) } ?: ""
                    }
                    is TableBlock -> {
                        b.normalize()
                        for (r in b.rows.indices) {
                            for (c in b.rows[r].indices) {
                                val ed = textEditors[cellEditorId(b.id, r, c)] ?: continue
                                b.rows[r][c] = ed.text.toString()
                                b.cellSpans[r][c] = RichText.toJson(ed.text)
                            }
                        }
                    }
                    else -> {}
                }
            }
        }
    }

    private fun persistNote() {
        if (deleted) return
        syncEditorsToDoc()
        note.docJson = doc.toJson()
        note.text = doc.plainTextSummary()
        note.spans = doc.firstTextBlock()?.spans ?: "[]"
        if (note.title.isBlank() && doc.isEffectivelyEmpty()) {
            store.deleteNote(note.id)
        } else {
            note.time = System.currentTimeMillis()
            store.saveNote(note)
        }
    }

    // ==================== WORKSPACE RENDERING & A4 AUTO-PAGINATION ====================
    private fun rebuildWorkspace(
        focusBlockId: String? = null,
        focusCursorPos: Int = -1,
        preserveScroll: Boolean = true
    ) {
        val savedScrollY = if (preserveScroll && ::workspace.isInitialized) workspace.vScroll.scrollY else 0
        val savedScrollX = if (preserveScroll && ::workspace.isInitialized) workspace.hScroll.scrollX else 0

        if (!suppressHistory) syncEditorsToDoc()
        doc.ensureNotEmpty()
        textEditors.clear()
        editorBaseSize.clear()
        blockViews.clear()
        tableGridViews.clear()
        blockLineStyles.clear()
        pageHeaders.clear()
        pageCards.clear()
        pageLabels.clear()
        addPageBtnView = null

        val prevSuppress = suppressHistory
        suppressHistory = true

        // Prevent titleEt from stealing focus when removing focused NoteEditText!
        val hadTitleRow = ::titleRow.isInitialized
        if (hadTitleRow) titleRow.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS

        val host = workspace.contentHost
        host.removeAllViews()
        val baseTf = store.typeface(note.font) ?: Typeface.DEFAULT

        if (!note.pagedMode) {
            workspace.vScroll.setBackgroundColor(note.bg)
            host.setBackgroundColor(note.bg)
            host.gravity = Gravity.START
            host.setPadding(dp(16), dp(14), dp(16), dp(80))

            val sheet = LinearLayout(this)
            sheet.orientation = LinearLayout.VERTICAL
            sheet.minimumHeight = (resources.displayMetrics.heightPixels * 0.72f).toInt()

            val page = doc.pages.first()
            addBlocksToContainer(sheet, page, 0, baseTf, expandLastText = true)
            if (!readMode) {
                sheet.setOnClickListener { focusOrAppendTrailingText(0) }
            }
            host.addView(sheet, lp())
        } else {
            val deskBg = blendColor(C.BG, C.TEXT, if (C.dark) 0.05f else 0.07f)
            workspace.vScroll.setBackgroundColor(deskBg)
            host.setBackgroundColor(deskBg)
            host.gravity = Gravity.CENTER_HORIZONTAL
            host.setPadding(0, dp(12), 0, dp(50))

            val pageW = NotePageMetrics.pageWidthPx(this)
            val pageH = NotePageMetrics.pageHeightPx(this)
            val pagePad = NotePageMetrics.pagePadPx(this)

            doc.pages.forEachIndexed { pIdx, page ->
                addPageViewsToHost(host, page, pIdx, baseTf, pageW, pageH, pagePad, insertAtHostIdx = -1)
            }

            if (!readMode) {
                val addPageBtn = softButton(tr("＋  Добавить страницу"), C.BLUE) {
                    recordBeforeDiscreteChange()
                    val np = NotePage(manualBreak = true, startsNewParagraph = true)
                    doc.pages.add(np)
                    appendPageViewInPlace(np)
                    val firstId = (np.blocks.firstOrNull() as? TextBlock)?.id
                    val ed = firstId?.let { textEditors[it] }
                    if (ed != null) {
                        activeBlockId = firstId
                        activePageIdx = doc.pages.lastIndex
                        ed.setSelection(0)
                        showSoftKeyboardOn(ed)
                        scrollToPageTop(doc.pages.lastIndex)
                    }
                    finalizeDiscreteChange()
                }
                addPageBtnView = addPageBtn
                val btnLp = LinearLayout.LayoutParams(pageW, WRAP)
                btnLp.topMargin = dp(16)
                host.addView(addPageBtn, btnLp)
            }
        }

        if (!readMode) {
            val targetId = focusBlockId ?: activeBlockId
            val edToFocus = targetId?.let { textEditors[it] } ?: textEditors.values.firstOrNull()
            if (edToFocus != null) {
                activeBlockId = textEditors.entries.firstOrNull { it.value === edToFocus }?.key
                if (focusBlockId != null) {
                    // CRITICAL: set selection BEFORE requestFocus() so Android IME receives the exact cursor offset
                    // and never falsely triggers Auto-Capitalization Shift at index 0!
                    if (focusCursorPos >= 0) {
                        val safePos = focusCursorPos.coerceIn(0, edToFocus.text.length)
                        edToFocus.setSelection(safePos)
                    }
                    edToFocus.requestFocus()
                }
            }
        }
        if (hadTitleRow) titleRow.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        suppressHistory = prevSuppress
        if (!readMode) updateFormatToolbar()

        if (preserveScroll) {
            if (savedScrollY > 0) workspace.vScroll.restoreScrollInstant(savedScrollY)
            if (savedScrollX > 0) workspace.hScroll.restoreScrollInstant(savedScrollX)
        }

        if (!readMode && note.pagedMode && !paginating) {
            workspace.post { schedulePaginationPass(resetBurst = false, delayMs = 20L, allowPullUp = false) }
        }
    }

    private fun addPageViewsToHost(
        host: LinearLayout,
        page: NotePage,
        pIdx: Int,
        baseTf: Typeface,
        pageW: Int,
        pageH: Int,
        pagePad: Int,
        insertAtHostIdx: Int
    ) {
        val pHead = LinearLayout(this)
        pHead.orientation = LinearLayout.HORIZONTAL
        pHead.gravity = Gravity.CENTER_VERTICAL
        pHead.setPadding(dp(4), 0, dp(2), dp(4))

        val pLbl = label(
            tr("Страница {0} из {1}", pIdx + 1, doc.pages.size) + "  ·  A4",
            11.5f,
            C.MUTED,
            true
        )
        pHead.addView(pLbl, lp(0, WRAP, 1f))

        if (!readMode) {
            val pMore = TextView(this)
            pMore.text = "⋮"
            pMore.textSize = 17f
            pMore.setTypeface(pMore.typeface, Typeface.BOLD)
            pMore.setTextColor(C.MUTED)
            pMore.gravity = Gravity.CENTER
            pMore.setOnClickListener {
                val liveIdx = pageHeaders.indexOf(pHead)
                if (liveIdx >= 0) openPageMenu(liveIdx)
            }
            pHead.addView(pMore, LinearLayout.LayoutParams(dp(28), dp(24)))
        }

        val headLp = LinearLayout.LayoutParams(pageW, WRAP)
        headLp.topMargin = if (pIdx == 0) 0 else dp(16)

        val pageCard = A4PageLayout(this, pageW, pageH)
        pageCard.setPadding(pagePad, pagePad, pagePad, pagePad)
        pageCard.background = roundedStroke(note.bg, withAlpha(contrast(note.bg), 32), 6, 1)
        pageCard.elevation = 0f
        if (!readMode) {
            pageCard.onEmptyAreaTap = {
                val liveIdx = pageCards.indexOf(pageCard)
                if (liveIdx >= 0) focusOrAppendTrailingText(liveIdx)
            }
        }

        addBlocksToContainer(pageCard, page, pIdx, baseTf, expandLastText = false)

        val cardLp = LinearLayout.LayoutParams(pageW, pageH)
        if (insertAtHostIdx >= 0 && insertAtHostIdx <= host.childCount) {
            host.addView(pHead, insertAtHostIdx, headLp)
            host.addView(pageCard, insertAtHostIdx + 1, cardLp)
        } else {
            host.addView(pHead, headLp)
            host.addView(pageCard, cardLp)
        }
        pageHeaders.add(pHead)
        pageCards.add(pageCard)
        pageLabels.add(pLbl)
    }

    private fun refreshPageHeaderLabels() {
        val total = doc.pages.size
        for (i in pageLabels.indices) {
            val txt = tr("Страница {0} из {1}", i + 1, total) + "  ·  A4"
            if (pageLabels[i].text?.toString() != txt) pageLabels[i].text = txt
        }
    }

    /**
     * Appends ONE new A4 page directly to the live workspace without tearing down or rebuilding existing pages!
     * Takes ~1ms instead of 80ms -> zero lag and zero dropped keystrokes during page overflow.
     */
    private fun appendPageViewInPlace(page: NotePage) {
        val host = workspace.contentHost
        val baseTf = store.typeface(note.font) ?: Typeface.DEFAULT
        val pageW = NotePageMetrics.pageWidthPx(this)
        val pageH = NotePageMetrics.pageHeightPx(this)
        val pagePad = NotePageMetrics.pagePadPx(this)
        val pIdx = doc.pages.indexOf(page).takeIf { it >= 0 } ?: doc.pages.lastIndex
        val btnIdx = addPageBtnView?.let { host.indexOfChild(it) } ?: -1
        val prevSup = suppressHistory
        suppressHistory = true
        try {
            addPageViewsToHost(host, page, pIdx, baseTf, pageW, pageH, pagePad, insertAtHostIdx = btnIdx)
            refreshPageHeaderLabels()
        } finally {
            suppressHistory = prevSup
        }
    }

    /**
     * Removes ONE empty A4 page in-place without rebuilding any remaining pages.
     */
    private fun removePageViewInPlace(pIdx: Int) {
        if (pIdx !in pageCards.indices || pIdx !in doc.pages.indices) return
        val page = doc.pages[pIdx]
        for (b in page.blocks) {
            textEditors.remove(b.id)
            editorBaseSize.remove(b.id)
            blockViews.remove(b.id)
            tableGridViews.remove(b.id)
        }
        val host = workspace.contentHost
        val hdr = pageHeaders.removeAt(pIdx)
        val card = pageCards.removeAt(pIdx)
        pageLabels.removeAt(pIdx)
        host.removeView(hdr)
        host.removeView(card)
        doc.pages.removeAt(pIdx)
        refreshPageHeaderLabels()
    }

    private fun scrollToPageTop(pIdx: Int) {
        val card = pageCards.getOrNull(pIdx) ?: return
        workspace.vScroll.post {
            val z = workspace.currentZoom()
            val desiredTop = ((card.top - dp(40)) * z).toInt().coerceAtLeast(0)
            val curScroll = workspace.vScroll.scrollY
            val visH = workspace.vScroll.height
            val cardTopScaled = (card.top * z).toInt()
            // Only scroll if top of the new page isn't already comfortably visible
            if (cardTopScaled < curScroll || cardTopScaled > curScroll + (visH * 0.65f).toInt()) {
                workspace.vScroll.smoothScrollTo(0, desiredTop)
            }
        }
    }

    private fun showSoftKeyboardOn(v: View) {
        v.requestFocus()
        v.post {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager ?: return@post
            imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun focusOrAppendTrailingText(pIdx: Int) {
        if (readMode || pIdx !in doc.pages.indices) return
        val page = doc.pages[pIdx]
        val last = page.blocks.lastOrNull()
        if (last is TextBlock) {
            val ed = textEditors[last.id]
            if (ed != null) {
                activeBlockId = last.id
                activePageIdx = pIdx
                workspace.allowAutoScrollFor(400L)
                ed.setSelection(ed.text.length)
                showSoftKeyboardOn(ed)
            }
            return
        }
        if (note.pagedMode && last != null) {
            val v = blockViews[last.id]
            val maxBot = NotePageMetrics.pageHeightPx(this) - NotePageMetrics.pagePadPx(this)
            val oneLinePx = (note.size * resources.displayMetrics.scaledDensity * note.lineSpacing).roundToInt() + dp(6)
            if (v != null && v.bottom + oneLinePx > maxBot) {
                if (pIdx + 1 < doc.pages.size) {
                    val np = doc.pages[pIdx + 1]
                    val first = np.blocks.firstOrNull()
                    if (first is TextBlock) {
                        textEditors[first.id]?.let { ed ->
                            workspace.allowAutoScrollFor(400L)
                            ed.setSelection(0)
                            showSoftKeyboardOn(ed)
                        }
                    } else if (first != null) {
                        insertTextAboveBlock(pIdx + 1, first)
                    }
                } else {
                    recordBeforeDiscreteChange()
                    val np = NotePage()
                    doc.pages.add(np)
                    val fid = (np.blocks.first() as TextBlock).id
                    workspace.allowAutoScrollFor(400L)
                    rebuildWorkspace(focusBlockId = fid, focusCursorPos = 0, preserveScroll = true)
                    finalizeDiscreteChange()
                    textEditors[fid]?.let { showSoftKeyboardOn(it) }
                }
                return
            }
        }
        recordBeforeDiscreteChange()
        val tb = TextBlock()
        page.blocks.add(tb)
        workspace.allowAutoScrollFor(400L)
        rebuildWorkspace(focusBlockId = tb.id, focusCursorPos = 0, preserveScroll = true)
        finalizeDiscreteChange()
        textEditors[tb.id]?.let { showSoftKeyboardOn(it) }
    }

    private fun insertTextAboveBlock(pIdx: Int, target: NoteBlock) {
        if (readMode || pIdx !in doc.pages.indices) return
        val page = doc.pages[pIdx]
        val idx = page.blocks.indexOf(target)
        if (idx < 0) return
        val prev = if (idx > 0) page.blocks[idx - 1] else null
        if (prev is TextBlock) {
            val ed = textEditors[prev.id]
            if (ed != null) {
                activeBlockId = prev.id
                activePageIdx = pIdx
                workspace.allowAutoScrollFor(400L)
                ed.setSelection(ed.text.length)
                showSoftKeyboardOn(ed)
            }
            return
        }
        recordBeforeDiscreteChange()
        val tb = TextBlock()
        page.blocks.add(idx, tb)
        workspace.allowAutoScrollFor(400L)
        rebuildWorkspace(focusBlockId = tb.id, focusCursorPos = 0, preserveScroll = true)
        finalizeDiscreteChange()
        textEditors[tb.id]?.let { showSoftKeyboardOn(it) }
    }

    private fun hasMeaningfulPrecedingBlocks(page: NotePage, beforeIdx: Int): Boolean {
        for (i in 0 until beforeIdx) {
            val prev = page.blocks[i]
            when (prev) {
                is TextBlock -> if (prev.text.isNotEmpty()) return true
                is TableBlock, is ImageBlock -> return true
            }
        }
        return false
    }

    private fun moveBlocksFromIndexToNextPage(pIdx: Int, fromIdx: Int, focusId: String? = null, focusCursor: Int = -1): Boolean {
        val curPage = doc.pages[pIdx]
        if (fromIdx !in curPage.blocks.indices) return false

        val moving = curPage.blocks.subList(fromIdx, curPage.blocks.size).toList()
        if (moving.all { it is TextBlock && it.text.isEmpty() }) return false

        val prevFocusId = focusId ?: activeBlockId
        val prevCursor = if (focusCursor >= 0) focusCursor else (activeEditor()?.let { selS(it) } ?: -1)

        paginating = true
        paginationBurstCount++
        try {
            syncEditorsToDoc()
            curPage.blocks.subList(fromIdx, curPage.blocks.size).clear()
            curPage.ensureNotEmpty()

            val nextPageIdx = pIdx + 1
            if (nextPageIdx < doc.pages.size) {
                val nextPage = doc.pages[nextPageIdx]
                if (nextPage.blocks.isNotEmpty() && nextPage.blocks.first().let { it is TextBlock && it.text.isEmpty() }) {
                    nextPage.blocks.removeAt(0)
                }
                nextPage.blocks.addAll(0, moving)
                nextPage.ensureNotEmpty()
            } else {
                val np = NotePage(blocks = moving.toMutableList())
                np.ensureNotEmpty()
                doc.pages.add(np)
            }

            if (focusId != null) workspace.allowAutoScrollFor(400L)
            rebuildWorkspace(focusBlockId = prevFocusId, focusCursorPos = prevCursor, preserveScroll = true)
            return true
        } finally {
            paginating = false
            if (paginationBurstCount < 10) {
                workspace.post { schedulePaginationPass(resetBurst = false, allowPullUp = false) }
            }
        }
    }

    private fun shouldSuppressAutoCapStart(pIdx: Int): Boolean {
        if (!note.pagedMode || pIdx <= 0 || pIdx >= doc.pages.size) return false
        val page = doc.pages[pIdx]
        if (page.manualBreak || page.startsNewParagraph) return false
        val prevLast = doc.pages[pIdx - 1].blocks.lastOrNull() as? TextBlock ?: return false
        val trimmed = prevLast.text.trimEnd(' ', '\t')
        if (trimmed.isEmpty()) return false
        val lastCh = trimmed.last()
        return lastCh != '.' && lastCh != '!' && lastCh != '?' && lastCh != '…' && lastCh != '\n'
    }

    private fun runFullPaginationPass(allowPullUp: Boolean = true) {
        if (readMode || !note.pagedMode || paginating || doc.pages.size >= 40 || paginationBurstCount >= 10) return
        val pageH = NotePageMetrics.pageHeightPx(this)
        val pagePad = NotePageMetrics.pagePadPx(this)
        val maxContentBottom = pageH - pagePad

        // PHASE 1: Push-Down (check ONLY views that are already laid out!)
        for (pIdx in doc.pages.indices) {
            val page = doc.pages[pIdx]
            for (bIdx in page.blocks.indices) {
                val b = page.blocks[bIdx]
                when (b) {
                    is TableBlock -> {
                        val v = blockViews[b.id] ?: continue
                        if (!v.isLaidOut || v.width <= 0) continue
                        if (v.bottom > maxContentBottom + 2) {
                            if (hasMeaningfulPrecedingBlocks(page, bIdx)) {
                                if (moveBlocksFromIndexToNextPage(pIdx, bIdx)) return
                            } else if (b.rows.size >= 2) {
                                val grid = tableGridViews[b.id]
                                if (grid != null && grid.isLaidOut) {
                                    val gridTopInPage = v.top + grid.top + ((grid.parent as? View)?.takeIf { it !== v }?.top ?: 0)
                                    var splitRow = -1
                                    for (r in 1 until b.rows.size) {
                                        if (gridTopInPage + grid.rowBottomY(r) > maxContentBottom) {
                                            splitRow = r
                                            break
                                        }
                                    }
                                    if (splitRow in 1 until b.rows.size) {
                                        val tail = b.splitAtRow(splitRow)
                                        if (tail != null) {
                                            paginating = true
                                            paginationBurstCount++
                                            try {
                                                syncEditorsToDoc()
                                                val after = if (bIdx + 1 < page.blocks.size) {
                                                    val rest = page.blocks.subList(bIdx + 1, page.blocks.size).toList()
                                                    page.blocks.subList(bIdx + 1, page.blocks.size).clear()
                                                    rest
                                                } else emptyList()
                                                val moving = mutableListOf<NoteBlock>(tail).apply { addAll(after) }
                                                val nextPageIdx = pIdx + 1
                                                if (nextPageIdx < doc.pages.size) {
                                                    val np = doc.pages[nextPageIdx]
                                                    if (np.blocks.isNotEmpty() && np.blocks.first().let { it is TextBlock && it.text.isEmpty() }) {
                                                        np.blocks.removeAt(0)
                                                    }
                                                    np.blocks.addAll(0, moving)
                                                    np.ensureNotEmpty()
                                                } else {
                                                    doc.pages.add(NotePage(blocks = moving, manualBreak = false, startsNewParagraph = true).also { it.ensureNotEmpty() })
                                                }
                                                rebuildWorkspace(preserveScroll = true)
                                                return
                                            } finally {
                                                paginating = false
                                                if (paginationBurstCount < 10) {
                                                    workspace.post { schedulePaginationPass(resetBurst = false, allowPullUp = false) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    is ImageBlock -> {
                        val v = blockViews[b.id] ?: continue
                        if (!v.isLaidOut || v.width <= 0) continue
                        if (v.bottom > maxContentBottom + 2) {
                            if (hasMeaningfulPrecedingBlocks(page, bIdx)) {
                                if (moveBlocksFromIndexToNextPage(pIdx, bIdx)) return
                            }
                        }
                    }
                    is TextBlock -> {
                        val ed = textEditors[b.id] ?: continue
                        if (!ed.isLaidOut || ed.layout == null) continue
                        if (checkAndSplitOverflow(pIdx, bIdx, b, ed)) return
                    }
                }
            }
        }

        // PHASE 2: Pull-Up — ONLY when explicitly allowed (after deletion/shrink/resize), NEVER while typing forward!
        if (!allowPullUp) return
        for (pIdx in 0 until doc.pages.size - 1) {
            if (tryPullUpFromNextPage(pIdx, maxContentBottom)) return
        }
    }

    /**
     * Measures exact used content bottom on `page`.
     * Returns NULL if any view/layout on the page is not yet laid out (prevents phantom empty-page pull-up!).
     */
    private fun measurePageUsedBottoms(page: NotePage, pagePad: Int): Pair<Int, Int>? {
        if (page.blocks.isEmpty()) return pagePad to pagePad
        val lastIdx = page.blocks.lastIndex
        val lastBlock = page.blocks[lastIdx]

        if (lastBlock is TextBlock) {
            val ed = textEditors[lastBlock.id] ?: return null
            if (!ed.isLaidOut || ed.width <= 0) return null
            val l = ed.layout ?: return null
            if (l.lineCount <= 0) return null

            val edTop = ed.top
            val lineBottom = edTop + ed.compoundPaddingTop + l.getLineBottom(l.lineCount - 1) + ed.compoundPaddingBottom
            val usedForMedia = lineBottom
            val usedForText = if (lastBlock.text.isEmpty()) {
                if (lastIdx > 0) {
                    val prevV = blockViews[page.blocks[lastIdx - 1].id] ?: return null
                    if (!prevV.isLaidOut) return null
                    prevV.bottom + ed.compoundPaddingTop + ed.compoundPaddingBottom
                } else {
                    pagePad + ed.compoundPaddingTop + ed.compoundPaddingBottom
                }
            } else {
                lineBottom
            }
            return usedForMedia to usedForText
        } else {
            val v = blockViews[lastBlock.id] ?: return null
            if (!v.isLaidOut || v.width <= 0) return null
            return v.bottom to v.bottom
        }
    }

    private fun tryPullUpFromNextPage(pIdx: Int, maxContentBottom: Int): Boolean {
        if (pIdx + 1 >= doc.pages.size) return false
        val curPage = doc.pages[pIdx]
        val nextPage = doc.pages[pIdx + 1]
        if (nextPage.manualBreak || nextPage.isCompletelyEmpty()) return false

        var firstIdx = -1
        for (i in nextPage.blocks.indices) {
            val b = nextPage.blocks[i]
            if (b is TableBlock || b is ImageBlock || (b is TextBlock && b.text.isNotEmpty())) {
                firstIdx = i
                break
            }
        }
        if (firstIdx < 0) return false

        val pagePad = NotePageMetrics.pagePadPx(this)
        val measured = measurePageUsedBottoms(curPage, pagePad) ?: return false
        val (usedForMedia, usedForText) = measured
        val hysteresis = dp(22)
        val firstBlock = nextPage.blocks[firstIdx]

        when (firstBlock) {
            is TableBlock, is ImageBlock -> {
                val v = blockViews[firstBlock.id] ?: return false
                if (!v.isLaidOut || v.height <= 0) return false
                val neededH = v.height + dp(6)
                if (usedForMedia + neededH + hysteresis > maxContentBottom) return false

                val prevFocusId = activeBlockId
                val prevCursor = activeEditor()?.let { selS(it) } ?: -1

                paginating = true
                paginationBurstCount++
                try {
                    syncEditorsToDoc()
                    nextPage.blocks.removeAt(firstIdx)
                    if (firstIdx > 0 && nextPage.blocks.getOrNull(0).let { it is TextBlock && it.text.isEmpty() }) {
                        nextPage.blocks.removeAt(0)
                    }

                    if (curPage.blocks.size > 1 && curPage.blocks.last().let { it is TextBlock && it.text.isEmpty() }) {
                        curPage.blocks.removeAt(curPage.blocks.lastIndex)
                    } else if (curPage.blocks.size == 1 && curPage.blocks.first().let { it is TextBlock && it.text.isEmpty() }) {
                        curPage.blocks.clear()
                    }
                    curPage.blocks.add(firstBlock)
                    curPage.ensureNotEmpty()

                    nextPage.ensureNotEmpty()
                    if (nextPage.isCompletelyEmpty()) {
                        doc.pages.removeAt(pIdx + 1)
                    }

                    rebuildWorkspace(focusBlockId = prevFocusId, focusCursorPos = prevCursor, preserveScroll = true)
                    return true
                } finally {
                    paginating = false
                    if (paginationBurstCount < 10) {
                        workspace.post { schedulePaginationPass(resetBurst = false, allowPullUp = true) }
                    }
                }
            }

            is TextBlock -> {
                val nextEd = textEditors[firstBlock.id] ?: return false
                if (!nextEd.isLaidOut) return false
                val nextLayout = nextEd.layout ?: return false
                val nextLines = nextLayout.lineCount
                if (nextLines <= 0) return false

                val singleLineRawH = (nextLayout.getLineBottom(0) - nextLayout.getLineTop(0)).coerceAtLeast(dp(16))
                val spacingSafety = (singleLineRawH * (note.lineSpacing - 1f).coerceAtLeast(0f)).roundToInt() + dp(4)
                val freeForText = maxContentBottom - usedForText - hysteresis - spacingSafety
                if (freeForText < singleLineRawH) return false

                val top0 = nextLayout.getLineTop(0)
                var fitLines = 0
                for (l in 0 until nextLines) {
                    val h = nextLayout.getLineBottom(l) - top0
                    if (h <= freeForText) {
                        fitLines = l + 1
                    } else {
                        break
                    }
                }
                if (fitLines <= 0) return false

                val dstBlock = curPage.blocks.lastOrNull() as? TextBlock ?: return false
                val dstEd = textEditors[dstBlock.id] ?: return false

                val prevFocusId = activeBlockId
                val prevCursor = activeEditor()?.let { selS(it) } ?: -1
                val cursorWasInNext = (prevFocusId == firstBlock.id)
                val hardJoin = nextPage.startsNewParagraph

                paginating = true
                paginationBurstCount++
                val prevSup = suppressHistory
                suppressHistory = true
                try {
                    BaseInputConnection.removeComposingSpans(dstEd.text)
                    BaseInputConnection.removeComposingSpans(nextEd.text)
                    val dstOldLen = dstEd.text.length

                    if (fitLines >= nextLines) {
                        val pullSp = SpannableStringBuilder(nextEd.text)
                        BaseInputConnection.removeComposingSpans(pullSp)
                        val sep = when {
                            dstOldLen == 0 -> ""
                            dstEd.text.endsWith('\n') || pullSp.startsWith('\n') -> ""
                            hardJoin -> "\n"
                            dstEd.text.endsWith(' ') || dstEd.text.endsWith('\t') || pullSp.startsWith(' ') || pullSp.startsWith('\t') -> ""
                            else -> " "
                        }
                        if (sep.isNotEmpty()) dstEd.text.append(sep)
                        dstEd.text.append(pullSp)
                        dstBlock.text = dstEd.text.toString()
                        dstBlock.spans = RichText.toJson(dstEd.text)

                        nextEd.text.clear()
                        firstBlock.text = ""
                        firstBlock.spans = "[]"

                        val pageNowEmpty = nextPage.blocks.size == 1 && firstBlock.text.isEmpty()
                        if (cursorWasInNext && prevCursor >= 0) {
                            val newPos = (dstOldLen + sep.length + prevCursor).coerceIn(0, dstEd.text.length)
                            dstEd.setSelection(newPos)
                            dstEd.requestFocus()
                            activeBlockId = dstBlock.id
                            activePageIdx = pIdx
                        } else if (prevFocusId == dstBlock.id && prevCursor >= 0) {
                            dstEd.setSelection(prevCursor.coerceIn(0, dstEd.text.length))
                        }
                        if (pageNowEmpty) {
                            removePageViewInPlace(pIdx + 1)
                        }
                        return true
                    } else {
                        val fullSp = nextEd.text
                        val cutPos = nextLayout.getLineStart(fitLines).coerceIn(0, fullSp.length)
                        if (cutPos <= 0) return false

                        val stripNl = fullSp[cutPos - 1] == '\n'
                        val pullEnd = if (stripNl) cutPos - 1 else cutPos
                        val pullSp = SpannableStringBuilder(fullSp.subSequence(0, pullEnd))
                        BaseInputConnection.removeComposingSpans(pullSp)

                        val sep = when {
                            dstOldLen == 0 -> ""
                            dstEd.text.endsWith('\n') || pullSp.startsWith('\n') -> ""
                            hardJoin -> "\n"
                            dstEd.text.endsWith(' ') || dstEd.text.endsWith('\t') || pullSp.startsWith(' ') || pullSp.startsWith('\t') -> ""
                            else -> " "
                        }
                        if (sep.isNotEmpty()) dstEd.text.append(sep)
                        dstEd.text.append(pullSp)
                        dstBlock.text = dstEd.text.toString()
                        dstBlock.spans = RichText.toJson(dstEd.text)

                        nextEd.text.delete(0, cutPos)
                        firstBlock.text = nextEd.text.toString()
                        firstBlock.spans = RichText.toJson(nextEd.text)
                        nextPage.startsNewParagraph = stripNl
                        nextEd.suppressAutoCapAtStart = shouldSuppressAutoCapStart(pIdx + 1)

                        if (cursorWasInNext && prevCursor >= 0) {
                            if (prevCursor < cutPos) {
                                val newPos = (dstOldLen + sep.length + prevCursor.coerceAtMost(pullSp.length)).coerceIn(0, dstEd.text.length)
                                dstEd.setSelection(newPos)
                                dstEd.requestFocus()
                                activeBlockId = dstBlock.id
                                activePageIdx = pIdx
                            } else {
                                nextEd.setSelection((prevCursor - cutPos).coerceIn(0, nextEd.text.length))
                            }
                        } else if (prevFocusId == dstBlock.id && prevCursor >= 0) {
                            dstEd.setSelection(prevCursor.coerceIn(0, dstEd.text.length))
                        }
                        return true
                    }
                } finally {
                    suppressHistory = prevSup
                    paginating = false
                    updateFormatToolbar()
                    if (paginationBurstCount < 10) {
                        workspace.post { schedulePaginationPass(resetBurst = false, allowPullUp = true) }
                    }
                }
            }
        }
    }

    private fun checkAndSplitOverflow(pIdx: Int, bIdx: Int, block: TextBlock, ed: NoteEditText): Boolean {
        if (readMode || !note.pagedMode || paginating || doc.pages.size >= 40 || paginationBurstCount >= 10) return false
        val fullSp = ed.text
        if (fullSp.isEmpty()) return false

        val layout = ed.layout ?: return false
        val lineCount = layout.lineCount
        if (lineCount <= 0) return false

        val pageH = NotePageMetrics.pageHeightPx(this)
        val pagePad = NotePageMetrics.pagePadPx(this)
        val maxContentBottom = pageH - pagePad
        val edBaseTop = ed.top + ed.compoundPaddingTop

        var overflowLine = -1
        for (l in 0 until lineCount) {
            if (edBaseTop + layout.getLineBottom(l) > maxContentBottom + 2) {
                overflowLine = l
                break
            }
        }
        if (overflowLine < 0) return false

        if (overflowLine == 0) {
            if (hasMeaningfulPrecedingBlocks(doc.pages[pIdx], bIdx)) {
                val wasFocused = (ed.hasFocus() || activeBlockId == block.id)
                val oldSel = selS(ed)
                return moveBlocksFromIndexToNextPage(
                    pIdx,
                    bIdx,
                    focusId = if (wasFocused) block.id else null,
                    focusCursor = if (wasFocused) oldSel else -1
                )
            }
            return false
        }

        paginating = true
        paginationBurstCount++
        try {
            // Strip any active IME composing spans BEFORE splitting so zero stale composing spans leak across pages!
            BaseInputConnection.removeComposingSpans(ed.text)
            ed.clearComposingText()

            val oldSel = selS(ed)
            val wasFocused = (ed.hasFocus() || activeBlockId == block.id)
            val splitPos = layout.getLineStart(overflowLine).coerceIn(0, fullSp.length)
            val curPage = doc.pages[pIdx]
            val hasTrailingOnCur = bIdx + 1 < curPage.blocks.size
            val nextPageIdx = pIdx + 1

            // Case A: User hit Enter on the last line of this A4 page -> jump cleanly & instantly to next page!
            if (splitPos >= fullSp.length) {
                if (fullSp.isEmpty() || fullSp.last() != '\n') return false

                if (!hasTrailingOnCur) {
                    val prevSup = suppressHistory
                    suppressHistory = true
                    try {
                        ed.text.delete(fullSp.length - 1, fullSp.length)
                        block.text = ed.text.toString()
                        block.spans = RichText.toJson(ed.text)

                        val nextPage = if (nextPageIdx < doc.pages.size) {
                            doc.pages[nextPageIdx]
                        } else {
                            val np = NotePage(manualBreak = false, startsNewParagraph = true)
                            doc.pages.add(np)
                            appendPageViewInPlace(np)
                            np
                        }
                        nextPage.manualBreak = false
                        nextPage.startsNewParagraph = true

                        val first = nextPage.blocks.firstOrNull()
                        val nextEd = if (first is TextBlock) textEditors[first.id] else null
                        if (first is TextBlock && nextEd != null) {
                            nextEd.suppressAutoCapAtStart = false
                            if (wasFocused) {
                                workspace.allowAutoScrollFor(400L)
                                nextEd.setSelection(0)
                                nextEd.requestFocus()
                                activeBlockId = first.id
                                activePageIdx = nextPageIdx
                                scrollToPageTop(nextPageIdx)
                            }
                            return true
                        }
                    } finally {
                        suppressHistory = prevSup
                    }
                }

                // Fallback when trailing Table/Image blocks must also follow onto nextPage
                syncEditorsToDoc()
                val trimmed = ed.text.subSequence(0, maxOf(0, ed.text.length - 1)) as android.text.Spanned
                block.text = trimmed.toString()
                block.spans = RichText.toJson(trimmed)
                val trailingBlocks = curPage.blocks.subList(bIdx + 1, curPage.blocks.size).toList()
                curPage.blocks.subList(bIdx + 1, curPage.blocks.size).clear()
                val nextPage = if (nextPageIdx < doc.pages.size) {
                    doc.pages[nextPageIdx]
                } else {
                    NotePage(manualBreak = false, startsNewParagraph = true).also { doc.pages.add(it) }
                }
                nextPage.manualBreak = false
                nextPage.startsNewParagraph = true
                if (nextPage.blocks.isNotEmpty() && nextPage.blocks.first().let { it is TextBlock && it.text.isEmpty() }) {
                    nextPage.blocks.removeAt(0)
                }
                nextPage.blocks.addAll(0, trailingBlocks)
                nextPage.ensureNotEmpty()
                val nextBlockId = (nextPage.blocks.firstOrNull() as? TextBlock)?.id
                val targetFocus = if (wasFocused) nextBlockId else activeBlockId
                val targetCursor = if (wasFocused) 0 else -1
                if (wasFocused) workspace.allowAutoScrollFor(400L)
                rebuildWorkspace(focusBlockId = targetFocus, focusCursorPos = targetCursor, preserveScroll = true)
                if (wasFocused) scrollToPageTop(nextPageIdx)
                return true
            }

            // Case B: Actual text wrapped / overflowed past bottom of this A4 page
            val stripTrailingNl = splitPos > 0 && fullSp[splitPos - 1] == '\n'
            val keepEnd = if (stripTrailingNl) splitPos - 1 else splitPos
            val tailSp = SpannableStringBuilder(fullSp.subSequence(splitPos, fullSp.length))
            BaseInputConnection.removeComposingSpans(tailSp)

            // FAST ZERO-REBUILD IN-PLACE PATH (handles 99% of all page transitions in < 2ms!)
            if (!hasTrailingOnCur) {
                val prevSup = suppressHistory
                suppressHistory = true
                try {
                    val nextPage = if (nextPageIdx < doc.pages.size) {
                        doc.pages[nextPageIdx]
                    } else {
                        val np = NotePage(manualBreak = false, startsNewParagraph = stripTrailingNl)
                        doc.pages.add(np)
                        appendPageViewInPlace(np)
                        np
                    }
                    val first = nextPage.blocks.firstOrNull()
                    val nextEd = if (first is TextBlock) textEditors[first.id] else null

                    if (first is TextBlock && nextEd != null) {
                        val prevNextWasHard = nextPage.startsNewParagraph
                        nextPage.manualBreak = false
                        nextPage.startsNewParagraph = stripTrailingNl

                        // 1. Trim Page `pIdx` IN-PLACE (zero setText, zero JSON!)
                        ed.text.delete(keepEnd, ed.text.length)
                        block.text = ed.text.toString()
                        block.spans = RichText.toJson(ed.text)

                        // 2. Prepend overflowing slice to Page `pIdx + 1` IN-PLACE!
                        BaseInputConnection.removeComposingSpans(nextEd.text)
                        val sep = when {
                            nextEd.text.isEmpty() -> ""
                            tailSp.endsWith('\n') || nextEd.text.startsWith('\n') -> ""
                            prevNextWasHard -> "\n"
                            tailSp.endsWith(' ') || tailSp.endsWith('\t') || nextEd.text.startsWith(' ') || nextEd.text.startsWith('\t') -> ""
                            else -> " "
                        }
                        if (sep.isNotEmpty()) tailSp.append(sep)
                        nextEd.text.insert(0, tailSp)
                        first.text = nextEd.text.toString()
                        first.spans = RichText.toJson(nextEd.text)

                        // 3. Configure mid-sentence auto-cap suppression & move cursor cleanly
                        nextEd.suppressAutoCapAtStart = shouldSuppressAutoCapStart(nextPageIdx)
                        val cursorMovedToNext = wasFocused && oldSel >= splitPos
                        if (cursorMovedToNext) {
                            val newPos = (oldSel - splitPos).coerceIn(0, nextEd.text.length)
                            workspace.allowAutoScrollFor(400L)
                            nextEd.setSelection(newPos)
                            nextEd.requestFocus()
                            activeBlockId = first.id
                            activePageIdx = nextPageIdx
                            scrollToPageTop(nextPageIdx)
                        } else if (wasFocused) {
                            ed.setSelection(oldSel.coerceIn(0, ed.text.length))
                        }
                        return true
                    }
                } finally {
                    suppressHistory = prevSup
                }
            }

            // Fallback when Page `pIdx` has trailing Table/Image blocks or Page `pIdx + 1` starts with a Table/Image
            syncEditorsToDoc()
            val keepSp = fullSp.subSequence(0, keepEnd) as android.text.Spanned
            block.text = keepSp.toString()
            block.spans = RichText.toJson(keepSp)
            val spillText = tailSp.toString()
            val spillSpans = RichText.toJson(tailSp)

            val nextBlock: TextBlock
            if (nextPageIdx < doc.pages.size) {
                val nextPage = doc.pages[nextPageIdx]
                val prevNextWasHard = nextPage.startsNewParagraph
                nextPage.manualBreak = false
                nextPage.startsNewParagraph = stripTrailingNl
                val first = nextPage.blocks.firstOrNull()
                if (first is TextBlock) {
                    prependToTextBlock(first, spillText, spillSpans, hardBreak = prevNextWasHard)
                    nextBlock = first
                } else {
                    nextBlock = TextBlock(text = spillText, spans = spillSpans)
                    nextPage.blocks.add(0, nextBlock)
                }
            } else {
                nextBlock = TextBlock(text = spillText, spans = spillSpans)
                doc.pages.add(
                    NotePage(
                        blocks = mutableListOf(nextBlock),
                        manualBreak = false,
                        startsNewParagraph = stripTrailingNl
                    )
                )
            }

            if (hasTrailingOnCur) {
                val trailingBlocks = curPage.blocks.subList(bIdx + 1, curPage.blocks.size).toList()
                curPage.blocks.subList(bIdx + 1, curPage.blocks.size).clear()
                val destPage = doc.pages[nextPageIdx]
                val insertPos = (destPage.blocks.indexOf(nextBlock) + 1).coerceIn(0, destPage.blocks.size)
                destPage.blocks.addAll(insertPos, trailingBlocks)
                destPage.ensureNotEmpty()
            }

            val cursorMovedToNext = wasFocused && oldSel >= splitPos
            val focusId = if (cursorMovedToNext) nextBlock.id else if (wasFocused) block.id else activeBlockId
            val cursorPos = when {
                cursorMovedToNext -> (oldSel - splitPos).coerceIn(0, spillText.length)
                wasFocused -> oldSel.coerceIn(0, block.text.length)
                else -> -1
            }

            if (cursorMovedToNext) workspace.allowAutoScrollFor(400L)
            rebuildWorkspace(focusBlockId = focusId, focusCursorPos = cursorPos, preserveScroll = true)
            if (cursorMovedToNext) scrollToPageTop(nextPageIdx)
            return true
        } finally {
            paginating = false
            updateFormatToolbar()
            if (paginationBurstCount < 10) {
                workspace.post { schedulePaginationPass(resetBurst = false, allowPullUp = false) }
            }
        }
    }

    private fun prependToTextBlock(
        target: TextBlock,
        prefixText: String,
        prefixSpansJson: String,
        hardBreak: Boolean = true
    ) {
        if (prefixText.isEmpty()) return
        if (target.text.isEmpty()) {
            target.text = prefixText
            target.spans = prefixSpansJson
            return
        }
        val sep = when {
            prefixText.endsWith("\n") || target.text.startsWith("\n") -> ""
            hardBreak -> "\n"
            prefixText.endsWith(" ") || prefixText.endsWith("\t") || target.text.startsWith(" ") || target.text.startsWith("\t") -> ""
            else -> " "
        }
        val shift = prefixText.length + sep.length

        val merged = JSONArray()
        try {
            val a1 = JSONArray(prefixSpansJson)
            for (i in 0 until a1.length()) merged.put(a1.getJSONObject(i))
        } catch (_: Exception) {
        }
        try {
            val a2 = JSONArray(target.spans)
            for (i in 0 until a2.length()) {
                val o = a2.getJSONObject(i)
                val copy = JSONObject(o.toString())
                copy.put("s", o.getInt("s") + shift)
                copy.put("e", o.getInt("e") + shift)
                merged.put(copy)
            }
        } catch (_: Exception) {
        }
        target.text = prefixText + sep + target.text
        target.spans = merged.toString()
    }

    private fun addBlocksToContainer(
        container: ViewGroup,
        page: NotePage,
        pageIdx: Int,
        baseTf: Typeface,
        expandLastText: Boolean
    ) {
        if (readMode) {
            val availW = if (note.pagedMode) {
                NotePageMetrics.pageWidthPx(this) - NotePageMetrics.pagePadPx(this) * 2
            } else {
                (resources.displayMetrics.widthPixels - dp(32)).coerceAtLeast(dp(200))
            }
            for (block in page.blocks) {
                when (block) {
                    is TextBlock -> {
                        if (block.text.isEmpty() && page.blocks.size > 1) continue
                        val tv = TextView(this)
                        val sp = RichText.fromJson(block.text, block.spans, note.lineSpacing) { store.typeface(it) }
                        RichText.refreshTaskSpans(sp, C.PURPLE, note.fg)
                        tv.text = sp
                        tv.textSize = note.size
                        tv.setTextColor(note.fg)
                        tv.typeface = baseTf
                        tv.setLineSpacing(0f, note.lineSpacing)
                        tv.setPadding(0, dp(2), 0, dp(2))
                        tv.isFocusable = false
                        tv.isClickable = false
                        container.addView(tv, lp())
                    }
                    is TableBlock -> {
                        val tblView = NoteExporter.buildStaticTableView(this, store, block, note, baseTf, availW)
                        container.addView(tblView, lp(top = 6).apply { bottomMargin = dp(6) })
                    }
                    is ImageBlock -> {
                        val imgView = NoteExporter.buildStaticImageView(this, store, block, note, availW, baseTf)
                        if (imgView != null) {
                            container.addView(imgView, lp(top = 6).apply { bottomMargin = dp(8) })
                        }
                    }
                }
            }
            return
        }

        page.blocks.forEachIndexed { bIdx, block ->
            val isLast = bIdx == page.blocks.lastIndex
            when (block) {
                is TextBlock -> {
                    val ed = NoteEditText(this)
                    ed.hint = if (bIdx == 0 && pageIdx == 0 && page.blocks.size == 1) tr("Пишите здесь…") else ""
                    ed.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    ed.gravity = Gravity.TOP or Gravity.START
                    ed.setBackgroundColor(Color.TRANSPARENT)
                    ed.setTextColor(note.fg)
                    ed.setHintTextColor(withAlpha(note.fg, 40))
                    ed.textSize = note.size
                    ed.typeface = baseTf
                    ed.setLineSpacing(0f, note.lineSpacing)
                    ed.setPadding(0, dp(2), 0, dp(2))
                    if (isLast && expandLastText) {
                        ed.minLines = 10
                    } else if (note.pagedMode && page.blocks.size == 1) {
                        ed.minHeight = NotePageMetrics.pageHeightPx(this) - NotePageMetrics.pagePadPx(this) * 2
                    } else {
                        ed.minLines = 1
                    }

                    ed.suppressAutoCapAtStart = (bIdx == 0 && shouldSuppressAutoCapStart(pageIdx))
                    if (block.lineStyles.isNotEmpty()) {
                        blockLineStyles[block.id] = CursorStyle.mapFromJson(block.lineStyles)
                    }
                    val initialSp = RichText.fromJson(block.text, block.spans, note.lineSpacing) { store.typeface(it) }
                    RichText.refreshTaskSpans(initialSp, C.PURPLE, note.fg)
                    ed.setText(initialSp)
                    syncEmptyCursorAppearance(ed, block.id, pageIdx)

                    ed.setOnKeyListener { _, keyCode, event ->
                        if (keyCode == KeyEvent.KEYCODE_DEL &&
                            event.action == KeyEvent.ACTION_DOWN &&
                            selS(ed) == 0 && selE(ed) == 0
                        ) {
                            if (ed.text.isEmpty() && page.blocks.size > 1) {
                                recordBeforeDiscreteChange()
                                page.blocks.removeAt(bIdx)
                                page.ensureNotEmpty()
                                val prevBlk = if (bIdx > 0) page.blocks.getOrNull(bIdx - 1) else null
                                val focusId = (prevBlk as? TextBlock)?.id
                                val focusPos = (prevBlk as? TextBlock)?.text?.length ?: -1
                                rebuildWorkspace(focusBlockId = focusId, focusCursorPos = focusPos, preserveScroll = true)
                                finalizeDiscreteChange()
                                return@setOnKeyListener true
                            }
                            if (note.pagedMode && pageIdx > 0 && bIdx == 0) {
                                recordBeforeDiscreteChange()
                                syncEditorsToDoc()
                                page.manualBreak = false
                                val prevPage = doc.pages[pageIdx - 1]
                                val prevTb = prevPage.blocks.lastOrNull { it is TextBlock } as? TextBlock
                                if (ed.text.isEmpty() && page.blocks.size == 1 && prevTb != null && textEditors[prevTb.id] != null) {
                                    val prevEd = textEditors[prevTb.id]!!
                                    prevEd.setSelection(prevEd.text.length)
                                    prevEd.requestFocus()
                                    activeBlockId = prevTb.id
                                    activePageIdx = pageIdx - 1
                                    removePageViewInPlace(pageIdx)
                                } else if (prevTb != null) {
                                    if (prevTb.text.endsWith("\n")) {
                                        prevTb.text = prevTb.text.dropLast(1)
                                    } else if (prevTb.text.isNotEmpty() && ed.text.isNotEmpty()) {
                                        prevTb.text = prevTb.text.dropLast(1)
                                    }
                                    rebuildWorkspace(focusBlockId = prevTb.id, focusCursorPos = prevTb.text.length, preserveScroll = true)
                                    schedulePaginationPass(resetBurst = true, delayMs = 30L, allowPullUp = true)
                                }
                                finalizeDiscreteChange()
                                return@setOnKeyListener true
                            }
                        }
                        false
                    }

                    wireRichTextEditor(
                        ed = ed,
                        editorId = block.id,
                        pageIdx = pageIdx,
                        baseSizeSp = note.size.toInt(),
                        onAfterTextChangedExtra = { _, didDelete ->
                            if (note.pagedMode && !paginating) {
                                if (didDelete) {
                                    schedulePaginationPass(resetBurst = true, delayMs = 40L, allowPullUp = true)
                                } else {
                                    // Check synchronously if last line already crosses A4 bottom -> 0ms immediate handoff!
                                    val l = ed.layout
                                    val maxBot = NotePageMetrics.pageHeightPx(this) - NotePageMetrics.pagePadPx(this)
                                    val overflows = l != null && l.lineCount > 0 &&
                                        (ed.top + ed.compoundPaddingTop + l.getLineBottom(l.lineCount - 1) > maxBot + 2)
                                    if (overflows) {
                                        schedulePaginationPass(resetBurst = true, delayMs = 0L, allowPullUp = false)
                                    }
                                }
                            }
                        }
                    )
                    blockViews[block.id] = ed
                    val lp = if (isLast && expandLastText) LinearLayout.LayoutParams(MATCH, 0, 1f) else lp()
                    container.addView(ed, lp)
                }
                is TableBlock -> {
                    val tv = buildEditableTableView(block, page, pageIdx, baseTf)
                    blockViews[block.id] = tv
                    container.addView(tv, lp(top = 6))
                }
                is ImageBlock -> {
                    val iv = buildEditableImageView(block, page, pageIdx, baseTf)
                    blockViews[block.id] = iv
                    container.addView(iv, lp(top = 6))
                }
            }
        }
    }

    private fun wireRichTextEditor(
        ed: NoteEditText,
        editorId: String,
        pageIdx: Int,
        baseSizeSp: Int,
        onFocusExtra: (() -> Unit)? = null,
        onAfterTextChangedExtra: ((Editable, Boolean) -> Unit)? = null
    ) {
        textEditors[editorId] = ed
        editorBaseSize[editorId] = baseSizeSp

        ed.allowBringIntoView = { workspace.canAutoScrollToCursor() }
        ed.onShortTap = { workspace.allowAutoScrollFor(600L) }
        if (!editorId.startsWith("tbl:")) {
            ed.onCommitImageUri = { uri ->
                imgExecutor.execute {
                    val fn = store.importNoteImage(uri)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (fn != null) {
                            insertBlockAtCursor(ImageBlock(fileName = fn))
                        } else {
                            Toast.makeText(this, tr("Не удалось загрузить фото"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        ed.onCheckboxToggle = { lineStart ->
            recordBeforeDiscreteChange()
            suppressHistory = true
            if (RichText.toggleTaskAtLineStart(ed.text, lineStart)) {
                RichText.refreshTaskSpans(ed.text, C.PURPLE, note.fg)
            }
            suppressHistory = false
            finalizeDiscreteChange()
        }

        var internalWatch = false
        var insertedNewlinePos = -1
        var lastInsertStart = -1
        var lastInsertCount = 0
        var lastDeletedChars = false
        var beforeEditLine = 0
        var beforeWasEmptyLine = false
        var beforeRemovedNl = 0
        var addedNl = 0
        var deletedCharStyle: CursorStyle? = null

        ed.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(cs: CharSequence?, st: Int, cnt: Int, aft: Int) {
                if (internalWatch || suppressHistory || cs == null) return
                beforeEditLine = lineIndexAt(cs, st)
                beforeWasEmptyLine = isLineEmptyAt(cs, st)
                var remNl = 0
                val endDel = (st + cnt).coerceAtMost(cs.length)
                for (i in st.coerceAtLeast(0) until endDel) {
                    if (cs[i] == '\n') remNl++
                }
                beforeRemovedNl = remNl
                deletedCharStyle = null
                if (cnt > 0 && cs is Editable) {
                    // Snapshot the exact style of the character being erased so erasing a line/note back to empty
                    // NEVER resets font, size, color, bold/italic/underline/strike, or alignment to defaults!
                    var samplePos = -1
                    for (i in st.coerceAtLeast(0) until endDel) {
                        if (cs[i] != '\n') { samplePos = i; break }
                    }
                    if (samplePos >= 0) {
                        deletedCharStyle = captureCompleteStyleAtChar(cs, samplePos, baseSizeSp)
                    } else {
                        blockLineStyles[editorId]?.get(beforeEditLine)?.let {
                            deletedCharStyle = it.copy()
                        }
                    }
                }
            }

            override fun onTextChanged(cs: CharSequence?, st: Int, bef: Int, cnt: Int) {
                if (internalWatch || suppressHistory) return
                insertedNewlinePos = if (cnt == 1 && cs != null && st < cs.length && cs[st] == '\n') st else -1
                lastDeletedChars = bef > cnt
                var addNl = 0
                if (cs != null && cnt > 0) {
                    val endAdd = (st + cnt).coerceAtMost(cs.length)
                    for (i in st.coerceAtLeast(0) until endAdd) {
                        if (cs[i] == '\n') addNl++
                    }
                }
                addedNl = addNl
                if (cnt > 0) {
                    lastInsertStart = st
                    lastInsertCount = cnt
                } else {
                    lastInsertStart = -1
                    lastInsertCount = 0
                }
            }

            override fun afterTextChanged(editable: Editable?) {
                if (editable == null || internalWatch) return
                internalWatch = true
                applyingPendingNow = true
                try {
                    val insS = lastInsertStart
                    val insC = lastInsertCount
                    val remNl = beforeRemovedNl
                    val addNl = addedNl
                    val editLine = beforeEditLine
                    val wasEmptyLine = beforeWasEmptyLine
                    val savedDelStyle = deletedCharStyle
                    lastInsertStart = -1
                    lastInsertCount = 0
                    beforeRemovedNl = 0
                    addedNl = 0
                    deletedCharStyle = null

                    if (!suppressHistory && (remNl > 0 || addNl > 0)) {
                        shiftLineStyles(editorId, editLine, remNl, addNl)
                    }

                    // If user erased text and the line (or entire note) just became empty, preserve its exact style!
                    if (!suppressHistory && lastDeletedChars && savedDelStyle != null && !savedDelStyle.isEmpty()) {
                        val curPos = selS(ed).coerceIn(0, editable.length)
                        if (isLineEmptyAt(editable, curPos)) {
                            val curLine = lineIndexAt(editable, curPos)
                            blockLineStyles.getOrPut(editorId) { HashMap() }[curLine] = savedDelStyle.copy()
                            if (editable.isEmpty() && !editorId.startsWith("tbl:")) {
                                val al = savedDelStyle.align ?: Layout.Alignment.ALIGN_NORMAL
                                ed.gravity = Gravity.TOP or gravityForAlign(al)
                            }
                        }
                    }

                    var needReflow = false
                    val isPureSingleNewline = (insC == 1 && insertedNewlinePos == insS)

                    if (!suppressHistory && insC > 0 && insS >= 0 && !isPureSingleNewline) {
                        val cs = insS.coerceIn(0, editable.length)
                        val ce = (insS + insC).coerceIn(cs, editable.length)
                        if (ce > cs) {
                            val activeMid = if (midLineBlockId == editorId) midLineStyle else null
                            if (activeMid != null && !activeMid.isEmpty()) {
                                if (!editorId.startsWith("tbl:") && ed.gravity != (Gravity.TOP or Gravity.START)) {
                                    ed.gravity = Gravity.TOP or Gravity.START
                                }
                                if (RichText.applyCursorStyle(editable, cs, ce, activeMid, baseSizeSp, note.font, note.lineSpacing) { store.typeface(it) }) {
                                    needReflow = true
                                }
                                clearPendingTyping()
                            } else if (wasEmptyLine) {
                                val targetLine = lineIndexAt(editable, cs)
                                val eff = resolveEmptyLineStyle(ed, editorId, pageIdx, targetLine)
                                if (!eff.isEmpty()) {
                                    if (!editorId.startsWith("tbl:") && ed.gravity != (Gravity.TOP or Gravity.START)) {
                                        ed.gravity = Gravity.TOP or Gravity.START
                                    }
                                    if (RichText.applyCursorStyle(editable, cs, ce, eff, baseSizeSp, note.font, note.lineSpacing) { store.typeface(it) }) {
                                        needReflow = true
                                    }
                                }
                            } else {
                                // Typing right before index 0 of an already-styled line: inherit style of the char right after!
                                val (lStart, lEnd) = lineBoundsAt(editable, cs)
                                if (cs == lStart && ce < lEnd) {
                                    val nextCharSt = RichText.captureCharStyle(editable, ce, note.lineSpacing)
                                    if (!nextCharSt.isEmpty()) {
                                        if (RichText.applyCursorStyle(editable, cs, ce, nextCharSt, baseSizeSp, note.font, note.lineSpacing) { store.typeface(it) }) {
                                            needReflow = true
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val nlPos = insertedNewlinePos
                    insertedNewlinePos = -1
                    if (!suppressHistory && nlPos >= 0 && nlPos <= editable.length) {
                        // Stop HeadingSpan at the newline so the next line starts cleanly as Normal text (Notion-style)
                        for (hs in editable.getSpans(nlPos, minOf(editable.length, nlPos + 1), HeadingSpan::class.java)) {
                            val hst = editable.getSpanStart(hs)
                            val hen = editable.getSpanEnd(hs)
                            if (hen > nlPos) {
                                editable.removeSpan(hs)
                                if (nlPos > hst) {
                                    editable.setSpan(HeadingSpan(hs.level), hst, nlPos, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                }
                            }
                        }
                        // Split AlignmentSpan cleanly at newline so each paragraph stays independent
                        for (alSp in editable.getSpans(maxOf(0, nlPos - 1), minOf(editable.length, nlPos + 1), android.text.style.AlignmentSpan.Standard::class.java)) {
                            val ast = editable.getSpanStart(alSp)
                            val aen = editable.getSpanEnd(alSp)
                            if (ast <= nlPos && aen >= nlPos) {
                                editable.removeSpan(alSp)
                                if (nlPos > ast) {
                                    editable.setSpan(android.text.style.AlignmentSpan.Standard(alSp.alignment), ast, nlPos, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
                                }
                                if (aen > nlPos + 1) {
                                    editable.setSpan(android.text.style.AlignmentSpan.Standard(alSp.alignment), nlPos + 1, aen, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
                                }
                            }
                        }
                        // If user pressed Enter on an empty line with custom size, lock that empty line's height on '\n'!
                        if (wasEmptyLine && nlPos in 0 until editable.length && editable[nlPos] == '\n') {
                            val prevLineIdx = lineIndexAt(editable, nlPos)
                            val prevEff = resolveEmptyLineStyle(ed, editorId, pageIdx, prevLineIdx)
                            val prevSz = when {
                                prevEff.heading != null && prevEff.heading!! in 1..4 -> (baseSizeSp * headingScaleFor(prevEff.heading!!)).roundToInt()
                                prevEff.size != null -> prevEff.size!!
                                else -> baseSizeSp
                            }.coerceIn(MIN_SIZE, MAX_SIZE)
                            if (prevSz != baseSizeSp || abs(ed.textSize - baseSizeSp * resources.displayMetrics.scaledDensity) > 0.5f) {
                                RichText.setEmptyNewlineSize(editable, nlPos, prevSz)
                                needReflow = true
                            }
                        }
                        // If user had armed a mid-line style at end of line and pressed Enter, carry it to the new line!
                        if (midLineBlockId == editorId && midLineStyle != null && !midLineStyle!!.isEmpty()) {
                            val newLineIdx = lineIndexAt(editable, nlPos + 1)
                            val carried = midLineStyle!!.copy().apply { heading = null }
                            if (!carried.isEmpty()) {
                                blockLineStyles.getOrPut(editorId) { HashMap() }[newLineIdx] = carried
                            }
                            clearPendingTyping()
                        }

                        val t = editable.toString()
                        val prevStart = t.lastIndexOf('\n', nlPos - 1) + 1
                        val prevLine = t.substring(prevStart, nlPos)
                        var lead = 0
                        while (lead < prevLine.length && (prevLine[lead] == ' ' || prevLine[lead] == '\t')) lead++
                        val indentPrefix = prevLine.substring(0, lead)
                        val rest = prevLine.substring(lead)
                        val carryListSt = if (nlPos > prevStart) {
                            RichText.captureCharStyle(editable, nlPos - 1, note.lineSpacing)
                        } else CursorStyle()

                        fun styleInsertedListPrefix(stPos: Int, enPos: Int) {
                            if (!carryListSt.isEmpty() && enPos > stPos) {
                                if (RichText.applyCursorStyle(editable, stPos, enPos, carryListSt, baseSizeSp, note.font, note.lineSpacing) { store.typeface(it) }) {
                                    needReflow = true
                                }
                            }
                        }

                        val numMatch = Regex("^(\\d+)\\. (.*)$").matchEntire(rest)
                        when {
                            rest.startsWith(RichText.TASK_UNCHECKED) || rest.startsWith(RichText.TASK_CHECKED) -> {
                                val bodyAfterBox = rest.substring(2)
                                if (bodyAfterBox.isBlank()) {
                                    val delEnd = if (nlPos + 1 >= editable.length) nlPos + 1 else nlPos
                                    editable.delete(prevStart, delEnd)
                                    ed.setSelection(prevStart.coerceAtMost(editable.length))
                                } else {
                                    val insertStr = indentPrefix + RichText.TASK_UNCHECKED
                                    editable.insert(nlPos + 1, insertStr)
                                    styleInsertedListPrefix(nlPos + 1, nlPos + 1 + insertStr.length)
                                    ed.setSelection((nlPos + 1 + insertStr.length).coerceAtMost(editable.length))
                                }
                            }
                            rest.startsWith("• ") -> {
                                val bodyAfterBullet = rest.substring(2)
                                if (bodyAfterBullet.isBlank()) {
                                    val delEnd = if (nlPos + 1 >= editable.length) nlPos + 1 else nlPos
                                    editable.delete(prevStart, delEnd)
                                    ed.setSelection(prevStart.coerceAtMost(editable.length))
                                } else {
                                    val insertStr = indentPrefix + "• "
                                    editable.insert(nlPos + 1, insertStr)
                                    styleInsertedListPrefix(nlPos + 1, nlPos + 1 + insertStr.length)
                                    ed.setSelection((nlPos + 1 + insertStr.length).coerceAtMost(editable.length))
                                }
                            }
                            numMatch != null -> {
                                val curNum = numMatch.groupValues[1].toIntOrNull() ?: 1
                                val bodyAfterNum = numMatch.groupValues[2]
                                if (bodyAfterNum.isBlank()) {
                                    val delEnd = if (nlPos + 1 >= editable.length) nlPos + 1 else nlPos
                                    editable.delete(prevStart, delEnd)
                                    ed.setSelection(prevStart.coerceAtMost(editable.length))
                                } else {
                                    val nextNum = curNum + 1
                                    val insertStr = "$indentPrefix$nextNum. "
                                    editable.insert(nlPos + 1, insertStr)
                                    val afterIns = nlPos + 1 + insertStr.length
                                    styleInsertedListPrefix(nlPos + 1, afterIns)
                                    RichText.renumberFollowingLines(editable, afterIns, indentPrefix, nextNum)
                                    ed.setSelection(afterIns.coerceAtMost(editable.length))
                                }
                            }
                        }
                    }
                    RichText.refreshTaskSpans(editable, C.PURPLE, note.fg)
                    if (needReflow) forceReflow(ed)
                } finally {
                    applyingPendingNow = false
                    internalWatch = false
                }
                val didDelete = lastDeletedChars
                lastDeletedChars = false
                if (!suppressHistory) {
                    syncEmptyCursorAppearance(ed, editorId, pageIdx)
                    workspace.allowAutoScrollFor(350L)
                    scheduleTypingCheckpoint()
                    updateFormatToolbar()
                    onAfterTextChangedExtra?.invoke(editable, didDelete)
                }
            }
        })

        ed.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                if (activeBlockId != editorId) clearPendingTyping()
                activeBlockId = editorId
                activePageIdx = pageIdx
                if (ed.text.isEmpty() && !editorId.startsWith("tbl:")) {
                    val effAl = resolveEmptyLineStyle(ed, editorId, pageIdx, 0).align ?: Layout.Alignment.ALIGN_NORMAL
                    ed.gravity = Gravity.TOP or gravityForAlign(effAl)
                }
                onFocusExtra?.invoke()
                updateFormatToolbar()
            }
        }
        ed.onSelectionChangeListener = {
            activeBlockId = editorId
            activePageIdx = pageIdx
            if (!applyingPendingNow) {
                val s = selS(ed)
                val e = selE(ed)
                // Only clear mid-line temporary override when cursor moves; NEVER clear persistent blockLineStyles!
                if (midLineBlockId != null && (midLineBlockId != editorId || s != e || s != midLineCursorPos)) {
                    clearPendingTyping()
                }
                if (ed.text.isEmpty() && !editorId.startsWith("tbl:")) {
                    val effAl = resolveEmptyLineStyle(ed, editorId, pageIdx, 0).align ?: Layout.Alignment.ALIGN_NORMAL
                    val desiredG = Gravity.TOP or gravityForAlign(effAl)
                    if (ed.gravity != desiredG) ed.gravity = desiredG
                }
            }
            updateFormatToolbar()
        }
    }

    // ==================== EDITABLE PHOTO BLOCK ====================
    private fun buildEditableImageView(
        img: ImageBlock,
        page: NotePage,
        pageIdx: Int,
        baseTf: Typeface
    ): LinearLayout {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(0, dp(2), 0, dp(6))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(2), dp(2), dp(2), dp(4))

        val badge = label("🖼 ${img.widthPercent}%", 11.5f, withAlpha(note.fg, 65), true)
        bar.addView(badge, lp(0, WRAP, 1f))

        fun miniBtn(txt: String, col: Int = withAlpha(note.fg, 78), act: () -> Unit): TextView {
            val b = TextView(this)
            b.text = txt
            b.textSize = 11.5f
            b.setTypeface(b.typeface, Typeface.BOLD)
            b.setTextColor(col)
            b.setPadding(dp(8), dp(4), dp(8), dp(4))
            b.background = roundedStroke(withAlpha(note.fg, 8), withAlpha(note.fg, 22), 8, 1)
            b.setOnClickListener { act() }
            return b
        }

        bar.addView(miniBtn("−") {
            if (img.widthPercent > 25) {
                recordBeforeDiscreteChange()
                img.widthPercent = (img.widthPercent - 15).coerceAtLeast(25)
                rebuildWorkspace()
                finalizeDiscreteChange()
            }
        }, lp(WRAP, WRAP, 0f, 2))
        bar.addView(miniBtn("+") {
            if (img.widthPercent < 100) {
                recordBeforeDiscreteChange()
                img.widthPercent = (img.widthPercent + 15).coerceAtMost(100)
                rebuildWorkspace()
                finalizeDiscreteChange()
            }
        }, lp(WRAP, WRAP, 0f, 2))
        bar.addView(miniBtn("↵↑") {
            insertTextAboveBlock(pageIdx, img)
        }, lp(WRAP, WRAP, 0f, 2))
        bar.addView(miniBtn("⚙") {
            openImageSettingsSheet(img, page, pageIdx)
        }, lp(WRAP, WRAP, 0f, 2))
        bar.addView(miniBtn("✕", C.RED) {
            confirm(tr("Удалить фото?")) {
                recordBeforeDiscreteChange()
                page.blocks.remove(img)
                page.ensureNotEmpty()
                rebuildWorkspace()
                finalizeDiscreteChange()
            }
        }, lp(WRAP, WRAP, 0f, 2))
        wrap.addView(bar, lp())

        val availW = if (note.pagedMode) {
            NotePageMetrics.pageWidthPx(this) - NotePageMetrics.pagePadPx(this) * 2
        } else {
            (resources.displayMetrics.widthPixels - dp(32)).coerceAtLeast(dp(200))
        }
        val bmp = store.noteImageBitmap(img.fileName)
        if (bmp != null) {
            var targetW = maxOf(dp(64), (availW * img.widthPercent / 100f).roundToInt())
            val aspect = bmp.height.toFloat() / maxOf(1, bmp.width).toFloat()
            var targetH = maxOf(dp(48), (targetW * aspect).roundToInt())
            if (note.pagedMode) {
                val maxImgH = (NotePageMetrics.pageHeightPx(this) - NotePageMetrics.pagePadPx(this) * 2 - dp(56)).coerceAtLeast(dp(120))
                if (targetH > maxImgH) {
                    targetH = maxImgH
                    targetW = maxOf(dp(64), (targetH / maxOf(0.05f, aspect)).roundToInt())
                }
            }

            val holder = LinearLayout(this)
            holder.orientation = LinearLayout.VERTICAL
            holder.gravity = when (img.align) {
                0 -> Gravity.START
                2 -> Gravity.END
                else -> Gravity.CENTER_HORIZONTAL
            }

            val iv = ImageView(this)
            iv.setImageBitmap(bmp)
            iv.scaleType = ImageView.ScaleType.FIT_XY
            if (img.rounded) {
                val rad = dp(10).toFloat()
                iv.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, rad)
                    }
                }
                iv.clipToOutline = true
            }
            iv.setOnClickListener { openImageSettingsSheet(img, page, pageIdx) }
            holder.addView(iv, LinearLayout.LayoutParams(targetW, targetH))

            if (img.caption.isNotBlank()) {
                val capTv = TextView(this)
                capTv.text = img.caption
                capTv.textSize = (note.size * 0.72f).coerceIn(10f, 20f)
                capTv.setTextColor(withAlpha(note.fg, 68))
                capTv.typeface = Typeface.create(baseTf, Typeface.ITALIC)
                capTv.gravity = when (img.align) {
                    0 -> Gravity.START
                    2 -> Gravity.END
                    else -> Gravity.CENTER_HORIZONTAL
                }
                holder.addView(capTv, LinearLayout.LayoutParams(targetW, WRAP).apply { topMargin = dp(4) })
            }
            wrap.addView(holder, lp())
        } else {
            val missing = label(tr("Изображение не найдено"), 12.5f, C.MUTED)
            missing.setPadding(dp(12), dp(14), dp(12), dp(14))
            missing.background = roundedStroke(withAlpha(note.fg, 8), withAlpha(note.fg, 24), 10, 1)
            wrap.addView(missing, lp())
        }
        return wrap
    }

    private fun openImageSettingsSheet(img: ImageBlock, page: NotePage, pageIdx: Int) {
        dismissPopup()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        fun mutateImg(act: () -> Unit) {
            recordBeforeDiscreteChange()
            act()
            rebuildWorkspace()
            finalizeDiscreteChange()
        }

        val capEt = input(tr("Подпись под фото (необязательно)"), img.caption)
        capEt.setSingleLine(true)

        val ctrlHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderControls() {
            ctrlHost.preserveParentScroll {
            ctrlHost.removeAllViews()
            ctrlHost.addView(settingsGroup {
                val wWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                }
                wWrap.addView(label(tr("Ширина фото: {0}%", img.widthPercent), 13.5f, C.TEXT, true))
                val wPresets = intArrayOf(35, 50, 75, 100)
                val wIdx = wPresets.indices.minByOrNull { abs(wPresets[it] - img.widthPercent) } ?: 3
                wWrap.addView(
                    segmentedControl(listOf("35%", "50%", "75%", "100%"), wIdx, C.PURPLE) { idx ->
                        mutateImg { img.widthPercent = wPresets[idx] }
                        renderControls()
                    },
                    lp(top = 6)
                )
                addView(wWrap, lp())
                addView(groupDivider())

                val aWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                }
                aWrap.addView(label(tr("Выравнивание"), 13.5f, C.TEXT))
                aWrap.addView(
                    segmentedControl(listOf("⇤ " + tr("Слева"), "↔ " + tr("По центру"), "⇥ " + tr("Справа")), img.align, C.PURPLE) {
                        mutateImg { img.align = it }
                        renderControls()
                    },
                    lp(top = 6)
                )
                addView(aWrap, lp())
                addView(groupDivider())

                addView(switchRow(tr("Скруглённые углы"), null, img.rounded) {
                    mutateImg { img.rounded = !img.rounded }
                    renderControls()
                })
            }, lp())
            }
        }
        renderControls()
        col.addView(ctrlHost, lp())

        col.addView(label(tr("Подпись под фото"), 13f, C.MUTED), lp(top = 12))
        col.addView(capEt, lp(top = 4))

        var dlgRef: Dialog? = null
        col.addView(softButton(tr("🖼  Заменить фото"), C.BLUE) {
            dlgRef?.dismiss()
            pendingReplaceImageBlock = img
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
            startActivityForResult(i, 23)
        }, lp(top = 10))

        dlgRef = showBottomSheet(
            title = tr("Настройка фото"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Удалить фото"), C.RED, outline = true) {
                    confirm(tr("Удалить фото?")) {
                        mutateImg {
                            page.blocks.remove(img)
                            page.ensureNotEmpty()
                        }
                    }
                },
                SheetAction(tr("Сохранить"), C.BLUE) {
                    val newCap = capEt.text.toString().trim()
                    if (newCap != img.caption) {
                        mutateImg { img.caption = newCap }
                    }
                }
            ),
            scrollableBody = true
        )
    }

    private fun pickPhotoToInsert() {
        dismissPopup()
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(i, 22)
    }

    private fun insertBlockAtCursor(newBlock: NoteBlock) {
        recordBeforeDiscreteChange()
        val pIdx = activePageIdx.coerceIn(0, doc.pages.lastIndex)
        val page = doc.pages[pIdx]
        val activeIdx = activeBlockId?.let { id -> page.blocks.indexOfFirst { it.id == id } } ?: -1

        if (activeIdx >= 0 && page.blocks[activeIdx] is TextBlock) {
            val tb = page.blocks[activeIdx] as TextBlock
            val ed = textEditors[tb.id]
            val cursor = if (ed != null) selS(ed).coerceIn(0, ed.text.length) else tb.text.length
            when {
                tb.text.isEmpty() -> {
                    page.blocks[activeIdx] = newBlock
                }
                cursor == 0 -> {
                    page.blocks.add(activeIdx, newBlock)
                }
                ed != null && cursor < ed.text.length -> {
                    val beforeSub = ed.text.subSequence(0, cursor) as android.text.Spanned
                    val afterSub = ed.text.subSequence(cursor, ed.text.length) as android.text.Spanned
                    tb.text = beforeSub.toString().trimEnd('\n')
                    tb.spans = RichText.toJson(beforeSub)
                    val afterBlock = TextBlock(text = afterSub.toString().trimStart('\n'), spans = RichText.toJson(afterSub))
                    page.blocks.add(activeIdx + 1, newBlock)
                    if (afterBlock.text.isNotEmpty()) page.blocks.add(activeIdx + 2, afterBlock)
                }
                else -> {
                    page.blocks.add(activeIdx + 1, newBlock)
                }
            }
        } else if (page.blocks.size == 1 && page.blocks[0].let { it is TextBlock && it.text.isEmpty() }) {
            page.blocks[0] = newBlock
        } else {
            page.blocks.add(newBlock)
        }
        page.ensureNotEmpty()
        rebuildWorkspace()
        finalizeDiscreteChange()
    }

    // ==================== EDITABLE TABLE BLOCK ====================
    private fun toggleTableResizeMode(tableId: String) {
        dismissPopup()
        if (resizingTableId == tableId) {
            resizingTableId = null
            rebuildWorkspace(preserveScroll = true)
        } else {
            commitTypingCheckpoint()
            clearPendingTyping()
            syncEditorsToDoc()
            hideSoftKeyboard()
            currentFocus?.clearFocus()
            resizingTableId = tableId
            rebuildWorkspace(focusBlockId = null, focusCursorPos = -1, preserveScroll = true)
            Toast.makeText(this, tr("Тяните границы столбцов и строк пальцем"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildEditableTableView(
        table: TableBlock,
        page: NotePage,
        pageIdx: Int,
        baseTf: Typeface
    ): LinearLayout {
        table.normalize()
        val isResizing = resizingTableId == table.id
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(0, dp(2), 0, dp(6))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(2), dp(2), dp(2), dp(4))

        val defaultBadgeText = if (isResizing) {
            "⤢ " + tr("Тяните границы")
        } else {
            "⊞ ${table.rows.size}×${table.colCount()}"
        }
        val badge = label(defaultBadgeText, 11.5f, if (isResizing) C.BLUE else withAlpha(note.fg, 65), true)
        badge.maxLines = 1
        badge.ellipsize = TextUtils.TruncateAt.END
        bar.addView(badge, lp(0, WRAP, 1f))

        fun miniBtn(txt: String, col: Int = withAlpha(note.fg, 78), filledBg: Int = 0, act: () -> Unit): TextView {
            val b = TextView(this)
            b.text = txt
            b.textSize = 11.5f
            b.setTypeface(b.typeface, Typeface.BOLD)
            b.setTextColor(if (filledBg != 0) contrast(filledBg) else col)
            b.setPadding(dp(8), dp(4), dp(8), dp(4))
            b.background = if (filledBg != 0) {
                rounded(filledBg, 8)
            } else {
                roundedStroke(withAlpha(note.fg, 8), withAlpha(note.fg, 22), 8, 1)
            }
            b.setOnClickListener { act() }
            return b
        }

        if (isResizing) {
            bar.addView(miniBtn("↺", C.AMBER) {
                recordBeforeDiscreteChange()
                for (i in table.colWeights.indices) table.colWeights[i] = 1f
                for (i in table.rowHeightsDp.indices) table.rowHeightsDp[i] = 0
                table.tableWidthPercent = 100
                rebuildWorkspace()
                finalizeDiscreteChange()
            }, lp(WRAP, WRAP, 0f, 2))
            bar.addView(miniBtn("✓ " + tr("Готово"), C.BLUE, C.BLUE) {
                toggleTableResizeMode(table.id)
            }, lp(WRAP, WRAP, 0f, 2))
        } else {
            bar.addView(miniBtn(tr("＋ Стр.")) {
                recordBeforeDiscreteChange()
                table.addRow(atTop = false)
                rebuildWorkspace()
                finalizeDiscreteChange()
            }, lp(WRAP, WRAP, 0f, 2))
            bar.addView(miniBtn(tr("＋ Стб.")) {
                recordBeforeDiscreteChange()
                table.addCol(atLeft = false)
                rebuildWorkspace()
                finalizeDiscreteChange()
            }, lp(WRAP, WRAP, 0f, 2))
            bar.addView(miniBtn("↵↑") {
                insertTextAboveBlock(pageIdx, table)
            }, lp(WRAP, WRAP, 0f, 2))
            bar.addView(miniBtn("🎨", C.PURPLE) {
                openTableCellStylesSheet(table, page, pageIdx)
            }, lp(WRAP, WRAP, 0f, 2))
            bar.addView(miniBtn("⤢", C.BLUE) {
                toggleTableResizeMode(table.id)
            }, lp(WRAP, WRAP, 0f, 2))
            bar.addView(miniBtn("⚙") {
                openTableSettingsSheet(table, page, pageIdx)
            }, lp(WRAP, WRAP, 0f, 2))
            bar.addView(miniBtn("✕", C.RED) {
                confirm(tr("Удалить таблицу?")) {
                    recordBeforeDiscreteChange()
                    if (resizingTableId == table.id) resizingTableId = null
                    page.blocks.remove(table)
                    page.ensureNotEmpty()
                    rebuildWorkspace()
                    finalizeDiscreteChange()
                }
            }, lp(WRAP, WRAP, 0f, 2))
        }
        wrap.addView(bar, lp())

        val availW = if (note.pagedMode) {
            NotePageMetrics.pageWidthPx(this) - NotePageMetrics.pagePadPx(this) * 2
        } else {
            (resources.displayMetrics.widthPixels - dp(32)).coerceAtLeast(dp(200))
        }
        val targetW = maxOf(dp(80), (availW * table.tableWidthPercent / 100f).roundToInt())

        lateinit var gridRef: TableGridView
        val grid = TableGridView(
            ctx = this,
            table = table,
            note = note,
            baseTf = baseTf,
            fontResolver = { store.typeface(it) },
            editable = true,
            resizeMode = isResizing,
            maxPageAvailWidthPx = availW,
            zoomScaleProvider = { workspace.currentZoom() },
            onCellEditorCreated = { r, c, cellEd ->
                val cId = cellEditorId(table.id, r, c)
                val effectiveCellSp = table.effectiveCellFontSize(r, c, note.size).roundToInt()
                wireRichTextEditor(
                    ed = cellEd,
                    editorId = cId,
                    pageIdx = pageIdx,
                    baseSizeSp = effectiveCellSp,
                    onFocusExtra = {
                        selectedTableCell[table.id] = r to c
                        gridRef.setHighlightedCell(r, c)
                        workspace.allowAutoScrollFor(400L)
                    },
                    onAfterTextChangedExtra = { editable, didDelete ->
                        if (r in table.rows.indices && c in table.rows[r].indices) {
                            table.rows[r][c] = editable.toString()
                            table.cellSpans[r][c] = RichText.toJson(editable)
                        }
                        schedulePaginationPass(resetBurst = true, delayMs = 80L, allowPullUp = didDelete)
                    }
                )
            },
            onResizeStart = {
                recordBeforeDiscreteChange()
            },
            onResizeStatus = { status ->
                badge.text = "⤢ $status"
            },
            onResizeFinished = {
                badge.text = defaultBadgeText
                finalizeDiscreteChange()
                schedulePaginationPass(resetBurst = true)
            }
        )
        gridRef = grid
        tableGridViews[table.id] = grid
        if (!isResizing) {
            selectedTableCell[table.id]?.let { (sr, sc) ->
                if (sr in table.rows.indices && sc in 0 until table.colCount()) {
                    grid.setHighlightedCell(sr, sc)
                }
            }
        }

        val holder = LinearLayout(this)
        holder.orientation = LinearLayout.VERTICAL
        holder.gravity = when (table.tableAlign) {
            0 -> Gravity.START
            2 -> Gravity.END
            else -> Gravity.CENTER_HORIZONTAL
        }
        val gridW = if (table.tableWidthPercent >= 100 && !isResizing) MATCH else targetW
        holder.addView(grid, LinearLayout.LayoutParams(gridW, WRAP))
        wrap.addView(holder, lp())
        return wrap
    }

    // ==================== FORMAT TOOLBAR STATE ====================
    private fun updateFormatToolbar() {
        val ed = activeEditor()
        if (ed == null) {
            sizeBtn.text = "${note.size.toInt()} ▾"
            selFontBtn.text = "Aa ▾"
            headingBtn.text = "H ▾"
            lineSpacingBtn.text = "↕ ${fmtSpacing(note.lineSpacing)}"
            return
        }
        val bId = blockIdOf(ed)
        val s = selS(ed)
        val e = selE(ed)
        val baseDefSz = defaultSizeFor(ed)
        val activeSt = if (s == e && bId != null) resolveActiveCursorStyle(ed, bId, activePageIdx, s) else null

        val isB = activeSt?.bold ?: RichText.hasStyle(ed.text, s, e, "b")
        val isI = activeSt?.italic ?: RichText.hasStyle(ed.text, s, e, "i")
        val isU = activeSt?.under ?: RichText.hasStyle(ed.text, s, e, "u")
        val isX = activeSt?.strike ?: RichText.hasStyle(ed.text, s, e, "x")
        setFmtHighlight(boldBtn, isB)
        setFmtHighlight(italicBtn, isI)
        setFmtHighlight(underBtn, isU)
        setFmtHighlight(strikeBtn, isX)

        fun setTxt(tv: TextView, value: String) {
            if (tv.text?.toString() != value) tv.text = value
        }

        val hLvl = activeSt?.heading ?: RichText.headingAt(ed.text, s, e)
        setTxt(headingBtn, if (hLvl in 1..4) "H$hLvl ▾" else "H ▾")
        setFmtHighlight(headingBtn, hLvl in 1..4)

        val sz = currentEffectiveSize(ed, s, e)
        setTxt(sizeBtn, if (sz > 0) "$sz ▾" else "— ▾")
        setFmtHighlight(sizeBtn, sz > 0 && sz != baseDefSz)

        val curFont = if (activeSt != null && activeSt.fontSet) activeSt.fontName else RichText.fontAt(ed.text, s, e, note.font)
        val hasCustomFont = curFont != note.font
        setFmtHighlight(selFontBtn, hasCustomFont)
        setTxt(selFontBtn, if (curFont != null) "Aa: " + curFont.substringBeforeLast('.').take(7) else "Aa ▾")

        val curCol = activeSt?.color ?: RichText.colorAt(ed.text, s, e)
        setFmtHighlight(colorBtn, curCol != null && curCol != note.fg)

        val ls = activeSt?.lineSpacing ?: RichText.lineSpacingAt(ed.text, s, e, note.lineSpacing)
        setTxt(lineSpacingBtn, "↕ ${fmtSpacing(ls)}")
        setFmtHighlight(lineSpacingBtn, abs(ls - note.lineSpacing) >= 0.02f)

        val listKind = RichText.listKindAt(ed.text, s, e)
        setFmtHighlight(checkBtn, listKind == 1)
        setFmtHighlight(bulletBtn, listKind == 2)
        setFmtHighlight(numListBtn, listKind == 3)

        val curAlign = activeSt?.align ?: RichText.alignAt(ed.text, s, e)
        setFmtHighlight(alignLeftBtn, false)
        setFmtHighlight(alignCenterBtn, curAlign == Layout.Alignment.ALIGN_CENTER)
        setFmtHighlight(alignRightBtn, curAlign == Layout.Alignment.ALIGN_OPPOSITE)
    }

    // ==================== UNIFIED THREE-DOTS DOCUMENT MENU ====================
    private fun openDocumentMenu() {
        dismissPopup()
        val items = mutableListOf<SheetItem>()

        if (readMode) {
            items.add(SheetItem("✎", C.BLUE, tr("Режим редактирования"), tr("Вернуться к редактированию текста и элементов")) {
                toggleReadMode()
            })
        } else {
            items.add(SheetItem("📖", C.CYAN, tr("Режим просмотра"), tr("Чтение и масштабирование без клавиатуры и курсора")) {
                toggleReadMode()
            })
            // 1. Insert elements (Photo & Table)
            items.add(SheetItem("🖼", C.BLUE, tr("Добавить фото"), tr("Вставить изображение из галереи в заметку")) {
                pickPhotoToInsert()
            })
            items.add(SheetItem("⊞", C.PURPLE, tr("Создать таблицу"), tr("Вставить таблицу в текущую позицию курсора")) {
                openCreateTableSheet()
            })

            // 2. Whole-page settings
            items.add(SheetItem("🎨", C.CYAN, tr("Цвет листа"), tr("Готовые темы или выбор из палитры")) {
                pickPageColor()
            })
            items.add(SheetItem(
                if (note.pagedMode) "📄" else "📜",
                C.PURPLE,
                tr("Формат заметки"),
                if (note.pagedMode) tr("По страницам") + " (A4)" else tr("Сплошной лист")
            ) {
                togglePagedMode()
            })
            if (note.pagedMode) {
                items.add(SheetItem("＋", C.BLUE, tr("Добавить страницу"), tr("Добавить новую страницу в конец документа")) {
                    recordBeforeDiscreteChange()
                    val np = NotePage(manualBreak = true, startsNewParagraph = true)
                    doc.pages.add(np)
                    rebuildWorkspace(focusBlockId = (np.blocks.firstOrNull() as? TextBlock)?.id, focusCursorPos = 0, preserveScroll = false)
                    finalizeDiscreteChange()
                    workspace.vScroll.post { workspace.vScroll.fullScroll(View.FOCUS_DOWN) }
                })
            }

            val folderName = store.noteFolder(note.folderId)?.name ?: tr("Без папки")
            items.add(SheetItem("📁", C.AMBER, tr("Папка для заметки"), folderName) {
                pickFolder()
            })
        }

        // 3. Copy, Duplicate & Export
        items.add(SheetItem("📋", C.CYAN, tr("Копировать текст"), tr("Скопировать содержание заметки в буфер обмена")) {
            copyWholeNote()
        })
        items.add(SheetItem("⧉", C.PURPLE, tr("Дублировать заметку"), tr("Создать вторую такую же заметку")) {
            duplicateCurrentNote()
        })
        items.add(SheetItem("⬆", C.GREEN, tr("Сохранить / Экспорт заметки"), tr("PDF, PNG, JPG, HTML, Markdown, TXT")) {
            openExportSheet()
        })

        // 4. Reset zoom / global style / delete
        if (abs(workspace.currentZoom() - 1f) > 0.02f) {
            items.add(SheetItem("🔍", C.BLUE, tr("Сбросить масштаб (100%)"), tr("Сейчас: {0}%", (workspace.currentZoom() * 100).toInt())) {
                workspace.setZoom(1f)
            })
        }
        if (!readMode && note.customStyle) {
            items.add(SheetItem("🌐", C.PURPLE, tr("Вернуть общий стиль заметок"), tr("Сбросить цвет листа, размер и шрифт к общим")) {
                val gs = store.globalNoteStyle()
                note.customStyle = false
                note.bg = gs.bg
                note.fg = gs.fg
                note.size = gs.size
                note.font = gs.font
                note.lineSpacing = gs.lineSpacing
                rebuildWorkspace()
                Toast.makeText(this, tr("Применены общие настройки заметок"), Toast.LENGTH_SHORT).show()
            })
        }
        items.add(SheetItem("✕", C.RED, tr("Удалить заметку"), tr("Без возможности восстановления"), destructive = true) {
            confirm(tr("Удалить заметку?")) {
                store.deleteNote(note.id)
                deleted = true
                finish()
            }
        })
        showMenuSheet(if (note.title.isBlank()) tr("Заметка") else note.title, null, items, cancelText = tr("Закрыть"))
    }

    private fun togglePagedMode() {
        dismissPopup()
        syncEditorsToDoc()
        if (note.pagedMode) {
            if (doc.pages.size > 1) {
                confirm(tr("Объединить все {0} страниц в один сплошной лист? Текст и таблицы сохранятся.", doc.pages.size), destructive = false) {
                    recordBeforeDiscreteChange()
                    doc.mergeIntoSinglePage()
                    note.pagedMode = false
                    rebuildWorkspace(preserveScroll = false)
                    finalizeDiscreteChange()
                }
            } else {
                note.pagedMode = false
                rebuildWorkspace(preserveScroll = false)
            }
        } else {
            note.pagedMode = true
            rebuildWorkspace(preserveScroll = false)
            Toast.makeText(this, tr("Режим страниц включён"), Toast.LENGTH_SHORT).show()
        }
    }

    private fun openPageMenu(pageIdx: Int) {
        dismissPopup()
        val items = mutableListOf<SheetItem>()
        items.add(SheetItem("＋", C.BLUE, tr("Добавить страницу после"), tr("Вставить чистую страницу")) {
            recordBeforeDiscreteChange()
            val np = NotePage(manualBreak = true, startsNewParagraph = true)
            doc.pages.add(pageIdx + 1, np)
            rebuildWorkspace(focusBlockId = (np.blocks.firstOrNull() as? TextBlock)?.id, focusCursorPos = 0)
            finalizeDiscreteChange()
        })
        if (pageIdx > 0) {
            items.add(SheetItem("↑", C.PURPLE, tr("Переместить выше"), null) {
                recordBeforeDiscreteChange()
                val p = doc.pages.removeAt(pageIdx)
                doc.pages.add(pageIdx - 1, p)
                rebuildWorkspace()
                finalizeDiscreteChange()
            })
        }
        if (pageIdx < doc.pages.lastIndex) {
            items.add(SheetItem("↓", C.PURPLE, tr("Переместить ниже"), null) {
                recordBeforeDiscreteChange()
                val p = doc.pages.removeAt(pageIdx)
                doc.pages.add(pageIdx + 1, p)
                rebuildWorkspace()
                finalizeDiscreteChange()
            })
        }
        if (doc.pages.size > 1) {
            items.add(SheetItem("✕", C.RED, tr("Удалить страницу {0}", pageIdx + 1), tr("Без возможности восстановления"), destructive = true) {
                confirm(tr("Удалить страницу {0} и всё на ней?", pageIdx + 1)) {
                    recordBeforeDiscreteChange()
                    doc.pages.removeAt(pageIdx)
                    doc.ensureNotEmpty()
                    rebuildWorkspace()
                    finalizeDiscreteChange()
                }
            })
        }
        showMenuSheet(tr("Страница {0} из {1}", pageIdx + 1, doc.pages.size), null, items)
    }

    private fun pickPageColor() {
        dismissPopup()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        var dlgRef: Dialog? = null

        col.addView(label(tr("Готовые цвета листа"), 13f, C.MUTED, true))
        val presetRow = LinearLayout(this)
        for ((name, pair) in NoteStyle.presets()) {
            val (pBg, pFg) = pair
            val chip = TextView(this)
            chip.text = name
            chip.textSize = 13f
            chip.setTextColor(pFg)
            chip.setPadding(dp(12), dp(8), dp(12), dp(8))
            val cd = rounded(pBg, 12)
            val sel = note.bg == pBg && note.fg == pFg
            cd.setStroke(dp(if (sel) 2 else 1), if (sel) C.PURPLE else 0x55FFFFFF)
            chip.background = cd
            chip.setOnClickListener {
                note.customStyle = true
                note.bg = pBg
                note.fg = pFg
                dlgRef?.dismiss()
                rebuildWorkspace()
            }
            presetRow.addView(chip, lp(WRAP, WRAP, 0f, 3))
        }
        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        hs.addView(presetRow)
        col.addView(hs, lp(top = 6))

        col.addView(softButton(tr("🎨  Выбрать любой цвет из палитры"), C.BLUE) {
            dlgRef?.dismiss()
            pickColor(tr("Цвет листа"), note.bg) { c ->
                note.customStyle = true
                note.bg = c
                note.fg = contrast(c)
                rebuildWorkspace()
            }
        }, lp(top = 12))

        dlgRef = showBottomSheet(
            title = tr("Цвет листа"),
            bodyView = col,
            actions = listOf(SheetAction(tr("Отмена"), outline = true))
        )
    }

    private fun copyWholeNote() {
        dismissPopup()
        syncEditorsToDoc()
        val txt = doc.plainTextSummary().trim()
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("note", txt))
        Toast.makeText(this, tr("Скопировано"), Toast.LENGTH_SHORT).show()
    }

    private fun duplicateCurrentNote() {
        dismissPopup()
        persistNote()
        store.duplicateNote(note)
        val folder = store.noteFolder(note.folderId)
        val msg = if (folder != null) {
            tr("Копия сохранена в папке «{0}»", folder.name)
        } else {
            tr("Создана копия заметки")
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // ==================== EXPORT / SAVE NOTE ====================
    private fun openExportSheet() {
        dismissPopup()
        syncEditorsToDoc()
        showMenuSheet(
            title = tr("Сохранить / Экспорт заметки"),
            subtitle = tr("Выберите формат файла"),
            items = listOf(
                SheetItem("PDF", NoteExportFormat.PDF.tint, tr("Документ PDF (.pdf)"), tr("Готово к печати и отправке с сохранением шрифтов и таблиц"), badgeTextSizeSp = 12f) {
                    chooseExportAction(NoteExportFormat.PDF)
                },
                SheetItem("PNG", NoteExportFormat.PNG.tint, tr("Изображение PNG (.png)"), tr("Фотография заметки в высоком качестве без потерь"), badgeTextSizeSp = 12f) {
                    chooseExportAction(NoteExportFormat.PNG)
                },
                SheetItem("JPG", NoteExportFormat.JPG.tint, tr("Фото JPG (.jpg)"), tr("Компактное изображение для мессенджеров"), badgeTextSizeSp = 12f) {
                    chooseExportAction(NoteExportFormat.JPG)
                },
                SheetItem("HTML", NoteExportFormat.HTML.tint, tr("Веб-страница (.html)"), tr("Сохраняет форматирование, цвета и таблицы для браузера"), badgeTextSizeSp = 11f) {
                    chooseExportAction(NoteExportFormat.HTML)
                },
                SheetItem("MD", NoteExportFormat.MD.tint, tr("Markdown (.md)"), tr("Удобно для Obsidian, Notion и GitHub"), badgeTextSizeSp = 12f) {
                    chooseExportAction(NoteExportFormat.MD)
                },
                SheetItem("TXT", NoteExportFormat.TXT.tint, tr("Обычный текст (.txt)"), tr("Чистый текст без разметки"), badgeTextSizeSp = 12f) {
                    chooseExportAction(NoteExportFormat.TXT)
                }
            )
        )
    }

    private fun chooseExportAction(format: NoteExportFormat) {
        val fileName = NoteExporter.fileNameFor(note, format)
        showMenuSheet(
            title = fileName,
            subtitle = tr("Куда сохранить экспортированную заметку?"),
            items = listOf(
                SheetItem("↗", C.BLUE, tr("Поделиться"), tr("Отправить в Telegram, мессенджер или открыть в другом приложении")) {
                    val f = NoteExporter.exportToCache(this, store, note, doc, format)
                    if (f == null) {
                        Toast.makeText(this, tr("Не удалось подготовить файл"), Toast.LENGTH_LONG).show()
                    } else {
                        val uri = ExportProvider.uriFor(f.name)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = format.mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, note.title.ifBlank { f.name })
                            clipData = ClipData.newRawUri(f.name, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(share, fileName))
                    }
                },
                SheetItem("💾", C.GREEN, tr("Сохранить в файлы"), tr("Выбрать папку на устройстве")) {
                    pendingExportFormat = format
                    val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = format.mime
                        putExtra(Intent.EXTRA_TITLE, fileName)
                    }
                    startActivityForResult(i, 21)
                }
            )
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            21 -> {
                val fmt = pendingExportFormat ?: return
                pendingExportFormat = null
                syncEditorsToDoc()
                val ok = NoteExporter.exportToUri(this, store, note, doc, fmt, uri)
                Toast.makeText(
                    this,
                    if (ok) tr("Заметка сохранена ({0})", fmt.ext.uppercase()) else tr("Не удалось сохранить файл"),
                    Toast.LENGTH_LONG
                ).show()
            }
            22 -> {
                imgExecutor.execute {
                    val fn = store.importNoteImage(uri)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (fn == null) {
                            Toast.makeText(this, tr("Не удалось загрузить фото"), Toast.LENGTH_SHORT).show()
                        } else {
                            insertBlockAtCursor(ImageBlock(fileName = fn))
                        }
                    }
                }
            }
            23 -> {
                val target = pendingReplaceImageBlock
                pendingReplaceImageBlock = null
                if (target == null) return
                imgExecutor.execute {
                    val fn = store.importNoteImage(uri)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (fn == null) {
                            Toast.makeText(this, tr("Не удалось загрузить фото"), Toast.LENGTH_SHORT).show()
                        } else {
                            recordBeforeDiscreteChange()
                            target.fileName = fn
                            rebuildWorkspace()
                            finalizeDiscreteChange()
                        }
                    }
                }
            }
        }
    }

    // ==================== TABLES: CREATE & SETTINGS ====================
    private fun openCreateTableSheet() {
        dismissPopup()
        var rCnt = 3
        var cCnt = 3
        var hasHeader = true
        var striped = true
        var rounded = true
        var borderStyle = 0

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        val rLbl = label("", 15f, C.TEXT, true).apply { gravity = Gravity.CENTER }
        val cLbl = label("", 15f, C.TEXT, true).apply { gravity = Gravity.CENTER }

        fun refreshCounts() {
            rLbl.text = tr("Строк: {0}", rCnt)
            cLbl.text = tr("Столбцов: {0}", cCnt)
        }
        refreshCounts()

        val rRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        rRow.addView(button("−") { if (rCnt > 1) { rCnt--; refreshCounts() } }, lp(WRAP))
        rRow.addView(rLbl, lp(0, WRAP, 1f))
        rRow.addView(button("+") { if (rCnt < 20) { rCnt++; refreshCounts() } }, lp(WRAP))
        col.addView(rRow, lp())

        val cRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        cRow.addView(button("−") { if (cCnt > 1) { cCnt--; refreshCounts() } }, lp(WRAP))
        cRow.addView(cLbl, lp(0, WRAP, 1f))
        cRow.addView(button("+") { if (cCnt < 8) { cCnt++; refreshCounts() } }, lp(WRAP))
        col.addView(cRow, lp(top = 8))

        val optsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderOpts() {
            optsBox.removeAllViews()
            optsBox.addView(settingsGroup {
                addView(switchRow(tr("Строка заголовка"), tr("Жирный текст и выделение верхней строки"), hasHeader) {
                    hasHeader = !hasHeader; renderOpts()
                })
                addView(groupDivider())
                addView(switchRow(tr("Чередование строк"), null, striped) {
                    striped = !striped; renderOpts()
                })
                addView(groupDivider())
                addView(switchRow(tr("Скруглённые углы"), null, rounded) {
                    rounded = !rounded; renderOpts()
                })
                addView(groupDivider())
                val bWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(12))
                }
                bWrap.addView(label(tr("Стиль границ"), 13.5f, C.TEXT))
                bWrap.addView(
                    segmentedControl(listOf(tr("Сетка"), tr("Линии"), tr("Жирная"), tr("Нет")), borderStyle, C.PURPLE) {
                        borderStyle = it; renderOpts()
                    },
                    lp(top = 6)
                )
                addView(bWrap, lp())
            }, lp())
        }
        renderOpts()
        col.addView(optsBox, lp(top = 12))

        showBottomSheet(
            title = tr("Создать таблицу"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Отмена"), outline = true),
                SheetAction(tr("Создать"), C.BLUE) {
                    insertBlockAtCursor(
                        TableBlock(
                            rows = MutableList(rCnt) { MutableList(cCnt) { "" } },
                            hasHeader = hasHeader,
                            borderStyle = borderStyle,
                            striped = striped,
                            rounded = rounded
                        )
                    )
                }
            ),
            scrollableBody = true
        )
    }

    private fun openTableSettingsSheet(table: TableBlock, page: NotePage, pageIdx: Int) {
        dismissPopup()
        table.normalize()
        var dlgRef: Dialog? = null
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        fun mutateTable(act: () -> Unit) {
            recordBeforeDiscreteChange()
            act()
            table.normalize()
            rebuildWorkspace()
            finalizeDiscreteChange()
        }

        fun renderSheet() {
            col.preserveParentScroll {
            col.removeAllViews()

            // 1. Cell styling, border resize & merging
            col.addView(sectionHeader(tr("Ячейки и границы")), lp())
            col.addView(settingsGroup {
                val styledCnt = table.styledCellCount()
                val styleSub = if (styledCnt > 0) {
                    tr("Настроено ячеек: {0} · шрифт, размер, цвет и фон", styledCnt)
                } else {
                    tr("Выделите нужные ячейки на схеме и задайте шрифт, размер и цвета")
                }
                addView(navRow("🎨", C.VIOLET, tr("Стиль ячеек (шрифт, размер, цвет)"), styleSub) {
                    dlgRef?.dismiss()
                    openTableCellStylesSheet(table, page, pageIdx)
                })
                addView(groupDivider())
                addView(navRow("⤢", C.BLUE, tr("Изменить границы пальцем"), tr("Тяните границы столбцов, строк и край таблицы прямо на листе")) {
                    dlgRef?.dismiss()
                    if (resizingTableId != table.id) toggleTableResizeMode(table.id)
                })
                addView(groupDivider())
                val mergeSub = if (table.merges.isEmpty()) {
                    tr("Выберите ячейки на схеме, чтобы объединить или разъединить")
                } else {
                    tr("Объединений: {0} · нажмите для управления", table.merges.size)
                }
                addView(navRow("⊞", C.PURPLE, tr("Объединить / Разъединить ячейки"), mergeSub) {
                    dlgRef?.dismiss()
                    openTableMergeSheet(table, page, pageIdx)
                })
                val hasCustomProps = table.tableWidthPercent != 100 ||
                    table.colWeights.any { abs(it - 1f) > 0.05f } ||
                    table.rowHeightsDp.any { it > 0 }
                if (hasCustomProps) {
                    addView(groupDivider())
                    addView(navRow("↺", C.AMBER, tr("Выровнять столбцы и строки"), tr("Вернуть равную ширину (100%) и авто-высоту строк")) {
                        mutateTable {
                            table.tableWidthPercent = 100
                            for (i in table.colWeights.indices) table.colWeights[i] = 1f
                            for (i in table.rowHeightsDp.indices) table.rowHeightsDp[i] = 0
                        }
                        renderSheet()
                    })
                }
            }, lp(top = 6))

            // 2. Rows & Columns count
            col.addView(sectionHeader(tr("Строки и столбцы"), "${table.rows.size} × ${table.colCount()}"), lp(top = 12))
            col.addView(settingsGroup {
                val box = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                box.addView(btnRow(
                    softButton(tr("＋ Строка сверху"), C.BLUE) { mutateTable { table.addRow(true) }; renderSheet() },
                    softButton(tr("＋ Строка снизу"), C.BLUE) { mutateTable { table.addRow(false) }; renderSheet() }
                ))
                box.addView(btnRow(
                    outlineButton(tr("− Строка сверху"), withAlpha(C.RED, 55), C.RED) {
                        if (table.rows.size > 1) { mutateTable { table.removeRow(true) }; renderSheet() }
                    },
                    outlineButton(tr("− Строка снизу"), withAlpha(C.RED, 55), C.RED) {
                        if (table.rows.size > 1) { mutateTable { table.removeRow(false) }; renderSheet() }
                    }
                ), lp(top = 6))
                box.addView(btnRow(
                    softButton(tr("＋ Столбец слева"), C.PURPLE) { mutateTable { table.addCol(true) }; renderSheet() },
                    softButton(tr("＋ Столбец справа"), C.PURPLE) { mutateTable { table.addCol(false) }; renderSheet() }
                ), lp(top = 10))
                box.addView(btnRow(
                    outlineButton(tr("− Столбец слева"), withAlpha(C.RED, 55), C.RED) {
                        if (table.colCount() > 1) { mutateTable { table.removeCol(true) }; renderSheet() }
                    },
                    outlineButton(tr("− Столбец справа"), withAlpha(C.RED, 55), C.RED) {
                        if (table.colCount() > 1) { mutateTable { table.removeCol(false) }; renderSheet() }
                    }
                ), lp(top = 6))
                addView(box, lp())
            }, lp(top = 6))

            // 3. Visual style
            col.addView(sectionHeader(tr("Оформление и форма")), lp(top = 12))
            col.addView(settingsGroup {
                if (table.tableWidthPercent < 100) {
                    val posWrap = LinearLayout(this@NoteEditorActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                    }
                    posWrap.addView(label(tr("Положение таблицы на листе"), 13.5f, C.TEXT))
                    posWrap.addView(
                        segmentedControl(listOf("⇤ " + tr("Слева"), "↔ " + tr("По центру"), "⇥ " + tr("Справа")), table.tableAlign, C.BLUE) { idx ->
                            mutateTable { table.tableAlign = idx }
                            renderSheet()
                        },
                        lp(top = 6)
                    )
                    addView(posWrap, lp())
                    addView(groupDivider())
                }

                addView(switchRow(tr("Строка заголовка"), tr("Жирный текст и выделение верхней строки"), table.hasHeader) {
                    mutateTable { table.hasHeader = !table.hasHeader }; renderSheet()
                })
                addView(groupDivider())
                addView(switchRow(tr("Чередование строк"), null, table.striped) {
                    mutateTable { table.striped = !table.striped }; renderSheet()
                })
                addView(groupDivider())
                addView(switchRow(tr("Скруглённые углы"), null, table.rounded) {
                    mutateTable { table.rounded = !table.rounded }; renderSheet()
                })
                addView(groupDivider())

                val bWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                }
                bWrap.addView(label(tr("Стиль границ"), 13.5f, C.TEXT))
                bWrap.addView(
                    segmentedControl(listOf(tr("Сетка"), tr("Линии"), tr("Жирная"), tr("Нет")), table.borderStyle, C.PURPLE) {
                        mutateTable { table.borderStyle = it }; renderSheet()
                    },
                    lp(top = 6)
                )
                addView(bWrap, lp())
                addView(groupDivider())

                val aWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                }
                aWrap.addView(label(tr("Выравнивание в ячейках"), 13.5f, C.TEXT))
                aWrap.addView(
                    segmentedControl(listOf("⇤ " + tr("Слева"), "↔ " + tr("По центру"), "⇥ " + tr("Справа")), table.align, C.PURPLE) {
                        mutateTable { table.align = it }; renderSheet()
                    },
                    lp(top = 6)
                )
                addView(aWrap, lp())
                addView(groupDivider())

                val pWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(12))
                }
                val padIdx = when {
                    table.cellPaddingDp <= 5 -> 0
                    table.cellPaddingDp >= 11 -> 2
                    else -> 1
                }
                pWrap.addView(label(tr("Отступы в ячейках"), 13.5f, C.TEXT))
                pWrap.addView(
                    segmentedControl(listOf(tr("Компакт."), tr("Обычн."), tr("Широкие")), padIdx, C.PURPLE) { idx ->
                        mutateTable {
                            table.cellPaddingDp = when (idx) {
                                0 -> 5
                                2 -> 12
                                else -> 8
                            }
                        }
                        renderSheet()
                    },
                    lp(top = 6)
                )
                addView(pWrap, lp())
                addView(groupDivider())

                val cWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(12))
                }
                val curBorder = if (table.borderColor != 0) table.borderColor else withAlpha(note.fg, 35)
                val curHeader = if (table.headerBg != 0) table.headerBg else blendColor(note.bg, note.fg, 0.12f)
                cWrap.addView(btnRow(
                    colorChip(tr("Границы"), curBorder) {
                        pickColor(tr("Цвет границ таблицы"), curBorder) { c ->
                            mutateTable { table.borderColor = c }; renderSheet()
                        }
                    },
                    colorChip(tr("Шапка"), curHeader) {
                        pickColor(tr("Цвет шапки таблицы"), curHeader) { c ->
                            mutateTable { table.headerBg = c }; renderSheet()
                        }
                    }
                ))
                if (table.borderColor != 0 || table.headerBg != 0) {
                    cWrap.addView(outlineButton(tr("Авто-цвета таблицы"), C.BORDER, C.TEXT) {
                        mutateTable { table.borderColor = 0; table.headerBg = 0 }; renderSheet()
                    }, lp(top = 8))
                }
                addView(cWrap, lp())
            }, lp(top = 6))
            }
        }
        renderSheet()

        dlgRef = showBottomSheet(
            title = tr("Настройка таблицы"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Удалить таблицу"), C.RED, outline = true) {
                    confirm(tr("Удалить таблицу?")) {
                        mutateTable {
                            if (resizingTableId == table.id) resizingTableId = null
                            page.blocks.remove(table)
                            page.ensureNotEmpty()
                        }
                    }
                },
                SheetAction(tr("Готово"), C.BLUE)
            ),
            scrollableBody = true
        )
    }

    /**
     * Visual interactive cell-styling sheet:
     * Tap individual cells, column headers (A/B/C), row headers (1/2/3), or quick-select chips
     * ("Все", "Шапка", "Снять", "Инверт.") to apply font, size, B/I/U/S, alignment, text color, and cell fill
     * to any chosen subset of cells in one tap!
     */
    private fun openTableCellStylesSheet(table: TableBlock, page: NotePage, pageIdx: Int) {
        dismissPopup()
        syncEditorsToDoc()
        table.normalize()

        fun allVisibleCells(): List<Pair<Int, Int>> {
            val out = ArrayList<Pair<Int, Int>>()
            for (r in table.rows.indices) {
                for (c in 0 until table.colCount()) {
                    if (!table.isHiddenByMerge(r, c)) out.add(r to c)
                }
            }
            return out
        }

        // Start with all cells selected so whole-table styling is instant, while 1 tap lets user narrow to any cells/rows/cols
        val selected = LinkedHashSet<Pair<Int, Int>>(allVisibleCells())
        var savedQuickSzScrollX = 0
        var lastQuickSzScroll: HorizontalScrollView? = null
        var dlgRef: Dialog? = null
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        fun colLetter(c: Int): String = if (c < 26) ('A' + c).toString() else "${c + 1}"

        fun stripInlineFromCell(r: Int, c: Int, kind: String) {
            val rawSp = table.spansAt(r, c)
            if (rawSp.isEmpty() || rawSp == "[]") return
            val sp = RichText.fromJson(table.rows[r][c], rawSp, note.lineSpacing) { store.typeface(it) }
            RichText.clearInlineSpan(sp, kind)
            table.cellSpans[r][c] = RichText.toJson(sp)
        }

        fun applyToSelected(stripKind: String?, mutateCell: (r: Int, c: Int, st: TableCellStyle) -> Unit) {
            if (selected.isEmpty()) {
                Toast.makeText(this, tr("Сначала выберите хотя бы одну ячейку"), Toast.LENGTH_SHORT).show()
                return
            }
            recordBeforeDiscreteChange()
            table.normalize()
            for ((r, c) in selected) {
                if (r !in table.rows.indices || c !in 0 until table.colCount() || table.isHiddenByMerge(r, c)) continue
                val st = table.getOrCreateCellStyle(r, c)
                mutateCell(r, c, st)
                if (stripKind != null) stripInlineFromCell(r, c, stripKind)
            }
            table.normalize()
            rebuildWorkspace()
            finalizeDiscreteChange()
        }

        fun clearSelectedStyles() {
            if (selected.isEmpty()) {
                Toast.makeText(this, tr("Сначала выберите хотя бы одну ячейку"), Toast.LENGTH_SHORT).show()
                return
            }
            recordBeforeDiscreteChange()
            table.normalize()
            for ((r, c) in selected) {
                if (r !in table.rows.indices || c !in 0 until table.colCount() || table.isHiddenByMerge(r, c)) continue
                table.clearCellStyle(r, c)
                stripInlineFromCell(r, c, "all")
            }
            table.normalize()
            rebuildWorkspace()
            finalizeDiscreteChange()
        }

        fun renderStyleUi() {
            lastQuickSzScroll?.let { savedQuickSzScrollX = it.scrollX }
            col.preserveParentScroll {
            col.removeAllViews()
            table.normalize()
            val numR = table.rows.size
            val numC = table.colCount()
            val visCells = allVisibleCells()
            selected.retainAll(visCells.toHashSet())

            col.addView(
                label(
                    tr("Выбирайте отдельные ячейки, строки (1, 2…) или столбцы (A, B…) и задавайте им нужный стиль."),
                    12f,
                    C.MUTED
                ),
                lp()
            )

            // Quick-select chips row
            fun qChip(txt: String, tint: Int, act: () -> Unit): TextView {
                val b = TextView(this)
                b.text = txt
                b.textSize = 12f
                b.setTypeface(b.typeface, Typeface.BOLD)
                b.setTextColor(tint)
                b.gravity = Gravity.CENTER
                b.setPadding(dp(8), dp(6), dp(8), dp(6))
                b.background = roundedStroke(blendColor(C.SURFACE, tint, if (C.dark) 0.18f else 0.10f), withAlpha(tint, 45), 9, 1)
                b.setOnClickListener { act(); renderStyleUi() }
                return b
            }

            col.addView(
                btnRow(
                    qChip(tr("Все"), C.BLUE) { selected.clear(); selected.addAll(visCells) },
                    qChip(tr("Шапка"), C.PURPLE) {
                        selected.clear()
                        for (c in 0 until numC) if (!table.isHiddenByMerge(0, c)) selected.add(0 to c)
                    },
                    qChip(tr("Снять"), C.MUTED) { selected.clear() },
                    qChip(tr("Инверт."), C.CYAN) {
                        val next = LinkedHashSet<Pair<Int, Int>>()
                        for (p in visCells) if (p !in selected) next.add(p)
                        selected.clear()
                        selected.addAll(next)
                    }
                ),
                lp(top = 8)
            )

            // Interactive visual table diagram with Column headers (A, B, C) + Row headers (1, 2, 3) + merged cell tiles
            val gridWrap = object : ViewGroup(this) {
                private val colHeaderViews = ArrayList<TextView>()
                private val rowHeaderViews = ArrayList<TextView>()
                private val tileViews = ArrayList<Triple<Int, Int, View>>()
                private val tileSpans = ArrayList<Pair<Int, Int>>()

                init {
                    // Column header buttons (A, B, C...)
                    for (c in 0 until numC) {
                        val colCells = visCells.filter { (rr, cc) ->
                            val m = table.mergeAt(rr, cc)
                            val cs = m?.colSpan ?: 1
                            c in cc until (cc + cs)
                        }
                        val allColSel = colCells.isNotEmpty() && colCells.all { it in selected }
                        val ch = TextView(this@NoteEditorActivity)
                        ch.text = colLetter(c)
                        ch.textSize = 11f
                        ch.setTypeface(ch.typeface, Typeface.BOLD)
                        ch.gravity = Gravity.CENTER
                        ch.setTextColor(if (allColSel) contrast(C.BLUE) else C.MUTED)
                        ch.background = if (allColSel) rounded(C.BLUE, 7) else roundedStroke(C.SURFACE2, C.BORDER, 7, 1)
                        ch.setOnClickListener {
                            if (allColSel) selected.removeAll(colCells.toSet()) else selected.addAll(colCells)
                            renderStyleUi()
                        }
                        colHeaderViews.add(ch)
                        addView(ch)
                    }

                    // Row header buttons (1, 2, 3...)
                    for (r in 0 until numR) {
                        val rowCells = visCells.filter { (rr, cc) ->
                            val m = table.mergeAt(rr, cc)
                            val rs = m?.rowSpan ?: 1
                            r in rr until (rr + rs)
                        }
                        val allRowSel = rowCells.isNotEmpty() && rowCells.all { it in selected }
                        val rh = TextView(this@NoteEditorActivity)
                        rh.text = "${r + 1}"
                        rh.textSize = 11f
                        rh.setTypeface(rh.typeface, Typeface.BOLD)
                        rh.gravity = Gravity.CENTER
                        rh.setTextColor(if (allRowSel) contrast(C.BLUE) else C.MUTED)
                        rh.background = if (allRowSel) rounded(C.BLUE, 7) else roundedStroke(C.SURFACE2, C.BORDER, 7, 1)
                        rh.setOnClickListener {
                            if (allRowSel) selected.removeAll(rowCells.toSet()) else selected.addAll(rowCells)
                            renderStyleUi()
                        }
                        rowHeaderViews.add(rh)
                        addView(rh)
                    }

                    // Individual (possibly merged) cell tiles
                    for ((r, c) in visCells) {
                        val m = table.mergeAt(r, c)
                        val rs = m?.rowSpan ?: 1
                        val cs = m?.colSpan ?: 1
                        val isSel = (r to c) in selected
                        val cst = table.styleAt(r, c)
                        val hasCustom = cst != null && !cst.isEmpty()

                        val tile = TextView(this@NoteEditorActivity)
                        val rawTxt = table.rows[r][c].trim()
                        val labelTxt = when {
                            rawTxt.isNotEmpty() -> rawTxt.take(9)
                            rs > 1 || cs > 1 -> "${rs}×${cs}"
                            else -> "${r + 1}:${colLetter(c)}"
                        }
                        tile.text = if (hasCustom) "● $labelTxt" else labelTxt
                        tile.textSize = 11f
                        tile.maxLines = 1
                        tile.ellipsize = TextUtils.TruncateAt.END
                        tile.gravity = Gravity.CENTER
                        tile.setPadding(dp(3), dp(3), dp(3), dp(3))

                        val bgCol = when {
                            cst != null && cst.bgColor != 0 -> cst.bgColor
                            isSel -> blendColor(C.SURFACE, C.BLUE, if (C.dark) 0.36f else 0.22f)
                            table.hasHeader && r == 0 -> blendColor(C.SURFACE2, C.PURPLE, if (C.dark) 0.22f else 0.12f)
                            else -> C.SURFACE2
                        }
                        val fgCol = when {
                            cst != null && cst.fgColor != 0 -> cst.fgColor
                            cst != null && cst.bgColor != 0 -> contrast(cst.bgColor)
                            isSel -> C.TEXT
                            else -> C.MUTED
                        }
                        val strokeCol = if (isSel) C.BLUE else if (hasCustom) C.PURPLE else C.BORDER
                        tile.setTextColor(fgCol)
                        val bFlag = (cst?.bold == 1) || (cst?.bold != 0 && table.hasHeader && r == 0) || isSel
                        val iFlag = (cst?.italic == 1)
                        val stInt = (if (bFlag) Typeface.BOLD else 0) or (if (iFlag) Typeface.ITALIC else 0)
                        val cellTf = if (cst != null && cst.fontSet && cst.fontName != null) store.typeface(cst.fontName) else null
                        tile.typeface = if (cellTf != null) Typeface.create(cellTf, stInt) else Typeface.create(Typeface.DEFAULT, stInt)
                        if (cst?.underline == 1) tile.paintFlags = tile.paintFlags or Paint.UNDERLINE_TEXT_FLAG
                        if (cst?.strike == 1) tile.paintFlags = tile.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                        tile.background = roundedStroke(bgCol, strokeCol, 8, if (isSel) 2 else 1)

                        tile.setOnClickListener {
                            val key = r to c
                            if (key in selected) selected.remove(key) else selected.add(key)
                            selectedTableCell[table.id] = key
                            renderStyleUi()
                        }
                        tileViews.add(Triple(r, c, tile))
                        tileSpans.add(rs to cs)
                        addView(tile)
                    }
                }

                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val totalW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
                    val rowHdrW = dp(26)
                    val colHdrH = dp(24)
                    val rowH = dp(38)
                    val gap = dp(4)
                    val gridW = maxOf(1, totalW - rowHdrW - gap)
                    val cellW = (gridW - gap * (numC - 1)) / maxOf(1, numC)

                    for (c in 0 until numC) {
                        colHeaderViews[c].measure(
                            MeasureSpec.makeMeasureSpec(maxOf(1, cellW), MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(colHdrH, MeasureSpec.EXACTLY)
                        )
                    }
                    for (r in 0 until numR) {
                        rowHeaderViews[r].measure(
                            MeasureSpec.makeMeasureSpec(rowHdrW, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(rowH, MeasureSpec.EXACTLY)
                        )
                    }
                    for (i in tileViews.indices) {
                        val (rs, cs) = tileSpans[i]
                        val w = cellW * cs + gap * (cs - 1)
                        val h = rowH * rs + gap * (rs - 1)
                        tileViews[i].third.measure(
                            MeasureSpec.makeMeasureSpec(maxOf(1, w), MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(maxOf(1, h), MeasureSpec.EXACTLY)
                        )
                    }
                    setMeasuredDimension(totalW, colHdrH + gap + rowH * numR + gap * (numR - 1))
                }

                override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                    val totalW = (r - l).coerceAtLeast(1)
                    val rowHdrW = dp(26)
                    val colHdrH = dp(24)
                    val rowH = dp(38)
                    val gap = dp(4)
                    val gridW = maxOf(1, totalW - rowHdrW - gap)
                    val cellW = (gridW - gap * (numC - 1)) / maxOf(1, numC)
                    val originX = rowHdrW + gap
                    val originY = colHdrH + gap

                    for (c in 0 until numC) {
                        val x0 = originX + c * (cellW + gap)
                        colHeaderViews[c].layout(x0, 0, x0 + cellW, colHdrH)
                    }
                    for (rIdx in 0 until numR) {
                        val y0 = originY + rIdx * (rowH + gap)
                        rowHeaderViews[rIdx].layout(0, y0, rowHdrW, y0 + rowH)
                    }
                    for (i in tileViews.indices) {
                        val (cr, cc, v) = tileViews[i]
                        val (rs, cs) = tileSpans[i]
                        val x0 = originX + cc * (cellW + gap)
                        val y0 = originY + cr * (rowH + gap)
                        val w = cellW * cs + gap * (cs - 1)
                        val h = rowH * rs + gap * (rs - 1)
                        v.layout(x0, y0, x0 + w, y0 + h)
                    }
                }
            }
            col.addView(gridWrap, lp(top = 10))

            col.addView(
                label(tr("Выбрано ячеек: {0} из {1}", selected.size, visCells.size), 12.5f, C.BLUE, true),
                lp(top = 8)
            )

            // Compute aggregate state of currently selected cells
            val selList = selected.toList()
            val selSizes = selList.map { (r, c) -> table.styleAt(r, c)?.sizeSp ?: 0 }.distinct()
            val commonSizeSp = if (selSizes.size == 1) selSizes[0] else -1
            val defaultTblSp = table.effectiveFontSize(note.size).roundToInt()
            val stepBaseSp = if (commonSizeSp > 0) commonSizeSp else defaultTblSp

            val selFonts = selList.map { (r, c) ->
                val st = table.styleAt(r, c)
                if (st != null && st.fontSet) (st.fontName ?: "__SYS__") else "__NOTE__"
            }.distinct()
            val fontLabel = when {
                selList.isEmpty() -> tr("Не выбрано")
                selFonts.size > 1 -> tr("Разные")
                selFonts[0] == "__NOTE__" -> tr("Как в заметке")
                selFonts[0] == "__SYS__" -> tr("Системный шрифт")
                else -> selFonts[0].substringBeforeLast('.')
            }

            val allBold = selList.isNotEmpty() && selList.all { (r, c) ->
                val b = table.styleAt(r, c)?.bold ?: -1
                if (b == -1) (table.hasHeader && r == 0) else b == 1
            }
            val allItalic = selList.isNotEmpty() && selList.all { (r, c) -> (table.styleAt(r, c)?.italic ?: -1) == 1 }
            val allUnder = selList.isNotEmpty() && selList.all { (r, c) -> (table.styleAt(r, c)?.underline ?: -1) == 1 }
            val allStrike = selList.isNotEmpty() && selList.all { (r, c) -> (table.styleAt(r, c)?.strike ?: -1) == 1 }

            val selAligns = selList.map { (r, c) -> table.styleAt(r, c)?.align ?: -1 }.distinct()
            val alignSegIdx = if (selAligns.size == 1) (selAligns[0] + 1).coerceIn(0, 3) else 0

            val firstSelSt = selList.firstOrNull()?.let { (r, c) -> table.styleAt(r, c) }
            val previewFg = if (firstSelSt != null && firstSelSt.fgColor != 0) firstSelSt.fgColor else note.fg
            val previewBg = if (firstSelSt != null && firstSelSt.bgColor != 0) firstSelSt.bgColor else blendColor(note.bg, note.fg, 0.12f)

            // Style controls card
            col.addView(settingsGroup {
                // 1. Font size (stepper + quick chips)
                val szWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                val szTitle = when {
                    commonSizeSp == 0 -> tr("Размер текста: авто ({0} пт)", defaultTblSp)
                    commonSizeSp > 0 -> tr("Размер текста: {0} пт", commonSizeSp)
                    else -> tr("Размер текста: разные")
                }
                val szLbl = label(szTitle, 13.5f, C.TEXT, true).apply { gravity = Gravity.CENTER }
                val szRow = LinearLayout(this@NoteEditorActivity).apply { gravity = Gravity.CENTER_VERTICAL }
                szRow.addView(button("−") {
                    val next = (stepBaseSp - 1).coerceAtLeast(8)
                    applyToSelected("z") { _, _, st -> st.sizeSp = next }
                    renderStyleUi()
                }, lp(WRAP))
                szRow.addView(szLbl, lp(0, WRAP, 1f))
                szRow.addView(button("+") {
                    val next = (stepBaseSp + 1).coerceAtMost(72)
                    applyToSelected("z") { _, _, st -> st.sizeSp = next }
                    renderStyleUi()
                }, lp(WRAP))
                szWrap.addView(szRow, lp())

                val quickSizes = intArrayOf(10, 12, 14, 16, 18, 22, 28)
                val qsRow = LinearLayout(this@NoteEditorActivity)
                val autoChip = TextView(this@NoteEditorActivity).apply {
                    text = tr("Авто")
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (commonSizeSp == 0) contrast(C.PURPLE) else C.TEXT)
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    background = if (commonSizeSp == 0) rounded(C.PURPLE, 9) else roundedStroke(C.SURFACE2, C.BORDER, 9, 1)
                    setOnClickListener {
                        applyToSelected("z") { _, _, st -> st.sizeSp = 0 }
                        renderStyleUi()
                    }
                }
                qsRow.addView(autoChip, lp(WRAP, WRAP, 0f, 3))
                for (sz in quickSizes) {
                    val isCur = commonSizeSp == sz
                    val ch = TextView(this@NoteEditorActivity).apply {
                        text = "$sz"
                        textSize = 12.5f
                        setTypeface(typeface, if (isCur) Typeface.BOLD else Typeface.NORMAL)
                        setTextColor(if (isCur) contrast(C.BLUE) else C.TEXT)
                        gravity = Gravity.CENTER
                        minWidth = dp(34)
                        setPadding(dp(8), dp(6), dp(8), dp(6))
                        background = if (isCur) rounded(C.BLUE, 9) else roundedStroke(C.SURFACE2, C.BORDER, 9, 1)
                        setOnClickListener {
                            applyToSelected("z") { _, _, st -> st.sizeSp = sz }
                            renderStyleUi()
                        }
                    }
                    qsRow.addView(ch, lp(WRAP, WRAP, 0f, 3))
                }
                val hsSz = HorizontalScrollView(this@NoteEditorActivity).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(qsRow)
                }
                lastQuickSzScroll = hsSz
                hsSz.restoreScrollInstant(savedQuickSzScrollX)
                szWrap.addView(hsSz, lp(top = 8))
                addView(szWrap, lp())
                addView(groupDivider())

                // 2. Font picker for selected cells
                addView(navRow("Aa", C.VIOLET, tr("Шрифт выбранных ячеек"), fontLabel) {
                    if (selected.isEmpty()) {
                        Toast.makeText(this@NoteEditorActivity, tr("Сначала выберите хотя бы одну ячейку"), Toast.LENGTH_SHORT).show()
                        return@navRow
                    }
                    val fNames = store.fontNames()
                    val fItems = mutableListOf<SheetItem>()
                    fItems.add(SheetItem("↺", C.AMBER, tr("Как в заметке"), tr("Наследовать шрифт заметки"), badgeTextSizeSp = 15f) {
                        applyToSelected("f") { _, _, st -> st.fontSet = false; st.fontName = null }
                        renderStyleUi()
                    })
                    fItems.add(SheetItem("Aa", C.BLUE, tr("Системный шрифт"), null, badgeTextSizeSp = 14f) {
                        applyToSelected("f") { _, _, st -> st.fontSet = true; st.fontName = null }
                        renderStyleUi()
                    })
                    for (fn in fNames) {
                        fItems.add(SheetItem("Aa", C.VIOLET, fn.substringBeforeLast('.'), fn, badgeTextSizeSp = 14f) {
                            applyToSelected("f") { _, _, st -> st.fontSet = true; st.fontName = fn }
                            renderStyleUi()
                        })
                    }
                    showMenuSheet(tr("Шрифт выбранных ячеек"), null, fItems)
                })
                addView(groupDivider())

                // 3. Bold / Italic / Underline / Strike toggles
                val stWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                stWrap.addView(label(tr("Начертание текста"), 13f, C.MUTED))
                fun styleBtn(txt: String, tfSt: Int, paintFlg: Int, on: Boolean, act: () -> Unit): TextView {
                    val b = TextView(this@NoteEditorActivity)
                    b.text = txt
                    b.textSize = 15f
                    b.setTypeface(null, tfSt)
                    if (paintFlg != 0) b.paintFlags = b.paintFlags or paintFlg
                    b.gravity = Gravity.CENTER
                    b.setTextColor(if (on) contrast(C.BLUE) else C.TEXT)
                    b.setPadding(dp(8), dp(9), dp(8), dp(9))
                    b.background = if (on) rounded(C.BLUE, 10) else roundedStroke(C.SURFACE2, C.BORDER, 10, 1)
                    b.setOnClickListener { act(); renderStyleUi() }
                    return b
                }
                stWrap.addView(
                    btnRow(
                        styleBtn("B", Typeface.BOLD, 0, allBold) {
                            val nextVal = if (allBold) 0 else 1
                            applyToSelected("b") { _, _, st -> st.bold = nextVal }
                        },
                        styleBtn("I", Typeface.ITALIC, 0, allItalic) {
                            val nextVal = if (allItalic) 0 else 1
                            applyToSelected("i") { _, _, st -> st.italic = nextVal }
                        },
                        styleBtn("U", Typeface.NORMAL, Paint.UNDERLINE_TEXT_FLAG, allUnder) {
                            val nextVal = if (allUnder) 0 else 1
                            applyToSelected("u") { _, _, st -> st.underline = nextVal }
                        },
                        styleBtn("S", Typeface.NORMAL, Paint.STRIKE_THRU_TEXT_FLAG, allStrike) {
                            val nextVal = if (allStrike) 0 else 1
                            applyToSelected("x") { _, _, st -> st.strike = nextVal }
                        }
                    ),
                    lp(top = 6)
                )
                addView(stWrap, lp())
                addView(groupDivider())

                // 4. Alignment inside selected cells
                val alWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                alWrap.addView(label(tr("Выравнивание в ячейках"), 13f, C.MUTED))
                alWrap.addView(
                    segmentedControl(listOf(tr("Авто"), "⇤", "↔", "⇥"), alignSegIdx, C.PURPLE) { idx ->
                        val nextAl = idx - 1 // -1=auto, 0=left, 1=center, 2=right
                        applyToSelected("a") { _, _, st -> st.align = nextAl }
                        renderStyleUi()
                    },
                    lp(top = 6)
                )
                addView(alWrap, lp())
                addView(groupDivider())

                // 5. Text color & Cell background fill
                val colWrap = LinearLayout(this@NoteEditorActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(12))
                }
                colWrap.addView(btnRow(
                    colorChip(tr("Текст A●"), previewFg) {
                        if (selected.isEmpty()) {
                            Toast.makeText(this@NoteEditorActivity, tr("Сначала выберите хотя бы одну ячейку"), Toast.LENGTH_SHORT).show()
                            return@colorChip
                        }
                        pickColor(tr("Цвет текста ячеек"), previewFg) { c ->
                            applyToSelected("c") { _, _, st -> st.fgColor = c }
                            renderStyleUi()
                        }
                    },
                    colorChip(tr("Фон ячеек"), previewBg) {
                        if (selected.isEmpty()) {
                            Toast.makeText(this@NoteEditorActivity, tr("Сначала выберите хотя бы одну ячейку"), Toast.LENGTH_SHORT).show()
                            return@colorChip
                        }
                        pickColor(tr("Цвет фона ячеек"), previewBg) { c ->
                            applyToSelected(null) { _, _, st -> st.bgColor = c }
                            renderStyleUi()
                        }
                    }
                ))
                colWrap.addView(outlineButton(tr("↺  Сбросить стиль выбранных ячеек"), C.BORDER, C.TEXT) {
                    clearSelectedStyles()
                    renderStyleUi()
                }, lp(top = 8))
                addView(colWrap, lp())
            }, lp(top = 8))
            }
        }
        renderStyleUi()

        dlgRef = showBottomSheet(
            title = tr("Стиль ячеек таблицы"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("← К настройкам"), C.PURPLE, soft = true) {
                    openTableSettingsSheet(table, page, pageIdx)
                },
                SheetAction(tr("Готово"), C.BLUE)
            ),
            scrollableBody = true
        )
    }

    private fun openTableMergeSheet(table: TableBlock, page: NotePage, pageIdx: Int) {
        table.normalize()
        val initSel = selectedTableCell[table.id] ?: (0 to 0)
        var r1 = initSel.first.coerceIn(0, table.rows.lastIndex)
        var c1 = initSel.second.coerceIn(0, table.colCount() - 1)
        var r2 = r1
        var c2 = c1
        var pickingSecond = false

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        fun mutateAndRefresh(act: () -> Unit, redraw: () -> Unit) {
            recordBeforeDiscreteChange()
            act()
            table.normalize()
            rebuildWorkspace()
            finalizeDiscreteChange()
            redraw()
        }

        fun renderMergeUi() {
            col.preserveParentScroll {
            col.removeAllViews()
            table.normalize()
            val numR = table.rows.size
            val numC = table.colCount()
            r1 = r1.coerceIn(0, numR - 1)
            c1 = c1.coerceIn(0, numC - 1)
            r2 = r2.coerceIn(0, numR - 1)
            c2 = c2.coerceIn(0, numC - 1)

            val minR = minOf(r1, r2)
            val maxR = maxOf(r1, r2)
            val minC = minOf(c1, c2)
            val maxC = maxOf(c1, c2)
            val selSpanR = maxR - minR + 1
            val selSpanC = maxC - minC + 1
            val hasMultiRange = selSpanR > 1 || selSpanC > 1
            val existingMerge = table.coveredBy(minR, minC)

            col.addView(
                label(
                    tr("Коснитесь первой и второй ячейки, чтобы выбрать область, затем нажмите «Объединить». Для разъединения коснитесь объединённой ячейки."),
                    12f,
                    C.MUTED
                ),
                lp()
            )

            // Interactive mini-preview of the table
            val gridWrap = object : ViewGroup(this) {
                private val tileViews = ArrayList<Triple<Int, Int, View>>()
                private val tileSpans = ArrayList<Pair<Int, Int>>()

                init {
                    for (r in 0 until numR) {
                        for (c in 0 until numC) {
                            if (table.isHiddenByMerge(r, c)) continue
                            val m = table.mergeAt(r, c)
                            val rs = m?.rowSpan ?: 1
                            val cs = m?.colSpan ?: 1
                            val cellEndR = r + rs - 1
                            val cellEndC = c + cs - 1
                            val inSel = !(cellEndR < minR || r > maxR || cellEndC < minC || c > maxC)
                            val isMerged = rs > 1 || cs > 1

                            val tile = TextView(this@NoteEditorActivity)
                            val txt = table.rows[r][c].trim()
                            tile.text = when {
                                txt.isNotEmpty() -> txt.take(10)
                                isMerged -> "${rs}×${cs}"
                                else -> "${r + 1}:${c + 1}"
                            }
                            tile.textSize = 11.5f
                            tile.maxLines = 1
                            tile.ellipsize = TextUtils.TruncateAt.END
                            tile.gravity = Gravity.CENTER
                            tile.setPadding(dp(4), dp(4), dp(4), dp(4))
                            val bgCol = when {
                                inSel -> blendColor(C.SURFACE, C.BLUE, if (C.dark) 0.42f else 0.25f)
                                isMerged -> blendColor(C.SURFACE, C.PURPLE, if (C.dark) 0.28f else 0.16f)
                                else -> C.SURFACE2
                            }
                            val strokeCol = when {
                                inSel -> C.BLUE
                                isMerged -> C.PURPLE
                                else -> C.BORDER
                            }
                            tile.setTextColor(if (inSel) C.TEXT else if (isMerged) C.PURPLE else C.MUTED)
                            tile.setTypeface(tile.typeface, if (inSel || isMerged) Typeface.BOLD else Typeface.NORMAL)
                            tile.background = roundedStroke(bgCol, strokeCol, 8, if (inSel) 2 else 1)

                            tile.setOnClickListener {
                                if (!pickingSecond) {
                                    r1 = r; c1 = c
                                    r2 = cellEndR; c2 = cellEndC
                                    pickingSecond = true
                                } else {
                                    r2 = cellEndR; c2 = cellEndC
                                    pickingSecond = false
                                }
                                selectedTableCell[table.id] = r to c
                                renderMergeUi()
                            }
                            tileViews.add(Triple(r, c, tile))
                            tileSpans.add(rs to cs)
                            addView(tile)
                        }
                    }
                }

                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val totalW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
                    val rowH = dp(40)
                    val gap = dp(4)
                    val cellW = (totalW - gap * (numC - 1)) / maxOf(1, numC)
                    for (i in tileViews.indices) {
                        val (rs, cs) = tileSpans[i]
                        val w = cellW * cs + gap * (cs - 1)
                        val h = rowH * rs + gap * (rs - 1)
                        tileViews[i].third.measure(
                            MeasureSpec.makeMeasureSpec(maxOf(1, w), MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(maxOf(1, h), MeasureSpec.EXACTLY)
                        )
                    }
                    setMeasuredDimension(totalW, rowH * numR + gap * (numR - 1))
                }

                override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                    val totalW = (r - l).coerceAtLeast(1)
                    val rowH = dp(40)
                    val gap = dp(4)
                    val cellW = (totalW - gap * (numC - 1)) / maxOf(1, numC)
                    for (i in tileViews.indices) {
                        val (cr, cc, v) = tileViews[i]
                        val (rs, cs) = tileSpans[i]
                        val x0 = cc * (cellW + gap)
                        val y0 = cr * (rowH + gap)
                        val w = cellW * cs + gap * (cs - 1)
                        val h = rowH * rs + gap * (rs - 1)
                        v.layout(x0, y0, x0 + w, y0 + h)
                    }
                }
            }
            col.addView(gridWrap, lp(top = 10))

            // Selection status + Merge / Unmerge buttons
            val statusTxt = if (hasMultiRange) {
                tr("Выбрано: строки {0}–{1}, столбцы {2}–{3}", minR + 1, maxR + 1, minC + 1, maxC + 1)
            } else {
                tr("Выбрана ячейка: строка {0}, столбец {1}", minR + 1, minC + 1)
            }
            col.addView(label(statusTxt, 12.5f, C.BLUE, true), lp(top = 10))

            val actRow = btnRow(
                button(tr("⊞ Объединить"), if (hasMultiRange) C.BLUE else C.SURFACE2, if (hasMultiRange) contrast(C.BLUE) else C.MUTED) {
                    if (!hasMultiRange) {
                        Toast.makeText(this, tr("Выберите хотя бы 2 ячейки"), Toast.LENGTH_SHORT).show()
                    } else {
                        mutateAndRefresh({ table.mergeRange(minR, minC, maxR, maxC) }) {
                            r1 = minR; c1 = minC; r2 = minR; c2 = minC; pickingSecond = false
                            renderMergeUi()
                        }
                    }
                },
                softButton(tr("⊟ Разъединить"), if (existingMerge != null) C.AMBER else C.MUTED) {
                    if (existingMerge == null) {
                        Toast.makeText(this, tr("Эта ячейка не объединена"), Toast.LENGTH_SHORT).show()
                    } else {
                        mutateAndRefresh({ table.unmergeAt(minR, minC) }) {
                            r1 = minR; c1 = minC; r2 = minR; c2 = minC; pickingSecond = false
                            renderMergeUi()
                        }
                    }
                }
            )
            col.addView(actRow, lp(top = 8))

            // Quick 1-tap merge right / merge down from anchor cell
            val quickRow = btnRow(
                outlineButton(tr("Объединить вправо →"), C.BORDER, C.TEXT) {
                    val curEndC = (table.coveredBy(minR, minC)?.let { it.c + it.colSpan - 1 } ?: minC)
                    if (curEndC + 1 < numC) {
                        mutateAndRefresh({ table.mergeRange(minR, minC, maxR, curEndC + 1) }) {
                            pickingSecond = false
                            renderMergeUi()
                        }
                    }
                },
                outlineButton(tr("Объединить вниз ↓"), C.BORDER, C.TEXT) {
                    val curEndR = (table.coveredBy(minR, minC)?.let { it.r + it.rowSpan - 1 } ?: minR)
                    if (curEndR + 1 < numR) {
                        mutateAndRefresh({ table.mergeRange(minR, minC, curEndR + 1, maxC) }) {
                            pickingSecond = false
                            renderMergeUi()
                        }
                    }
                }
            )
            col.addView(quickRow, lp(top = 6))
            }
        }
        renderMergeUi()

        showBottomSheet(
            title = tr("Объединить / Разъединить ячейки"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("← К настройкам"), C.PURPLE, soft = true) {
                    openTableSettingsSheet(table, page, pageIdx)
                },
                SheetAction(tr("Готово"), C.BLUE)
            ),
            scrollableBody = true
        )
    }

    // ==================== TEXT FORMATTING: COLOR & FONTS (CURSOR-SAFE!) ====================
    private fun pickTextColor() {
        dismissPopup()
        val ed = activeEditor() ?: return
        val bId = blockIdOf(ed) ?: return
        val s = selS(ed)
        val e = selE(ed)
        val curColor = (if (s == e) resolveActiveCursorStyle(ed, bId, activePageIdx, s)?.color else null) ?: RichText.colorAt(ed.text, s, e) ?: note.fg
        pickColor(tr("Цвет текста"), curColor) { c ->
            if (s != e) {
                recordBeforeDiscreteChange()
                val len = ed.text.length
                val cs = s.coerceIn(0, len)
                val ce = e.coerceIn(0, len)
                if (ce > cs) {
                    RichText.setColor(ed.text, cs, ce, c)
                    ed.setSelection(cs, ce)
                }
                finalizeDiscreteChange()
            } else {
                val target = styleTargetAtCursor(ed, bId, s)
                target.color = c
                updateFormatToolbar()
            }
        }
    }

    private fun pickSelectionFont() {
        dismissPopup()
        val ed = activeEditor() ?: return
        val bId = blockIdOf(ed) ?: return
        val s = selS(ed)
        val e = selE(ed)
        val hasSel = s != e

        val names = store.fontNames()
        val items = mutableListOf<SheetItem>()
        items.add(SheetItem("↺", C.AMBER, tr("Как в заметке"), tr("Сбросить отдельный шрифт для выделения"), badgeTextSizeSp = 15f) {
            if (hasSel) {
                recordBeforeDiscreteChange()
                val len = ed.text.length
                val cs = s.coerceIn(0, len)
                val ce = e.coerceIn(0, len)
                if (ce > cs) {
                    RichText.clearFont(ed.text, cs, ce)
                    ed.setSelection(cs, ce)
                }
                finalizeDiscreteChange()
            } else {
                val target = styleTargetAtCursor(ed, bId, s)
                target.fontSet = true
                target.fontName = note.font
                syncEmptyCursorAppearance(ed, bId, activePageIdx)
                updateFormatToolbar()
            }
        })
        items.add(SheetItem("Aa", C.BLUE, tr("Системный шрифт"), null, badgeTextSizeSp = 14f) {
            if (hasSel) {
                recordBeforeDiscreteChange()
                val len = ed.text.length
                val cs = s.coerceIn(0, len)
                val ce = e.coerceIn(0, len)
                if (ce > cs) {
                    RichText.setFont(ed.text, cs, ce, null, Typeface.DEFAULT)
                    ed.setSelection(cs, ce)
                }
                finalizeDiscreteChange()
            } else {
                val target = styleTargetAtCursor(ed, bId, s)
                target.fontSet = true
                target.fontName = null
                syncEmptyCursorAppearance(ed, bId, activePageIdx)
                updateFormatToolbar()
            }
        })
        for (n in names) {
            items.add(SheetItem("Aa", C.VIOLET, n.substringBeforeLast('.'), n, badgeTextSizeSp = 14f) {
                if (hasSel) {
                    recordBeforeDiscreteChange()
                    val len = ed.text.length
                    val cs = s.coerceIn(0, len)
                    val ce = e.coerceIn(0, len)
                    if (ce > cs) {
                        RichText.setFont(ed.text, cs, ce, n, store.typeface(n))
                        ed.setSelection(cs, ce)
                    }
                    finalizeDiscreteChange()
                } else {
                    val target = styleTargetAtCursor(ed, bId, s)
                    target.fontSet = true
                    target.fontName = n
                    syncEmptyCursorAppearance(ed, bId, activePageIdx)
                    updateFormatToolbar()
                }
            })
        }
        showMenuSheet(
            title = if (hasSel) tr("Шрифт выделенного текста") else tr("Шрифт в месте курсора"),
            subtitle = if (hasSel) tr("Применится только к выделенным словам") else tr("Применится к тексту, который вы введёте здесь"),
            items = items
        )
    }

    // ==================== FOLDER PICKER ====================
    private fun pickFolder() {
        dismissPopup()
        val flat = store.flattenedNoteFolders()
        val items = mutableListOf<SheetItem>()
        items.add(SheetItem("📝", C.MUTED, tr("Без папки"), tr("В общем списке заметок")) {
            note.folderId = null
        })
        for ((f, depth) in flat) {
            val prefix = if (depth == 0) "" else "   ".repeat(depth) + "↳ "
            items.add(SheetItem("📁", f.color, prefix + f.name, if (f.id == note.folderId) tr("Текущая папка") else null) {
                note.folderId = f.id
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
            customSwatch.background = roundedStroke(selectedColor, C.TEXT, 10, 2)
        }

        for ((_, c) in NoteFolder.palette()) {
            val sw = View(this)
            sw.setOnClickListener { selectedColor = c; refreshColors() }
            swatches.add(sw to c)
            colorRow.addView(sw, lp(0, dp(32), 1f, 3))
        }
        col.addView(colorRow, lp(top = 6))

        val palRow = LinearLayout(this)
        palRow.orientation = LinearLayout.HORIZONTAL
        palRow.gravity = Gravity.CENTER_VERTICAL
        palRow.addView(customSwatch, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(8) })
        palRow.addView(softButton(tr("🎨  Выбрать любой цвет из палитры"), C.BLUE) {
            pickColor(tr("Цвет папки"), selectedColor) { c -> selectedColor = c; refreshColors() }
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
                        val f = NoteFolder(UUID.randomUUID().toString(), name, selectedColor, System.currentTimeMillis(), note.folderId)
                        store.saveNoteFolder(f)
                        note.folderId = f.id
                        Toast.makeText(this, tr("Папка «{0}» создана", name), Toast.LENGTH_SHORT).show()
                    }
                }
            ),
            showKeyboard = true
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("readMode", readMode)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (activePopup != null) {
            dismissPopup()
            return
        }
        if (resizingTableId != null) {
            resizingTableId = null
            rebuildWorkspace(preserveScroll = true)
            return
        }
        super.onBackPressed()
    }

    override fun finish() {
        dismissPopup()
        super.finish()
        overridePendingTransition(R.anim.enter_back, R.anim.exit_back)
    }

    override fun onPause() {
        super.onPause()
        dismissPopup()
        uiHandler.removeCallbacks(typingCommitTask)
        uiHandler.removeCallbacks(paginationTask)
        if (!::workspace.isInitialized || deleted) return
        persistNote()
    }

    override fun onDestroy() {
        dismissPopup()
        uiHandler.removeCallbacksAndMessages(null)
        imgExecutor.shutdownNow()
        undoStack.clear()
        redoStack.clear()
        super.onDestroy()
    }
}
