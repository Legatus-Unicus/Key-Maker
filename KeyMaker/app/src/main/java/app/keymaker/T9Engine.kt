package app.keymaker

import android.content.Context
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln

class T9Result(
    val suggestions: List<String>,
    val autoCorrect: String?,
    val exactKnown: Boolean
)

class T9Engine(private val ctx: Context, private val store: Store) {
    companion object {
        private const val LEARN_SUGGEST_MIN = 2
        private const val LEARN_AUTOCORRECT_MIN = 4

        private val RU_LEMMA_STRIP = arrayOf(
            "аться", "яться", "еться", "иться", "уться", "ыться",
            "ать", "ять", "еть", "ить", "уть", "ыть", "оть",
            "ый", "ий", "ой", "ая", "яя", "ое", "ее", "ые", "ие",
            "а", "я", "о", "е", "ы", "и", "ь"
        )

        private val RU_INFLECT_MULTI = arrayOf(
            "аться", "яться", "еться", "иться", "уться", "ыться",
            "алась", "алось", "ались", "ялась", "ялось", "ялись",
            "елась", "елось", "елись", "илась", "илось", "ились",
            "аешь", "яешь", "аете", "яете", "айте", "яйте",
            "иями", "иях", "иям", "ием",
            "ого", "его", "ому", "ему", "ыми", "ими", "ами", "ями",
            "ала", "ало", "али", "яла", "яло", "яли",
            "ела", "ело", "ели", "ила", "ило", "или",
            "ула", "уло", "ули", "ыла", "ыло", "ыли",
            "аем", "яем", "ает", "яет", "ают", "яют",
            "ишь", "ите", "ешь", "ёшь", "ете", "ёте",
            "ать", "ять", "еть", "ить", "уть", "ыть",
            "ый", "ий", "ой", "ей", "ёй", "ая", "яя", "ое", "ее", "ые", "ие",
            "ую", "юю", "ым", "им", "ом", "ем", "ём", "ых", "их",
            "ов", "ев", "ёв", "ам", "ям", "ах", "ях", "ью", "ие", "ия", "ию", "ии",
            "ал", "ял", "ел", "ил", "ул", "ыл",
            "аю", "яю", "ат", "ят", "ит", "им", "ет", "ёт", "ем", "ём", "ут", "ют",
            "ай", "ся", "сь", "ав", "ив"
        )

        private const val RU_INFLECT_SINGLE = "аяоеуюыиь"

        private val RU_PREFIXES = arrayOf(
            "пере", "пред", "при", "под", "раз", "рас", "над", "про",
            "вы", "за", "на", "по", "от", "до", "об", "из", "ис"
        )

        private val LAT_INFLECT_MULTI = arrayOf(
            "ings", "ing", "ied", "ies", "ed", "es", "er", "est", "ly",
            "ten", "test", "tet", "en", "em", "st", "te"
        )

        private const val RU_VOWELS_AND_SIGN = "аеёиоуыэюяь"
        private const val TRAILING_INFLECT_CHARS = "аеёиоуыэюяйлмнстхьsdntre"

        private fun isPhoneticPair(a: Char, b: Char): Boolean = when (a) {
            'а' -> b == 'о' || b == 'я'
            'о' -> b == 'а' || b == 'ё'
            'е' -> b == 'и' || b == 'э' || b == 'ё'
            'и' -> b == 'е' || b == 'й'
            'э' -> b == 'е'
            'й' -> b == 'и'
            'ь' -> b == 'ъ'
            'ъ' -> b == 'ь'
            'з' -> b == 'с'
            'с' -> b == 'з'
            'т' -> b == 'д'
            'д' -> b == 'т'
            'б' -> b == 'п'
            'п' -> b == 'б'
            'в' -> b == 'ф'
            'ф' -> b == 'в'
            'г' -> b == 'к'
            'к' -> b == 'г'
            'ж' -> b == 'ш'
            'ш' -> b == 'ж' || b == 'щ'
            'щ' -> b == 'ш'
            'я' -> b == 'а'
            'у' -> b == 'ю'
            'ю' -> b == 'у'
            'ё' -> b == 'е' || b == 'о'
            'i' -> b == 'y'
            'y' -> b == 'i'
            'c' -> b == 'k'
            'k' -> b == 'c'
            's' -> b == 'z'
            'z' -> b == 's'
            else -> false
        }
    }

    private val baseWords = HashMap<String, Int>(21000)
    private val customWords = HashMap<String, Int>()
    private val learnedWords = HashMap<String, Int>()

