package app.keymaker

import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.Collator
import java.util.Locale

class TranslateLang(
    val code: String,
    val ruName: String,
    val enName: String,
    val nativeName: String
) {
    fun displayName(appLang: String): String =
        if (appLang == "ru" || appLang == "uk") ruName else enName
}

class TranslateResponse(
    val text: String? = null,
    val error: String? = null
)

object GeminiTranslator {
    const val AUTO_CODE = "auto"
    const val DEFAULT_MODEL = "gemini-flash-lite-latest"

    val MODEL_PRESETS: List<Pair<String, String>> = listOf(
        "gemini-flash-lite-latest" to "Flash-Lite",
        "gemini-flash-latest" to "Flash",
        "gemini-pro-latest" to "Pro"
    )

    val ALL_LANGUAGES: List<TranslateLang> = listOf(
        TranslateLang("ab", "Абхазский", "Abkhaz", "Аԥсуа"),
        TranslateLang("av", "Аварский", "Avar", "Авар мацӀ"),
        TranslateLang("az", "Азербайджанский", "Azerbaijani", "Azərbaycan"),
        TranslateLang("ay", "Аймара", "Aymara", "Aymar aru"),
        TranslateLang("ak", "Акан", "Akan", "Akan"),
        TranslateLang("akk", "Аккадский (древний)", "Akkadian", "Lišānum akkadītum"),
        TranslateLang("sq", "Албанский", "Albanian", "Shqip"),
        TranslateLang("am", "Амхарский", "Amharic", "አማርኛ"),
        TranslateLang("en", "Английский", "English", "English"),
        TranslateLang("ar", "Арабский", "Arabic", "العربية"),
        TranslateLang("an", "Арагонский", "Aragonese", "Aragonés"),
        TranslateLang("arc", "Арамейский", "Aramaic", "ܐܪܡܝܐ"),
        TranslateLang("hy", "Армянский", "Armenian", "Հայերեն"),
        TranslateLang("as", "Ассамский", "Assamese", "অসমীয়া"),
        TranslateLang("aa", "Афарский", "Afar", "Qafar af"),
        TranslateLang("af", "Африкаанс", "Afrikaans", "Afrikaans"),
        TranslateLang("bm", "Бамбара", "Bambara", "Bamanankan"),
        TranslateLang("eu", "Баскский", "Basque", "Euskara"),
        TranslateLang("ba", "Башкирский", "Bashkir", "Башҡортса"),
        TranslateLang("be", "Белорусский", "Belarusian", "Беларуская"),
        TranslateLang("bn", "Бенгальский", "Bengali", "বাংলা"),
        TranslateLang("my", "Бирманский", "Burmese", "မြန်မာဘာသာ"),
        TranslateLang("bg", "Болгарский", "Bulgarian", "Български"),
        TranslateLang("bs", "Боснийский", "Bosnian", "Bosanski"),
        TranslateLang("br", "Бретонский", "Breton", "Brezhoneg"),
        TranslateLang("bho", "Бходжпури", "Bhojpuri", "भोजपुरी"),
        TranslateLang("cy", "Валлийский", "Welsh", "Cymraeg"),
        TranslateLang("val", "Валирийский (высокий)", "High Valyrian", "Valyrio Udrir"),
        TranslateLang("hu", "Венгерский", "Hungarian", "Magyar"),
        TranslateLang("vec", "Венетский", "Venetian", "Vèneto"),
        TranslateLang("vo", "Волапюк", "Volapük", "Volapük"),
        TranslateLang("wo", "Волоф", "Wolof", "Wolof"),
        TranslateLang("vi", "Вьетнамский", "Vietnamese", "Tiếng Việt"),
        TranslateLang("haw", "Гавайский", "Hawaiian", "ʻŌlelo Hawaiʻi"),
        TranslateLang("ht", "Гаитянский креольский", "Haitian Creole", "Kreyòl ayisyen"),
        TranslateLang("gl", "Галисийский", "Galician", "Galego"),
        TranslateLang("lg", "Ганда (луганда)", "Ganda (Luganda)", "Luganda"),
        TranslateLang("nl", "Голландский (нидерландский)", "Dutch", "Nederlands"),
        TranslateLang("got", "Готский (древний)", "Gothic", "𐌲𐌿𐍄𐌹𐍃𐌺"),
        TranslateLang("el", "Греческий", "Greek", "Ελληνικά"),
        TranslateLang("ka", "Грузинский", "Georgian", "ქართული"),
        TranslateLang("gn", "Гуарани", "Guarani", "Avañe'ẽ"),
        TranslateLang("gu", "Гуджарати", "Gujarati", "ગુજરાતી"),
        TranslateLang("da", "Датский", "Danish", "Dansk"),
        TranslateLang("dz", "Дзонг-кэ", "Dzongkha", "རྫོང་ཁ"),
        TranslateLang("dv", "Дивехи (мальдивский)", "Dhivehi", "ދިވެހި"),
        TranslateLang("doi", "Догри", "Dogri", "डोगरी"),
        TranslateLang("doth", "Дотракийский", "Dothraki", "Lekh Dothraki"),
        TranslateLang("ang", "Древнеанглийский", "Old English", "Ænglisc"),
        TranslateLang("grc", "Древнегреческий", "Ancient Greek", "Ἀρχαία Ἑλληνική"),
        TranslateLang("hbo", "Древнееврейский (библейский)", "Biblical Hebrew", "עברית מקראית"),
        TranslateLang("orv", "Древнерусский", "Old East Slavic (Old Russian)", "Древнерусский"),
        TranslateLang("non", "Древнескандинавский", "Old Norse", "Dǫnsk tunga"),
        TranslateLang("zu", "Зулу", "Zulu", "isiZulu"),
        TranslateLang("he", "Иврит", "Hebrew", "עברית"),
        TranslateLang("ig", "Игбо", "Igbo", "Igbo"),
        TranslateLang("yi", "Идиш", "Yiddish", "ייִדיש"),
        TranslateLang("io", "Идо", "Ido", "Ido"),
        TranslateLang("ilo", "Илокано", "Ilocano", "Ilokano"),
        TranslateLang("id", "Индонезийский", "Indonesian", "Bahasa Indonesia"),
        TranslateLang("ia", "Интерлингва", "Interlingua", "Interlingua"),
        TranslateLang("iu", "Инуктитут", "Inuktitut", "ᐃᓄᒃᑎᑐᑦ"),
        TranslateLang("ga", "Ирландский", "Irish", "Gaeilge"),
        TranslateLang("is", "Исландский", "Icelandic", "Íslenska"),
        TranslateLang("es", "Испанский", "Spanish", "Español"),
        TranslateLang("it", "Итальянский", "Italian", "Italiano"),
        TranslateLang("yo", "Йоруба", "Yoruba", "Yorùbá"),
        TranslateLang("kbd", "Кабардино-черкесский", "Kabardian", "Адыгэбзэ"),
        TranslateLang("kk", "Казахский", "Kazakh", "Қазақша"),
        TranslateLang("kn", "Каннада", "Kannada", "ಕನ್ನಡ"),
        TranslateLang("yue", "Кантонский китайский", "Cantonese", "粵語"),
        TranslateLang("ca", "Каталанский", "Catalan", "Català"),
        TranslateLang("qya", "Квенья (эльфийский)", "Quenya (Elvish)", "Quenya"),
        TranslateLang("qu", "Кечуа", "Quechua", "Runasimi"),
        TranslateLang("rw", "Киньяруанда", "Kinyarwanda", "Ikinyarwanda"),
        TranslateLang("ky", "Киргизский", "Kyrgyz", "Кыргызча"),
        TranslateLang("zh-CN", "Китайский (упрощённый)", "Chinese (Simplified)", "简体中文"),
        TranslateLang("zh-TW", "Китайский (традиционный)", "Chinese (Traditional)", "繁體中文"),
        TranslateLang("lzh", "Китайский (классический)", "Classical Chinese", "文言文"),
        TranslateLang("tlh", "Клингонский", "Klingon", "tlhIngan Hol"),
        TranslateLang("kv", "Коми", "Komi", "Коми кыв"),
        TranslateLang("gom", "Конкани", "Konkani", "कोंकणी"),
        TranslateLang("cop", "Коптский", "Coptic", "ϯⲙⲉⲧⲣⲉⲙⲛ̀ⲭⲏⲙⲓ"),
        TranslateLang("ko", "Корейский", "Korean", "한국어"),
        TranslateLang("co", "Корсиканский", "Corsican", "Corsu"),
        TranslateLang("xh", "Коса", "Xhosa", "isiXhosa"),
        TranslateLang("kri", "Крио", "Krio", "Krio"),
        TranslateLang("crh", "Крымскотатарский", "Crimean Tatar", "Qırımtatarca"),
        TranslateLang("ku", "Курдский (курманджи)", "Kurdish (Kurmanji)", "Kurmancî"),
        TranslateLang("ckb", "Курдский (сорани)", "Kurdish (Sorani)", "کوردیی ناوەندی"),
        TranslateLang("km", "Кхмерский", "Khmer", "ភាសាខ្មែរ"),
        TranslateLang("lo", "Лаосский", "Lao", "ລາວ"),
        TranslateLang("la", "Латынь", "Latin", "Latina"),
        TranslateLang("lv", "Латышский", "Latvian", "Latviešu"),
        TranslateLang("ln", "Лингала", "Lingala", "Lingála"),
        TranslateLang("lt", "Литовский", "Lithuanian", "Lietuvių"),
        TranslateLang("jbo", "Ложбан", "Lojban", "la .lojban."),
        TranslateLang("lmo", "Ломбардский", "Lombard", "Lombard"),
        TranslateLang("lb", "Люксембургский", "Luxembourgish", "Lëtzebuergesch"),
        TranslateLang("mai", "Майтхили", "Maithili", "मैथिली"),
        TranslateLang("mk", "Македонский", "Macedonian", "Македонски"),
        TranslateLang("mg", "Малагасийский", "Malagasy", "Malagasy"),
        TranslateLang("ms", "Малайский", "Malay", "Bahasa Melayu"),
        TranslateLang("ml", "Малаялам", "Malayalam", "മലയാളം"),
        TranslateLang("mt", "Мальтийский", "Maltese", "Malti"),
        TranslateLang("mni", "Манипури (мейтей)", "Meiteilon (Manipuri)", "ꯃꯩꯇꯩꯂꯣꯟ"),
        TranslateLang("mi", "Маори", "Maori", "Te Reo Māori"),
        TranslateLang("mr", "Маратхи", "Marathi", "मराठी"),
        TranslateLang("chm", "Марийский", "Mari", "Марий йылме"),
        TranslateLang("isv", "Межславянский", "Interslavic", "Medžuslovjansky"),
        TranslateLang("lus", "Мизо", "Mizo", "Mizo ṭawng"),
        TranslateLang("mn", "Монгольский", "Mongolian", "Монгол"),
        TranslateLang("gv", "Мэнский", "Manx", "Gaelg"),
        TranslateLang("de", "Немецкий", "German", "Deutsch"),
        TranslateLang("ne", "Непальский", "Nepali", "नेपाली"),
        TranslateLang("no", "Норвежский", "Norwegian", "Norsk"),
        TranslateLang("or", "Одия (ория)", "Odia (Oriya)", "ଓଡ଼ିଆ"),
        TranslateLang("oc", "Окситанский", "Occitan", "Occitan"),
        TranslateLang("om", "Оромо", "Oromo", "Afaan Oromoo"),
        TranslateLang("os", "Осетинский", "Ossetian", "Ирон æвзаг"),
        TranslateLang("pi", "Пали", "Pali", "पाळि"),
        TranslateLang("pam", "Пампанганский", "Kapampangan", "Kapampangan"),
        TranslateLang("pag", "Пангасинанский", "Pangasinan", "Pangasinan"),
        TranslateLang("pa", "Панджаби", "Punjabi", "ਪੰਜਾਬੀ"),
        TranslateLang("fa", "Персидский (фарси)", "Persian (Farsi)", "فارسی"),
        TranslateLang("pl", "Польский", "Polish", "Polski"),
        TranslateLang("pt", "Португальский", "Portuguese", "Português"),
        TranslateLang("ps", "Пушту", "Pashto", "پښتو"),
        TranslateLang("rm", "Ретороманский", "Romansh", "Rumantsch"),
        TranslateLang("ro", "Румынский", "Romanian", "Română"),
        TranslateLang("rn", "Рунди", "Rundi", "Ikirundi"),
        TranslateLang("rue", "Русинский", "Rusyn", "Русиньскый"),
        TranslateLang("ru", "Русский", "Russian", "Русский"),
        TranslateLang("sm", "Самоанский", "Samoan", "Gagana Sāmoa"),
        TranslateLang("sg", "Санго", "Sango", "Sängö"),
        TranslateLang("sa", "Санскрит", "Sanskrit", "संस्कृतम्"),
        TranslateLang("ceb", "Себуанский", "Cebuano", "Cebuano"),
        TranslateLang("se", "Северносаамский", "Northern Sami", "Davvisámegiella"),
        TranslateLang("sr", "Сербский", "Serbian", "Српски"),
        TranslateLang("st", "Сесото", "Sesotho", "Sesotho"),
        TranslateLang("szl", "Силезский", "Silesian", "Ślůnski"),
        TranslateLang("si", "Сингальский", "Sinhala", "සිංහල"),
        TranslateLang("sjn", "Синдарин (эльфийский)", "Sindarin (Elvish)", "Sindarin"),
        TranslateLang("sd", "Синдхи", "Sindhi", "سنڌي"),
        TranslateLang("syr", "Сирийский (арамейский)", "Syriac", "ܣܘܪܝܝܐ"),
        TranslateLang("scn", "Сицилийский", "Sicilian", "Sicilianu"),
        TranslateLang("sk", "Словацкий", "Slovak", "Slovenčina"),
        TranslateLang("sl", "Словенский", "Slovenian", "Slovenščina"),
        TranslateLang("so", "Сомалийский", "Somali", "Soomaali"),
        TranslateLang("sw", "Суахили", "Swahili", "Kiswahili"),
        TranslateLang("su", "Сунданский", "Sundanese", "Basa Sunda"),
        TranslateLang("ss", "Свати", "Swati", "SiSwati"),
        TranslateLang("tg", "Таджикский", "Tajik", "Тоҷикӣ"),
        TranslateLang("th", "Тайский", "Thai", "ไทย"),
        TranslateLang("ta", "Тамильский", "Tamil", "தமிழ்"),
        TranslateLang("tt", "Татарский", "Tatar", "Татарча"),
        TranslateLang("te", "Телугу", "Telugu", "తెలుగు"),
        TranslateLang("tet", "Тетум", "Tetum", "Tetun"),
        TranslateLang("bo", "Тибетский", "Tibetan", "བོད་ཡིག"),
        TranslateLang("ti", "Тигринья", "Tigrinya", "ትግርኛ"),
        TranslateLang("tok", "Токипона", "Toki Pona", "toki pona"),
        TranslateLang("to", "Тонганский", "Tongan", "Lea faka-Tonga"),
        TranslateLang("tn", "Тсвана", "Tswana", "Setswana"),
        TranslateLang("ts", "Тсонга", "Tsonga", "Xitsonga"),
        TranslateLang("tyv", "Тувинский", "Tuvan", "Тыва дыл"),
        TranslateLang("tr", "Турецкий", "Turkish", "Türkçe"),
        TranslateLang("tk", "Туркменский", "Turkmen", "Türkmençe"),
        TranslateLang("udm", "Удмуртский", "Udmurt", "Удмурт кыл"),
        TranslateLang("uz", "Узбекский", "Uzbek", "Oʻzbekcha"),
        TranslateLang("ug", "Уйгурский", "Uyghur", "ئۇيغۇرچە"),
        TranslateLang("uk", "Украинский", "Ukrainian", "Українська"),
        TranslateLang("ur", "Урду", "Urdu", "اردو"),
        TranslateLang("fo", "Фарерский", "Faroese", "Føroyskt"),
        TranslateLang("fj", "Фиджийский", "Fijian", "Vosa Vakaviti"),
        TranslateLang("tl", "Филиппинский (тагальский)", "Filipino (Tagalog)", "Filipino"),
        TranslateLang("fi", "Финский", "Finnish", "Suomi"),
        TranslateLang("fr", "Французский", "French", "Français"),
        TranslateLang("fy", "Фризский", "Western Frisian", "Frysk"),
        TranslateLang("ff", "Фула", "Fulah", "Fulfulde"),
        TranslateLang("ha", "Хауса", "Hausa", "Hausa"),
        TranslateLang("hil", "Хилигайнон", "Hiligaynon", "Hiligaynon"),
        TranslateLang("hi", "Хинди", "Hindi", "हिन्दी"),
        TranslateLang("hmn", "Хмонг", "Hmong", "Hmoob"),
        TranslateLang("hr", "Хорватский", "Croatian", "Hrvatski"),
        TranslateLang("cu", "Церковнославянский", "Church Slavonic", "Словѣньскъ"),
        TranslateLang("cnr", "Черногорский", "Montenegrin", "Crnogorski"),
        TranslateLang("ce", "Чеченский", "Chechen", "Нохчийн мотт"),
        TranslateLang("cs", "Чешский", "Czech", "Čeština"),
        TranslateLang("ny", "Чичева (ньянджа)", "Chichewa", "Chichewa"),
        TranslateLang("cv", "Чувашский", "Chuvash", "Чӑвашла"),
        TranslateLang("sv", "Шведский", "Swedish", "Svenska"),
        TranslateLang("sn", "Шона", "Shona", "chiShona"),
        TranslateLang("gd", "Шотландский гэльский", "Scottish Gaelic", "Gàidhlig"),
        TranslateLang("sux", "Шумерский (древний)", "Sumerian", "𒅴𒂠"),
        TranslateLang("ee", "Эве", "Ewe", "Eʋegbe"),
        TranslateLang("eo", "Эсперанто", "Esperanto", "Esperanto"),
        TranslateLang("et", "Эстонский", "Estonian", "Eesti"),
        TranslateLang("yua", "Юкатекский майя", "Yucatec Maya", "Maaya t'aan"),
        TranslateLang("jv", "Яванский", "Javanese", "Basa Jawa"),
        TranslateLang("sah", "Якутский (саха)", "Yakut (Sakha)", "Саха тыла"),
        TranslateLang("ja", "Японский", "Japanese", "日本語")
    )

