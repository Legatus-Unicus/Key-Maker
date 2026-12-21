package app.keymaker

import android.graphics.Color

class Key(
    var lower: String,
    var upper: String = "",
    var hold: MutableList<String> = mutableListOf(),
    var weight: Float = 1f,
    var radius: Int = -1,
    var upperHold: MutableList<String> = mutableListOf(),
    var customUpperHold: Boolean = false
) {
    fun copy(): Key = Key(
        lower,
        upper,
        hold.toMutableList(),
        weight,
        radius,
        upperHold.toMutableList(),
        customUpperHold
    )

    fun effUpper(): String = when {
        upper.isNotEmpty() -> upper
        Keyboard.isSpecial(lower) -> lower
        else -> lower.uppercase()
    }

    fun effUpperHold(): List<String> =
        if (customUpperHold) {
            upperHold.filter { it.isNotEmpty() }
        } else {
            hold.filter { it.isNotEmpty() }.map { if (Keyboard.isSpecial(it)) it else it.uppercase() }
        }
}

class Page(var rows: MutableList<MutableList<Key>>)

class Theme(
    var bg: Int = 0xFF0B1730.toInt(),
    var key: Int = 0xFFF2F4FA.toInt(),
    var fn: Int = 0xFFB9C0D4.toInt(),
    var accent: Int = 0xFF9A8FD6.toInt(),
    var text: Int = 0xFF1B2745.toInt(),
    var keyHeight: Int = 50,
    var gap: Int = 4,
    var rowGap: Int = 8,
    var radius: Int = 10,
    var textScale: Int = 100,
    var popupScale: Int = 80,
    var keyAlpha: Int = 100,
    var bgImage: String? = null,
    var toolbar: Boolean = true,
    var vibration: Boolean = true,
    var keyPopup: Boolean = true,
    var autoCapStart: Boolean = true,
    var autoCapSentence: Boolean = true,
    var autoReturnFromSymbols: Boolean = true,
    var holdHintMode: Int = 1, // 0 = выкл, 1 = точка (по умолчанию), 2 = первый символ
    var longPressDelayMs: Int = 350 // 150..800 мс — задержка вызова доп. символов при зажатии
) {
    fun copy(): Theme = Theme(
        bg = bg,
        key = key,
        fn = fn,
        accent = accent,
        text = text,
        keyHeight = keyHeight,
        gap = gap,
        rowGap = rowGap,
        radius = radius,
        textScale = textScale,
        popupScale = popupScale,
        keyAlpha = keyAlpha,
        bgImage = bgImage,
        toolbar = toolbar,
        vibration = vibration,
        keyPopup = keyPopup,
        autoCapStart = autoCapStart,
        autoCapSentence = autoCapSentence,
        autoReturnFromSymbols = autoReturnFromSymbols,
        holdHintMode = holdHintMode,
        longPressDelayMs = longPressDelayMs
    )

    fun applyColors(o: Theme) {
        bg = o.bg; key = o.key; fn = o.fn; accent = o.accent; text = o.text; keyAlpha = o.keyAlpha
    }

    fun applyAll(o: Theme) {
        bg = o.bg
        key = o.key
        fn = o.fn
        accent = o.accent
        text = o.text
        keyHeight = o.keyHeight
        gap = o.gap
        rowGap = o.rowGap
        radius = o.radius
        textScale = o.textScale
        popupScale = o.popupScale
        keyAlpha = o.keyAlpha
        bgImage = o.bgImage
        toolbar = o.toolbar
        vibration = o.vibration
        keyPopup = o.keyPopup
        autoCapStart = o.autoCapStart
        autoCapSentence = o.autoCapSentence
        autoReturnFromSymbols = o.autoReturnFromSymbols
        holdHintMode = o.holdHintMode
        longPressDelayMs = o.longPressDelayMs
    }

    fun applyLayoutAndBehavior(o: Theme) {
        keyHeight = o.keyHeight
        gap = o.gap
        rowGap = o.rowGap
        radius = o.radius
        textScale = o.textScale
        popupScale = o.popupScale
        keyAlpha = o.keyAlpha
        toolbar = o.toolbar
        vibration = o.vibration
        keyPopup = o.keyPopup
        autoCapStart = o.autoCapStart
        autoCapSentence = o.autoCapSentence
        autoReturnFromSymbols = o.autoReturnFromSymbols
        holdHintMode = o.holdHintMode
        longPressDelayMs = o.longPressDelayMs
    }

    fun isDefaultStyle(): Boolean {
        val d = Theme()
        return bg == d.bg &&
            key == d.key &&
            fn == d.fn &&
            accent == d.accent &&
            text == d.text &&
            keyHeight == d.keyHeight &&
            gap == d.gap &&
            rowGap == d.rowGap &&
            radius == d.radius &&
            textScale == d.textScale &&
            popupScale == d.popupScale &&
            keyAlpha == d.keyAlpha &&
            bgImage == null &&
            toolbar == d.toolbar &&
            vibration == d.vibration &&
            keyPopup == d.keyPopup &&
            autoCapStart == d.autoCapStart &&
            autoCapSentence == d.autoCapSentence &&
            autoReturnFromSymbols == d.autoReturnFromSymbols &&
            holdHintMode == d.holdHintMode
    }

    companion object {
        fun presets(): List<Pair<String, Theme>> = listOf(
            tr("Ночь") to Theme(),
            tr("Светлая") to Theme(0xFFD9DEE8.toInt(), 0xFFFFFFFF.toInt(), 0xFFC3CAD9.toInt(), 0xFF5B7DB1.toInt(), 0xFF1B2745.toInt()),
            tr("Бирюза") to Theme(0xFF0B5E55.toInt(), 0xFF2E9382.toInt(), 0xFF227A70.toInt(), 0xFF4DB6AC.toInt(), 0xFFFFFFFF.toInt(), keyAlpha = 85),
            tr("Фиолет") to Theme(0xFF2B1B4A.toInt(), 0xFF4A3880.toInt(), 0xFF3A2C66.toInt(), 0xFFB8A4E3.toInt(), 0xFFF3EEFF.toInt()),
            tr("Тёмная") to Theme(0xFF000000.toInt(), 0xFF2A2A2E.toInt(), 0xFF1C1C1F.toInt(), 0xFF3D8BFF.toInt(), 0xFFFFFFFF.toInt()),
            tr("Океан") to Theme(0xFF0A2540.toInt(), 0xFF18426B.toInt(), 0xFF103152.toInt(), 0xFF00B4D8.toInt(), 0xFFEBF6FF.toInt()),
            tr("Изумруд") to Theme(0xFF0B2E20.toInt(), 0xFF19543B.toInt(), 0xFF113F2B.toInt(), 0xFF2ECC71.toInt(), 0xFFEAFBF2.toInt()),
            tr("Рубин") to Theme(0xFF2E0B14.toInt(), 0xFF581828.toInt(), 0xFF42111D.toInt(), 0xFFE63946.toInt(), 0xFFFFEFF2.toInt()),
            tr("Закат") to Theme(0xFF2D142C.toInt(), 0xFF510A32.toInt(), 0xFF3E0826.toInt(), 0xFFEE4540.toInt(), 0xFFFFF1E6.toInt()),
            tr("Янтарь") to Theme(0xFF1F160E.toInt(), 0xFF3B2B1C.toInt(), 0xFF2D2014.toInt(), 0xFFF59E0B.toInt(), 0xFFFFF8EB.toInt()),
            tr("Золото") to Theme(0xFF12100E.toInt(), 0xFF26221E.toInt(), 0xFF1C1915.toInt(), 0xFFD4AF37.toInt(), 0xFFF8E7B5.toInt()),
            tr("Сакура") to Theme(0xFFF8DDE6.toInt(), 0xFFFFF7FA.toInt(), 0xFFF1C4D4.toInt(), 0xFFE05688.toInt(), 0xFF4A192C.toInt()),
            tr("Мята") to Theme(0xFFD6F0E8.toInt(), 0xFFF4FCFA.toInt(), 0xFFBBE3D7.toInt(), 0xFF16A085.toInt(), 0xFF123C34.toInt()),
            tr("Лаванда") to Theme(0xFFE5DDF7.toInt(), 0xFFF9F6FF.toInt(), 0xFFD2C4F0.toInt(), 0xFF7C5CD6.toInt(), 0xFF2B1E52.toInt()),
            tr("Персик") to Theme(0xFFFBE1D1.toInt(), 0xFFFFF8F3.toInt(), 0xFFF4CBB4.toInt(), 0xFFFF7657.toInt(), 0xFF472115.toInt()),
            tr("Кофе") to Theme(0xFF3C2A21.toInt(), 0xFF5C4033.toInt(), 0xFF4B3328.toInt(), 0xFFD5A06A.toInt(), 0xFFF5EBE0.toInt()),
            tr("Киберпанк") to Theme(0xFF0D0221.toInt(), 0xFF1E0B3B.toInt(), 0xFF15062B.toInt(), 0xFFFF007F.toInt(), 0xFF00F5D4.toInt()),
            tr("Матрица") to Theme(0xFF040D06.toInt(), 0xFF0E2412.toInt(), 0xFF09190C.toInt(), 0xFF00C853.toInt(), 0xFF5CFF7A.toInt()),
            tr("Сталь") to Theme(0xFF1E242B.toInt(), 0xFF333D48.toInt(), 0xFF28303A.toInt(), 0xFF60A5FA.toInt(), 0xFFE5ECF4.toInt()),
            tr("Пергамент") to Theme(0xFFEADBC8.toInt(), 0xFFFDF6E9.toInt(), 0xFFDEC9AF.toInt(), 0xFFB86B35.toInt(), 0xFF2F241B.toInt())
        )

        fun fromBaseColor(baseColor: Int, variant: Int): Theme {
            val hsv = FloatArray(3)
            Color.colorToHSV(baseColor, hsv)
            val h = hsv[0]
            val s = hsv[1]
            val v = hsv[2]
            val chromatic = s >= 0.08f
            fun hsvColor(nh: Float, ns: Float, nv: Float): Int =
                Color.HSVToColor(floatArrayOf(nh, ns.coerceIn(0f, 1f), nv.coerceIn(0f, 1f)))

            return when (variant) {
                0 -> { // Тёмный
                    val bgS = if (chromatic) (s * 0.75f).coerceIn(0.18f, 0.85f) else 0f
                    val keyS = if (chromatic) (s * 0.58f).coerceIn(0.12f, 0.70f) else 0f
                    val fnS = if (chromatic) (s * 0.68f).coerceIn(0.15f, 0.78f) else 0f
                    val acS = if (chromatic) maxOf(s, 0.62f) else 0.45f
                    val txS = if (chromatic) 0.10f else 0f
                    Theme(
                        bg = hsvColor(h, bgS, 0.12f),
                        key = hsvColor(h, keyS, 0.25f),
                        fn = hsvColor(h, fnS, 0.18f),
                        accent = hsvColor(h, acS, maxOf(v, 0.78f)),
                        text = hsvColor(h, txS, 0.96f)
                    )
                }
                1 -> { // Светлый
                    val bgS = if (chromatic) (s * 0.24f).coerceIn(0.06f, 0.28f) else 0f
                    val keyS = if (chromatic) (s * 0.06f).coerceIn(0f, 0.08f) else 0f
                    val fnS = if (chromatic) (s * 0.32f).coerceIn(0.09f, 0.36f) else 0f
                    val acS = if (chromatic) maxOf(s, 0.58f) else 0.30f
                    val txS = if (chromatic) (s * 0.65f).coerceIn(0.20f, 0.75f) else 0f
                    Theme(
                        bg = hsvColor(h, bgS, 0.88f),
                        key = hsvColor(h, keyS, 0.99f),
                        fn = hsvColor(h, fnS, 0.79f),
                        accent = hsvColor(h, acS, v.coerceIn(0.55f, 0.84f)),
                        text = hsvColor(h, txS, 0.20f)
                    )
                }
                2 -> { // Насыщенный (максимально близко к выбранному цвету)
                    val lum = 0.299 * Color.red(baseColor) + 0.587 * Color.green(baseColor) + 0.114 * Color.blue(baseColor)
                    if (lum <= 155.0) {
                        val keyV = maxOf(v, 0.20f)
                        val keyC = hsvColor(h, s, keyV)
                        val bgC = hsvColor(h, if (chromatic) minOf(1f, s * 1.05f) else 0f, (keyV * 0.58f).coerceAtLeast(0.06f))
                        val fnC = hsvColor(h, if (chromatic) minOf(1f, s * 1.02f) else 0f, (keyV * 0.78f).coerceAtLeast(0.11f))
                        val acC = hsvColor(h, if (chromatic) maxOf(s, 0.60f) else 0.35f, (keyV + 0.26f).coerceIn(0.55f, 1f))
                        Theme(
                            bg = bgC,
                            key = keyC,
                            fn = fnC,
                            accent = acC,
                            text = contrast(keyC)
                        )
                    } else {
                        val bgC = baseColor or 0xFF000000.toInt()
                        val keyC = hsvColor(h, if (chromatic) s * 0.28f else 0f, minOf(1f, v + 0.14f))
                        val fnC = hsvColor(h, if (chromatic) minOf(1f, s * 0.95f) else 0f, (v * 0.87f).coerceAtLeast(0.55f))
                        val acC = hsvColor(h, if (chromatic) minOf(1f, maxOf(s * 1.25f, 0.55f)) else 0.30f, (v * 0.66f).coerceIn(0.35f, 0.78f))
                        Theme(
                            bg = bgC,
                            key = keyC,
                            fn = fnC,
                            accent = acC,
                            text = contrast(keyC)
                        )
                    }
                }
                else -> { // Контрастный (тёмный фон + светлые клавиши, в духе «Ночь»)
                    val bgS = if (chromatic) (s * 0.82f).coerceIn(0.20f, 0.90f) else 0f
                    val keyS = if (chromatic) 0.06f else 0f
                    val fnS = if (chromatic) (s * 0.24f).coerceIn(0.08f, 0.28f) else 0f
                    val acS = if (chromatic) maxOf(s, 0.55f) else 0.35f
                    val txS = if (chromatic) (s * 0.65f).coerceIn(0.20f, 0.75f) else 0f
                    Theme(
                        bg = hsvColor(h, bgS, 0.19f),
                        key = hsvColor(h, keyS, 0.97f),
                        fn = hsvColor(h, fnS, 0.80f),
                        accent = hsvColor(h, acS, v.coerceIn(0.62f, 0.90f)),
                        text = hsvColor(h, txS, 0.22f)
                    )
                }
            }
        }
    }
}

