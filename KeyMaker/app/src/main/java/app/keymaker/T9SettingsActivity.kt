package app.keymaker

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

class T9SettingsActivity : Activity() {
    private lateinit var store: Store
    private lateinit var cfg: T9Config
    private lateinit var body: LinearLayout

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
        val sv = ScrollView(this)
        sv.addView(body)
        root.addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))

        setContentView(root)
        render()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.enter_back, R.anim.exit_back)
    }

    private fun save() {
        store.saveT9Config(cfg)
    }

    private fun render() {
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
            addView(switchRow(tr("Самообучение"), tr("Запоминает ваши частые и подтверждённые слова"), cfg.learn) {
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

        // Custom dictionaries
        val dicts = store.customDicts()
        body.addView(sectionHeader(tr("Мои словари"), "${dicts.size}"), lp(top = 16))
        body.addView(settingsGroup {
            val topBox = LinearLayout(this@T9SettingsActivity)
            topBox.orientation = LinearLayout.VERTICAL
            topBox.setPadding(dp(14), dp(12), dp(14), dp(12))
            topBox.addView(
                label(tr("Загрузите .txt / .csv со списком слов на любом языке (включая свой) или добавьте вручную."), 12f, C.MUTED)
            )
            topBox.addView(
                btnRow(
                    softButton(tr("⬇ Импорт файла"), C.BLUE) { pickDictFile() },
                    outlineButton(tr("＋ Ввести слова"), C.BORDER, C.TEXT) { openManualDictDialog() }
                ),
                lp(top = 10)
            )
            addView(topBox, lp())

            if (dicts.isEmpty()) {
                addView(groupDivider())
                val emp = label(tr("Своих словарей пока нет. Встроенный словарь (RU / EN / DE) уже активен."), 12.5f, C.MUTED)
                emp.setPadding(dp(14), dp(10), dp(14), dp(12))
                addView(emp, lp())
            } else {
                for (d in dicts) {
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

        // Self-learning card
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
        col.setPadding(dp(16), dp(8), dp(16), dp(8))

        val nameEt = input(tr("Название словаря"), tr("Мой словарь"))
        nameEt.setSingleLine(true)
        col.addView(label(tr("Название"), 13f, C.MUTED))
        col.addView(nameEt, lp(top = 4))

        val wordsEt = input(tr("Введите или вставьте слова через пробел или с новой строки"))
        wordsEt.minLines = 5
        wordsEt.gravity = Gravity.TOP or Gravity.START
        col.addView(label(tr("Слова"), 13f, C.MUTED), lp(top = 10))
        col.addView(wordsEt, lp(top = 4))

        col.setPadding(0, dp(2), 0, dp(4))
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
}
