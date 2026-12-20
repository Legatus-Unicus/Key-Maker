package app.keymaker

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class GlobalKeyboardSettingsActivity : Activity() {
    private lateinit var store: Store
    private lateinit var th: Theme
    private lateinit var previewBox: FrameLayout
    private lateinit var tabBarHost: FrameLayout
    private lateinit var controls: LinearLayout
    private lateinit var controlsScroll: ScrollView
    private val tabScrollY = IntArray(2)
    private var lastTab = 0
    private var presetScroll: HorizontalScrollView? = null
    private var presetScrollX = 0
    private lateinit var statusLabel: TextView
    private lateinit var previewKb: Keyboard
    private var tab = 0 // 0 = Вид и размеры, 1 = Поведение и ввод
    private var forceSamplePreview = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initTheme()
        window.statusBarColor = C.BG
        window.navigationBarColor = C.BG
        store = Store(this)
        th = store.globalKeyboardTheme()
        tab = intent.getIntExtra("tab", 0).coerceIn(0, 1)
        previewKb = buildPreviewKb()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)
        root.setPadding(dp(10), dp(8), dp(10), dp(4))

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
        titleCol.addView(label(tr("Общие настройки"), 17f, C.TEXT, true))
        statusLabel = label("", 11.5f, C.MUTED)
        titleCol.addView(statusLabel)
        val tlp = lp(0, WRAP, 1f)
        tlp.leftMargin = dp(10)
        head.addView(titleCol, tlp)
        root.addView(head, lp())

        previewBox = FrameLayout(this)
        root.addView(previewBox, lp(top = 6))

        tabBarHost = FrameLayout(this)
        root.addView(tabBarHost, lp(top = 8))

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

    private fun save() {
        store.saveGlobalKeyboardTheme(th)
    }

    override fun startActivity(intent: Intent?) {
        super.startActivity(intent)
        overridePendingTransition(R.anim.enter_forward, R.anim.exit_forward)
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.enter_back, R.anim.exit_back)
    }

    private var resumedOnce = false

    override fun onResume() {
        super.onResume()
        if (resumedOnce) {
            previewKb = buildPreviewKb()
            renderAll()
        }
        resumedOnce = true
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    private fun buildPreviewKb(): Keyboard {
        if (!forceSamplePreview) {
            store.activeKeyboard()?.let { return it }
        }
        return Keyboard(
            "preview",
            tr("Общий стиль"),
            null,
            mutableListOf(Defaults.samplePreviewPage(store.globalControls(), store.newKeyboardNumberRowMode())),
            Defaults.symbolPages(),
            th.copy(),
            true,
            false
        )
    }

    private fun renderPreview() {
        previewBox.removeAllViews()
        val p = previewKb.letters
        val rowCount = p.rows.size.coerceAtLeast(1)
        val scale = if (rowCount >= 5) 0.70f else 0.78f
        val pth = th.copy().apply {
            keyHeight = (th.keyHeight * scale).toInt().coerceAtLeast(24)
            rowGap = (th.rowGap * scale).toInt()
            textScale = (th.textScale * 0.88f).toInt().coerceAtLeast(55)
        }
        previewBox.background = keyboardBackground(previewKb, store.bgBitmap(pth.bgImage), pth)
        previewBox.setPadding(dp(3), dp(3), dp(3), dp(3))
        val tf = store.typeface(previewKb.font)
        previewBox.addView(buildPage(p, previewKb, tf, 0, false, pth) { _, _ -> })
    }

    private fun renderAll() {
        val allKbs = store.keyboards()
        val globalCount = allKbs.count { !it.customTheme }
        val customCount = allKbs.size - globalCount
        statusLabel.text = if (allKbs.isEmpty()) {
            tr("Применяются ко всем новым клавиатурам")
        } else {
            tr("На общих настройках: {0} из {1}", globalCount, allKbs.size)
        }

        renderPreview()

        tabBarHost.removeAllViews()
        tabBarHost.addView(
            segmentedControl(listOf(tr("🎨  Вид и размеры"), tr("⚡  Поведение и ввод")), tab, C.BLUE) {
                tab = it
                renderAll()
            },
            FrameLayout.LayoutParams(MATCH, WRAP)
        )

        if (::controlsScroll.isInitialized) tabScrollY[lastTab] = controlsScroll.scrollY
        presetScroll?.let { presetScrollX = it.scrollX }
        presetScroll = null
        lastTab = tab

        controls.removeAllViews()
        if (tab == 0) renderStyleTab(allKbs.size, globalCount, customCount)
        else renderBehaviorTab()

        if (::controlsScroll.isInitialized) controlsScroll.restoreScrollInstant(tabScrollY[tab])
    }

    private fun renderStyleTab(totalKbs: Int, globalCount: Int, customCount: Int) {
        if (totalKbs > 0) {
            val syncGroup = settingsGroup {
                val inner = LinearLayout(this@GlobalKeyboardSettingsActivity)
                inner.orientation = LinearLayout.VERTICAL
                inner.setPadding(dp(14), dp(12), dp(14), dp(12))
                val infoText = if (customCount > 0) {
                    tr("{0} из {1} клавиатур наследуют стиль автоматически. У {2} свой стиль.", globalCount, totalKbs, customCount)
                } else {
                    tr("Все {0} клавиатур автоматически используют этот общий стиль.", totalKbs)
                }
                inner.addView(label(infoText, 12.5f, C.MUTED))
                val applyAllBtn = softButton(tr("Применить ко всем ({0})", totalKbs), C.BLUE) {
                    if (customCount > 0) {
                        confirm(tr("Применить общие настройки ко всем {0} клавиатурам? Индивидуальный стиль {1} клавиатур будет сброшен.", totalKbs, customCount)) {
                            store.applyGlobalThemeToAllKeyboards(th)
                            Toast.makeText(this@GlobalKeyboardSettingsActivity, tr("Применено ко всем клавиатурам"), Toast.LENGTH_SHORT).show()
                            renderAll()
                        }
                    } else {
                        store.applyGlobalThemeToAllKeyboards(th)
                        Toast.makeText(this@GlobalKeyboardSettingsActivity, tr("Применено ко всем клавиатурам"), Toast.LENGTH_SHORT).show()
                        renderAll()
                    }
                }
                if (customCount > 0) {
                    val onlySizesBtn = outlineButton(tr("Только размеры ({0})", customCount), C.BORDER, C.TEXT) {
                        store.applyGlobalSizeAndBehaviorToAllKeyboards(th)
                        Toast.makeText(this@GlobalKeyboardSettingsActivity, tr("Размеры и отклик обновлены везде"), Toast.LENGTH_SHORT).show()
                        renderAll()
                    }
                    inner.addView(btnRow(applyAllBtn, onlySizesBtn), lp(top = 8))
                } else {
                    inner.addView(applyAllBtn, lp(top = 8))
                }
                addView(inner, lp())
            }
            controls.addView(syncGroup, lp())
        }

        // 1. Presets & colors
        controls.addView(sectionHeader(tr("Готовые стили и цвета")), lp(top = 12))
        val colorGroup = settingsGroup {
            val inner = LinearLayout(this@GlobalKeyboardSettingsActivity)
            inner.orientation = LinearLayout.VERTICAL
            inner.setPadding(dp(12), dp(12), dp(12), dp(12))

            val presets = Theme.presets()
            val hs = HorizontalScrollView(this@GlobalKeyboardSettingsActivity)
            hs.isHorizontalScrollBarEnabled = false
            val grid = LinearLayout(this@GlobalKeyboardSettingsActivity)
            grid.orientation = LinearLayout.VERTICAL
            val rowTop = LinearLayout(this@GlobalKeyboardSettingsActivity)
            val rowBot = LinearLayout(this@GlobalKeyboardSettingsActivity)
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
            presetScroll = hs
            hs.restoreScrollInstant(presetScrollX)
            inner.addView(hs, lp())

            inner.addView(softButton(tr("🎨  Подобрать стиль по своему цвету"), C.BLUE) {
                openPaletteThemeDialog(th.accent) { gen ->
                    th.bg = gen.bg
                    th.key = gen.key
                    th.fn = gen.fn
                    th.accent = gen.accent
                    th.text = gen.text
                    save()
                    renderAll()
                }
            }, lp(top = 10))

            inner.addView(label(tr("Отдельные цвета"), 12f, C.MUTED, true), lp(top = 10))
            val swatchRow = btnRow(
                colorChip(tr("Фон"), th.bg) { pickColor(tr("Цвет фона"), th.bg) { th.bg = it; save(); renderAll() } },
                colorChip(tr("Клавиши"), th.key) { pickColor(tr("Цвет клавиш"), th.key) { th.key = it; save(); renderAll() } },
                colorChip(tr("Функц."), th.fn) { pickColor(tr("Цвет функц. клавиш"), th.fn) { th.fn = it; save(); renderAll() } },
                colorChip(tr("Ввод"), th.accent) { pickColor(tr("Цвет кнопки Ввод"), th.accent) { th.accent = it; save(); renderAll() } },
                colorChip(tr("Текст"), th.text) { pickColor(tr("Цвет текста"), th.text) { th.text = it; save(); renderAll() } }
            )
            inner.addView(swatchRow, lp(top = 6))
            addView(inner, lp())
        }
        controls.addView(colorGroup, lp(top = 6))

        // 2. Sizes
        controls.addView(sectionHeader(tr("Размеры и форма")), lp(top = 14))
        val (popPreviewRow, updatePopPreview) = makePopupPreviewRow(th, store.typeface(previewKb.font))
        val sizeGroup = settingsGroup {
            val inner = LinearLayout(this@GlobalKeyboardSettingsActivity)
            inner.orientation = LinearLayout.VERTICAL
            inner.setPadding(dp(14), dp(12), dp(14), dp(12))

            inner.addView(seek(tr("Высота клавиш"), 30, 90, th.keyHeight, " dp", { save() }) {
                th.keyHeight = it; renderPreview()
            })
            inner.addView(seek(tr("Промежутки между клавишами"), 0, 12, th.gap, " dp", { save() }) {
                th.gap = it; renderPreview()
            }, lp(top = 8))
            inner.addView(seek(tr("Расстояние между рядами"), 0, 24, th.rowGap, " dp", { save() }) {
                th.rowGap = it; renderPreview()
            }, lp(top = 8))
            inner.addView(seek(tr("Скругление клавиш"), 0, 28, th.radius, " dp", { save() }) {
                th.radius = it; renderPreview()
            }, lp(top = 8))
            inner.addView(seek(tr("Размер символов"), 60, 160, th.textScale, " %", { save() }) {
                th.textScale = it; renderPreview(); updatePopPreview(th)
            }, lp(top = 8))
            inner.addView(seek(tr("Размер всплывающей буквы"), 50, 150, th.popupScale, " %", { save() }) {
                th.popupScale = it; updatePopPreview(th)
            }, lp(top = 8))
            inner.addView(popPreviewRow, lp(top = 6))
            inner.addView(seek(tr("Непрозрачность клавиш"), 15, 100, th.keyAlpha, " %", { save() }) {
                th.keyAlpha = it; renderPreview()
            }, lp(top = 10))
            addView(inner, lp())
        }
        controls.addView(sizeGroup, lp(top = 6))

        // 3. Background photo
        controls.addView(sectionHeader(tr("Фоновое фото")), lp(top = 14))
        val photoGroup = settingsGroup {
            val inner = LinearLayout(this@GlobalKeyboardSettingsActivity)
            inner.orientation = LinearLayout.VERTICAL
            inner.setPadding(dp(14), dp(12), dp(14), dp(12))
            inner.addView(btnRow(
                softButton(tr("🖼  Выбрать фото"), C.BLUE) {
                    val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                    i.addCategory(Intent.CATEGORY_OPENABLE)
                    i.type = "image/*"
                    startActivityForResult(i, 2)
                },
                outlineButton(tr("Убрать фото"), withAlpha(C.RED, 55), C.RED) {
                    th.bgImage = null
                    save()
                    renderAll()
                }
            ))
            inner.addView(
                label(tr("Чтобы фото было видно сквозь клавиши, уменьшите их непрозрачность выше."), 11.5f, C.MUTED),
                lp(top = 6)
            )
            addView(inner, lp())
        }
        controls.addView(photoGroup, lp(top = 6))
    }

    private fun renderBehaviorTab() {
        // 1. Feedback & Typing switches
        controls.addView(sectionHeader(tr("Отклик и ввод")), lp())
        controls.addView(settingsGroup {
            addView(switchRow(tr("Вибрация при нажатии"), tr("Лёгкий виброотклик на всех клавишах"), th.vibration) {
                th.vibration = !th.vibration
                save()
                renderAll()
            })
            addView(groupDivider())
            addView(switchRow(tr("Всплывающая буква"), tr("Крупный символ над нажатой клавишей"), th.keyPopup) {
                th.keyPopup = !th.keyPopup
                save()
                renderAll()
            })
            addView(groupDivider())
            addView(switchRow(tr("Заглавная в начале текста"), tr("Автоматический Shift в начале поля и новой строки"), th.autoCapStart) {
                th.autoCapStart = !th.autoCapStart
                save()
                renderAll()
            })
            addView(groupDivider())
            addView(switchRow(tr("Заглавная после точки"), tr("Автоматический Shift после «. », «! », «? »"), th.autoCapSentence) {
                th.autoCapSentence = !th.autoCapSentence
                save()
                renderAll()
            })
            addView(groupDivider())
            addView(switchRow(tr("Автовозврат из ?123"), tr("Возврат к буквам из ?123 после нажатия пробела"), th.autoReturnFromSymbols) {
                th.autoReturnFromSymbols = !th.autoReturnFromSymbols
                save()
                renderAll()
            })
            addView(groupDivider())
            addView(switchRow(
                tr("Умное переключение «🌐»"),
                tr("Переключает между недавно использованными клавиатурами; быстрые нажатия листают дальше"),
                store.smartGlobeSwitch()
            ) {
                store.setSmartGlobeSwitch(!store.smartGlobeSwitch())
                renderAll()
            })
            addView(groupDivider())
            addView(switchRow(tr("Верхняя панель (⚙ 📋 ☺)"), tr("Быстрые иконки над клавиатурой"), th.toolbar) {
                th.toolbar = !th.toolbar
                save()
                renderAll()
            })
            addView(groupDivider())

            val hintWrap = LinearLayout(this@GlobalKeyboardSettingsActivity)
            hintWrap.orientation = LinearLayout.VERTICAL
            hintWrap.setPadding(dp(14), dp(11), dp(14), dp(12))
            hintWrap.addView(label(tr("Подсказка доп. символов на клавише"), 14f, C.TEXT))
            hintWrap.addView(
                segmentedControl(listOf(tr("Выкл"), tr("Точка •"), tr("1-й символ")), th.holdHintMode, C.PURPLE) { idx ->
                    th.holdHintMode = idx
                    save()
                    renderAll()
                },
                lp(top = 8)
            )
            addView(hintWrap, lp())
            addView(groupDivider())

            val lpWrap = LinearLayout(this@GlobalKeyboardSettingsActivity)
            lpWrap.orientation = LinearLayout.VERTICAL
            lpWrap.setPadding(dp(14), dp(11), dp(14), dp(12))
            val curDelay = th.longPressDelayMs.coerceIn(150, 800)
            lpWrap.addView(
                seek(tr("Время зажатия клавиш"), 150, 800, curDelay, " " + tr("мс"), { v ->
                    th.longPressDelayMs = ((v + 5) / 10) * 10
                    save()
                    renderAll()
                }) { v ->
                    th.longPressDelayMs = ((v + 5) / 10) * 10
                }
            )
            lpWrap.addView(
                label(tr("Задержка для вызова дополнительных символов при зажатии клавиши"), 12f, C.MUTED),
                lp(top = 2)
            )
            val delayPresets = intArrayOf(200, 300, 350, 500)
            val dpIdx = delayPresets.indexOf(curDelay)
            lpWrap.addView(
                segmentedControl(delayPresets.map { "$it " + tr("мс") }, dpIdx, C.BLUE) { idx ->
                    th.longPressDelayMs = delayPresets[idx]
                    save()
                    renderAll()
                },
                lp(top = 8)
            )
            addView(lpWrap, lp())
        }, lp(top = 6))

        // 2. New keyboards defaults
        controls.addView(sectionHeader(tr("Новые клавиатуры")), lp(top = 14))
        val curNumMode = store.newKeyboardNumberRowMode()
        controls.addView(settingsGroup {
            val wrap = LinearLayout(this@GlobalKeyboardSettingsActivity)
            wrap.orientation = LinearLayout.VERTICAL
            wrap.setPadding(dp(14), dp(12), dp(14), dp(12))
            wrap.addView(label(tr("Цифры при создании новой клавиатуры"), 14f, C.TEXT, true))
            wrap.addView(
                segmentedControl(listOf(tr("Без цифр"), tr("При зажатии"), tr("Отдельный ряд")), curNumMode, C.PURPLE) { idx ->
                    store.setNewKeyboardNumberRowMode(idx)
                    forceSamplePreview = true
                    previewKb = buildPreviewKb()
                    renderAll()
                },
                lp(top = 8)
            )
            val numDesc = when (curNumMode) {
                0 -> tr("Новые клавиатуры создаются чистыми, без цифр.")
                2 -> tr("Сверху добавляется отдельный ряд кнопок с цифрами 1–0.")
                else -> tr("Цифры 1–0 доступны при зажатии верхнего ряда клавиш.")
            }
            wrap.addView(label(numDesc, 12f, C.MUTED), lp(top = 6))
            addView(wrap, lp())
        }, lp(top = 6))

        // 3. Related sections
        controls.addView(sectionHeader(tr("Другие общие разделы")), lp(top = 14))
        controls.addView(settingsGroup {
            addView(navRow("⌨", C.AMBER, tr("Нижние и функц. кнопки"), tr("Пробел, ⇧, ⌫, ?123 для всех клавиатур")) {
                save()
                startActivity(Intent(this@GlobalKeyboardSettingsActivity, GlobalFunctionalKeysActivity::class.java))
            })
            addView(groupDivider())
            addView(navRow("🧠", C.VIOLET, tr("Настройки T9 и словарей"), tr("Автоисправление, самообучение и свои словари")) {
                save()
                startActivity(Intent(this@GlobalKeyboardSettingsActivity, T9SettingsActivity::class.java))
            })
            addView(groupDivider())
            addView(navRow("⬆", C.GREEN, tr("Экспорт всех данных (.kmbak)"), tr("Клавиатуры, настройки, шрифты и заметки")) {
                save()
                exportBackupDialog()
            })
            addView(groupDivider())
            addView(navRow("⬇", C.CYAN, tr("Импорт резервной копии"), tr("Восстановить всё из файла .kmbak")) {
                pickBackupImport()
            })
        }, lp(top = 6))
    }

    private fun exportBackupDialog() {
        showMenuSheet(
            title = tr("Экспорт всех данных"),
            subtitle = tr("Клавиатуры, настройки, шрифты, словари T9 и заметки"),
            items = listOf(
                SheetItem("↗", C.BLUE, tr("Поделиться файлом (.kmbak)"), tr("Отправить в Telegram, мессенджер или облако")) {
                    val f = store.exportAllToCache()
                    if (f == null) {
                        Toast.makeText(this, tr("Не удалось подготовить резервную копию"), Toast.LENGTH_LONG).show()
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

    private fun pickBackupImport() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(i, 5)
    }

    private fun handleBackupImportUri(uri: Uri) {
        val preview = store.inspectBackup(uri)
        if (preview == null) {
            Toast.makeText(this, tr("Это не резервная копия Key Maker (.kmbak)"), Toast.LENGTH_LONG).show()
            return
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
            title = tr("Импорт резервной копии"),
            message = details,
            actions = listOf(
                SheetAction(tr("Заменить всё"), C.BLUE) { runBackupRestore(uri, replaceExisting = true) },
                SheetAction(tr("Добавить к текущим"), C.PURPLE, soft = true) { runBackupRestore(uri, replaceExisting = false) },
                SheetAction(tr("Отмена"), outline = true)
            )
        )
    }

    private fun runBackupRestore(uri: Uri, replaceExisting: Boolean) {
        val res = store.importBackup(uri, replaceExisting)
        if (res == null) {
            Toast.makeText(this, tr("Не удалось восстановить резервную копию"), Toast.LENGTH_LONG).show()
            return
        }
        th = store.globalKeyboardTheme()
        forceSamplePreview = false
        previewKb = buildPreviewKb()
        renderAll()
        val modeTxt = if (res.replaced) tr("Полностью восстановлено") else tr("Добавлено и применено")
        Toast.makeText(
            this,
            tr("{0}: клавиатур {1}, шрифтов {2}, заметок {3}", modeTxt, res.keyboardsCount, res.fontsCount, res.notesCount),
            Toast.LENGTH_LONG
        ).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            2 -> {
                val n = store.importBg("global", uri)
                if (n == null) {
                    Toast.makeText(this, tr("Не удалось загрузить фото"), Toast.LENGTH_SHORT).show()
                } else {
                    th.bgImage = n
                    save()
                    renderAll()
                }
            }
            4 -> {
                val ok = store.exportAllToUri(uri)
                Toast.makeText(
                    this,
                    if (ok) tr("Резервная копия всех клавиатур и настроек сохранена") else tr("Не удалось сохранить резервную копию"),
                    Toast.LENGTH_LONG
                ).show()
            }
            5 -> handleBackupImportUri(uri)
        }
    }
}