class T9Config(
    var enabled: Boolean = true,
    var autoCorrect: Boolean = true,
    var learn: Boolean = true,
    var useSystemSpell: Boolean = true,
    var nextWordPredict: Boolean = true,
    var undoAutoCorrectOnBackspace: Boolean = true,
    var contextRealWord: Boolean = true,
    var touchCalibration: Boolean = true,
    var autoDiacritics: Boolean = true
) {
    fun copy(): T9Config = T9Config(
        enabled,
        autoCorrect,
        learn,
        useSystemSpell,
        nextWordPredict,
        undoAutoCorrectOnBackspace,
        contextRealWord,
        touchCalibration,
        autoDiacritics
    )
}

class TouchCalKey(
    var meanDx: Float = 0f,
    var meanDy: Float = 0f,
    var varX: Float = 0.0020f,
    var varY: Float = 0.0020f,
    var count: Int = 0
)

class CustomDictInfo(
    var id: String,
    var name: String,
    var fileName: String,
    var wordCount: Int,
    var enabled: Boolean = true,
    var packCode: String? = null
)

class GlobalControlsConfig(
    var leftEdgeKeys: MutableList<Key> = mutableListOf(Key("{SHIFT}", "", mutableListOf(), 1.0f)),
    var rightEdgeKeys: MutableList<Key> = mutableListOf(Key("{BS}", "", mutableListOf(), 1.0f)),
    var bottomRow: MutableList<Key> = Defaults.bottomLetters(4f)
) {
    fun copy(): GlobalControlsConfig = GlobalControlsConfig(
        leftEdgeKeys = leftEdgeKeys.map { it.copy() }.toMutableList(),
        rightEdgeKeys = rightEdgeKeys.map { it.copy() }.toMutableList(),
        bottomRow = bottomRow.map { it.copy() }.toMutableList()
    )
}

