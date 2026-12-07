package app.keymaker

import java.util.UUID

class ScriptPreset(
    val id: String,
    val title: String,
    val defaultKbName: String,
    val badge: String,
    val accentColor: Int,
    val description: String,
    val unicameral: Boolean,
    val buildPages: (GlobalControlsConfig?, Int) -> MutableList<Page>
)

object ScriptPresets {
    private fun k(l: String, u: String = "", hold: List<String> = emptyList(), w: Float = 1f): Key =
        Key(l, u, hold.toMutableList(), w)

    private fun edgeKeys(controls: GlobalControlsConfig?): Triple<List<Key>, List<Key>, MutableList<Key>> {
        val left = controls?.leftEdgeKeys?.map { it.copy() } ?: listOf(k("{SHIFT}", "", emptyList(), 1.0f))
        val right = controls?.rightEdgeKeys?.map { it.copy() } ?: listOf(k("{BS}", "", emptyList(), 1.0f))
        val bot = controls?.bottomRow?.map { it.copy() }?.toMutableList() ?: Defaults.bottomLetters(4f)
        return Triple(left, right, bot)
    }

    private fun rowFromString(
        chars: String,
        withDigits: Boolean = false,
        holds: Map<Char, List<String>> = emptyMap(),
        uppers: Map<Char, String> = emptyMap()
    ): MutableList<Key> = chars.mapIndexed { idx, ch ->
        val h = mutableListOf<String>()
        if (withDigits && idx < 10) h.add(((idx + 1) % 10).toString())
        holds[ch]?.let { h.addAll(it) }
        k(ch.toString(), uppers[ch] ?: "", h, 1f)
    }.toMutableList()

    private fun rowFromTokens(
        tokens: List<String>,
        withDigits: Boolean = false,
        holds: Map<String, List<String>> = emptyMap(),
        uppers: Map<String, String> = emptyMap()
    ): MutableList<Key> = tokens.mapIndexed { idx, tok ->
        val h = mutableListOf<String>()
        if (withDigits && idx < 10) h.add(((idx + 1) % 10).toString())
        holds[tok]?.let { h.addAll(it) }
        k(tok, uppers[tok] ?: "", h, 1f)
    }.toMutableList()

    private fun wrapWithShiftBs(
        middle: List<Key>,
        left: List<Key>,
        right: List<Key>
    ): MutableList<Key> {
        val out = mutableListOf<Key>()
        out.addAll(left.map { it.copy() })
        out.addAll(middle)
        out.addAll(right.map { it.copy() })
        return out
    }

