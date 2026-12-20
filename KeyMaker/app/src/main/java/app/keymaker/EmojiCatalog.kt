package app.keymaker

import android.content.Context
import android.graphics.Paint
import java.text.Normalizer

class EmojiCategory(
    val id: String,
    val icon: String,
    val titleKey: String
)

object EmojiCatalog {
    val CATEGORIES: List<EmojiCategory> = listOf(
        EmojiCategory("recents", "🕒", "Недавние эмодзи"),
        EmojiCategory("smileys", "😀", "Смайлы и эмоции"),
        EmojiCategory("people", "🙋", "Люди и жесты"),
        EmojiCategory("animals", "🐻", "Животные и природа"),
        EmojiCategory("food", "🍔", "Еда и напитки"),
        EmojiCategory("travel", "🚗", "Путешествия и места"),
        EmojiCategory("activities", "🏆", "Активность и спорт"),
        EmojiCategory("objects", "💡", "Предметы"),
        EmojiCategory("symbols", "🔣", "Символы"),
        EmojiCategory("flags", "🏳️", "Флаги")
    )

    private val LATIN_LANGS = listOf("en", "de", "es", "fr", "it", "pt", "pl", "hu", "tr", "eo")
    private val CYRILLIC_LANGS = listOf("ru", "uk")
    private val TONES = arrayOf("\uD83C\uDFFB", "\uD83C\uDFFC", "\uD83C\uDFFD", "\uD83C\uDFFE", "\uD83C\uDFFF")

    // Single-codepoint / simple-ZWJ base emojis that cleanly support Fitzpatrick skin-tone modifiers
    private val SKIN_TONE_BASES: Set<String> = hashSetOf(
        "👋", "🤚", "🖐️", "✋", "🖖", "🫱", "🫲", "🫳", "🫴", "🫷", "🫸", "👌", "🤌", "🤏", "✌️", "🤞",
        "🫰", "🤟", "🤘", "🤙", "👈", "👉", "👆", "🖕", "👇", "☝️", "🫵", "👍", "👎", "✊", "👊", "🤛",
        "🤜", "👏", "🙌", "🫶", "👐", "🤲", "🙏", "✍️", "💅", "🤳", "💪", "🦵", "🦶", "👂", "🦻", "👃",
        "👶", "🧒", "👦", "👧", "🧑", "👱", "👨", "🧔", "👩", "🧓", "👴", "👵",
        "🙍", "🙎", "🙅", "🙆", "💁", "🙋", "🧏", "🙇", "🤦", "🤷",
        "👮", "🕵️", "💂", "🥷", "👷", "🫅", "🤴", "👸", "👳", "👲", "🧕", "🤵", "👰", "🤰", "🫃", "🫄", "🤱",
        "👼", "🎅", "🤶", "🦸", "🦹", "🧙", "🧚", "🧛", "🧜", "🧝",
        "💆", "💇", "🚶", "🧍", "🧎", "🏃", "💃", "🕺", "🕴️", "🧖", "🧗", "🏇", "🏂", "🏌️", "🏄", "🚣",
        "🏊", "⛹️", "🏋️", "🚴", "🚵", "🤸", "🤽", "🤾", "🤹", "🧘", "🛀", "🛌"
    )

    private class SearchItem(
        val emoji: String,
        val keywords: Array<String>
    )