class Keyboard(
    var id: String,
    var name: String,
    var font: String?,
    var letterPages: MutableList<Page>,
    var symbols: MutableList<Page>,
    var theme: Theme,
    var inSwitcher: Boolean = true,
    var customTheme: Boolean = false,
    var customControls: Boolean = false,
    var syncedLeftEdge: Int = -1,
    var syncedRightEdge: Int = -1,
    var autoCapStartOverride: Int = -1,    // -1 = как в общих, 0 = выкл, 1 = вкл
    var autoCapSentenceOverride: Int = -1, // -1 = как в общих, 0 = выкл, 1 = вкл
    var autoReturnSymOverride: Int = -1,   // -1 = как в общих, 0 = выкл, 1 = вкл
    var t9EnabledOverride: Int = -1,       // -1 = как в общих, 0 = выкл, 1 = вкл
    var t9AutoCorrectOverride: Int = -1,   // -1 = как в общих, 0 = выкл, 1 = вкл
    var t9DictMode: Int = 0,               // 0 = авто (все активные), 1 = только свои + самообучение, 2 = выбранные
    var t9DictIds: MutableList<String> = mutableListOf(),
    var holdHintModeOverride: Int = -1,    // -1 = как в общих, 0 = выкл, 1 = точка, 2 = 1-й символ
    var t9UndoAutoCorrectOverride: Int = -1, // -1 = как в общих, 0 = выкл, 1 = вкл
    var longPressDelayOverride: Int = -1   // -1 = как в общих, иначе 150..800 мс
) {
    var letters: Page
        get() {
            if (letterPages.isEmpty()) letterPages.add(Defaults.lettersBlank())
            return letterPages[0]
        }
        set(value) {
            if (letterPages.isEmpty()) letterPages.add(value) else letterPages[0] = value
        }

    fun effectiveTheme(global: Theme): Theme = if (customTheme) theme else global

    fun isIthkuilSpecial(): Boolean = id == ITHKUIL_SPECIAL_ID

    fun abcLabel(): String {
        var hasIpa = false
        for (p in letterPages) for (row in p.rows) for (k in row) {
            val c = k.lower
            if (c.isEmpty() || Keyboard.isSpecial(c)) continue
            val cp = c.codePointAt(0)
            when (cp) {
                in 0x0400..0x04FF -> return "АБВ"
                in 0x0370..0x03FF -> return "ΑΒΓ"
                in 0x0600..0x06FF -> return "أبج"
                in 0x0590..0x05FF -> return "אבג"
                in 0x0530..0x058F -> return "ԱԲԳ"
                in 0x10A0..0x10FF -> return "აბგ"
                in 0x0900..0x097F -> return "कखग"
                in 0x3130..0x318F, in 0xAC00..0xD7AF -> return "한글"
                in 0x3040..0x309F -> return "あいう"
                in 0x30A0..0x30FF -> return "アイウ"
                in 0x0250..0x02AF -> hasIpa = true
            }
        }
        return if (hasIpa) "IPA" else "ABC"
    }

    companion object {
        const val ITHKUIL_SPECIAL_ID = "km_special_ithkuil"

        val SPECIALS = listOf(
            "{BS}", "{ENTER}", "{SPACE}", "{SHIFT}", "{SYM}", "{ABC}",
            "{NEXT}", "{PREV}", "{KB}", "{SWITCH}", "{EMOJI}", "{CLIP}"
        )

        fun isSpecial(t: String) = t in SPECIALS

        fun caption(t: String): String = when (t) {
            "{BS}" -> "⌫"
            "{ENTER}" -> "⏎"
            "{SPACE}" -> "␣"
            "{SHIFT}" -> "⇧"
            "{SYM}" -> "?123"
            "{ABC}" -> "ABC"
            "{NEXT}" -> "▶"
            "{PREV}" -> "◀"
            "{KB}" -> "⌨"
            "{SWITCH}" -> "🌐"
            "{EMOJI}" -> "☺"
            "{CLIP}" -> "📋"
            else -> t
        }

        fun fullName(t: String): String = when (t) {
            "{BS}" -> tr("⌫ Стереть")
            "{ENTER}" -> tr("⏎ Ввод")
            "{SPACE}" -> tr("␣ Пробел")
            "{SHIFT}" -> "⇧ Shift"
            "{SYM}" -> tr("?123 Символы")
            "{ABC}" -> tr("ABC Буквы")
            "{NEXT}" -> tr("▶ След. стр.")
            "{PREV}" -> tr("◀ Пред. стр.")
            "{KB}" -> tr("⌨ Смена клавиатуры")
            "{SWITCH}" -> tr("🌐 Смена клавиатуры")
            "{EMOJI}" -> tr("☺ Эмодзи")
            "{CLIP}" -> tr("📋 Буфер")
            else -> t
        }

        fun blank(
            name: String,
            defaultTheme: Theme = Theme(),
            controls: GlobalControlsConfig? = null,
            numberRowMode: Int = 1
        ): Keyboard {
            val letters = Defaults.lettersBlank(controls, numberRowMode)
            return Keyboard(
                java.util.UUID.randomUUID().toString(),
                name,
                null,
                mutableListOf(letters),
                Defaults.symbolPages(),
                defaultTheme.copy(),
                true,
                false,
                false,
                controls?.leftEdgeKeys?.size ?: 1,
                controls?.rightEdgeKeys?.size ?: 1
            )
        }

        fun ithkuilSpecial(defaultTheme: Theme = Theme()): Keyboard = Keyboard(
            id = ITHKUIL_SPECIAL_ID,
            name = "Iţkuil",
            font = null,
            letterPages = Defaults.ithkuilLetterPages(),
            symbols = Defaults.ithkuilSymbolPages(),
            theme = defaultTheme.copy(),
            inSwitcher = true,
            customTheme = false,
            customControls = true,
            syncedLeftEdge = 1,
            syncedRightEdge = 1
        )

        fun qwerty(
            name: String = "QWERTY",
            defaultTheme: Theme = Theme(),
            controls: GlobalControlsConfig? = null,
            numberRowMode: Int = 1
        ): Keyboard {
            val letters = Defaults.qwertyPage(controls, numberRowMode)
            return Keyboard(
                java.util.UUID.randomUUID().toString(),
                name,
                null,
                mutableListOf(letters),
                Defaults.symbolPages(),
                defaultTheme.copy(),
                true,
                false,
                false,
                controls?.leftEdgeKeys?.size ?: 1,
                controls?.rightEdgeKeys?.size ?: 1
            )
        }
    }
}

