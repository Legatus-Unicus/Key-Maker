package app.keymaker

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.UUID

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var content: FrameLayout
    private lateinit var tabs: List<TextView>
    private var tab = 0
    private var pendingExportId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initTheme()
        pendingExportId = savedInstanceState?.getString("pendingExportId")
        store = Store(this)
        window.statusBarColor = C.BG
        window.navigationBarColor = C.SURFACE

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val nav = LinearLayout(this)
        nav.setPadding(dp(10), dp(8), dp(10), dp(8))
        val navBg = GradientDrawable()
        navBg.setColor(C.SURFACE)
        val nr = dp(28).toFloat()
        navBg.cornerRadii = floatArrayOf(nr, nr, nr, nr, 0f, 0f, 0f, 0f)
        nav.background = navBg
        nav.elevation = dp(10).toFloat()
        val names = listOf("⌨  Клавиатуры", "Aa  Шрифты", "✎  Заметки")
        val list = mutableListOf<TextView>()
        names.forEachIndexed { i, n ->
            val t = TextView(this)
            t.text = n
            t.gravity = Gravity.CENTER
            t.textSize = 13f
            t.setTypeface(t.typeface, Typeface.BOLD)
            t.setPadding(dp(4), dp(12), dp(4), dp(12))
            t.setOnClickListener { show(i, true) }
            t.pressable(0.9f)
            nav.addView(t, lp(0, WRAP, 1f, 3))
            list.add(t)
        }
        tabs = list
        root.addView(nav, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root)
        show(0, true)
        handleIncomingIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (pendingExportId != null) outState.putString("pendingExportId", pendingExportId)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private var resumedOnce = false
    private var shownTab = -1
    private var animatePage = false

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

    private fun show(i: Int, animate: Boolean = false) {
        val prev = shownTab
        tab = i
        shownTab = i
        tabs.forEachIndexed { j, t ->
            val sel = j == i
            t.setTextColor(if (sel) contrast(C.BLUE) else C.MUTED)
            t.background = if (sel) rounded(C.BLUE, 20) else null
            if (sel && animate) {
                t.scaleX = 0.8f
                t.scaleY = 0.8f
                t.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(OvershootInterpolator(3f)).start()
            }
        }
        animatePage = animate
        content.removeAllViews()
        val v = when (i) {
            0 -> keyboardsScreen()
            1 -> fontsScreen()
            else -> notesScreen()
        }
        content.addView(v)
        if (animate && prev >= 0 && prev != i) {
            val dir = if (i > prev) 1 else -1
            v.translationX = (dir * dp(70)).toFloat()
            v.alpha = 0f
            v.animate().translationX(0f).alpha(1f).setDuration(360).setInterpolator(DecelerateInterpolator(1.6f)).start()
        }
    }

    private fun page(title: String, build: LinearLayout.() -> Unit): ScrollView {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(16), dp(16), dp(28))
        val subs = mapOf(
            "Мои клавиатуры" to "Соберите раскладку под себя",
            "Шрифты" to "Свои шрифты — свои клавиши",
            "Заметки" to "Пишите любым шрифтом"
        )
        col.addView(hero(title, subs[title] ?: ""), lp())
        col.build()
        if (animatePage) {
            for (k in 0 until col.childCount) col.getChildAt(k).popIn(minOf(k, 9) * 55L)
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

    // ---------------- Клавиатуры ----------------
    private fun keyboardsScreen(): ScrollView = page("Мои клавиатуры") {
        val setup = card()
        setup.addView(label("Как подключить", 16f, C.PURPLE, true))
        val steps = label("1. Включите «Key Maker» в списке клавиатур\n2. При вводе текста выберите её кнопкой «Выбрать»", 14f, C.TEXT)
        steps.setPadding(0, dp(6), 0, dp(10))
        setup.addView(steps)
        setup.addView(
            btnRow(
                button("Включить") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
                button("Выбрать") {
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
                }
            )
        )
        val test = input("Проверить ввод здесь")
        setup.addView(test, lp(top = 10))
        addView(setup, lp(top = 12))

        val allKbs = store.keyboards()
        addView(
            btnRow(
                button("＋  Новая", C.BLUE) {
                    val k = Keyboard.blank("Клавиатура " + (store.keyboards().size + 1))
                    store.saveKeyboard(k)
                    openEditor(k.id)
                },
                button("⬇  Импорт (.kmkb)") {
                    pickImportKeyboard()
                }
            ),
            lp(top = 14)
        )

        if (allKbs.isNotEmpty()) {
            val enabledCount = allKbs.count { it.inSwitcher }
            addView(button("🌐  Клавиатуры для кнопки «🌐» (" + enabledCount + " из " + allKbs.size + ")") {
                pickSwitcherKeyboards()
            }, lp(top = 8))
        }

        val activeId = store.activeKeyboard()?.id
        for (k in allKbs) {
            val c = card()
            val active = k.id == activeId
            val headRow = LinearLayout(this@MainActivity)
            headRow.gravity = Gravity.CENTER_VERTICAL
            headRow.addView(
                label(k.name + if (active) "   ● активна" else "", 18f, if (active) C.PURPLE else C.TEXT, true),
                lp(0, WRAP, 1f)
            )
            val swBtn = button(
                if (k.inSwitcher) "🌐 Вкл" else "🌐 Выкл",
                if (k.inSwitcher) C.PURPLE else C.SURFACE2,
                if (k.inSwitcher) C.KEY_TEXT else C.MUTED
            ) {
                store.setInSwitcher(k.id, !k.inSwitcher)
                show(0)
            }
            swBtn.textSize = 12f
            swBtn.setPadding(dp(10), dp(6), dp(10), dp(6))
            val swLp = lp(WRAP, WRAP)
            swLp.leftMargin = dp(8)
            headRow.addView(swBtn, swLp)
            c.addView(headRow, lp())

            val info = "страниц символов: " + k.symbols.size +
                    (if (k.font != null) " · шрифт: " + k.font else "") +
                    (if (!k.inSwitcher) " · скрыта в 🌐" else "")
            c.addView(label(info, 13f, C.MUTED), lp(top = 2))
            c.addView(
                btnRow(
                    button("Изменить") { openEditor(k.id) },
                    button(
                        if (active) "● Активна" else "Сделать активной",
                        if (active) C.SURFACE2 else C.BLUE,
                        if (active) C.PURPLE else C.TEXT
                    ) {
                        store.setActive(k.id)
                        show(0)
                    }
                ), lp(top = 8)
            )
            c.addView(
                btnRow(
                    button("⬆ Экспорт") { exportKeyboardDialog(k) },
                    button("✕ Удалить", C.RED) {
                        confirm("Удалить клавиатуру «" + k.name + "»?") { store.deleteKeyboard(k.id); show(0) }
                    }
                ), lp(top = 4)
            )
            addView(c, lp(top = 12))
        }
    }

    private fun pickSwitcherKeyboards() {
        val all = store.keyboards()
        if (all.isEmpty()) {
            toast("Сначала создайте хотя бы одну клавиатуру")
            return
        }
        val names = all.map { it.name }.toTypedArray()
        val checked = BooleanArray(all.size) { all[it].inSwitcher }
        AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Клавиатуры для кнопки 🌐")
            .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Сохранить") { _, _ ->
                val selected = HashSet<String>()
                for (i in all.indices) {
                    if (checked[i]) selected.add(all[i].id)
                }
                store.setSwitcherIds(selected)
                if (selected.isEmpty()) {
                    toast("Ни одна не выбрана — кнопка 🌐 откроет системные клавиатуры")
                }
                show(0)
            }
            .setNeutralButton("Выбрать все") { _, _ ->
                store.setSwitcherIds(all.map { it.id }.toSet())
                show(0)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun exportKeyboardDialog(k: Keyboard) {
        val fontNote = if (k.font != null) " (со шрифтом " + k.font + ")" else ""
        val opts = arrayOf(
            "Поделиться файлом (.kmkb)",
            "Сохранить в файлы (.kmkb)"
        )
        AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Экспорт «" + k.name + "»" + fontNote)
            .setItems(opts) { _, which ->
                if (which == 0) {
                    shareKeyboardFile(k)
                } else {
                    saveKeyboardFile(k)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun shareKeyboardFile(k: Keyboard) {
        val f = store.exportKeyboardToCache(k)
        if (f == null) {
            toast("Не удалось подготовить файл для экспорта")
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
        startActivity(Intent.createChooser(share, "Поделиться клавиатурой «" + k.name + "»"))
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

    private fun importKeyboardFromUri(uri: Uri) {
        val res = store.importKeyboard(uri)
        if (res == null) {
            toast("Не удалось импортировать клавиатуру. Выберите корректный файл .kmkb.")
            return
        }
        show(0)
        val lines = mutableListOf<String>()
        lines.add("Клавиатура «" + res.keyboard.name + "» добавлена.")
        if (res.importedFont != null) {
            if (res.fontReused) {
                lines.add("Шрифт «" + res.importedFont + "» уже установлен и подключён.")
            } else {
                lines.add("Шрифт «" + res.importedFont + "» импортирован вместе с клавиатурой.")
            }
        } else if (res.missingFont != null) {
            lines.add("Внимание: шрифт «" + res.missingFont + "» не был вложен в файл, использован системный.")
        }
        if (res.hasBg) {
            lines.add("Фоновое изображение также восстановлено.")
        }
        AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Импорт выполнен")
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton("Сделать активной") { _, _ ->
                store.setActive(res.keyboard.id)
                show(0)
                toast("Клавиатура «" + res.keyboard.name + "» активна")
            }
            .setNeutralButton("Изменить") { _, _ ->
                openEditor(res.keyboard.id)
            }
            .setNegativeButton("Готово", null)
            .show()
    }

    // ---------------- Шрифты ----------------
    private fun fontsScreen(): ScrollView = page("Шрифты") {
        addView(button("＋  Добавить шрифт (.ttf / .otf)", C.BLUE) { pickFont() }, lp(top = 12))
        val names = store.fontNames()
        if (names.isEmpty()) {
            addView(
                label("Пока нет шрифтов. Добавьте TTF-файл — и сразу появится клавиатура с его символами.", 14f, C.MUTED),
                lp(top = 14)
            )
        }
        for (n in names) {
            val c = card()
            c.addView(label(n, 13f, C.MUTED))
            val sample = label("Съешь ещё этих мягких булок AaBbCc 123 ★", 22f, C.TEXT)
            val tf = store.typeface(n)
            if (tf != null) sample.typeface = tf
            c.addView(sample, lp(top = 6))
            c.addView(
                btnRow(
                    button("Создать клавиатуру", C.BLUE) { makeFromFont(n) },
                    button("✕", C.RED) {
                        confirm("Удалить шрифт «" + n + "»?") { store.deleteFont(n); show(1) }
                    }
                ), lp(top = 10)
            )
            addView(c, lp(top = 12))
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
                    toast("Не удалось добавить шрифт. Нужен корректный .ttf или .otf файл.")
                } else {
                    show(1)
                    AlertDialog.Builder(this, C.DIALOG)
                        .setMessage("Шрифт «" + name + "» добавлен. Создать клавиатуру с его символами?")
                        .setPositiveButton("Создать") { _, _ -> makeFromFont(name) }
                        .setNegativeButton("Позже", null)
                        .show()
                }
            }
            2 -> importKeyboardFromUri(uri)
            3 -> {
                val id = pendingExportId
                pendingExportId = null
                val k = if (id != null) store.keyboards().firstOrNull { it.id == id } else null
                if (k == null) {
                    toast("Клавиатура не найдена")
                    return
                }
                val ok = store.exportKeyboardToUri(k, uri)
                if (ok) {
                    val fontMsg = if (k.font != null) " (вместе со шрифтом)" else ""
                    toast("Клавиатура «" + k.name + "» сохранена" + fontMsg)
                } else {
                    toast("Не удалось сохранить файл")
                }
            }
        }
    }

    private fun makeFromFont(name: String) {
        val sc = store.fontScripts(name)
        if (sc.size <= 1) {
            openEditor(store.keyboardFromFont(name, sc.firstOrNull()).id)
            return
        }
        val items = sc.map { FontLayout.scriptName(it) }.toTypedArray()
        AlertDialog.Builder(this, C.DIALOG)
            .setTitle("Какая раскладка?")
            .setItems(items) { _, which -> openEditor(store.keyboardFromFont(name, sc[which]).id) }
            .show()
    }

    // ---------------- Заметки ----------------
    private fun notesScreen(): ScrollView = page("Заметки") {
        addView(button("＋  Новая заметка", C.BLUE) {
            startActivity(Intent(this@MainActivity, NoteEditorActivity::class.java).putExtra("id", UUID.randomUUID().toString()))
        }, lp(top = 12))
        val notes = store.notes()
        if (notes.isEmpty()) {
            addView(label("Заметок пока нет.", 14f, C.MUTED), lp(top = 14))
        }
        for (n in notes) {
            val c = card()
            c.background = rounded(n.bg, 26)
            c.addView(label(if (n.title.isBlank()) "Без названия" else n.title, 17f, n.fg, true))
            val prev = label("", 20f, n.fg)
            prev.text = RichText.fromJson(n.text, n.spans)
            prev.maxLines = 2
            val tf = store.typeface(n.font)
            if (tf != null) prev.typeface = tf
            c.addView(prev, lp(top = 4))
            c.setOnClickListener {
                startActivity(Intent(this@MainActivity, NoteEditorActivity::class.java).putExtra("id", n.id))
            }
            c.pressable(0.97f)
            c.setOnLongClickListener {
                confirm("Удалить заметку?") { store.deleteNote(n.id); show(2) }
                true
            }
            addView(c, lp(top = 12))
        }
        if (notes.isNotEmpty()) addView(label("Долгое нажатие на заметку — удалить", 12f, C.MUTED), lp(top = 10))
    }
}