    fun all(): List<ScriptPreset> = listOf(
        ScriptPreset(
            id = "latin",
            title = tr("Латиница (QWERTY)"),
            defaultKbName = "QWERTY",
            badge = "Aa",
            accentColor = 0xFF5B7CFA.toInt(),
            description = tr("Универсальная латиница с европейской и международной диакритикой (ä, ö, ü, ß, é, ñ, ç, ł, š…)"),
            unicameral = false,
            buildPages = { gc, nm -> mutableListOf(Defaults.qwertyPage(gc, nm)) }
        ),
        ScriptPreset(
            id = "cyrillic",
            title = tr("Кириллица (ЙЦУКЕН)"),
            defaultKbName = "ЙЦУКЕН",
            badge = "АБ",
            accentColor = 0xFF2DD4BF.toInt(),
            description = tr("ЙЦУКЕН с ё, ъ, украинскими, белорусскими, сербскими и тюркскими буквами (ґ, є, і, ї, ў, љ, њ, ә, ө…)"),
            unicameral = false,
            buildPages = { gc, nm -> cyrillicPages(gc, nm) }
        ),
        ScriptPreset(
            id = "greek",
            title = tr("Греческое письмо"),
            defaultKbName = "Ελληνικά",
            badge = "ΑΩ",
            accentColor = 0xFF38BDF8.toInt(),
            description = tr("Греческий алфавит (α–ω, ς) с ударениями, диерезисом и политонической диакритикой"),
            unicameral = false,
            buildPages = { gc, nm -> greekPages(gc, nm) }
        ),
        ScriptPreset(
            id = "arabic",
            title = tr("Арабское письмо"),
            defaultKbName = "العربية",
            badge = "أب",
            accentColor = 0xFF22C55E.toInt(),
            description = tr("28 букв + огласовки (харакаты), хамза, персидские буквы (پ چ ژ گ) и 2-я страница с цифрами ٠–٩"),
            unicameral = true,
            buildPages = { gc, nm -> arabicPages(gc, nm) }
        ),
        ScriptPreset(
            id = "hebrew",
            title = tr("Еврейское письмо (Иврит)"),
            defaultKbName = "עברית",
            badge = "אב",
            accentColor = 0xFF6366F1.toInt(),
            description = tr("Все 22 буквы и 5 конечных форм (ך ם ן ף ץ) + огласовки никуд на зажатии и 2-й странице"),
            unicameral = true,
            buildPages = { gc, nm -> hebrewPages(gc, nm) }
        ),
        ScriptPreset(
            id = "armenian",
            title = tr("Армянское письмо"),
            defaultKbName = "Հայերեն",
            badge = "ԱԲ",
            accentColor = 0xFFF59E0B.toInt(),
            description = tr("Полный 39-буквенный алфавит (ա–ֆ) и знаки армянской пунктуации"),
            unicameral = false,
            buildPages = { gc, nm -> armenianPages(gc, nm) }
        ),
        ScriptPreset(
            id = "georgian",
            title = tr("Грузинское письмо (Мхедрули)"),
            defaultKbName = "ქართული",
            badge = "აბ",
            accentColor = 0xFFFB7185.toInt(),
            description = tr("Полный 33-буквенный алфавит (ქართული QWERTY с ჭ ღ თ შ ჟ ძ ჩ на Shift/зажатии) и архаичные буквы"),
            unicameral = true,
            buildPages = { gc, nm -> georgianPages(gc, nm) }
        ),
        ScriptPreset(
            id = "devanagari",
            title = tr("Деванагари (Хинди / Санскрит)"),
            defaultKbName = "देवनागरी",
            badge = "कख",
            accentColor = 0xFFEA580C.toInt(),
            description = tr("Согласные, гласные, матра-знаки, вирама (्) и цифры ०–९ (2 страницы)"),
            unicameral = true,
            buildPages = { gc, nm -> devanagariPages(gc, nm) }
        ),
        ScriptPreset(
            id = "korean",
            title = tr("Корейское письмо (Хангыль)"),
            defaultKbName = "한글",
            badge = "한글",
            accentColor = 0xFFA78BFA.toInt(),
            description = tr("Стандартная 2-벌식: согласные слева, гласные справа, удвоенные ㅃ ㅉ ㄸ ㄲ ㅆ на Shift/зажатии"),
            unicameral = true,
            buildPages = { gc, nm -> koreanPages(gc, nm) }
        ),
        ScriptPreset(
            id = "japanese_kana",
            title = tr("Японская кана (Хирагана / Катакана)"),
            defaultKbName = "かな",
            badge = "あア",
            accentColor = 0xFFEC4899.toInt(),
            description = tr("2 страницы: полная Хирагана и Катакана с дакутэн/хандакутэн и малыми знаками на Shift и зажатии"),
            unicameral = true,
            buildPages = { gc, nm -> japaneseKanaPages(gc, nm) }
        ),
        ScriptPreset(
            id = "ipa",
            title = tr("МФА (IPA — фонетика)"),
            defaultKbName = "IPA",
            badge = "əʃ",
            accentColor = 0xFF14B8A6.toInt(),
            description = tr("Международный фонетический алфавит: согласные, гласные, тоны и диакритика (2 страницы)"),
            unicameral = true,
            buildPages = { gc, nm -> ipaPages(gc, nm) }
        )
    )

    fun buildKeyboard(
        preset: ScriptPreset,
        name: String,
        defaultTheme: Theme,
        controls: GlobalControlsConfig?,
        numberRowMode: Int
    ): Keyboard {
        val pages = preset.buildPages(controls, numberRowMode)
        val capOverride = if (preset.unicameral) 0 else -1
        return Keyboard(
            id = UUID.randomUUID().toString(),
            name = name,
            font = null,
            letterPages = pages,
            symbols = Defaults.symbolPages(),
            theme = defaultTheme.copy(),
            inSwitcher = true,
            customTheme = false,
            customControls = false,
            syncedLeftEdge = controls?.leftEdgeKeys?.size ?: 1,
            syncedRightEdge = controls?.rightEdgeKeys?.size ?: 1,
            autoCapStartOverride = capOverride,
            autoCapSentenceOverride = capOverride,
            autoReturnSymOverride = -1
        )
    }

