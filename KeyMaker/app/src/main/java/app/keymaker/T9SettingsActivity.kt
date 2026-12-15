package app.keymaker

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class T9SettingsActivity : Activity() {
    private lateinit var store: Store
    private lateinit var cfg: T9Config
    private lateinit var body: LinearLayout
    private lateinit var bodyScroll: ScrollView
    private val dlExecutor = Executors.newSingleThreadExecutor()
    private val downloadingCodes = HashSet<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initTheme()
        window.statusBarColor = C.BG
        window.navigationBarColor = C.BG
        store = Store(this)
        cfg = store.t9Config()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)
        root.setPadding(dp(12), dp(10), dp(12), dp(8))

        root.addView(topBar(tr("T9 и словари"), tr("Подсказки слов, автоисправление и самообучение"), { finish() }), lp())

        body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(0, dp(8), 0, dp(24))
        bodyScroll = ScrollView(this)
        bodyScroll.addView(body)
        root.addView(bodyScroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        setContentView(root)
        render()
    }

    override fun onDestroy() {
        dlExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.enter_back, R.anim.exit_back)
    }

    private fun save() {
        store.saveT9Config(cfg)
    }

    private fun render() {
        val savedY = if (::bodyScroll.isInitialized) bodyScroll.scrollY else 0
        body.removeAllViews()

        body.addView(sectionHeader(tr("Основные функции T9")), lp())
        body.addView(settingsGroup {
            addView(switchRow(tr("Подсказки слов (T9)"), tr("Полоска подсказок над клавиатурой"), cfg.enabled) {
                cfg.enabled = !cfg.enabled
                save()
                render()
            })
            addView(groupDivider())
            addView(switchRow(tr("Автоисправление по пробелу"), tr("Если исправлено неверно — нажмите ⌫ для отмены"), cfg.autoCorrect) {
                cfg.autoCorrect = !cfg.autoCorrect
                save()
                render()
            })
            addView(groupDivider())
            addView(switchRow(
                tr("Отмена автозамены по ⌫"),
                tr("Нажатие «Стереть» сразу после автозамены вернёт исходное слово"),
                cfg.undoAutoCorrectOnBackspace
            ) {
                cfg.undoAutoCorrectOnBackspace = !cfg.undoAutoCorrectOnBackspace
                save()
                render()
            })
            addView(groupDivider())
            addView(switchRow(tr("Предсказание следующего слова"), tr("Подсказывает следующее слово по контексту после пробела"), cfg.nextWordPredict) {
                cfg.nextWordPredict = !cfg.nextWordPredict
                save()
                render()
            })
            addView(groupDivider())
            addView(switchRow(tr("Самообучение"), tr("Запоминает ваши частые слова, фразы и отклонения"), cfg.learn) {
                cfg.learn = !cfg.learn
                save()
                render()
            })
            addView(groupDivider())
            addView(switchRow(tr("Системная орфография Android"), tr("Дополнительная проверка для стандартных языков"), cfg.useSystemSpell) {
                cfg.useSystemSpell = !cfg.useSystemSpell
                save()
                render()
            })
        }, lp(top = 6))

        body.addView(sectionHeader(tr("T9 Ultra · Контекст и точность")), lp(top = 16))
        body.addView(settingsGroup {
            addView(switchRow(
                tr("Контекст и грамматика (3 слова)"),
                tr("Исправляет похожие слова по смыслу, учит триграммы и склеивает/разделяет слова"),
                cfg.contextRealWord
            ) {
                cfg.contextRealWord = !cfg.contextRealWord
                save()
                render()
            })
            addView(groupDivider())
            addView(switchRow(
                tr("Калибровка касаний под пальцы"),
                tr("Адаптивно запоминает смещение ваших пальцев для каждой клавиши"),
                cfg.touchCalibration
            ) {
                cfg.touchCalibration = !cfg.touchCalibration
                save()
                render()
            })
            addView(groupDivider())
            addView(switchRow(
                tr("Автоопределение раскладки (⇄)"),
                tr("Распознаёт ввод не на той раскладке (напр. ghbdtn → привет)"),
                cfg.layoutSwitchDetect
            ) {
                cfg.layoutSwitchDetect = !cfg.layoutSwitchDetect
                save()
                render()
            })
            addView(groupDivider())
            addView(switchRow(
                tr("Авто-диакритика, ё и дефисы"),
                tr("Подставляет ё, умляуты, апострофы и дефисы для всех 15 языков (еще → ещё, mochte → möchte)"),
                cfg.autoDiacritics
            ) {
                cfg.autoDiacritics = !cfg.autoDiacritics
                save()
                render()
            })
            val calSamples = store.touchCalibrationSamplesCount()
            if (calSamples > 0) {
                addView(groupDivider())
                val calBox = LinearLayout(this@T9SettingsActivity)
                calBox.orientation = LinearLayout.HORIZONTAL
                calBox.gravity = Gravity.CENTER_VERTICAL
                calBox.setPadding(dp(14), dp(10), dp(12), dp(10))
                calBox.addView(label(tr("Калибровка: {0} касаний", calSamples), 12.5f, C.MUTED), lp(0, WRAP, 1f))
                val resetCalBtn = outlineButton(tr("Сбросить"), withAlpha(C.RED, 55), C.RED) {
                    confirm(tr("Сбросить персональную калибровку касаний?")) {
                        store.clearTouchCalibration()
                        Toast.makeText(this@T9SettingsActivity, tr("Калибровка сброшена"), Toast.LENGTH_SHORT).show()
                        render()
                    }
                }
                resetCalBtn.textSize = 12f
                resetCalBtn.setPadding(dp(10), dp(5), dp(10), dp(5))
                calBox.addView(resetCalBtn, lp(WRAP, WRAP))
                addView(calBox, lp())
            }
        }, lp(top = 6))

        val snippetsMap = store.loadSnippets()
        body.addView(sectionHeader(tr("Быстрые сокращения (Сниппеты)"), "${snippetsMap.size}"), lp(top = 16))
        body.addView(settingsGroup {
            val sTop = LinearLayout(this@T9SettingsActivity)
            sTop.orientation = LinearLayout.VERTICAL
            sTop.setPadding(dp(14), dp(12), dp(14), dp(12))
            sTop.addView(label(tr("Задайте короткий код (напр. «спс» или «@@») — при пробеле он автоматически раскроется в полную фразу."), 12f, C.MUTED))
            sTop.addView(softButton(tr("＋  Добавить сокращение"), C.BLUE) { openSnippetDialog(null, null) }, lp(top = 8))
            addView(sTop, lp())

            for ((trig, exp) in snippetsMap) {
                addView(groupDivider())
                val sRow = LinearLayout(this@T9SettingsActivity)
                sRow.orientation = LinearLayout.HORIZONTAL
                sRow.gravity = Gravity.CENTER_VERTICAL
                sRow.setPadding(dp(14), dp(10), dp(12), dp(10))
                val sCol = LinearLayout(this@T9SettingsActivity)
                sCol.orientation = LinearLayout.VERTICAL
                sCol.addView(label("$trig  →  $exp", 14f, C.TEXT, true))
                sCol.setOnClickListener { openSnippetDialog(trig, exp) }
                sRow.addView(sCol, lp(0, WRAP, 1f))
                val sDel = outlineButton("✕", withAlpha(C.RED, 55), C.RED) {
                    store.deleteSnippet(trig)
                    render()
                }
                sDel.textSize = 12f
                sDel.setPadding(dp(10), dp(5), dp(10), dp(5))
                sRow.addView(sDel, lp(WRAP, WRAP))
                addView(sRow, lp())
            }
        }, lp(top = 6))

        val allDicts = store.customDicts()
        val installedPacksByCode = allDicts.filter { it.packCode != null }.associateBy { it.packCode!! }
        val packs = store.availableLangPacks()

        body.addView(sectionHeader(tr("Большие языковые словари"), "${installedPacksByCode.size}/${packs.size}"), lp(top = 16))
        body.addView(settingsGroup {
            val intro = label(
                tr("Скачайте полные частотные словари (до 50 000 живых словоформ на язык) для максимально точного T9. Интернет используется только при нажатии «Скачать»."),
                12f,
                C.MUTED
            )
            intro.setPadding(dp(14), dp(12), dp(14), dp(10))
            addView(intro, lp())

            for (pack in packs) {
                addView(groupDivider())
                val installed = installedPacksByCode[pack.code]
                val isDownloading = pack.code in downloadingCodes

                val row = LinearLayout(this@T9SettingsActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(12), dp(10), dp(12), dp(10))

                val badge = TextView(this@T9SettingsActivity)
                badge.text = pack.badge
                badge.textSize = 12.5f
                badge.setTypeface(badge.typeface, Typeface.BOLD)
                badge.gravity = Gravity.CENTER
                badge.setTextColor(pack.accentColor)
                badge.background = rounded(blendColor(C.SURFACE, pack.accentColor, if (C.dark) 0.24f else 0.14f), 10)
                row.addView(badge, LinearLayout.LayoutParams(dp(36), dp(34)).apply { rightMargin = dp(10) })

                val infoCol = LinearLayout(this@T9SettingsActivity)
                infoCol.orientation = LinearLayout.VERTICAL
                infoCol.addView(label(pack.nativeName, 14f, C.TEXT, true))
                val subTxt = when {
                    isDownloading -> tr("Загрузка словаря…")
                    installed != null -> if (installed.enabled) tr("Слов: {0} · активен", installed.wordCount) else tr("Слов: {0} · выключен", installed.wordCount)
                    else -> tr("Не загружен")
                }
                infoCol.addView(label(subTxt, 11.5f, if (isDownloading) C.BLUE else C.MUTED))
                row.addView(infoCol, lp(0, WRAP, 1f))

                when {
                    isDownloading -> {
                        val busy = label("⏳", 16f, C.BLUE, true)
                        busy.setPadding(dp(8), dp(4), dp(8), dp(4))
                        row.addView(busy, lp(WRAP, WRAP))
                    }
                    installed != null -> {
                        val sw = switchPill(installed.enabled)
                        sw.setOnClickListener {
                            store.toggleCustomDict(installed.id, !installed.enabled)
                            render()
                        }
                        row.addView(sw)

                        val delBtn = outlineButton("✕", withAlpha(C.RED, 55), C.RED) {
                            confirm(tr("Удалить словарь «{0}»?", installed.name)) {
                                store.deleteCustomDict(installed.id)
                                render()
                            }
                        }
                        delBtn.textSize = 12f
                        delBtn.setPadding(dp(10), dp(5), dp(10), dp(5))
                        val dlp = lp(WRAP, WRAP)
                        dlp.leftMargin = dp(8)
                        row.addView(delBtn, dlp)
                    }
                    else -> {
                        val dlBtn = softButton(tr("⬇ Скачать"), C.BLUE) {
                            startPackDownload(pack)
                        }
                        dlBtn.textSize = 12.5f
                        dlBtn.setPadding(dp(10), dp(6), dp(10), dp(6))
                        row.addView(dlBtn, lp(WRAP, WRAP))
                    }
                }
                addView(row, lp())
            }
        }, lp(top = 6))

        val userDicts = allDicts.filter { it.packCode == null }
        body.addView(sectionHeader(tr("Мои словари"), "${userDicts.size}"), lp(top = 16))
        body.addView(settingsGroup {
            val topBox = LinearLayout(this@T9SettingsActivity)
            topBox.orientation = LinearLayout.VERTICAL
            topBox.setPadding(dp(14), dp(12), dp(14), dp(12))
            topBox.addView(
                label(tr("Загрузите .txt / .csv / .gz со списком слов на любом языке (включая свой) или добавьте вручную."), 12f, C.MUTED)
            )
            topBox.addView(
                btnRow(
                    softButton(tr("⬇ Импорт файла"), C.BLUE) { pickDictFile() },
                    outlineButton(tr("＋ Ввести слова"), C.BORDER, C.TEXT) { openManualDictDialog() }
                ),
                lp(top = 10)
            )
            addView(topBox, lp())

            if (userDicts.isEmpty()) {
                addView(groupDivider())
                val emp = label(tr("Своих словарей пока нет. Встроенный словарь (RU / EN / DE) уже активен."), 12.5f, C.MUTED)
                emp.setPadding(dp(14), dp(10), dp(14), dp(12))
                addView(emp, lp())
            } else {
                for (d in userDicts) {
                    addView(groupDivider())
                    val row = LinearLayout(this@T9SettingsActivity)
                    row.orientation = LinearLayout.HORIZONTAL
                    row.gravity = Gravity.CENTER_VERTICAL
                    row.setPadding(dp(14), dp(10), dp(12), dp(10))

                    val infoCol = LinearLayout(this@T9SettingsActivity)
                    infoCol.orientation = LinearLayout.VERTICAL
                    infoCol.addView(label(d.name, 14.5f, C.TEXT, true))
                    infoCol.addView(label(if (d.enabled) tr("Слов: {0} · активен", d.wordCount) else tr("Слов: {0} · выключен", d.wordCount), 12f, C.MUTED))
                    row.addView(infoCol, lp(0, WRAP, 1f))

                    val sw = switchPill(d.enabled)
                    sw.setOnClickListener {
                        store.toggleCustomDict(d.id, !d.enabled)
                        render()
                    }
                    row.addView(sw)

                    val delBtn = outlineButton("✕", withAlpha(C.RED, 55), C.RED) {
                        confirm(tr("Удалить словарь «{0}»?", d.name)) {
                            store.deleteCustomDict(d.id)
                            render()
                        }
                    }
                    delBtn.textSize = 12f
                    delBtn.setPadding(dp(10), dp(5), dp(10), dp(5))
                    val dlp = lp(WRAP, WRAP)
                    dlp.leftMargin = dp(8)
                    row.addView(delBtn, dlp)
                    addView(row, lp())
                }
            }
        }, lp(top = 6))

        val learnedCount = store.learnedWordCount()
        body.addView(sectionHeader(tr("Самообучение"), tr("Слов: {0}", learnedCount)), lp(top = 16))
        body.addView(settingsGroup {
            val wrap = LinearLayout(this@T9SettingsActivity)
            wrap.orientation = LinearLayout.VERTICAL
            wrap.setPadding(dp(14), dp(12), dp(14), dp(12))
            wrap.addView(
                label(tr("Запоминаются только повторные или подтверждённые слова — случайные опечатки игнорируются. Долгое нажатие на подсказку удаляет слово."), 12f, C.MUTED)
            )
            wrap.addView(
                btnRow(
                    outlineButton(tr("Просмотреть ({0})", learnedCount), C.BORDER, C.TEXT) { openLearnedWordsDialog() },
                    outlineButton(tr("Очистить"), withAlpha(C.RED, 55), C.RED) {
                        if (learnedCount == 0) {
                            Toast.makeText(this@T9SettingsActivity, tr("Список выученных слов уже пуст"), Toast.LENGTH_SHORT).show()
                        } else {
                            confirm(tr("Удалить все выученные слова ({0})?", learnedCount)) {
                                store.clearLearnedWords()
                                Toast.makeText(this@T9SettingsActivity, tr("Выученные слова очищены"), Toast.LENGTH_SHORT).show()
                                render()
                            }
                        }
                    }
                ),
                lp(top = 10)
            )
            addView(wrap, lp())
        }, lp(top = 6))
        if (::bodyScroll.isInitialized && savedY > 0) bodyScroll.restoreScrollInstant(savedY)
    }

    private fun startPackDownload(pack: LangPackSpec) {
        if (pack.code in downloadingCodes) return
        downloadingCodes.add(pack.code)
        render()
        dlExecutor.execute {
            val res = store.downloadLanguagePack(pack)
            runOnUiThread {
                downloadingCodes.remove(pack.code)
                if (res != null) {
                    Toast.makeText(
                        this,
                        tr("Словарь «{0}» загружен ({1})", res.name, res.wordCount),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(
                        this,
                        tr("Не удалось скачать словарь. Проверьте подключение к интернету."),
                        Toast.LENGTH_LONG
                    ).show()
                }
                if (!isFinishing) render()
            }
        }
    }

    private fun pickDictFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(i, 11)
    }

    private fun openManualDictDialog() {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(0, dp(2), 0, dp(4))

        val nameEt = input(tr("Название словаря"), tr("Мой словарь"))
        nameEt.setSingleLine(true)
        col.addView(label(tr("Название"), 13f, C.MUTED))
        col.addView(nameEt, lp(top = 4))

        val wordsEt = input(tr("Введите или вставьте слова через пробел или с новой строки"))
        wordsEt.minLines = 5
        wordsEt.gravity = Gravity.TOP or Gravity.START
        col.addView(label(tr("Слова"), 13f, C.MUTED), lp(top = 10))
        col.addView(wordsEt, lp(top = 4))

        showBottomSheet(
            title = tr("Добавить свой словарь"),
            subtitle = tr("Слова будут сразу участвовать в подсказках T9"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Отмена"), outline = true),
                SheetAction(tr("Сохранить"), C.BLUE) {
                    val raw = wordsEt.text.toString()
                    val res = store.addManualDictWords(nameEt.text.toString().trim(), raw)
                    if (res == null) {
                        Toast.makeText(this, tr("Не найдено слов длиной от 2 букв"), Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this, tr("Словарь «{0}» добавлен ({1})", res.name, res.wordCount), Toast.LENGTH_LONG).show()
                        render()
                    }
                }
            ),
            scrollableBody = true,
            showKeyboard = true
        )
    }

    private fun openLearnedWordsDialog() {
        val map = store.loadLearnedWords()
        if (map.isEmpty()) {
            Toast.makeText(this, tr("Выученных слов пока нет"), Toast.LENGTH_SHORT).show()
            return
        }
        val filtered = map.entries.filter { it.value >= 2 }
        if (filtered.isEmpty()) {
            Toast.makeText(this, tr("Подтверждённых выученных слов пока нет"), Toast.LENGTH_SHORT).show()
            return
        }
        val sorted = filtered.sortedByDescending { it.value }.take(200)
        val sheetItems = sorted.map { entry ->
            SheetItem("Aa", C.VIOLET, entry.key, tr("Использовано раз: {0}", entry.value), badgeTextSizeSp = 13f) {
                confirm(tr("Удалить слово «{0}» из выученных?", entry.key)) {
                    store.removeLearnedWord(entry.key)
                    Toast.makeText(this, tr("Удалено: {0}", entry.key), Toast.LENGTH_SHORT).show()
                    render()
                }
            }
        }
        showMenuSheet(
            title = tr("Выученные слова ({0})", filtered.size),
            subtitle = tr("Нажмите на слово, чтобы удалить его из словаря"),
            items = sheetItems,
            cancelText = tr("Закрыть")
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || requestCode != 11) return
        val uri = data?.data ?: return
        val info = store.importCustomDict(uri)
        if (info == null) {
            Toast.makeText(this, tr("Не удалось прочитать словарь. Нужен текстовый файл (.txt / .csv) в UTF-8."), Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, tr("Словарь «{0}» добавлен ({1})", info.name, info.wordCount), Toast.LENGTH_LONG).show()
            render()
        }
    }

    private fun openSnippetDialog(existingTrigger: String?, existingExpansion: String?) {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val trigEt = input(tr("Сокращение (напр. спс, @@)"), existingTrigger ?: "")
        trigEt.setSingleLine(true)
        val expEt = input(tr("Полный текст (напр. спасибо большое)"), existingExpansion ?: "")
        col.addView(label(tr("Короткий код"), 13f, C.MUTED))
        col.addView(trigEt, lp(top = 4))
        col.addView(label(tr("Заменять на"), 13f, C.MUTED), lp(top = 10))
        col.addView(expEt, lp(top = 4))

        showBottomSheet(
            title = if (existingTrigger == null) tr("Новое сокращение") else tr("Изменить сокращение"),
            bodyView = col,
            actions = listOf(
                SheetAction(tr("Отмена"), outline = true),
                SheetAction(tr("Сохранить"), C.BLUE) {
                    val t = trigEt.text.toString().trim()
                    val e = expEt.text.toString().trim()
                    if (t.isEmpty() || e.isEmpty()) {
                        Toast.makeText(this, tr("Заполните оба поля"), Toast.LENGTH_SHORT).show()
                    } else {
                        if (existingTrigger != null && !existingTrigger.equals(t, ignoreCase = true)) {
                            store.deleteSnippet(existingTrigger)
                        }
                        store.putSnippet(t, e)
                        render()
                    }
                }
            ),
            showKeyboard = true
        )
    }
}