class NoteStyle(
    var bg: Int = 0xFFFFF8E7.toInt(),
    var fg: Int = 0xFF1B1B1B.toInt(),
    var size: Float = 22f,
    var font: String? = null,
    var defaultLayoutMode: Int = 2, // 0 = сплошной лист, 1 = по страницам, 2 = спрашивать
    var lineSpacing: Float = 1.15f
) {
    fun copy(): NoteStyle = NoteStyle(bg, fg, size, font, defaultLayoutMode, lineSpacing)

    companion object {
        fun presets(): List<Pair<String, Pair<Int, Int>>> = listOf(
            tr("Кремовый") to (0xFFFFF8E7.toInt() to 0xFF1B1B1B.toInt()),
            tr("Белый") to (0xFFFFFFFF.toInt() to 0xFF1B1B1B.toInt()),
            tr("Чёрный") to (0xFF000000.toInt() to 0xFFFFFFFF.toInt()),
            tr("Тёмный") to (0xFF181A20.toInt() to 0xFFF2F4F8.toInt()),
            tr("Ночь") to (0xFF0B1730.toInt() to 0xFFEBF2FF.toInt()),
            tr("Сепия") to (0xFFF0E4CE.toInt() to 0xFF33261A.toInt())
        )
    }
}

class NoteFolder(
    var id: String,
    var name: String,
    var color: Int = 0xFF5B7CFA.toInt(),
    var time: Long = System.currentTimeMillis(),
    var parentId: String? = null
) {
    companion object {
        fun palette(): List<Pair<String, Int>> = listOf(
            tr("Синий") to 0xFF5B7CFA.toInt(),
            tr("Бирюза") to 0xFF2DD4BF.toInt(),
            tr("Фиолет") to 0xFFA78BFA.toInt(),
            tr("Розовый") to 0xFFFB7185.toInt(),
            tr("Янтарь") to 0xFFF59E0B.toInt(),
            tr("Зелёный") to 0xFF22C55E.toInt()
        )
    }
}