    private val allWords = HashMap<String, Int>(22000)
    private val byFirstChar = HashMap<Char, MutableList<String>>()
    private val byFirstCharAndLen = HashMap<Long, MutableList<String>>()
    private val ruStems = HashSet<String>(9000)
    private val latStems = HashSet<String>(2000)

    private val keyCoords = HashMap<Char, Pair<Float, Float>>()
    private val adjMap = HashMap<Char, HashSet<Char>>()
    private val kbWordCodePoints = HashSet<Int>()

    private var baseLoaded = false
    private var loadedVersion = -1L
    private var dirtyLearnedCount = 0

    init {
        seedStandardAdjacency()
    }

    private fun seedStandardAdjacency() {
        val groups = listOf(
            listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю"),
            listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        )
        for (grp in groups) {
            val maxLen = grp.maxOf { it.length }.toFloat()
            val localCoords = HashMap<Char, Pair<Float, Float>>()
            grp.forEachIndexed { rIdx, rowStr ->
                val offset = (maxLen - rowStr.length) / 2f
                rowStr.forEachIndexed { cIdx, ch ->
                    localCoords[ch] = (offset + cIdx + 0.5f) to rIdx.toFloat()
                }
            }
            for ((c1, p1) in localCoords) {
                val set = adjMap.getOrPut(c1) { HashSet() }
                for ((c2, p2) in localCoords) {
                    if (c1 != c2 && hypot((p1.first - p2.first).toDouble(), (p1.second - p2.second).toDouble()) <= 1.52) {
                        set.add(c2)
                    }
                }
            }
        }
        adjMap.getOrPut('е') { HashSet() }.add('ё')
        adjMap.getOrPut('ё') { HashSet() }.add('е')
    }

    fun ensureLoaded() {
        if (!baseLoaded) {
            loadBaseAsset()
            baseLoaded = true
        }
        val ver = store.t9Version()
        if (loadedVersion != ver) {
            customWords.clear()
            customWords.putAll(store.loadEnabledCustomDictWords())
            learnedWords.clear()
            learnedWords.putAll(store.loadLearnedWords())
            rebuildIndex()
            loadedVersion = ver
        }
    }