    private val byCategory = HashMap<String, List<String>>()
    private val availableSet = HashSet<String>(2048)
    private val searchLock = Any()
    private val searchByLang = LinkedHashMap<String, List<SearchItem>>(8, 0.75f, true)
    private var loaded = false

    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        val paint = Paint()
        val temp = LinkedHashMap<String, MutableList<String>>()
        val avail = HashSet<String>(2048)
        try {
            ctx.assets.open("emojis.txt").bufferedReader(Charsets.UTF_8).use { br ->
                var curCat: String? = null
                br.forEachLine { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) return@forEachLine
                    if (trimmed.startsWith("#")) {
                        curCat = trimmed.substring(1).trim()
                        temp.getOrPut(curCat!!) { ArrayList() }
                    } else if (curCat != null) {
                        val list = temp[curCat!!]!!
                        for (tok in trimmed.split(' ')) {
                            if (tok.isNotEmpty() && hasGlyphSafe(paint, tok)) {
                                list.add(tok)
                                avail.add(tok)
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        byCategory.clear()
        byCategory.putAll(temp)
        availableSet.clear()
        availableSet.addAll(avail)
        loaded = true
    }

    fun trimSearchCache(aggressive: Boolean) {
        synchronized(searchLock) {
            if (aggressive) {
                searchByLang.clear()
            } else {
                val it = searchByLang.entries.iterator()
                while (searchByLang.size > 2 && it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }
    }

    private fun hasGlyphSafe(paint: Paint, s: String): Boolean {
        return try {
            paint.hasGlyph(s)
        } catch (_: Exception) {
            true
        }
    }

    private fun isCjkOrHangul(cp: Int): Boolean =
        (cp in 0x4E00..0x9FFF) || (cp in 0x3400..0x4DBF) || (cp in 0xAC00..0xD7AF) || (cp in 0x3130..0x318F)

    private fun tokenHasCjkOrHangul(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (isCjkOrHangul(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    private fun normQuery(s: String, expandEoDigraphs: Boolean = false): String {
        val low = s.lowercase().trim()
        if (low.isEmpty()) return ""
        val nfd = Normalizer.normalize(low, Normalizer.Form.NFD)
        val sb = StringBuilder(nfd.length)
        var i = 0
        while (i < nfd.length) {
            val c = nfd[i]
            val type = Character.getType(c)
            if (type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
            ) {
                i++
                continue
            }
            when (c) {
                'ё' -> sb.append('е')
                'ß' -> sb.append("ss")
                'ł' -> sb.append('l')
                'ø' -> sb.append('o')
                'đ' -> sb.append('d')
                'ı' -> sb.append('i')
                'æ' -> sb.append("ae")
                'œ' -> sb.append("oe")
                '\'', '’', '-' -> sb.append(' ')
                else -> sb.append(c)
            }
            i++
        }
        val res = sb.toString().trim()
        if (!expandEoDigraphs || res.length < 2) return res
        val eoSb = StringBuilder(res.length)
        var j = 0
        while (j < res.length) {
            val c = res[j]
            val nxt = if (j + 1 < res.length) res[j + 1] else '\u0000'
            if (nxt == 'x' && (c == 'c' || c == 'g' || c == 'h' || c == 'j' || c == 's' || c == 'u')) {
                eoSb.append(c)
                j += 2
            } else {
                eoSb.append(c)
                j++
            }
        }
        return eoSb.toString()
    }

    private fun loadLangPack(ctx: Context, code: String): List<SearchItem> {
        synchronized(searchLock) {
            searchByLang[code]?.let { return it }
        }
        ensureLoaded(ctx)
        val out = ArrayList<SearchItem>(2048)
        try {
            ctx.assets.open("emoji_search/$code.txt").bufferedReader(Charsets.UTF_8).use { br ->
                br.forEachLine { line ->
                    val tab = line.indexOf('\t')
                    if (tab <= 0) return@forEachLine
                    val em = line.substring(0, tab)
                    if (availableSet.isNotEmpty() && em !in availableSet) return@forEachLine
                    val kwStr = normQuery(line.substring(tab + 1))
                    val toks = kwStr.split(' ').filter { it.isNotEmpty() }.toTypedArray()
                    if (toks.isNotEmpty()) out.add(SearchItem(em, toks))
                }
            }
        } catch (_: Exception) {
        }
        synchronized(searchLock) {
            val maxCached = if (Runtime.getRuntime().maxMemory() < 280L * 1024L * 1024L) 3 else 6
            while (searchByLang.size >= maxCached) {
                val it = searchByLang.entries.iterator()
                if (it.hasNext()) { it.next(); it.remove() } else break
            }
            searchByLang[code] = out
        }
        return out
    }

    private fun detectLangOrderForQuery(rawQuery: String, appLang: String): Pair<List<String>, List<String>> {
        var hasCyr = false
        var hasAr = false
        var hasHe = false
        var hasKo = false
        var hasZh = false
        var hasLat = false

        var i = 0
        while (i < rawQuery.length) {
            val cp = rawQuery.codePointAt(i)
            i += Character.charCount(cp)
            when (cp) {
                in 0x0400..0x052F -> hasCyr = true
                in 0x0600..0x06FF, in 0x0750..0x077F -> hasAr = true
                in 0x0590..0x05FF -> hasHe = true
                in 0xAC00..0xD7AF, in 0x3130..0x318F -> hasKo = true
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> hasZh = true
                in 0x0041..0x024F, in 0x1E00..0x1EFF -> hasLat = true
            }
        }

        val primary = LinkedHashSet<String>()
        val secondary = LinkedHashSet<String>()

        if (hasCyr) {
            if (appLang in CYRILLIC_LANGS) primary.add(appLang)
            primary.addAll(CYRILLIC_LANGS)
        }
        if (hasAr) primary.add("ar")
        if (hasHe) primary.add("he")
        if (hasKo) primary.add("ko")
        if (hasZh) primary.add("zh")
        if (hasLat) {
            if (appLang in LATIN_LANGS) primary.add(appLang)
            primary.add("en")
            for (l in LATIN_LANGS) {
                if (l !in primary) secondary.add(l)
            }
        }
        if (primary.isEmpty()) {
            primary.add(appLang)
            primary.add("en")
        }
        return primary.toList() to secondary.toList()
    }

    private fun scoreInto(
        items: List<SearchItem>,
        qTokens: List<String>,
        langBonus: Int,
        bestByEmoji: HashMap<String, Int>
    ) {
        for (item in items) {
            var totalScore = 0
            var allMatched = true
            for (qt in qTokens) {
                val cjk = tokenHasCjkOrHangul(qt)
                var bestTokScore = 0
                val kws = item.keywords
                for (i in kws.indices) {
                    val kw = kws[i]
                    val sc = when {
                        kw == qt -> if (i == 0) 120 else 85
                        kw.startsWith(qt) -> if (i == 0) 58 else 36
                        (cjk || qt.length >= 3) && kw.contains(qt) -> if (cjk) 32 else 14
                        else -> 0
                    }
                    if (sc > bestTokScore) bestTokScore = sc
                }
                if (bestTokScore == 0) {
                    allMatched = false
                    break
                }
                totalScore += bestTokScore
            }
            if (allMatched) {
                val finalSc = totalScore + langBonus
                val prev = bestByEmoji[item.emoji] ?: 0
                if (finalSc > prev) bestByEmoji[item.emoji] = finalSc
            }
        }
    }

    fun search(ctx: Context, rawQuery: String, limit: Int = 48): List<String> {
        val q = normQuery(rawQuery)
        if (q.isEmpty()) return emptyList()
        val qTokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (qTokens.isEmpty()) return emptyList()

        val appLang = I18n.currentCode()
        val (primaryLangs, secondaryLangs) = detectLangOrderForQuery(rawQuery, appLang)
        val bestByEmoji = HashMap<String, Int>(96)

        for (code in primaryLangs) {
            val bonus = if (code == appLang) 12 else if (code == "en") 4 else 0
            val tokens = if (code == "eo") {
                normQuery(rawQuery, expandEoDigraphs = true).split(Regex("\\s+")).filter { it.isNotEmpty() }
            } else qTokens
            scoreInto(loadLangPack(ctx, code), tokens, bonus, bestByEmoji)
        }

        // If typing in another Latin language (e.g. German/Spanish/Esperanto while UI is Russian), search all remaining Latin packs!
        if (secondaryLangs.isNotEmpty() && bestByEmoji.size < 8) {
            for (code in secondaryLangs) {
                val tokens = if (code == "eo") {
                    normQuery(rawQuery, expandEoDigraphs = true).split(Regex("\\s+")).filter { it.isNotEmpty() }
                } else qTokens
                scoreInto(loadLangPack(ctx, code), tokens, 0, bestByEmoji)
            }
        }

        if (bestByEmoji.isEmpty()) return emptyList()
        return bestByEmoji.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    fun emojisFor(ctx: Context, categoryId: String, recents: List<String>): List<String> {
        ensureLoaded(ctx)
        if (categoryId == "recents") return recents
        return byCategory[categoryId] ?: emptyList()
    }

    fun skinToneVariants(emoji: String): List<String>? {
        val base = emoji.replace("\uFE0F", "")
        if (emoji !in SKIN_TONE_BASES && base !in SKIN_TONE_BASES) return null
        val out = ArrayList<String>(6)
        out.add(emoji)
        for (tone in TONES) {
            out.add(base + tone)
        }
        return out
    }
}