class Note(
    var id: String,
    var title: String,
    var text: String,
    var font: String?,
    var time: Long,
    var bg: Int = 0xFFFFF8E7.toInt(),
    var fg: Int = 0xFF1B1B1B.toInt(),
    var size: Float = 22f,
    var spans: String = "[]",
    var customStyle: Boolean = false,
    var folderId: String? = null,
    var pagedMode: Boolean = false,
    var docJson: String = "",
    var lineSpacing: Float = 1.15f
) {
    fun effectiveStyle(global: NoteStyle): NoteStyle =
        if (customStyle) NoteStyle(bg, fg, size, font, global.defaultLayoutMode, lineSpacing) else global
}

object Defaults {
    fun k(l: String, w: Float = 1f, hold: List<String>? = null, u: String = ""): Key =
        Key(l, u, (hold ?: emptyList()).toMutableList(), w)

    fun blankRow(n: Int, digits: Boolean = false): MutableList<Key> =
        MutableList(n) { i -> k("", 1f, if (digits) listOf(((i + 1) % 10).toString()) else null) }

    fun keys(s: String): List<Key> = s.map { k(it.toString()) }

    fun bottomLetters(spaceW: Float): MutableList<Key> = mutableListOf(
        k("{SYM}", 1.5f), k(",", 1f, listOf("{EMOJI}")), k("{SWITCH}"), k("{SPACE}", spaceW), k("."), k("{ENTER}", 1.5f)
    )