    private val byCode: Map<String, TranslateLang> = ALL_LANGUAGES.associateBy { it.code }
    private val cache = LruCache<String, String>(120)

    fun trimCache(aggressive: Boolean) {
        if (aggressive) cache.evictAll() else cache.trimToSize(30)
    }

    fun clearCache() {
        cache.evictAll()
    }

    fun findLang(code: String): TranslateLang? = byCode[code]

    fun labelFor(code: String, appLang: String): String {
        if (code == AUTO_CODE) return tr("Авто")
        return byCode[code]?.displayName(appLang) ?: code
    }

    fun sortedAlphabetically(appLang: String): List<TranslateLang> {
        val useRu = (appLang == "ru" || appLang == "uk")
        val collator = Collator.getInstance(if (useRu) Locale("ru") else Locale.ENGLISH)
        collator.strength = Collator.PRIMARY
        return ALL_LANGUAGES.sortedWith(Comparator { a, b ->
            collator.compare(a.displayName(appLang), b.displayName(appLang))
        })
    }

    fun translate(
        apiKey: String,
        modelId: String,
        text: String,
        sourceCode: String,
        targetCode: String
    ): TranslateResponse {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return TranslateResponse(text = "")
        val key = apiKey.trim()
        if (key.isEmpty()) return TranslateResponse(error = tr("Укажите API-ключ Gemini"))

        val targetLang = byCode[targetCode] ?: byCode["en"]!!
        val sourceLang = if (sourceCode == AUTO_CODE) null else byCode[sourceCode]

        val primaryModel = modelId.trim().ifEmpty { DEFAULT_MODEL }
        val cacheKey = "$primaryModel|$sourceCode|$targetCode|$cleanText"
        cache.get(cacheKey)?.let { return TranslateResponse(text = it) }

        val modelsToTry = LinkedHashSet<String>()
        modelsToTry.add(primaryModel)
        modelsToTry.add("gemini-flash-lite-latest")
        modelsToTry.add("gemini-flash-latest")
        modelsToTry.add("gemini-pro-latest")

        var lastError: String? = null
        for (mdl in modelsToTry) {
            val (resText, httpCode, errMsg) = callGemini(key, mdl, cleanText, sourceLang, targetLang)
            if (resText != null) {
                cache.put(cacheKey, resText)
                return TranslateResponse(text = resText)
            }
            lastError = errMsg
            // Retry next automatic latest model on 404 (unknown), 429 (quota), 500/503 (high demand)
            val retryable = httpCode == 404 || httpCode == 429 || httpCode == 500 || httpCode == 503
            if (!retryable) break
        }
        return TranslateResponse(error = lastError ?: tr("Ошибка перевода"))
    }