    // ---------- 1. Cyrillic (ЙЦУКЕН) ----------
    private fun cyrillicPages(gc: GlobalControlsConfig?, nm: Int): MutableList<Page> {
        val (left, right, bot) = edgeKeys(gc)
        val h1 = mapOf(
            'й' to listOf("ј"),
            'у' to listOf("ў", "ү", "ұ", "ӯ", "у́"),
            'к' to listOf("қ", "ќ", "ҝ", "ҡ"),
            'е' to listOf("ё", "є", "ә", "е́", "ѣ"),
            'н' to listOf("ң", "њ", "ҥ", "ӊ"),
            'г' to listOf("ґ", "ғ", "ѓ", "ҕ"),
            'ш' to listOf("щ"),
            'з' to listOf("ҙ", "ӟ"),
            'х' to listOf("һ", "ҳ")
        )
        val h2 = mapOf(
            'ф' to listOf("ѳ"),
            'ы' to listOf("і", "ї", "ы́"),
            'а' to listOf("ә", "а́", "ӓ"),
            'о' to listOf("ө", "о́", "ӧ"),
            'л' to listOf("љ"),
            'д' to listOf("ђ", "џ"),
            'ж' to listOf("җ", "ӂ", "ӝ"),
            'э' to listOf("є", "э́", "ә")
        )
        val h3 = mapOf(
            'я' to listOf("я́"),
            'ч' to listOf("ћ", "ҷ", "ҹ"),
            'с' to listOf("ҫ"),
            'и' to listOf("і", "ї", "ӣ", "и́", "ѵ"),
            'т' to listOf("ћ", "ҭ"),
            'ь' to listOf("ъ"),
            'ю' to listOf("ю́")
        )
        val rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) rows.add(Defaults.digitRow())
        rows.add(rowFromString("йцукенгшщзх", nm == 1, h1))
        rows.add(rowFromString("фывапролджэ", false, h2))
        rows.add(wrapWithShiftBs(rowFromString("ячсмитьбю", false, h3), left, right))
        rows.add(bot)
        return mutableListOf(Page(rows))
    }

    // ---------- 2. Greek ----------
    private fun greekPages(gc: GlobalControlsConfig?, nm: Int): MutableList<Page> {
        val (left, right, bot) = edgeKeys(gc)
        val h1 = mapOf(
            ';' to listOf("·", ":", ";"),
            'ς' to listOf("σ"),
            'ε' to listOf("έ", "ἐ", "ἑ", "ὲ", "ἔ", "ἕ"),
            'ρ' to listOf("ῥ", "ῤ"),
            'υ' to listOf("ύ", "ϋ", "ΰ", "ὐ", "ὑ", "ὺ", "ῦ"),
            'ι' to listOf("ί", "ϊ", "ΐ", "ἰ", "ἱ", "ὶ", "ῖ"),
            'ο' to listOf("ό", "ὀ", "ὁ", "ὸ", "ὄ", "ὅ")
        )
        val h2 = mapOf(
            'α' to listOf("ά", "ἀ", "ἁ", "ὰ", "ᾶ", "ᾳ", "ἄ", "ἅ"),
            'σ' to listOf("ς"),
            'η' to listOf("ή", "ἠ", "ἡ", "ὴ", "ῆ", "ῃ", "ἤ", "ἥ")
        )
        val h3 = mapOf(
            'ω' to listOf("ώ", "ὠ", "ὡ", "ὼ", "ῶ", "ῳ", "ὤ", "ὥ")
        )
        val u1 = mapOf(';' to ":", 'ς' to "Σ")
        val rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) rows.add(Defaults.digitRow())
        rows.add(rowFromString(";ςερτυθιοπ", nm == 1, h1, u1))
        rows.add(rowFromString("ασδφγηξκλ", false, h2))
        rows.add(wrapWithShiftBs(rowFromString("ζχψωβνμ", false, h3), left, right))
        rows.add(bot)
        return mutableListOf(Page(rows))
    }

    // ---------- 3. Arabic ----------
    private fun arabicPages(gc: GlobalControlsConfig?, nm: Int): MutableList<Page> {
        val (left, right, bot) = edgeKeys(gc)
        val h1 = mapOf(
            'ق' to listOf("ڤ"),
            'ف' to listOf("ڤ", "پ"),
            'غ' to listOf("گ"),
            'ه' to listOf("ة", "ھ"),
            'ج' to listOf("چ", "ژ")
        )
        val h2 = mapOf(
            'ي' to listOf("ى", "ئ", "ی", "ے"),
            'ب' to listOf("پ"),
            'ل' to listOf("لا", "لأ", "لإ", "لآ"),
            'ا' to listOf("أ", "إ", "آ", "ٱ", "ء"),
            'ت' to listOf("ة", "ٹ"),
            'ك' to listOf("گ", "ک"),
            'ط' to listOf("ظ")
        )
        val h3 = mapOf(
            'د' to listOf("ذ", "ڈ"),
            'ز' to listOf("ژ"),
            'و' to listOf("ؤ"),
            'ة' to listOf("ه"),
            'ر' to listOf("ڑ"),
            'ء' to listOf("\u064E", "\u064F", "\u0650", "\u0651", "\u0652", "\u064B", "\u064C", "\u064D", "\u0670", "ـ")
        )
        val u1 = mapOf('ض' to "\u064E", 'ص' to "\u064B", 'ث' to "\u064F", 'ق' to "\u064C", 'ف' to "پ", 'غ' to "گ", 'ع' to "\u0650", 'ه' to "\u064D", 'خ' to "\u0651", 'ح' to "\u0652", 'ج' to "چ")
        val u2 = mapOf('ش' to "«", 'س' to "»", 'ي' to "ئ", 'ب' to "پ", 'ل' to "لا", 'ا' to "أ", 'ت' to "إ", 'ن' to "آ", 'م' to "ـ", 'ك' to "،", 'ط' to "؛")
        val u3 = mapOf('ذ' to "؟", 'د' to "ڈ", 'ز' to "ژ", 'و' to "ؤ", 'ة' to "ھ", 'ى' to "ی", 'ر' to "ڑ", 'ظ' to "ڤ", 'ء' to "\u0670")

        val p1Rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) p1Rows.add(Defaults.digitRow())
        p1Rows.add(rowFromString("ضصثقفغعهخحج", nm == 1, h1, u1))
        p1Rows.add(rowFromString("شسيبلاتنمكط", false, h2, u2))
        p1Rows.add(wrapWithShiftBs(rowFromString("ذدزوةىرظء", false, h3, u3), left, right))
        p1Rows.add(bot)

        // Page 2: Harakat (vowels), Arabic-Indic digits, punctuation & Persian/Urdu letters
        val p2Rows = mutableListOf<MutableList<Key>>(
            rowFromString("١٢٣٤٥٦٧٨٩٠"),
            rowFromTokens(listOf("\u064E", "\u064F", "\u0650", "\u0651", "\u0652", "\u064B", "\u064C", "\u064D", "\u0670", "ـ")),
            rowFromTokens(listOf("أ", "إ", "آ", "ؤ", "ئ", "لا", "پ", "چ", "ژ", "گ")),
            wrapWithShiftBs(rowFromTokens(listOf("ک", "ی", "ڤ", "ے", "،", "؛", "؟", "«", "»")), left, right),
            bot.map { it.copy() }.toMutableList()
        )
        return mutableListOf(Page(p1Rows), Page(p2Rows))
    }

    // ---------- 4. Hebrew ----------
    private fun hebrewPages(gc: GlobalControlsConfig?, nm: Int): MutableList<Page> {
        val (left, right, bot) = edgeKeys(gc)
        val h1 = mapOf(
            'ק' to listOf("\u05BB", "\u05B0"),
            'א' to listOf("\u05B7", "\u05B8", "\u05B2"),
            'ו' to listOf("\u05B9", "וֹ", "וּ", "װ")
        )
        val h2 = mapOf(
            'ש' to listOf("\u05C1", "\u05C2", "שׁ", "שׂ"),
            'ג' to listOf("ג׳"),
            'ע' to listOf("\u05B5", "\u05B6", "\u05B1"),
            'י' to listOf("\u05B4", "ײ", "ױ"),
            'ח' to listOf("\u05B3")
        )
        val h3 = mapOf(
            'ז' to listOf("ז׳"),
            'ב' to listOf("\u05BC", "בּ"),
            'צ' to listOf("צ׳"),
            'ת' to listOf("׳", "״", "־", "₪")
        )
        val p1Rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) p1Rows.add(Defaults.digitRow())
        p1Rows.add(rowFromString("קראטוןםפ", nm == 1, h1))
        p1Rows.add(rowFromString("שדגכעיחלךף", false, h2))
        p1Rows.add(wrapWithShiftBs(rowFromString("זסבהנמצתץ", false, h3), left, right))
        p1Rows.add(bot)

        // Page 2: Niqqud (vowel points), dagesh, shin/sin dots & Hebrew punctuation
        val p2Rows = mutableListOf<MutableList<Key>>(
            rowFromTokens(listOf("\u05B7", "\u05B8", "\u05B6", "\u05B5", "\u05B4", "\u05B9", "\u05BB", "\u05B0", "\u05BC")),
            rowFromTokens(listOf("\u05B2", "\u05B1", "\u05B3", "\u05C1", "\u05C2", "\u05BA", "\u05C7", "\u05BF", "\u05C4")),
            wrapWithShiftBs(rowFromTokens(listOf("׳", "״", "־", "₪", "װ", "ױ", "ײ", "שׁ", "שׂ")), left, right),
            bot.map { it.copy() }.toMutableList()
        )
        return mutableListOf(Page(p1Rows), Page(p2Rows))
    }

    // ---------- 5. Armenian (all 39 letters) ----------
    private fun armenianPages(gc: GlobalControlsConfig?, nm: Int): MutableList<Page> {
        val (left, right, bot) = edgeKeys(gc)
        val h1 = mapOf('է' to listOf("։", "՝"), 'թ' to listOf("՞", "՜"), 'ռ' to listOf("՛", "֏"))
        val h2 = mapOf('ւ' to listOf("ու"), 'ե' to listOf("և"))
        val h4 = mapOf('և' to listOf("«", "»", "։", "՞", "՜"))
        val rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) rows.add(Defaults.digitRow())
        rows.add(rowFromString("էթփձջխծղճռ", nm == 1, h1))
        rows.add(rowFromString("քոերտըւիօպ", false, h2))
        rows.add(rowFromString("ասդֆգհյկլժ"))
        rows.add(wrapWithShiftBs(rowFromString("զցվբնմշչև", false, h4), left, right))
        rows.add(bot)
        return mutableListOf(Page(rows))
    }

    // ---------- 6. Georgian (Mkhedruli — all 33 modern letters + archaic) ----------
    private fun georgianPages(gc: GlobalControlsConfig?, nm: Int): MutableList<Page> {
        val (left, right, bot) = edgeKeys(gc)
        val h1 = mapOf(
            'წ' to listOf("ჭ"),
            'ე' to listOf("ჱ"),
            'რ' to listOf("ღ"),
            'ტ' to listOf("თ"),
            'უ' to listOf("ჳ"),
            'ი' to listOf("ჲ"),
            'ო' to listOf("ჵ")
        )
        val h2 = mapOf(
            'ს' to listOf("შ"),
            'ჰ' to listOf("ჴ"),
            'ჯ' to listOf("ჟ"),
            'ფ' to listOf("ჶ")
        )
        val h3 = mapOf(
            'ზ' to listOf("ძ"),
            'ც' to listOf("ჩ")
        )
        val u1 = mapOf('წ' to "ჭ", 'რ' to "ღ", 'ტ' to "თ")
        val u2 = mapOf('ს' to "შ", 'ჯ' to "ჟ")
        val u3 = mapOf('ზ' to "ძ", 'ც' to "ჩ")
        val rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) rows.add(Defaults.digitRow())
        rows.add(rowFromString("ქწერტყუიოპ", nm == 1, h1, u1))
        rows.add(rowFromString("ასდფგჰჯკლ", false, h2, u2))
        rows.add(wrapWithShiftBs(rowFromString("ზხცვბნმ", false, h3, u3), left, right))
        rows.add(bot)
        return mutableListOf(Page(rows))
    }

    // ---------- 7. Devanagari (Hindi / Sanskrit — 2 pages) ----------
    private fun devanagariPages(gc: GlobalControlsConfig?, nm: Int): MutableList<Page> {
        val (left, right, bot) = edgeKeys(gc)
        val u1 = mapOf('ौ' to "औ", 'ै' to "ऐ", 'ा' to "आ", 'ी' to "ई", 'ू' to "ऊ", 'ब' to "भ", 'ह' to "ङ", 'ग' to "घ", 'द' to "ध", 'ज' to "झ")
        val u2 = mapOf('ो' to "ओ", 'े' to "ए", '्' to "अ", 'ि' to "इ", 'ु' to "उ", 'प' to "फ", 'र' to "ऋ", 'क' to "ख", 'त' to "थ", 'च' to "छ")
        val u3 = mapOf('ॉ' to "ऑ", 'ं' to "ँ", 'म' to "ण", 'न' to "ञ", 'व' to "ळ", 'ल' to "श", 'स' to "ष", 'य' to "ड़", 'ट' to "ठ")

        val h1 = u1.mapValues { listOf(it.value) }
        val h2 = u2.mapValues { listOf(it.value) }
        val h3 = mapOf(
            'ॉ' to listOf("ऑ", "ॅ"),
            'ं' to listOf("ँ", "ः", "़"),
            'म' to listOf("ण"),
            'न' to listOf("ञ"),
            'व' to listOf("ळ"),
            'ल' to listOf("श", "ष"),
            'स' to listOf("ष", "श"),
            'य' to listOf("ड़", "ढ़"),
            'ट' to listOf("ठ", "ड", "ढ")
        )

        val p1Rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) p1Rows.add(Defaults.digitRow())
        p1Rows.add(rowFromString("ौैाीूबहमदज".replace('म', 'ग'), nm == 1, h1, u1))
        p1Rows.add(rowFromString("ोे्िुपरकतच", false, h2, u2))
        p1Rows.add(wrapWithShiftBs(rowFromString("ॉंमनवलसयट", false, h3, u3), left, right))
        p1Rows.add(bot)

        // Page 2: Standalone vowels, retroflex/aspirated consonants, Devanagari digits & Om
        val p2Rows = mutableListOf<MutableList<Key>>(
            rowFromString("१२३४५६७८९०"),
            rowFromString("अआइईउऊऋएऐओ"),
            rowFromString("औखघङछझञठडढ"),
            wrapWithShiftBs(rowFromString("णथधफभशष।॥"), left, right),
            bot.map { it.copy() }.toMutableList()
        )
        p2Rows[3].firstOrNull { it.lower == "॥" }?.hold?.addAll(listOf("ॐ", "ः", "ँ", "़", "ऽ"))
        return mutableListOf(Page(p1Rows), Page(p2Rows))
    }

    // ---------- 8. Korean Hangul (2-Set / Dubeolsik) ----------
    private fun koreanPages(gc: GlobalControlsConfig?, nm: Int): MutableList<Page> {
        val (left, right, bot) = edgeKeys(gc)
        val u1 = mapOf('ㅂ' to "ㅃ", 'ㅈ' to "ㅉ", 'ㄷ' to "ㄸ", 'ㄱ' to "ㄲ", 'ㅅ' to "ㅆ", 'ㅐ' to "ㅒ", 'ㅔ' to "ㅖ")
        val h1 = u1.mapValues { listOf(it.value) }
        val h2 = mapOf(
            'ㅗ' to listOf("ㅘ", "ㅙ", "ㅚ"),
            'ㅏ' to listOf("ㅑ"),
            'ㅓ' to listOf("ㅕ"),
            'ㅣ' to listOf("ㅢ")
        )
        val h3 = mapOf(
            'ㅜ' to listOf("ㅝ", "ㅞ", "ㅟ"),
            'ㅡ' to listOf("ㅢ")
        )
        val rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) rows.add(Defaults.digitRow())
        rows.add(rowFromString("ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔ", nm == 1, h1, u1))
        rows.add(rowFromString("ㅁㄴㅇㄹㅎㅗㅓㅏㅣ", false, h2))
        rows.add(wrapWithShiftBs(rowFromString("ㅋㅌㅊㅍㅠㅜㅡ", false, h3), left, right))
        rows.add(bot)
        return mutableListOf(Page(rows))
    }

    // ---------- 9. Japanese Kana (Page 1: Hiragana, Page 2: Katakana) ----------
    private fun japaneseKanaPages(gc: GlobalControlsConfig?, nm: Int): MutableList<Page> {
        val (left, right, bot) = edgeKeys(gc)

        // Hiragana (all 46 basic characters + Shift/Hold for dakuten, handakuten & small kana)
        val hu1 = mapOf('あ' to "ぁ", 'い' to "ぃ", 'う' to "ぅ", 'え' to "ぇ", 'お' to "ぉ", 'か' to "が", 'き' to "ぎ", 'く' to "ぐ", 'け' to "げ", 'こ' to "ご", 'わ' to "ゎ")
        val hh1 = mapOf(
            'あ' to listOf("ぁ"), 'い' to listOf("ぃ"), 'う' to listOf("ぅ", "ゔ"), 'え' to listOf("ぇ"), 'お' to listOf("ぉ"),
            'か' to listOf("が"), 'き' to listOf("ぎ"), 'く' to listOf("ぐ"), 'け' to listOf("げ"), 'こ' to listOf("ご"), 'わ' to listOf("ゎ")
        )
        val hu2 = mapOf('さ' to "ざ", 'し' to "じ", 'す' to "ず", 'せ' to "ぜ", 'そ' to "ぞ", 'た' to "だ", 'ち' to "ぢ", 'つ' to "っ", 'て' to "で", 'と' to "ど")
        val hh2 = mapOf(
            'さ' to listOf("ざ"), 'し' to listOf("じ"), 'す' to listOf("ず"), 'せ' to listOf("ぜ"), 'そ' to listOf("ぞ"),
            'た' to listOf("だ"), 'ち' to listOf("ぢ"), 'つ' to listOf("っ", "づ"), 'て' to listOf("で"), 'と' to listOf("ど")
        )
        val hu3 = mapOf('は' to "ば", 'ひ' to "び", 'ふ' to "ぶ", 'へ' to "べ", 'ほ' to "ぼ")
        val hh3 = mapOf(
            'は' to listOf("ば", "ぱ"), 'ひ' to listOf("び", "ぴ"), 'ふ' to listOf("ぶ", "ぷ"), 'へ' to listOf("べ", "ぺ"), 'ほ' to listOf("ぼ", "ぽ")
        )
        val hu4 = mapOf('や' to "ゃ", 'ゆ' to "ゅ", 'よ' to "ょ", 'ん' to "ー")
        val hh4 = mapOf('や' to listOf("ゃ"), 'ゆ' to listOf("ゅ"), 'よ' to listOf("ょ"), 'ん' to listOf("ー", "、", "。", "「", "」", "゛", "゜"))

        val p1Rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) p1Rows.add(Defaults.digitRow())
        p1Rows.add(rowFromString("あいうえおかきくけこわを", nm == 1, hh1, hu1))
        p1Rows.add(rowFromString("さしすせそたちつてとらり", false, hh2, hu2))
        p1Rows.add(rowFromString("なにぬねのはひふへほるれ", false, hh3, hu3))
        p1Rows.add(wrapWithShiftBs(rowFromString("まみむめもやゆよろ", false, hh4, hu4) + k("ん", "ー", hh4['ん'] ?: emptyList()), left, right))
        p1Rows.add(bot)

        // Katakana (exact parallel layout)
        val ku1 = mapOf('ア' to "ァ", 'イ' to "ィ", 'ウ' to "ゥ", 'エ' to "ェ", 'オ' to "ォ", 'カ' to "ガ", 'キ' to "ギ", 'ク' to "グ", 'ケ' to "ゲ", 'コ' to "ゴ", 'ワ' to "ヮ")
        val kh1 = mapOf(
            'ア' to listOf("ァ"), 'イ' to listOf("ィ"), 'ウ' to listOf("ゥ", "ヴ"), 'エ' to listOf("ェ"), 'オ' to listOf("ォ"),
            'カ' to listOf("ガ"), 'キ' to listOf("ギ"), 'ク' to listOf("グ"), 'ケ' to listOf("ゲ"), 'コ' to listOf("ゴ"), 'ワ' to listOf("ヮ")
        )
        val ku2 = mapOf('サ' to "ザ", 'シ' to "ジ", 'ス' to "ズ", 'セ' to "ゼ", 'ソ' to "ゾ", 'タ' to "ダ", 'チ' to "ヂ", 'ツ' to "ッ", 'テ' to "デ", 'ト' to "ド")
        val kh2 = mapOf(
            'サ' to listOf("ザ"), 'シ' to listOf("ジ"), 'ス' to listOf("ズ"), 'セ' to listOf("ゼ"), 'ソ' to listOf("ゾ"),
            'タ' to listOf("ダ"), 'チ' to listOf("ヂ"), 'ツ' to listOf("ッ", "ヅ"), 'テ' to listOf("デ"), 'ト' to listOf("ド")
        )
        val ku3 = mapOf('ハ' to "バ", 'ヒ' to "ビ", 'フ' to "ブ", 'ヘ' to "ベ", 'ホ' to "ボ")
        val kh3 = mapOf(
            'ハ' to listOf("バ", "パ"), 'ヒ' to listOf("ビ", "ピ"), 'フ' to listOf("ブ", "プ"), 'ヘ' to listOf("ベ", "ペ"), 'ホ' to listOf("ボ", "ポ")
        )
        val ku4 = mapOf('ヤ' to "ャ", 'ユ' to "ュ", 'ヨ' to "ョ", 'ン' to "ー")
        val kh4 = mapOf('ヤ' to listOf("ャ"), 'ユ' to listOf("ュ"), 'ヨ' to listOf("ョ"), 'ン' to listOf("ー", "・", "、", "。", "「", "」"))

        val p2Rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) p2Rows.add(Defaults.digitRow())
        p2Rows.add(rowFromString("アイウエオカキクケコワヲ", nm == 1, kh1, ku1))
        p2Rows.add(rowFromString("サシスセソタチツテトラリ", false, kh2, ku2))
        p2Rows.add(rowFromString("ナニヌネノハヒフヘホルレ", false, kh3, ku3))
        p2Rows.add(wrapWithShiftBs(rowFromString("マミムメモヤユヨロ", false, kh4, ku4) + k("ン", "ー", kh4['ン'] ?: emptyList()), left, right))
        p2Rows.add(bot.map { it.copy() }.toMutableList())

        return mutableListOf(Page(p1Rows), Page(p2Rows))
    }

    // ---------- 10. IPA (International Phonetic Alphabet — 2 pages) ----------
    private fun ipaPages(gc: GlobalControlsConfig?, nm: Int): MutableList<Page> {
        val (left, right, bot) = edgeKeys(gc)
        val h1 = mapOf(
            'q' to listOf("ɢ", "ʛ", "ʔ", "ʕ"),
            'w' to listOf("ʍ", "ɰ", "ʋ"),
            'e' to listOf("ɛ", "ə", "ɜ", "ɘ", "ɞ", "œ", "ɶ"),
            'r' to listOf("ɾ", "ɹ", "ʁ", "ʀ", "ɽ", "ɻ", "ɺ"),
            't' to listOf("θ", "ʈ", "t͡s", "t͡ʃ", "t͡ɕ"),
            'y' to listOf("ʏ", "ʎ", "ɥ"),
            'u' to listOf("ʊ", "ʉ", "ɯ", "ʌ", "ɤ"),
            'i' to listOf("ɪ", "ɨ", "ɯ"),
            'o' to listOf("ɔ", "ø", "ɵ", "ɒ", "œ", "ɤ"),
            'p' to listOf("ɸ")
        )
        val u1 = mapOf('q' to "ɢ", 'w' to "ʍ", 'e' to "ɛ", 'r' to "ɾ", 't' to "θ", 'y' to "ʏ", 'u' to "ʊ", 'i' to "ɪ", 'o' to "ɔ", 'p' to "ɸ")

        val h2 = mapOf(
            'a' to listOf("ɑ", "æ", "ɐ", "ɒ", "ʌ", "ə"),
            's' to listOf("ʃ", "ʂ", "ɕ", "ɬ", "ɮ"),
            'd' to listOf("ð", "ɖ", "d͡z", "d͡ʒ", "d͡ʑ", "ɗ"),
            'f' to listOf("ɱ"),
            'g' to listOf("ɡ", "ɣ", "ɢ", "ɠ", "ʛ"),
            'h' to listOf("ɦ", "ħ", "ɥ", "ɧ", "ʜ", "ʰ"),
            'j' to listOf("ʝ", "ɟ", "ʄ", "ʲ"),
            'k' to listOf("χ", "x", "q"),
            'l' to listOf("ɫ", "ɬ", "ɮ", "ɭ", "ʎ", "ʟ"),
            'ʔ' to listOf("ʕ", "ʡ", "ʢ", "ħ")
        )
        val u2 = mapOf('a' to "ɑ", 's' to "ʃ", 'd' to "ð", 'f' to "ɱ", 'g' to "ɡ", 'h' to "ɦ", 'j' to "ʝ", 'k' to "χ", 'l' to "ɫ", 'ʔ' to "ʕ")

        val h3 = mapOf(
            'z' to listOf("ʒ", "ʐ", "ʑ"),
            'x' to listOf("χ", "ɣ"),
            'c' to listOf("ç", "ɕ", "t͡s", "t͡ʃ"),
            'v' to listOf("ʋ", "ʌ", "ⱱ"),
            'b' to listOf("β", "ɓ", "ʙ"),
            'n' to listOf("ɲ", "ŋ", "ɳ", "ɴ"),
            'm' to listOf("ɱ", "ɯ"),
            'ŋ' to listOf("ɲ", "ɳ", "ɴ"),
            'ː' to listOf("ˈ", "ˌ", "ˑ", "ʰ", "ʲ", "ʷ", "ˠ", "ˤ", "\u0303", "\u0325", "\u032C", "\u032A", "\u0361")
        )
        val u3 = mapOf('z' to "ʒ", 'x' to "χ", 'c' to "ç", 'v' to "ʋ", 'b' to "β", 'n' to "ɲ", 'm' to "ɱ", 'ŋ' to "ɳ", 'ː' to "ˈ")

        val p1Rows = mutableListOf<MutableList<Key>>()
        if (nm == 2) p1Rows.add(Defaults.digitRow())
        p1Rows.add(rowFromString("qwertyuiop", nm == 1, h1, u1))
        p1Rows.add(rowFromString("asdfghjklʔ", false, h2, u2))
        p1Rows.add(wrapWithShiftBs(rowFromString("zxcvbnmŋː", false, h3, u3), left, right))
        p1Rows.add(bot)

        // Page 2: Direct-tap IPA vowels, consonants, diacritics & tone bars
        val p2H4 = mapOf(
            "ː" to listOf("ˑ", "\u0303", "\u0325", "\u032C", "\u032A", "\u0329", "\u032F", "\u0361"),
            "ˈ" to listOf("ˌ", "˥", "˦", "˧", "˨", "˩"),
            "ʰ" to listOf("ʲ", "ʷ", "ˠ", "ˤ", "ʼ", "̚")
        )
        val p2Rows = mutableListOf<MutableList<Key>>(
            rowFromString("iɪyʏɨʉɯuʊeø"),
            rowFromString("əɘɵɤoɛœɜɞʌɔ"),
            rowFromString("æɐaɶɑɒθðʃʒŋ"),
            wrapWithShiftBs(rowFromTokens(listOf("ɲ", "ɾ", "ɹ", "ʁ", "ʔ", "ʕ", "ː", "ˈ", "ʰ"), false, p2H4), left, right),
            bot.map { it.copy() }.toMutableList()
        )
        return mutableListOf(Page(p1Rows), Page(p2Rows))
    }
}