    fun navRow(): MutableList<Key> = mutableListOf(
        k("{ABC}", 1.5f), k("{PREV}"), k("{NEXT}"), k("{SPACE}", 4f), k("{BS}"), k("{ENTER}", 1.5f)
    )

    fun digitRow(): MutableList<Key> = keys("1234567890").toMutableList()

    fun lettersBlank(controls: GlobalControlsConfig? = null, numberRowMode: Int = 1): Page {
        val left = controls?.leftEdgeKeys?.map { it.copy() } ?: listOf(k("{SHIFT}", 1.0f))
        val right = controls?.rightEdgeKeys?.map { it.copy() } ?: listOf(k("{BS}", 1.0f))
        val bot = controls?.bottomRow?.map { it.copy() }?.toMutableList() ?: bottomLetters(4f)
        val midCount = (10 - left.size - right.size).coerceAtLeast(4)
        val r3 = mutableListOf<Key>()
        r3.addAll(left)
        r3.addAll(blankRow(midCount))
        r3.addAll(right)
        val rows = mutableListOf<MutableList<Key>>()
        if (numberRowMode == 2) rows.add(digitRow())
        rows.add(blankRow(10, numberRowMode == 1))
        rows.add(blankRow(10))
        rows.add(r3)
        rows.add(bot)
        return Page(rows)
    }

    fun blankLettersPageNoShift(controls: GlobalControlsConfig? = null, numberRowMode: Int = 1): Page {
        val bot = controls?.bottomRow?.map { it.copy() }?.toMutableList() ?: bottomLetters(4f)
        val rows = mutableListOf<MutableList<Key>>()
        if (numberRowMode == 2) rows.add(digitRow())
        rows.add(blankRow(10, numberRowMode == 1))
        rows.add(blankRow(10))
        rows.add(blankRow(10))
        rows.add(bot)
        return Page(rows)
    }

    fun qwertyPage(controls: GlobalControlsConfig? = null, numberRowMode: Int = 1): Page {
        val diacritics: Map<Char, List<String>> = mapOf(
            'w' to listOf("ŵ"),
            'e' to listOf("é", "è", "ê", "ë", "ē", "ė", "ę", "ě"),
            'r' to listOf("ř", "ŕ"),
            't' to listOf("ť", "ţ", "þ"),
            'y' to listOf("ý", "ÿ"),
            'u' to listOf("ü", "ú", "ù", "û", "ū", "ů", "ŭ", "ű", "ų"),
            'i' to listOf("í", "ì", "î", "ï", "ī", "į", "ı"),
            'o' to listOf("ö", "ó", "ò", "ô", "õ", "ø", "œ", "ō", "ő"),
            'a' to listOf("ä", "á", "à", "â", "ã", "å", "æ", "ā", "ă", "ą"),
            's' to listOf("ß", "ś", "š", "ş", "ŝ"),
            'd' to listOf("ď", "đ", "ð"),
            'g' to listOf("ğ", "ĝ", "ġ"),
            'h' to listOf("ĥ", "ħ"),
            'j' to listOf("ĵ"),
            'k' to listOf("ķ"),
            'l' to listOf("ł", "ľ", "ĺ", "ļ"),
            'z' to listOf("ž", "ź", "ż"),
            'c' to listOf("ç", "ć", "č", "ĉ"),
            'n' to listOf("ñ", "ń", "ň", "ņ")
        )

        fun buildRow(chars: String, withDigits: Boolean): MutableList<Key> =
            chars.mapIndexed { idx, ch ->
                val holds = mutableListOf<String>()
                if (withDigits && idx < 10) holds.add(((idx + 1) % 10).toString())
                diacritics[ch]?.let { holds.addAll(it) }
                k(ch.toString(), 1f, holds)
            }.toMutableList()

        val left = controls?.leftEdgeKeys?.map { it.copy() } ?: listOf(k("{SHIFT}", 1.0f))
        val right = controls?.rightEdgeKeys?.map { it.copy() } ?: listOf(k("{BS}", 1.0f))
        val bot = controls?.bottomRow?.map { it.copy() }?.toMutableList() ?: mutableListOf(
            k("{SYM}", 1.5f),
            k(",", 1f, listOf("{EMOJI}")),
            k("{SWITCH}"),
            k("{SPACE}", 4f),
            k(".", 1f, listOf("!", "?", "…", ":", ";", "-", "\"", "'", "(", ")")),
            k("{ENTER}", 1.5f)
        )

        val rows = mutableListOf<MutableList<Key>>()
        if (numberRowMode == 2) rows.add(digitRow())
        rows.add(buildRow("qwertyuiop", numberRowMode == 1))
        rows.add(buildRow("asdfghjkl", false))
        val r3 = mutableListOf<Key>()
        r3.addAll(left)
        r3.addAll(buildRow("zxcvbnm", false))
        r3.addAll(right)
        rows.add(r3)
        rows.add(bot)
        return Page(rows)
    }