    private fun callGemini(
        apiKey: String,
        model: String,
        text: String,
        sourceLang: TranslateLang?,
        targetLang: TranslateLang
    ): Triple<String?, Int, String?> {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 9000
                readTimeout = 15000
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }

            val sysPrompt = if (sourceLang != null) {
                "You are a fast, accurate keyboard neural translator. Translate the user's text naturally from ${sourceLang.enName} into ${targetLang.enName}. Preserve tone, punctuation, capitalization, line breaks, and emojis. Output ONLY the translated text with no quotes, no markdown, and no explanations."
            } else {
                "You are a fast, accurate keyboard neural translator. Detect the source language automatically and translate the user's text naturally into ${targetLang.enName}. Preserve tone, punctuation, capitalization, line breaks, and emojis. Output ONLY the translated text with no quotes, no markdown, and no explanations."
            }

            val body = JSONObject().apply {
                put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt)))
                )
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", text)))
                    )
                )
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.1)
                        .put("maxOutputTokens", 1024)
                )
            }

            conn.outputStream.use { os ->
                os.write(body.toString().toByteArray(Charsets.UTF_8))
                os.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else ""

            if (code !in 200..299) {
                val msg = when (code) {
                    400, 401, 403 -> tr("Неверный API-ключ Gemini")
                    404 -> tr("Модель не найдена ({0})", model)
                    429 -> tr("Лимит запросов Gemini, подождите…")
                    503 -> tr("Серверы Gemini перегружены, повторите через минуту")
                    else -> {
                        val apiMsg = try {
                            JSONObject(raw).optJSONObject("error")?.optString("message", "")
                        } catch (_: Exception) { "" }
                        if (!apiMsg.isNullOrBlank()) apiMsg.take(64) else tr("Ошибка сервера ({0})", code)
                    }
                }
                return Triple(null, code, msg)
            }

            val root = JSONObject(raw)
            val cands = root.optJSONArray("candidates")
            if (cands != null && cands.length() > 0) {
                val parts = cands.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                if (parts != null && parts.length() > 0) {
                    val sb = StringBuilder()
                    for (i in 0 until parts.length()) {
                        val pt = parts.optJSONObject(i)?.optString("text", "") ?: ""
                        if (pt.isNotEmpty()) sb.append(pt)
                    }
                    var out = sb.toString().trim()
                    if (out.length >= 2 &&
                        ((out.startsWith("\"") && out.endsWith("\"") && !text.startsWith("\"")) ||
                            (out.startsWith("«") && out.endsWith("»") && !text.startsWith("«")))
                    ) {
                        out = out.substring(1, out.length - 1).trim()
                    }
                    if (out.isNotEmpty()) {
                        return Triple(out, code, null)
                    }
                }
            }
            Triple(null, code, tr("Пустой ответ от Gemini"))
        } catch (_: java.net.UnknownHostException) {
            Triple(null, 0, tr("Нет подключения к интернету"))
        } catch (_: java.net.SocketTimeoutException) {
            Triple(null, 0, tr("Превышено время ожидания"))
        } catch (_: Exception) {
            Triple(null, 0, tr("Ошибка сети"))
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