    private fun loadBaseAsset() {
        try {
            ctx.assets.open("t9_base.txt").bufferedReader(Charsets.UTF_8).use { br ->
                br.forEachLine { line ->
                    val tab = line.indexOf('\t')
                    if (tab > 0) {
                        val w = line.substring(0, tab)
                        val freq = line.substring(tab + 1).toIntOrNull() ?: 10
                        if (w.length >= 2) baseWords[w] = freq
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun bucketKey(ch: Char, len: Int): Long =
        (ch.code.toLong() shl 16) or (len.toLong() and 0xFFFFL)

    private fun isCyrillicWord(w: String): Boolean {
        for (c in w) if (c in '\u0400'..'\u04FF') return true
        return false
    }

    private fun isLatinWord(w: String): Boolean {
        for (c in w) if ((c in 'a'..'z') || c in "äöüß") return true
        return false
    }

    private fun isAuthoritativeWord(w: String): Boolean =
        baseWords.containsKey(w) || customWords.containsKey(w)

    private fun isEligibleAutoTarget(w: String): Boolean =
        isAuthoritativeWord(w) || (learnedWords[w] ?: 0) >= LEARN_AUTOCORRECT_MIN

    private fun indexStemsForWord(w: String) {
        if (w.length < 3) return
        if (isCyrillicWord(w)) {
            if (w.last() !in RU_VOWELS_AND_SIGN) {
                ruStems.add(w)
            }
            for (suf in RU_LEMMA_STRIP) {
                if (w.endsWith(suf) && w.length - suf.length >= 3) {
                    ruStems.add(w.substring(0, w.length - suf.length))
                    break
                }
            }
        } else if (isLatinWord(w)) {
            latStems.add(w)
            if (w.endsWith("en") && w.length >= 5) latStems.add(w.substring(0, w.length - 2))
            else if ((w.endsWith("e") || w.endsWith("s")) && w.length >= 4) latStems.add(w.substring(0, w.length - 1))
        }
    }

    private fun isValidRussianOrthography(w: String): Boolean {
        for (i in 0 until w.length - 1) {
            val a = w[i]
            val b = w[i + 1]
            if (b == 'ы' && a in "гкхжчшщ") return false
            if ((b == 'я' || b == 'ю') && a in "чщ") return false
        }
        return true
    }

    private fun isLikelyValidInflection(low: String): Boolean {
        if (allWords.containsKey(low)) return true
        if (low.length < 4) return false

        if (isCyrillicWord(low)) {
            if (!isValidRussianOrthography(low)) return false
            for (suf in RU_INFLECT_MULTI) {
                if (low.endsWith(suf) && low.length - suf.length >= 3) {
                    val stem = low.substring(0, low.length - suf.length)
                    if (stem in ruStems) return true
                }
            }
            if (low.length >= 5 && low.last() in RU_INFLECT_SINGLE) {
                val stem = low.substring(0, low.length - 1)
                if (stem in ruStems && stem.last() !in "аеёиоуыэюяьъ") {
                    return true
                }
            }
            for (pref in RU_PREFIXES) {
                if (low.startsWith(pref) && low.length - pref.length >= 4) {
                    val rest = low.substring(pref.length)
                    if (isAuthoritativeWord(rest)) return true
                }
            }
        } else if (isLatinWord(low)) {
            for (suf in LAT_INFLECT_MULTI) {
                if (low.endsWith(suf) && low.length - suf.length >= 3) {
                    val stem = low.substring(0, low.length - suf.length)
                    if (stem in latStems) return true
                }
            }
        }
        return false
    }

    private fun rebuildIndex() {
        allWords.clear()
        byFirstChar.clear()
        byFirstCharAndLen.clear()
        ruStems.clear()
        latStems.clear()

        for ((w, f) in baseWords) {
            allWords[w] = f
        }
        for ((w, f) in customWords) {
            val boosted = 150 + minOf(f, 500)
            allWords[w] = maxOf(allWords[w] ?: 0, boosted)
        }
        for ((w, f) in learnedWords) {
            if (isAuthoritativeWord(w)) {
                allWords[w] = (allWords[w] ?: 0) + minOf(f * 25, 600)
            } else if (f >= LEARN_SUGGEST_MIN) {
                allWords[w] = 100 + minOf(f * 30, 700)
            }
        }

        for (w in allWords.keys) {
            if (w.length < 2) continue
            addWordToBuckets(w)
            if (isEligibleAutoTarget(w)) {
                indexStemsForWord(w)
            }
        }
    }

    private fun addWordToBuckets(w: String) {
        val c0 = w[0]
        byFirstChar.getOrPut(c0) { ArrayList() }.add(w)
        byFirstCharAndLen.getOrPut(bucketKey(c0, w.length)) { ArrayList() }.add(w)
    }

    fun setKeyboard(kb: Keyboard?) {
        keyCoords.clear()
        adjMap.clear()
        kbWordCodePoints.clear()
        seedStandardAdjacency()
        if (kb == null) return

        val punct = ".,!?;:\"'«»()[]{}<>—–…/\\|@#$%^&*+=~` "
        for (page in kb.letterPages) {
            val charRows = page.rows.filter { !isNavKeyRow(it) && it.isNotEmpty() }
            val pageUnits = maxOf(1f, charRows.maxOfOrNull { r -> r.sumOf { it.weight.toDouble() }.toFloat() } ?: 10f)

            page.rows.forEachIndexed { rIdx, row ->
                if (isNavKeyRow(row) || row.isEmpty()) return@forEachIndexed
                val rowSum = row.sumOf { it.weight.toDouble() }.toFloat()
                val spare = (pageUnits - rowSum).coerceAtLeast(0f)

                var leadEnd = 0
                while (leadEnd < row.size && Keyboard.isSpecial(row[leadEnd].lower)) leadEnd++
                var trailStart = row.size
                while (trailStart > leadEnd && Keyboard.isSpecial(row[trailStart - 1].lower)) trailStart--

                var x = if (leadEnd == 0 && spare > 0.001f) spare / 2f else 0f
                row.forEachIndexed { idx, k ->
                    if (idx == leadEnd && leadEnd > 0 && spare > 0.001f) x += spare / 2f
                    if (idx == trailStart && trailStart < row.size && spare > 0.001f) x += spare / 2f

                    val w = k.weight.coerceAtLeast(0.5f)
                    val cx = x + w / 2f
                    val cy = rIdx.toFloat()
                    x += w

                    if (k.lower.isNotEmpty() && !Keyboard.isSpecial(k.lower)) {
                        val low = k.lower.lowercase()
                        if (low.length == 1 && low[0] !in punct) {
                            keyCoords[low[0]] = cx to cy
                        }
                        collectWordCodePoints(k.lower, punct)
                        if (k.upper.isNotEmpty() && !Keyboard.isSpecial(k.upper)) {
                            collectWordCodePoints(k.upper, punct)
                        }
                        for (h in k.hold) {
                            if (h.isNotEmpty() && !Keyboard.isSpecial(h)) {
                                val hl = h.lowercase()
                                if (hl.length == 1 && hl[0] !in punct && !hl[0].isDigit()) {
                                    keyCoords.putIfAbsent(hl[0], cx to cy)
                                }
                                collectWordCodePoints(h, punct, skipDigits = true)
                            }
                        }
                        if (k.customUpperHold) {
                            for (h in k.upperHold) {
                                if (h.isNotEmpty() && !Keyboard.isSpecial(h)) {
                                    collectWordCodePoints(h, punct, skipDigits = true)
                                }
                            }
                        }
                    }
                }
            }
        }

        val chars = keyCoords.keys.toList()
        for (i in chars.indices) {
            val c1 = chars[i]
            val p1 = keyCoords[c1] ?: continue
            val set = adjMap.getOrPut(c1) { HashSet() }
            for (j in chars.indices) {
                if (i == j) continue
                val c2 = chars[j]
                val p2 = keyCoords[c2] ?: continue
                val dist = hypot((p1.first - p2.first).toDouble(), (p1.second - p2.second).toDouble())
                if (dist <= 1.55) set.add(c2)
            }
        }
    }

    private fun collectWordCodePoints(text: String, punct: String, skipDigits: Boolean = false) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (cp > 0x20 && !(cp < 128 && cp.toChar() in punct) && (!skipDigits || !Character.isDigit(cp))) {
                kbWordCodePoints.add(cp)
                kbWordCodePoints.add(Character.toUpperCase(cp))
                kbWordCodePoints.add(Character.toLowerCase(cp))
            }
            i += Character.charCount(cp)
        }
    }

    fun isWordChar(cp: Int): Boolean {
        if (cp <= 0x20) return false
        if (cp == '\''.code || cp == '’'.code || cp == '-'.code) return true
        val type = Character.getType(cp)
        if (Character.isLetter(cp) || type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()) {
            return true
        }
        return cp in kbWordCodePoints
    }

    fun extractTrailingWord(beforeCursor: String): String {
        if (beforeCursor.isEmpty()) return ""
        var idx = beforeCursor.length
        while (idx > 0) {
            val cp = beforeCursor.codePointBefore(idx)
            if (!isWordChar(cp)) break
            idx -= Character.charCount(cp)
        }
        var word = beforeCursor.substring(idx)
        while (word.isNotEmpty() && (word.startsWith("-") || word.startsWith("'"))) {
            word = word.substring(1)
        }
        return word
    }

    private fun looksLikeTypoOfAuthoritative(low: String): Boolean {
        if (low.length < 3) return false
        val firstChars = LinkedHashSet<Char>()
        firstChars.add(low[0])
        if (low.length >= 2) firstChars.add(low[1])
        adjMap[low[0]]?.let { firstChars.addAll(it) }
        val minLen = maxOf(2, low.length - 1)
        val maxLen = low.length + 1
        val limit = 0.85f
        for (fc in firstChars) {
            for (len in minLen..maxLen) {
                val bucket = byFirstCharAndLen[bucketKey(fc, len)] ?: continue
                for (w in bucket) {
                    if (w == low || !isAuthoritativeWord(w)) continue
                    if (weightedEditDistance(low, w, limit) <= limit) return true
                }
            }
        }
        return false
    }

    fun learnWord(rawWord: String, weightDelta: Int = 1, explicit: Boolean = false) {
        ensureLoaded()
        val w = rawWord.trim().lowercase()
        if (w.length < 2 || w.length > 48) return
        if (w.all { it.isDigit() || it == '-' || it == '\'' }) return

        val known = isAuthoritativeWord(w) || isLikelyValidInflection(w)
        if (!explicit && !known && (learnedWords[w] ?: 0) == 0 && looksLikeTypoOfAuthoritative(w)) {
            return
        }

        val prev = learnedWords[w] ?: 0
        val nextCount = minOf(prev + weightDelta, 10000)
        learnedWords[w] = nextCount

        if (isAuthoritativeWord(w)) {
            allWords[w] = (allWords[w] ?: 0) + 25 * weightDelta
        } else if (explicit || nextCount >= LEARN_SUGGEST_MIN) {
            val wasInAll = allWords.containsKey(w)
            allWords[w] = 100 + minOf(nextCount * 30, 700)
            if (!wasInAll) addWordToBuckets(w)
            if (nextCount >= LEARN_AUTOCORRECT_MIN) indexStemsForWord(w)
        }

        dirtyLearnedCount++
        if (explicit || dirtyLearnedCount >= 4) flushLearned()
    }

    fun unlearnWord(rawWord: String) {
        ensureLoaded()
        val w = rawWord.trim().lowercase()
        if (learnedWords.remove(w) != null) {
            flushLearned()
            rebuildIndex()
            store.bumpT9Version()
            loadedVersion = store.t9Version()
        }
    }

    fun flushLearned() {
        if (dirtyLearnedCount > 0 || learnedWords.isNotEmpty()) {
            store.saveLearnedWords(learnedWords)
            dirtyLearnedCount = 0
        }
    }

    private fun areNear(a: Char, b: Char): Boolean {
        if (a == b) return true
        if ((a == 'е' && b == 'ё') || (a == 'ё' && b == 'е')) return true
        return adjMap[a]?.contains(b) == true
    }

    private fun weightedEditDistance(a: String, b: String, maxCost: Float): Float {
        val m = a.length
        val n = b.length
        if (abs(m - n) * 0.30f > maxCost) return maxCost + 1f

        val d = Array(m + 1) { FloatArray(n + 1) }
        for (i in 0..m) d[i][0] = i * 0.78f
        for (j in 0..n) d[0][j] = j * 0.78f

        for (i in 1..m) {
            var rowMin = Float.MAX_VALUE
            val ca = a[i - 1]
            val isFatFingerExtra = (i > 1 && areNear(ca, a[i - 2])) || (i < m && areNear(ca, a[i]))
            val delCost = if (isFatFingerExtra) 0.32f else 0.76f
            for (j in 1..n) {
                val cb = b[j - 1]
                val isTargetDouble = (j > 1 && b[j - 2] == cb)
                val insCost = if (isTargetDouble) 0.34f else 0.76f
                val subCost = when {
                    ca == cb -> 0f
                    (ca == 'е' && cb == 'ё') || (ca == 'ё' && cb == 'е') -> 0.08f
                    areNear(ca, cb) -> 0.26f
                    isPhoneticPair(ca, cb) -> 0.52f
                    else -> 1.05f
                }
                var best = minOf(
                    d[i - 1][j] + delCost,
                    d[i][j - 1] + insCost,
                    d[i - 1][j - 1] + subCost
                )
                if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) {
                    best = minOf(best, d[i - 2][j - 2] + 0.38f)
                }
                d[i][j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > maxCost) return maxCost + 1f
        }
        return d[m][n]
    }

    private fun applyCase(typed: String, cand: String): String {
        if (typed.isEmpty() || cand.isEmpty()) return cand
        val letters = typed.filter { it.isLetter() }
        if (letters.length >= 2 && letters.all { it.isUpperCase() }) {
            return cand.uppercase()
        }
        if (typed[0].isUpperCase()) {
            return cand.replaceFirstChar { it.uppercaseChar() }
        }
        return cand
    }

    fun predict(
        typed: String,
        systemExtras: List<String> = emptyList(),
        systemKnown: Boolean = false
    ): T9Result {
        ensureLoaded()
        if (typed.isEmpty()) return T9Result(emptyList(), null, false)
        val low = typed.lowercase()

        // Rule: if the word is already spelled properly and exists in Russian / dictionary, NEVER auto-replace it.
        val exactKnown = systemKnown || allWords.containsKey(low) || isLikelyValidInflection(low)

        if (low.length == 1) {
            val bucket = byFirstChar[low[0]] ?: emptyList()
            val top = bucket
                .asSequence()
                .sortedByDescending { allWords[it] ?: 0 }
                .take(3)
                .map { applyCase(typed, it) }
                .toList()
            return T9Result(top, null, exactKnown)
        }

        val prefixScored = ArrayList<Pair<String, Float>>()
        val firstBucket = byFirstChar[low[0]]
        if (firstBucket != null) {
            for (w in firstBucket) {
                if (w.length > low.length && w.startsWith(low)) {
                    val freq = (allWords[w] ?: 1).toFloat()
                    val lenPenalty = (w.length - low.length) * 0.08f
                    val score = 10f - ln((freq + 1f).toDouble()).toFloat() * 0.6f + lenPenalty
                    prefixScored.add(w to score)
                }
            }
        }
        prefixScored.sortBy { it.second }

        val maxCost = when {
            low.length <= 3 -> 0.85f
            low.length == 4 -> 1.15f
            low.length <= 7 -> 1.50f
            else -> 1.85f
        }
        val fuzzyScored = ArrayList<Triple<String, Float, Float>>()

        if (!exactKnown) {
            val firstChars = LinkedHashSet<Char>()
            firstChars.add(low[0])
            if (low.length >= 2) firstChars.add(low[1])
            adjMap[low[0]]?.let { firstChars.addAll(it) }
            if (low[0] == 'е') firstChars.add('ё')
            if (low[0] == 'ё') firstChars.add('е')
            when (low[0]) {
                'а' -> firstChars.add('о')
                'о' -> firstChars.add('а')
                'е' -> firstChars.add('и')
                'и' -> firstChars.add('е')
                'з' -> firstChars.add('с')
                'с' -> firstChars.add('з')
                'т' -> firstChars.add('д')
                'д' -> firstChars.add('т')
                'б' -> firstChars.add('п')
                'п' -> firstChars.add('б')
                'г' -> firstChars.add('к')
                'к' -> firstChars.add('г')
            }

            val maxLenDiff = if (low.length <= 5) 1 else 2
            val minLen = maxOf(2, low.length - maxLenDiff)
            val maxLen = low.length + maxLenDiff
            val lastCh = low.last()

            for (fc in firstChars) {
                for (len in minLen..maxLen) {
                    val bucket = byFirstCharAndLen[bucketKey(fc, len)] ?: continue
                    for (w in bucket) {
                        if (w == low) continue
                        val dist = weightedEditDistance(low, w, maxCost)
                        if (dist <= maxCost) {
                            val freq = (allWords[w] ?: 1).toFloat()
                            val endBonus = if (w.last() == lastCh) 0.06f else 0f
                            val rank = dist - ln((freq + 1f).toDouble()).toFloat() * 0.07f - endBonus
                            fuzzyScored.add(Triple(w, dist, rank))
                        }
                    }
                }
            }
            fuzzyScored.sortBy { it.third }
        }

        val mergedSystem = ArrayList<String>()
        for (s in systemExtras) {
            val sl = s.trim().lowercase()
            if (sl.length >= 2 && sl != low && !sl.contains(' ')) {
                mergedSystem.add(sl)
            }
        }

        var autoWord: String? = null
        val autoThreshold = when {
            low.length <= 3 -> 0.65f
            low.length == 4 -> 0.95f
            low.length <= 7 -> 1.25f
            else -> 1.50f
        }
        if (!exactKnown) {
            val bestFuzzy = fuzzyScored.firstOrNull { isEligibleAutoTarget(it.first) }
            if (bestFuzzy != null && bestFuzzy.second <= autoThreshold) {
                val cand = bestFuzzy.first
                val isInflectShrink = cand.length < low.length &&
                    low.startsWith(cand) &&
                    low.last() in TRAILING_INFLECT_CHARS
                val avoidPrefixShrink = cand.length < low.length &&
                    prefixScored.isNotEmpty() &&
                    bestFuzzy.second >= 0.72f
                if (!isInflectShrink && !avoidPrefixShrink) {
                    autoWord = applyCase(typed, cand)
                }
            } else if (mergedSystem.isNotEmpty()) {
                val sysFirst = mergedSystem.first()
                val dist = weightedEditDistance(low, sysFirst, autoThreshold)
                val isInflectShrink = sysFirst.length < low.length &&
                    low.startsWith(sysFirst) &&
                    low.last() in TRAILING_INFLECT_CHARS
                if (dist <= autoThreshold && !isInflectShrink) {
                    autoWord = applyCase(typed, sysFirst)
                }
            }
        }

        val ordered = LinkedHashSet<String>()
        if (autoWord != null) {
            ordered.add(autoWord)
        }
        for (p in prefixScored.take(4)) {
            if (ordered.size >= 4) break
            ordered.add(applyCase(typed, p.first))
        }
        for (f in fuzzyScored.take(4)) {
            if (ordered.size >= 4) break
            ordered.add(applyCase(typed, f.first))
        }
        for (s in mergedSystem) {
            if (ordered.size >= 4) break
            ordered.add(applyCase(typed, s))
        }

        val list = ordered.take(3).toList()
        return T9Result(list, autoWord, exactKnown)
    }
}