    fun samplePreviewPage(controls: GlobalControlsConfig? = null, numberRowMode: Int = 1): Page {
        val rows = mutableListOf<MutableList<Key>>()
        if (numberRowMode == 2) rows.add(digitRow())
        val r1 = "йцукенгшщзх".mapIndexed { i, ch ->
            k(ch.toString(), 1f, if (numberRowMode == 1 && i < 10) listOf(((i + 1) % 10).toString()) else null)
        }.toMutableList()
        val r2 = keys("фывапролджэ").toMutableList()
        val left = controls?.leftEdgeKeys?.map { it.copy() } ?: listOf(k("{SHIFT}", 1.0f))
        val right = controls?.rightEdgeKeys?.map { it.copy() } ?: listOf(k("{BS}", 1.0f))
        val r3 = (left + keys("ячсмитьбю") + right).toMutableList()
        val r4 = controls?.bottomRow?.map { it.copy() }?.toMutableList() ?: bottomLetters(5f)
        rows.add(r1)
        rows.add(r2)
        rows.add(r3)
        rows.add(r4)
        return Page(rows)
    }

    fun blankSymbolsPage(): Page =
        Page(mutableListOf(blankRow(10), blankRow(10), blankRow(10), navRow()))

    fun ithkuilLetterPages(): MutableList<Page> {
        val r1 = mutableListOf(
            Key("w"),
            Key("e", "", mutableListOf("ë", "é", "ê")),
            Key("r", "", mutableListOf("ř")),
            Key("t", "", mutableListOf("ţ")),
            Key("y"),
            Key("u", "", mutableListOf("ü", "ú", "û")),
            Key("i", "", mutableListOf("í")),
            Key("o", "", mutableListOf("ö", "ó", "ô")),
            Key("p")
        )
        val r2 = mutableListOf(
            Key("a", "", mutableListOf("ä", "á", "â")),
            Key("s", "", mutableListOf("š")),
            Key("d", "", mutableListOf("ḑ")),
            Key("f"),
            Key("g"),
            Key("h", "", mutableListOf("hw", "hl", "hr", "hm", "hn", "hň")),
            Key("j"),
            Key("k"),
            Key("l", "", mutableListOf("ļ"))
        )
        val r3 = mutableListOf(
            k("{SHIFT}"),
            Key("z", "", mutableListOf("ž")),
            Key("x"),
            Key("c", "", mutableListOf("č")),
            Key("v"),
            Key("b"),
            Key("n", "", mutableListOf("ň")),
            Key("m"),
            k("{BS}")
        )
        val r4 = mutableListOf(
            k("{SYM}", 1.5f),
            k("{SWITCH}"),
            k("{SPACE}", 4f),
            k("'"),
            k("{ENTER}", 1.5f)
        )
        return mutableListOf(Page(mutableListOf(r1, r2, r3, r4)))
    }

    fun ithkuilSymbolPages(): MutableList<Page> {
        val r1 = keys("1234567890").toMutableList()
        val r2 = keys("@#\u20BD_&-+()/").toMutableList()
        val r3 = mutableListOf(
            k("{NEXT}", 1.0f),
            k("\u00B7"),
            k("\u00B701"),
            k("\u00B702"),
            k("\u00B703"),
            k("\u00B704"),
            k("\u00B705"),
            k("\u00B710"),
            k("\u00B720"),
            k("{BS}", 1.0f)
        )
        val r4 = mutableListOf(k("{ABC}", 1.5f), k(","), k("{SWITCH}"), k("{SPACE}", 4f), k("."), k("{ENTER}", 1.5f))
        val p1 = Page(mutableListOf(r1, r2, r3, r4))

        val s1 = keys("~`|\u2022\u221A\u03C0\u00F7\u00D7\u00B6\u2206").toMutableList()
        val s2 = keys("\u00A3\u00A2\u20AC\$^\u00B0={}\\").toMutableList()
        val s3 = (listOf(k("{PREV}", 1.0f)) + keys("%\u00A9\u00AE\u2122\u2713[]") + listOf(k("{BS}", 1.0f))).toMutableList()
        val s4 = mutableListOf(k("{ABC}", 1.5f), k(","), k("{NEXT}"), k("{SPACE}", 4f), k("."), k("{ENTER}", 1.5f))
        val p2 = Page(mutableListOf(s1, s2, s3, s4))
        return mutableListOf(p1, p2)
    }

    fun symbolPages(): MutableList<Page> {
        val r1 = keys("1234567890").toMutableList()
        val r2 = keys("@#\u20BD_&-+()/").toMutableList()
        val r3 = (listOf(k("{NEXT}", 1.0f)) + keys("*\"':;!?") + listOf(k("{BS}", 1.0f))).toMutableList()
        val r4 = mutableListOf(k("{ABC}", 1.5f), k(","), k("{SWITCH}"), k("{SPACE}", 4f), k("."), k("{ENTER}", 1.5f))
        val p1 = Page(mutableListOf(r1, r2, r3, r4))

        val s1 = keys("~`|\u2022\u221A\u03C0\u00F7\u00D7\u00B6\u2206").toMutableList()
        val s2 = keys("\u00A3\u00A2\u20AC\$^\u00B0={}\\").toMutableList()
        val s3 = (listOf(k("{PREV}", 1.0f)) + keys("%\u00A9\u00AE\u2122\u2713[]") + listOf(k("{BS}", 1.0f))).toMutableList()
        val s4 = mutableListOf(k("{ABC}", 1.5f), k(","), k("{NEXT}"), k("{SPACE}", 4f), k("."), k("{ENTER}", 1.5f))
        val p2 = Page(mutableListOf(s1, s2, s3, s4))
        return mutableListOf(p1, p2)
    }

