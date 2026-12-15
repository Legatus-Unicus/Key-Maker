package app.keymaker

import android.graphics.Color

class Key(
    var lower: String,
    var upper: String = "",
    var hold: MutableList<String> = mutableListOf(),
    var weight: Float = 1f
) {
    fun effUpper(): String = when {
        upper.isNotEmpty() -> upper
        Keyboard.isSpecial(lower) -> lower
        else -> lower.uppercase()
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
    var radius: Int = 10,
    var textScale: Int = 100,
    var keyAlpha: Int = 100,
    var bgImage: String? = null,
    var toolbar: Boolean = true
) {
    fun applyColors(o: Theme) {
        bg = o.bg; key = o.key; fn = o.fn; accent = o.accent; text = o.text; keyAlpha = o.keyAlpha
    }

    companion object {
        fun presets(): List<Pair<String, Theme>> = listOf(
            "Ночь" to Theme(),
            "Светлая" to Theme(0xFFD9DEE8.toInt(), 0xFFFFFFFF.toInt(), 0xFFC3CAD9.toInt(), 0xFF5B7DB1.toInt(), 0xFF1B2745.toInt()),
            "Бирюза" to Theme(0xFF0B5E55.toInt(), 0xFF2E9382.toInt(), 0xFF227A70.toInt(), 0xFF4DB6AC.toInt(), 0xFFFFFFFF.toInt(), keyAlpha = 85),
            "Фиолет" to Theme(0xFF2B1B4A.toInt(), 0xFF4A3880.toInt(), 0xFF3A2C66.toInt(), 0xFFB8A4E3.toInt(), 0xFFF3EEFF.toInt()),
            "Тёмная" to Theme(0xFF000000.toInt(), 0xFF2A2A2E.toInt(), 0xFF1C1C1F.toInt(), 0xFF3D8BFF.toInt(), 0xFFFFFFFF.toInt()),
            "Океан" to Theme(0xFF0A2540.toInt(), 0xFF18426B.toInt(), 0xFF103152.toInt(), 0xFF00B4D8.toInt(), 0xFFEBF6FF.toInt()),
            "Изумруд" to Theme(0xFF0B2E20.toInt(), 0xFF19543B.toInt(), 0xFF113F2B.toInt(), 0xFF2ECC71.toInt(), 0xFFEAFBF2.toInt()),
            "Рубин" to Theme(0xFF2E0B14.toInt(), 0xFF581828.toInt(), 0xFF42111D.toInt(), 0xFFE63946.toInt(), 0xFFFFEFF2.toInt()),
            "Закат" to Theme(0xFF2D142C.toInt(), 0xFF510A32.toInt(), 0xFF3E0826.toInt(), 0xFFEE4540.toInt(), 0xFFFFF1E6.toInt()),
            "Янтарь" to Theme(0xFF1F160E.toInt(), 0xFF3B2B1C.toInt(), 0xFF2D2014.toInt(), 0xFFF59E0B.toInt(), 0xFFFFF8EB.toInt()),
            "Золото" to Theme(0xFF12100E.toInt(), 0xFF26221E.toInt(), 0xFF1C1915.toInt(), 0xFFD4AF37.toInt(), 0xFFF8E7B5.toInt()),
            "Сакура" to Theme(0xFFF8DDE6.toInt(), 0xFFFFF7FA.toInt(), 0xFFF1C4D4.toInt(), 0xFFE05688.toInt(), 0xFF4A192C.toInt()),
            "Мята" to Theme(0xFFD6F0E8.toInt(), 0xFFF4FCFA.toInt(), 0xFFBBE3D7.toInt(), 0xFF16A085.toInt(), 0xFF123C34.toInt()),
            "Лаванда" to Theme(0xFFE5DDF7.toInt(), 0xFFF9F6FF.toInt(), 0xFFD2C4F0.toInt(), 0xFF7C5CD6.toInt(), 0xFF2B1E52.toInt()),
            "Персик" to Theme(0xFFFBE1D1.toInt(), 0xFFFFF8F3.toInt(), 0xFFF4CBB4.toInt(), 0xFFFF7657.toInt(), 0xFF472115.toInt()),
            "Кофе" to Theme(0xFF3C2A21.toInt(), 0xFF5C4033.toInt(), 0xFF4B3328.toInt(), 0xFFD5A06A.toInt(), 0xFFF5EBE0.toInt()),
            "Киберпанк" to Theme(0xFF0D0221.toInt(), 0xFF1E0B3B.toInt(), 0xFF15062B.toInt(), 0xFFFF007F.toInt(), 0xFF00F5D4.toInt()),
            "Матрица" to Theme(0xFF040D06.toInt(), 0xFF0E2412.toInt(), 0xFF09190C.toInt(), 0xFF00C853.toInt(), 0xFF5CFF7A.toInt()),
            "Сталь" to Theme(0xFF1E242B.toInt(), 0xFF333D48.toInt(), 0xFF28303A.toInt(), 0xFF60A5FA.toInt(), 0xFFE5ECF4.toInt()),
            "Пергамент" to Theme(0xFFEADBC8.toInt(), 0xFFFDF6E9.toInt(), 0xFFDEC9AF.toInt(), 0xFFB86B35.toInt(), 0xFF2F241B.toInt())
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

class Keyboard(
    var id: String,
    var name: String,
    var font: String?,
    var letters: Page,
    var symbols: MutableList<Page>,
    var theme: Theme,
    var inSwitcher: Boolean = true
) {
    fun abcLabel(): String {
        for (row in letters.rows) for (k in row) {
            val c = k.lower
            if (c.isNotEmpty() && !Keyboard.isSpecial(c) && c.codePointAt(0) in 0x400..0x4FF) return "АБВ"
        }
        return "ABC"
    }

    companion object {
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
            "{BS}" -> "⌫ Стереть"
            "{ENTER}" -> "⏎ Ввод"
            "{SPACE}" -> "␣ Пробел"
            "{SHIFT}" -> "⇧ Shift"
            "{SYM}" -> "?123 Символы"
            "{ABC}" -> "ABC Буквы"
            "{NEXT}" -> "▶ След. стр."
            "{PREV}" -> "◀ Пред. стр."
            "{KB}" -> "⌨ Смена клавиатуры"
            "{SWITCH}" -> "🌐 Смена клавиатуры"
            "{EMOJI}" -> "☺ Эмодзи"
            "{CLIP}" -> "📋 Буфер"
            else -> t
        }

        fun blank(name: String): Keyboard =
            Keyboard(java.util.UUID.randomUUID().toString(), name, null, Defaults.lettersBlank(), Defaults.symbolPages(), Theme())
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
    var spans: String = "[]"
)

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

    fun lettersBlank(): Page {
        val r3 = mutableListOf(k("{SHIFT}", 1.5f))
        r3.addAll(blankRow(7))
        r3.add(k("{BS}", 1.5f))
        return Page(mutableListOf(blankRow(10, true), blankRow(10), r3, bottomLetters(4f)))
    }

    fun blankSymbolsPage(): Page =
        Page(mutableListOf(blankRow(10), blankRow(10), blankRow(10), navRow()))

    fun symbolPages(): MutableList<Page> {
        val r1 = keys("1234567890").toMutableList()
        val r2 = keys("@#\u20BD_&-+()/").toMutableList()
        val r3 = (listOf(k("{NEXT}", 1.5f)) + keys("*\"':;!?") + listOf(k("{BS}", 1.5f))).toMutableList()
        val r4 = mutableListOf(k("{ABC}", 1.5f), k(","), k("{SWITCH}"), k("{SPACE}", 4f), k("."), k("{ENTER}", 1.5f))
        val p1 = Page(mutableListOf(r1, r2, r3, r4))

        val s1 = keys("~`|\u2022\u221A\u03C0\u00F7\u00D7\u00B6\u2206").toMutableList()
        val s2 = keys("\u00A3\u00A2\u20AC\$^\u00B0={}\\").toMutableList()
        val s3 = (listOf(k("{PREV}", 1.5f)) + keys("%\u00A9\u00AE\u2122\u2713[]") + listOf(k("{BS}", 1.5f))).toMutableList()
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

    fun scriptName(s: String) = if (s == "ru") "Русская (ЙЦУКЕН)" else "Английская (QWERTY)"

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

    fun build(name: String, font: String, chars: List<Int>, script: String?): Keyboard {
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
        if (script == "ru") {
            rows.add(row("\u0439\u0446\u0443\u043a\u0435\u043d\u0433\u0448\u0449\u0437\u0445", true, mapOf(0x435 to 0x451)))
            rows.add(row("\u0444\u044b\u0432\u0430\u043f\u0440\u043e\u043b\u0434\u0436\u044d", false, emptyMap()))
            val r3 = mutableListOf(Defaults.k("{SHIFT}"))
            r3.addAll(row("\u044f\u0447\u0441\u043c\u0438\u0442\u044c\u0431\u044e", false, mapOf(0x44C to 0x44A)))
            r3.add(Defaults.k("{BS}"))
            rows.add(r3)
            rows.add(Defaults.bottomLetters(5f))
        } else if (script == "en") {
            rows.add(row("qwertyuiop", true, emptyMap()))
            val r2 = mutableListOf(Defaults.k("", 0.5f))
            r2.addAll(row("asdfghjkl", false, emptyMap()))
            r2.add(Defaults.k("", 0.5f))
            rows.add(r2)
            val r3 = mutableListOf(Defaults.k("{SHIFT}", 1.5f))
            r3.addAll(row("zxcvbnm", false, emptyMap()))
            r3.add(Defaults.k("{BS}", 1.5f))
            rows.add(r3)
            rows.add(Defaults.bottomLetters(4f))
        }
        val letters = if (rows.isEmpty()) Defaults.lettersBlank() else Page(rows)

        val sym = Defaults.symbolChars()
        val rest = chars.filter { it !in used && it !in sym }
        val symbols = Defaults.symbolPages()
        symbols.addAll(glyphPages(rest))
        return Keyboard(java.util.UUID.randomUUID().toString(), name, font, letters, symbols, Theme())
    }
}
