package app.keymaker

import android.content.Context
import org.json.JSONObject
import java.util.Locale

class AppLang(
    val code: String,
    val nativeName: String,
    val badge: String,
    val accentColor: Int
)

object I18n {
    val LANGUAGES: List<AppLang> = listOf(
        AppLang("en", "English", "EN", 0xFF5B7CFA.toInt()),
        AppLang("ru", "Русский", "RU", 0xFF2DD4BF.toInt()),
        AppLang("uk", "Українська", "UK", 0xFF38BDF8.toInt()),
        AppLang("es", "Español", "ES", 0xFFF59E0B.toInt()),
        AppLang("it", "Italiano", "IT", 0xFF22C55E.toInt()),
        AppLang("pt", "Português", "PT", 0xFF16A34A.toInt()),
        AppLang("fr", "Français", "FR", 0xFF6366F1.toInt()),
        AppLang("de", "Deutsch", "DE", 0xFFD97706.toInt()),
        AppLang("pl", "Polski", "PL", 0xFFFB7185.toInt()),
        AppLang("hu", "Magyar", "HU", 0xFF10B981.toInt()),
        AppLang("tr", "Türkçe", "TR", 0xFFEF4444.toInt()),
        AppLang("ar", "العربية", "AR", 0xFF10B981.toInt()),
        AppLang("he", "עברית", "HE", 0xFF3B82F6.toInt()),
        AppLang("zh", "中文（普通话）", "中文", 0xFFEA580C.toInt()),
        AppLang("ko", "한국어", "KO", 0xFFA78BFA.toInt()),
        AppLang("eo", "Esperanto", "EO", 0xFF14B8A6.toInt())
    )

    private val SUPPORTED_CODES = LANGUAGES.map { it.code }.toHashSet()
    private val map = HashMap<String, String>(512)
    private val fallbackEn = HashMap<String, String>(512)
    private var loadedLang: String = ""
    private var enLoaded = false
    private var savedPref: String = "auto"

    fun resolveSystemLang(): String {
        val raw = Locale.getDefault().language.lowercase(Locale.US)
        val norm = when (raw) {
            "iw" -> "he"
            else -> raw
        }
        return if (norm in SUPPORTED_CODES) norm else "en"
    }

    fun getSavedPref(ctx: Context): String {
        val prefs = ctx.getSharedPreferences("keymaker", Context.MODE_PRIVATE)
        val v = prefs.getString("app_lang", "auto") ?: "auto"
        return if (v == "auto" || v in SUPPORTED_CODES) v else "auto"
    }

    fun setSavedPref(ctx: Context, code: String) {
        val clean = if (code == "auto" || code in SUPPORTED_CODES) code else "auto"
        ctx.getSharedPreferences("keymaker", Context.MODE_PRIVATE)
            .edit()
            .putString("app_lang", clean)
            .apply()
        savedPref = clean
        loadedLang = ""
        init(ctx)
    }

    fun currentCode(): String = if (loadedLang.isEmpty()) resolveSystemLang() else loadedLang

    fun isAutoMode(): Boolean = savedPref == "auto"

    fun currentLang(): AppLang = LANGUAGES.firstOrNull { it.code == currentCode() } ?: LANGUAGES.first()

    fun init(ctx: Context) {
        savedPref = getSavedPref(ctx)
        val target = if (savedPref == "auto") resolveSystemLang() else savedPref
        if (!enLoaded) {
            loadAssetInto(ctx, "en", fallbackEn)
            enLoaded = true
        }
        if (loadedLang == target) return
        map.clear()
        if (target != "ru") {
            if (target == "en") {
                map.putAll(fallbackEn)
            } else {
                loadAssetInto(ctx, target, map)
            }
        }
        loadedLang = target
    }

    private fun loadAssetInto(ctx: Context, code: String, dest: HashMap<String, String>) {
        try {
            val txt = ctx.assets.open("i18n/$code.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val o = JSONObject(txt)
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                dest[k] = o.getString(k)
            }
        } catch (_: Exception) {
        }
    }

    fun t(key: String): String {
        if (loadedLang == "ru") return key
        return map[key] ?: fallbackEn[key] ?: key
    }

    fun t(key: String, vararg args: Any?): String {
        var res = t(key)
        for (i in args.indices) {
            res = res.replace("{$i}", args[i]?.toString() ?: "")
        }
        return res
    }

    fun pluralNotes(n: Int): String {
        val code = currentCode()
        val key = when (code) {
            "ru", "uk" -> {
                val m10 = n % 10; val m100 = n % 100
                when {
                    m100 in 11..14 -> "{0} заметок"
                    m10 == 1 -> "{0} заметка"
                    m10 in 2..4 -> "{0} заметки"
                    else -> "{0} заметок"
                }
            }
            "pl" -> {
                val m10 = n % 10; val m100 = n % 100
                when {
                    n == 1 -> "{0} заметка"
                    m10 in 2..4 && m100 !in 12..14 -> "{0} заметки"
                    else -> "{0} заметок"
                }
            }
            "tr", "zh", "ko", "hu" -> "{0} заметок"
            else -> if (n == 1) "{0} заметка" else "{0} заметок"
        }
        return t(key, n)
    }

    fun pluralFolders(n: Int): String {
        val code = currentCode()
        val key = when (code) {
            "ru", "uk" -> {
                val m10 = n % 10; val m100 = n % 100
                when {
                    m100 in 11..14 -> "{0} папок"
                    m10 == 1 -> "{0} папка"
                    m10 in 2..4 -> "{0} папки"
                    else -> "{0} папок"
                }
            }
            "pl" -> {
                val m10 = n % 10; val m100 = n % 100
                when {
                    n == 1 -> "{0} папка"
                    m10 in 2..4 && m100 !in 12..14 -> "{0} папки"
                    else -> "{0} папок"
                }
            }
            "tr", "zh", "ko", "hu" -> "{0} папок"
            else -> if (n == 1) "{0} папка" else "{0} папок"
        }
        return t(key, n)
    }
}

fun tr(key: String): String = I18n.t(key)
fun tr(key: String, vararg args: Any?): String = I18n.t(key, *args)