    fun symbolChars(): Set<Int> {
        val out = HashSet<Int>()
        for (p in symbolPages()) for (row in p.rows) for (key in row) {
            if (key.lower.isNotEmpty() && !Keyboard.isSpecial(key.lower)) out.add(key.lower.codePointAt(0))
        }
        out.add(','.code)
        out.add('.'.code)
        return out
    }
}

object FontLayout {
    fun scripts(set: Set<Int>): List<String> {
        val out = mutableListOf<String>()
        if ((0x430..0x44F).count { it in set } >= 20) out.add("ru")
        if (('a'.code..'z'.code).count { it in set } >= 20) out.add("en")
        return out
    }

    fun scriptName(s: String) = if (s == "ru") tr("Русская (ЙЦУКЕН)") else tr("Английская (QWERTY)")

    fun glyphPages(rest: List<Int>): MutableList<Page> {
        val out = mutableListOf<Page>()
        var i = 0
        while (i < rest.size) {
            val rows = mutableListOf<MutableList<Key>>()
            for (r in 0 until 4) {
                val row = mutableListOf<Key>()
                for (c in 0 until 10) {
                    if (i < rest.size) {
                        row.add(Defaults.k(String(Character.toChars(rest[i]))))
                        i++
                    } else row.add(Defaults.k(""))
                }
                rows.add(row)
            }
            rows.add(Defaults.navRow())
            out.add(Page(rows))
        }
        return out
    }

    fun build(
        name: String,
        font: String,
        chars: List<Int>,
        script: String?,
        defaultTheme: Theme = Theme(),
        controls: GlobalControlsConfig? = null,
        numberRowMode: Int = 1
    ): Keyboard {
        val set = chars.toHashSet()
        val used = HashSet<Int>()

        fun lk(c: Int, holds: List<String>): Key {
            val uc = Character.toUpperCase(c)
            used.add(c)
            used.add(uc)
            val l = if (c in set) c else if (uc in set) uc else -1
            val u = if (uc in set) uc else l
            if (l < 0) return Defaults.k("", 1f, holds)
            return Key(String(Character.toChars(l)), String(Character.toChars(u)), holds.toMutableList(), 1f)
        }

        fun ex(c: Int): List<String> {
            val uc = Character.toUpperCase(c)
            if (c in set || uc in set) {
                used.add(c)
                used.add(uc)
                return listOf(String(Character.toChars(if (c in set) c else uc)))
            }
            return emptyList()
        }

        fun row(s: String, digits: Boolean, extra: Map<Int, Int>): MutableList<Key> =
            s.mapIndexed { i, ch ->
                val h = mutableListOf<String>()
                if (digits && i < 10) h.add(((i + 1) % 10).toString())
                val e = extra[ch.code]
                if (e != null) h.addAll(ex(e))
                lk(ch.code, h)
            }.toMutableList()

        val rows = mutableListOf<MutableList<Key>>()
        val leftEdge = controls?.leftEdgeKeys?.map { it.copy() } ?: listOf(Defaults.k("{SHIFT}", 1.0f))
        val rightEdge = controls?.rightEdgeKeys?.map { it.copy() } ?: listOf(Defaults.k("{BS}", 1.0f))
        if (script == "ru") {
            if (numberRowMode == 2) rows.add(Defaults.digitRow())
            rows.add(row("\u0439\u0446\u0443\u043a\u0435\u043d\u0433\u0448\u0449\u0437\u0445", numberRowMode == 1, mapOf(0x435 to 0x451)))
            rows.add(row("\u0444\u044b\u0432\u0430\u043f\u0440\u043e\u043b\u0434\u0436\u044d", false, emptyMap()))
            val r3 = mutableListOf<Key>()
            r3.addAll(leftEdge)
            r3.addAll(row("\u044f\u0447\u0441\u043c\u0438\u0442\u044c\u0431\u044e", false, mapOf(0x44C to 0x44A)))
            r3.addAll(rightEdge)
            rows.add(r3)
            rows.add(controls?.bottomRow?.map { it.copy() }?.toMutableList() ?: Defaults.bottomLetters(5f))
        } else if (script == "en") {
            if (numberRowMode == 2) rows.add(Defaults.digitRow())
            rows.add(row("qwertyuiop", numberRowMode == 1, emptyMap()))
            rows.add(row("asdfghjkl", false, emptyMap()))
            val r3 = mutableListOf<Key>()
            r3.addAll(leftEdge)
            r3.addAll(row("zxcvbnm", false, emptyMap()))
            r3.addAll(rightEdge)
            rows.add(r3)
            rows.add(controls?.bottomRow?.map { it.copy() }?.toMutableList() ?: Defaults.bottomLetters(4f))
        }
        val letters = if (rows.isEmpty()) Defaults.lettersBlank(controls, numberRowMode) else Page(rows)

        val sym = Defaults.symbolChars()
        val rest = chars.filter { it !in used && it !in sym }
        val symbols = Defaults.symbolPages()
        symbols.addAll(glyphPages(rest))
        return Keyboard(
            java.util.UUID.randomUUID().toString(),
            name,
            font,
            mutableListOf(letters),
            symbols,
            defaultTheme.copy(),
            true,
            false,
            false,
            leftEdge.size,
            rightEdge.size
        )
    }
}
