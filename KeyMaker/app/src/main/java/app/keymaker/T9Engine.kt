package app.keymaker

import android.content.Context
import java.text.Normalizer
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sqrt

class TouchTap(
    val ch: Char,
    val nx: Float,
    val ny: Float
)

class T9Result(
    val suggestions: List<String>,
    val autoCorrect: String? = null,
    val literalTyped: String? = null,
    val replacePrevWord: String? = null,
    val isSnippet: Boolean = false
)

class T9Engine(private val ctx: Context, private val store: Store) {

    private val loadExecutor = Executors.newSingleThreadExecutor()

    @Volatile private var snapshot: IndexSnapshot? = null
    @Volatile private var loadedVersion: Long = -1L
    @Volatile private var loadedDictSig: String = ""
    @Volatile private var loading = false
    @Volatile private var pendingReload = false

    private val learnedWords = HashMap<String, Int>()
    private val learnedBigrams = HashMap<String, HashMap<String, Int>>()
    private val learnedTrigrams = HashMap<String, HashMap<String, Int>>()
    private val rejectedWords = HashSet<String>()
    private val contextImmunity = HashSet<String>()
    private val touchCalByKb = HashMap<String, HashMap<Char, TouchCalKey>>()

    private var learnedDirty = false
    private var bigramsDirty = false
    private var trigramsDirty = false
    private var rejectedDirty = false
    private var immunityDirty = false
    private var touchCalDirty = false
    private var learnedLoaded = false

    private val geomLock = Any()
    @Volatile private var activeKbId: String = ""
    @Volatile private var activeDictMode: Int = 0
    @Volatile private var activeDictIds: List<String> = emptyList()
    @Volatile private var activeScriptMask: Int = 0
    private val wordCodePoints = HashSet<Int>()
    private val keyCoords = HashMap<Char, Pair<Float, Float>>()
    private val exactKeyCenters = HashMap<Char, Pair<Float, Float>>()
    private val nearMap = HashMap<Char, HashSet<Char>>()

    private class SeenBuf {
        var arr = IntArray(0)
        var epoch = 0
    }
    private val seenBufLocal = object : ThreadLocal<SeenBuf>() {
        override fun initialValue(): SeenBuf = SeenBuf()
    }

    private class PrimitiveEdgeList(initialCap: Int) {
        var hashes = LongArray(initialCap.coerceAtLeast(64))
        var ids = IntArray(initialCap.coerceAtLeast(64))
        var size = 0

        fun add(h: Long, id: Int) {
            if (size >= hashes.size) {
                val newCap = hashes.size + (hashes.size ushr 1).coerceAtLeast(64)
                hashes = hashes.copyOf(newCap)
                ids = ids.copyOf(newCap)
            }
            hashes[size] = h
            ids[size] = id
            size++
        }
    }

    companion object {
        private const val FNV_OFFSET = -3750763034362895579L
        private const val FNV_PRIME = 1099511628211L

        private val sharedLock = Any()
        @Volatile private var sharedBaseWords: HashMap<String, Int>? = null
        @Volatile private var sharedBaseBigrams: HashMap<String, HashMap<String, Int>>? = null
        @Volatile private var sharedBaseTrigrams: HashMap<String, HashMap<String, Int>>? = null
        private val snapshotCache = LinkedHashMap<String, IndexSnapshot>(4, 0.75f, true)

        private val lowMemDevice: Boolean = Runtime.getRuntime().maxMemory() < 280L * 1024L * 1024L

        fun trimSharedCaches(aggressive: Boolean) {
            synchronized(sharedLock) {
                if (aggressive) {
                    snapshotCache.clear()
                    sharedBaseWords = null
                } else if (snapshotCache.size > 1) {
                    val it = snapshotCache.entries.iterator()
                    while (snapshotCache.size > 1 && it.hasNext()) {
                        it.next()
                        it.remove()
                    }
                }
            }
        }

        private val RU_SUFFIXES = arrayOf(
            "ами", "ями", "ому", "ему", "ого", "его", "ыми", "ими", "ать", "ять", "ить", "еть",
            "уть", "оть", "ешь", "ишь", "ает", "яет", "ует", "ете", "ите", "али", "яли", "или",
            "ели", "оли", "ули", "ова", "ева", "ая", "яя", "ое", "ее", "ые", "ие", "ой", "ей",
            "ый", "ий", "ом", "ем", "ам", "ям", "ах", "ях", "ов", "ев", "ей", "ию", "ия", "ии",
            "ть", "ся", "сь", "ла", "ло", "ли", "ал", "ял", "ил", "ел", "ул", "ол",
            "а", "я", "у", "ю", "е", "и", "ы", "о", "ь"
        )
        private val LAT_SUFFIXES = arrayOf(
            "ingen", "ungen", "ieren", "tions", "ments", "ness", "ment", "tion", "able", "ible",
            "lich", "isch", "heit", "keit", "ing", "ied", "ies", "ers", "est", "ern", "ten",
            "end", "ung", "ed", "er", "es", "en", "em", "st", "te", "ly", "al", "s", "e", "n", "t"
        )
        // Single-letter standalone words (split into two groups: pronoun/conjunction vs prefix-like prepositions)
        private val SINGLE_LETTER_STRONG = hashSetOf("я", "и", "а", "і", "й", "є", "i", "a")
        private val SINGLE_LETTER_PREP = hashSetOf("в", "к", "с", "у", "о", "з", "o", "y", "e", "u", "w", "z")
        private val SINGLE_LETTER_RIGHT = hashSetOf("я", "а", "и", "i", "a")
        // Non-standalone prefixes that should NEVER be torn off as a separate left word
        private val PURE_PREFIXES = hashSetOf(
            "пере", "при", "раз", "рас", "воз", "вос", "вы", "пред", "сверх", "бес", "низ", "нис", "через", "чрез",
            "un", "dis", "pre", "sub", "mis", "non", "ver", "vor", "be", "ge", "er", "ent", "emp", "zer", "re", "co", "de"
        )
        // Words that are BOTH real standalone words AND very frequent prefixes (require strong evidence to split!)
        private val PREFIX_LIKE_WORDS = hashSetOf(
            "по", "на", "за", "от", "до", "об", "из", "со", "во", "ко", "под", "над", "про", "без", "ни", "не", "до",
            "in", "on", "to", "up", "at", "by", "of", "an", "ab", "am", "im", "um", "zu", "ein", "aus", "auf", "mit", "bei"
        )

        private fun hash64(s: String): Long {
            var h = FNV_OFFSET
            for (i in 0 until s.length) {
                h = (h xor s[i].code.toLong()) * FNV_PRIME
            }
            return h
        }

        private fun hash64Skip1(s: String, len: Int, skip: Int): Long {
            var h = FNV_OFFSET
            for (i in 0 until len) {
                if (i == skip) continue
                h = (h xor s[i].code.toLong()) * FNV_PRIME
            }
            return h
        }

        private fun hash64Skip2(s: String, len: Int, skip1: Int, skip2: Int): Long {
            var h = FNV_OFFSET
            for (i in 0 until len) {
                if (i == skip1 || i == skip2) continue
                h = (h xor s[i].code.toLong()) * FNV_PRIME
            }
            return h
        }

        private fun hash64Range(s: String, start: Int, end: Int, skip: Int = -1): Long {
            var h = FNV_OFFSET
            for (i in start until end) {
                if (i == skip) continue
                h = (h xor s[i].code.toLong()) * FNV_PRIME
            }
            return h
        }

        fun stripDiacriticsAndPunct(raw: String): String {
            val low = raw.lowercase()
            val nfd = Normalizer.normalize(low, Normalizer.Form.NFD)
            val sb = StringBuilder(nfd.length)
            for (i in 0 until nfd.length) {
                val c = nfd[i]
                val type = Character.getType(c)
                if (type == Character.NON_SPACING_MARK.toInt() ||
                    type == Character.COMBINING_SPACING_MARK.toInt() ||
                    type == Character.ENCLOSING_MARK.toInt()
                ) continue
                when (c) {
                    '\'', '’', 'ʼ', 'ʹ', '-' -> continue
                    'ё' -> sb.append('е')
                    'ß' -> sb.append("ss")
                    'ł' -> sb.append('l')
                    'ø' -> sb.append('o')
                    'đ' -> sb.append('d')
                    'ı' -> sb.append('i')
                    'æ' -> sb.append("ae")
                    'œ' -> sb.append("oe")
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }

        fun stripDigraphs(s: String): String {
            if (s.length < 2) return s
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                val next = if (i + 1 < s.length) s[i + 1] else '\u0000'
                if (next == 'x' && (c == 'c' || c == 'g' || c == 'h' || c == 'j' || c == 's' || c == 'u')) {
                    sb.append(c)
                    i += 2
                } else if (next == 'e' && (c == 'a' || c == 'o' || c == 'u')) {
                    sb.append(c)
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }

        private fun isPhoneticPair(a: Char, b: Char): Boolean = when (a) {
            'а' -> b == 'о'
            'о' -> b == 'а'
            'е' -> b == 'и' || b == 'ё' || b == 'э' || b == 'я'
            'и' -> b == 'е' || b == 'ы' || b == 'й' || b == 'і' || b == 'ї'
            'ё' -> b == 'е'
            'э' -> b == 'е'
            'я' -> b == 'е'
            'ы' -> b == 'и'
            'й' -> b == 'и'
            'і' -> b == 'и' || b == 'ї'
            'ї' -> b == 'і' || b == 'и'
            'б' -> b == 'п'
            'п' -> b == 'б'
            'в' -> b == 'ф'
            'ф' -> b == 'в'
            'г' -> b == 'к' || b == 'х'
            'к' -> b == 'г'
            'д' -> b == 'т'
            'т' -> b == 'д'
            'ж' -> b == 'ш'
            'ш' -> b == 'ж' || b == 'щ'
            'щ' -> b == 'ш'
            'з' -> b == 'с'
            'с' -> b == 'з' || b == 'ц'
            'ц' -> b == 'с'
            'ъ' -> b == 'ь'
            'ь' -> b == 'ъ'
            'a' -> b == 'ä' || b == 'á' || b == 'à' || b == 'â' || b == 'ã' || b == 'ą'
            'e' -> b == 'é' || b == 'è' || b == 'ê' || b == 'ë' || b == 'ę' || b == 'i'
            'i' -> b == 'í' || b == 'ì' || b == 'î' || b == 'ï' || b == 'ı' || b == 'y' || b == 'e'
            'o' -> b == 'ö' || b == 'ó' || b == 'ò' || b == 'ô' || b == 'õ' || b == 'ő'
            'u' -> b == 'ü' || b == 'ú' || b == 'ù' || b == 'û' || b == 'ű' || b == 'ŭ'
            'c' -> b == 'ç' || b == 'ć' || b == 'ĉ' || b == 'k' || b == 's'
            's' -> b == 'ß' || b == 'ş' || b == 'ś' || b == 'ŝ' || b == 'z'
            'z' -> b == 'ż' || b == 'ź' || b == 's'
            'n' -> b == 'ñ' || b == 'ń'
            'g' -> b == 'ğ' || b == 'ĝ'
            'l' -> b == 'ł'
            'ä' -> b == 'a'
            'ö' -> b == 'o'
            'ü' -> b == 'u'
            'ß' -> b == 's'
            else -> false
        }
    }

    private class DeleteIndex(
        val keys: LongArray,
        val offsets: IntArray,
        val counts: IntArray,
        val values: IntArray,
        val mask: Int
    ) {
        fun collect(h: Long, outIds: MutableList<Int>, seenEpoch: IntArray, epoch: Int, limit: Int) {
            if (keys.isEmpty()) return
            var slot = (h xor (h ushr 33)).toInt() and mask
            while (true) {
                val k = keys[slot]
                if (k == 0L) return
                if (k == h) {
                    val off = offsets[slot]
                    val cnt = counts[slot]
                    for (i in 0 until cnt) {
                        val id = values[off + i]
                        if (seenEpoch[id] != epoch) {
                            seenEpoch[id] = epoch
                            outIds.add(id)
                            if (outIds.size >= limit) return
                        }
                    }
                    return
                }
                slot = (slot + 1) and mask
            }
        }
    }

    private class IndexSnapshot(
        val words: Array<String>,
        val freqs: IntArray,
        val authoritative: BooleanArray,
        val exactMap: HashMap<String, Int>,
        val prefixMap: HashMap<String, IntArray>,
        val strippedMap: HashMap<String, IntArray>,
        val del1: DeleteIndex,
        val del2: DeleteIndex,
        val tailDel1: DeleteIndex,
        val ruStems: HashSet<String>,
        val latStems: HashSet<String>,
        val freqP10: Int,
        val freqP20: Int,
        val freqP35: Int,
        val freqP50: Int
    )

    init {
        seedStandardAdjacency()
    }

    private fun seedStandardAdjacency() {
        val rows = listOf(
            "qwertyuiop", "asdfghjkl", "zxcvbnm",
            "qwertzuiopü", "asdfghjklöä", "yxcvbnm",
            "йцукенгшщзхъ", "фывапролджэ", "ячсмитьбюё",
            "йцукенгшщзхї", "фівапролджє", "ячсмитьбю"
        )
        for (row in rows) {
            for (i in row.indices) {
                val a = row[i]
                if (i > 0) addNear(a, row[i - 1])
                if (i + 1 < row.length) addNear(a, row[i + 1])
            }
        }
        val pairs = listOf(
            'q' to 'a', 'w' to 's', 'e' to 'd', 'r' to 'f', 't' to 'g', 'y' to 'h', 'u' to 'j', 'i' to 'k', 'o' to 'l', 'p' to 'l',
            'a' to 'z', 's' to 'x', 'd' to 'c', 'f' to 'v', 'g' to 'b', 'h' to 'n', 'j' to 'm',
            'й' to 'ф', 'ц' to 'ы', 'у' to 'в', 'к' to 'а', 'е' to 'п', 'н' to 'р', 'г' to 'о', 'ш' to 'л', 'щ' to 'д', 'з' to 'ж', 'х' to 'э',
            'ф' to 'я', 'ы' to 'ч', 'в' to 'с', 'а' to 'м', 'п' to 'и', 'р' to 'т', 'о' to 'ь', 'л' to 'б', 'д' to 'ю', 'е' to 'ё'
        )
        for ((a, b) in pairs) addNear(a, b)
    }

    private fun addNear(a: Char, b: Char) {
        if (a == b) return
        nearMap.getOrPut(a) { HashSet() }.add(b)
        nearMap.getOrPut(b) { HashSet() }.add(a)
    }

    fun ensureLoaded() {
        val ver = store.t9Version()
        val sig = "$activeDictMode:$activeScriptMask:${activeDictIds.joinToString(",")}"
        if (snapshot != null && loadedVersion == ver && loadedDictSig == sig) return

        val cacheKey = "$ver:$sig"
        val cached = synchronized(sharedLock) { snapshotCache[cacheKey] }
        if (cached != null) {
            snapshot = cached
            loadedVersion = ver
            loadedDictSig = sig
            if (!learnedLoaded) {
                loadExecutor.execute { loadUserDataIfNeeded(ver) }
            }
            return
        }

        if (loading) {
            pendingReload = true
            return
        }
        loading = true
        loadExecutor.execute {
            try {
                performLoadAndBuild(ver, sig, cacheKey)
            } catch (_: OutOfMemoryError) {
                trimSharedCaches(aggressive = true)
                Store.trimMemory(aggressive = true)
            } catch (_: Exception) {
            } finally {
                loading = false
                if (pendingReload) {
                    pendingReload = false
                    ensureLoaded()
                }
            }
        }
    }

    private fun loadUserDataIfNeeded(ver: Long) {
        synchronized(learnedWords) {
            if (!learnedLoaded || loadedVersion != ver) {
                learnedWords.clear()
                learnedWords.putAll(store.loadLearnedWords())
                learnedBigrams.clear()
                learnedBigrams.putAll(store.loadLearnedBigrams())
                learnedTrigrams.clear()
                learnedTrigrams.putAll(store.loadLearnedTrigrams())
                rejectedWords.clear()
                rejectedWords.addAll(store.loadRejectedWords())
                contextImmunity.clear()
                contextImmunity.addAll(store.loadContextImmunity())
                touchCalByKb.clear()
                touchCalByKb.putAll(store.loadTouchCalibration())
                learnedLoaded = true
                learnedDirty = false
                bigramsDirty = false
                trigramsDirty = false
                rejectedDirty = false
                immunityDirty = false
                touchCalDirty = false
            }
        }
    }

    private fun performLoadAndBuild(ver: Long, sig: String, cacheKey: String) {
        val baseWords = loadBaseAsset()
        loadBaseBigramsAsset()
        loadBaseTrigramsAsset()
        loadUserDataIfNeeded(ver)

        val scriptMask = activeScriptMask
        val filterByScript = activeDictMode == 0 && scriptMask != 0 && (scriptMask and Store.SCRIPT_OTHER) == 0

        val merged = HashMap<String, Int>(65536)
        val authSet = HashSet<String>(65536)

        val custom = when (activeDictMode) {
            1 -> store.loadDictWordsForIds(onlyUserCustom = true)
            2 -> store.loadDictWordsForIds(specificIds = activeDictIds.toHashSet())
            else -> store.loadDictWordsForIds(scriptMask = if (filterByScript) scriptMask else 0)
        }

        if (activeDictMode == 0) {
            for ((w, f) in baseWords) {
                if (filterByScript) {
                    val wm = Store.scriptMaskForWord(w)
                    if (wm != 0 && (wm and scriptMask) == 0) continue
                }
                merged[w] = f
                authSet.add(w)
            }
        }

        for ((w, f) in custom) {
            val prev = merged[w] ?: 0
            if (f > prev) merged[w] = f
            authSet.add(w)
        }

        synchronized(learnedWords) {
            for ((w, c) in learnedWords) {
                if (c < 2) continue
                val lf = (25 + c * 28).coerceAtMost(460)
                val prev = merged[w] ?: 0
                if (lf > prev) merged[w] = lf
            }
        }

        if (merged.isEmpty()) {
            for ((w, f) in baseWords) {
                merged[w] = f
                authSet.add(w)
            }
        }

        val snap = buildSnapshot(merged, authSet)
        synchronized(sharedLock) {
            val maxSnapshots = if (lowMemDevice) 1 else 2
            while (snapshotCache.size >= maxSnapshots) {
                val it = snapshotCache.entries.iterator()
                if (it.hasNext()) { it.next(); it.remove() } else break
            }
            snapshotCache[cacheKey] = snap
        }
        snapshot = snap
        loadedVersion = ver
        loadedDictSig = sig
    }

    private fun buildSnapshot(
        merged: HashMap<String, Int>,
        authSet: HashSet<String>
    ): IndexSnapshot {
        val entries = merged.entries.sortedByDescending { it.value }
        val n = entries.size
        val words = Array(n) { entries[it].key }
        val freqs = IntArray(n) { entries[it].value }
        val authoritative = BooleanArray(n) { entries[it].key in authSet }
        val exactMap = HashMap<String, Int>((n * 1.35f).toInt().coerceAtLeast(16))
        val prefixLists = HashMap<String, MutableList<Int>>(minOf(n, 32000))
        val strippedLists = HashMap<String, MutableList<Int>>(minOf(n, 48000))
        val ruStems = HashSet<String>(12288)
        val latStems = HashSet<String>(12288)

        val del1Cap = if (lowMemDevice) 65000 else 110000
        val del2Cap = if (lowMemDevice) 14000 else 24000
        val tailCap = if (lowMemDevice) 18000 else 36000
        val stemCap = if (lowMemDevice) 40000 else 75000

        val d1Edges = PrimitiveEdgeList(minOf(n, del1Cap) * 7)
        val d2Edges = PrimitiveEdgeList(minOf(n, del2Cap) * 14)
        val tailEdges = PrimitiveEdgeList(minOf(n, tailCap) * 6)
        var tailIndexed = 0

        for (id in 0 until n) {
            val w = words[id]
            exactMap[w] = id
            val len = w.length

            if (id < stemCap && authoritative[id]) indexStemsInto(w, ruStems, latStems)

            val stripped = stripDiacriticsAndPunct(w)
            if (stripped.length >= 2 && stripped != w) {
                val sl = strippedLists.getOrPut(stripped) { ArrayList(2) }
                if (sl.size < 4) sl.add(id)
            }

            val maxP = minOf(3, len)
            for (pLen in 1..maxP) {
                val p = w.substring(0, pLen)
                val list = prefixLists.getOrPut(p) { ArrayList(10) }
                if (list.size < 10) list.add(id)
            }

            if (id < del1Cap && len in 2..24) {
                val d1Len = minOf(len, 16)
                for (i in 0 until d1Len) {
                    val h = hash64Skip1(w, d1Len, i)
                    d1Edges.add(if (h == 0L) 1L else h, id)
                }
            }

            if (len >= 10 && tailIndexed < tailCap) {
                tailIndexed++
                val tStart = len - 8
                val fullTail = hash64Range(w, tStart, len, -1)
                tailEdges.add(if (fullTail == 0L) 1L else fullTail, id)
                for (i in tStart until len) {
                    val h = hash64Range(w, tStart, len, i)
                    tailEdges.add(if (h == 0L) 1L else h, id)
                }
            }

            if (id < del2Cap && len in 4..12) {
                val d2Len = minOf(len, 10)
                for (i in 0 until d2Len) {
                    for (j in i + 1 until d2Len) {
                        val h = hash64Skip2(w, d2Len, i, j)
                        d2Edges.add(if (h == 0L) 1L else h, id)
                    }
                }
            }
        }

        val prefixMap = HashMap<String, IntArray>(prefixLists.size)
        for ((k, v) in prefixLists) prefixMap[k] = v.toIntArray()
        prefixLists.clear()

        val strippedMap = HashMap<String, IntArray>(strippedLists.size)
        for ((k, v) in strippedLists) strippedMap[k] = v.toIntArray()
        strippedLists.clear()

        val del1 = buildDeleteIndexPrimitive(d1Edges, 16)
        val del2 = buildDeleteIndexPrimitive(d2Edges, 10)
        val tailDel1 = buildDeleteIndexPrimitive(tailEdges, 12)

        fun pctFreq(p: Float): Int =
            if (n == 0) 0 else freqs[((n - 1) * p).toInt().coerceIn(0, n - 1)]

        return IndexSnapshot(
            words = words,
            freqs = freqs,
            authoritative = authoritative,
            exactMap = exactMap,
            prefixMap = prefixMap,
            strippedMap = strippedMap,
            del1 = del1,
            del2 = del2,
            tailDel1 = tailDel1,
            ruStems = ruStems,
            latStems = latStems,
            freqP10 = pctFreq(0.10f),
            freqP20 = pctFreq(0.20f),
            freqP35 = pctFreq(0.35f),
            freqP50 = pctFreq(0.50f)
        )
    }

    private fun buildDeleteIndexPrimitive(edges: PrimitiveEdgeList, capPerBucket: Int): DeleteIndex {
        val m = edges.size
        if (m == 0) return DeleteIndex(LongArray(0), IntArray(0), IntArray(0), IntArray(0), 0)

        var cap = 16
        val initTarget = (m * 0.85f).toInt().coerceAtLeast(32)
        while (cap < initTarget) cap = cap shl 1
        var mask = cap - 1
        var keys = LongArray(cap)
        var counts = IntArray(cap)
        var lastId = IntArray(cap) { -1 }
        var used = 0

        fun rehash(newCap: Int) {
            val nMask = newCap - 1
            val nKeys = LongArray(newCap)
            val nCounts = IntArray(newCap)
            val nLast = IntArray(newCap) { -1 }
            for (s in keys.indices) {
                val k = keys[s]
                if (k == 0L) continue
                var ns = (k xor (k ushr 33)).toInt() and nMask
                while (nKeys[ns] != 0L) ns = (ns + 1) and nMask
                nKeys[ns] = k
                nCounts[ns] = counts[s]
                nLast[ns] = lastId[s]
            }
            cap = newCap
            mask = nMask
            keys = nKeys
            counts = nCounts
            lastId = nLast
        }

        val eHashes = edges.hashes
        val eIds = edges.ids

        var totalVals = 0
        for (i in 0 until m) {
            val h = eHashes[i]
            val wid = eIds[i]
            if (used * 10 >= cap * 6) rehash(cap shl 1)
            var slot = (h xor (h ushr 33)).toInt() and mask
            while (true) {
                val k = keys[slot]
                if (k == 0L) {
                    keys[slot] = h
                    counts[slot] = 1
                    lastId[slot] = wid
                    used++
                    totalVals++
                    break
                }
                if (k == h) {
                    if (counts[slot] < capPerBucket && lastId[slot] != wid) {
                        counts[slot]++
                        lastId[slot] = wid
                        totalVals++
                    }
                    break
                }
                slot = (slot + 1) and mask
            }
        }

        val offsets = IntArray(cap)
        var cursor = 0
        for (s in 0 until cap) {
            if (keys[s] != 0L) {
                offsets[s] = cursor
                cursor += counts[s]
            }
        }

        val values = IntArray(totalVals)
        val writePos = offsets.copyOf()
        lastId.fill(-1)

        for (i in 0 until m) {
            val h = eHashes[i]
            val wid = eIds[i]
            var slot = (h xor (h ushr 33)).toInt() and mask
            while (keys[slot] != h) slot = (slot + 1) and mask
            val wp = writePos[slot]
            if (wp < offsets[slot] + counts[slot] && lastId[slot] != wid) {
                values[wp] = wid
                writePos[slot] = wp + 1
                lastId[slot] = wid
            }
        }

        return DeleteIndex(keys, offsets, counts, values, mask)
    }

    private fun loadBaseAsset(): HashMap<String, Int> {
        sharedBaseWords?.let { return it }
        val map = HashMap<String, Int>(24000)
        try {
            ctx.assets.open("t9_base.txt").bufferedReader(Charsets.UTF_8).use { br ->
                br.forEachLine { line ->
                    val tab = line.indexOf('\t')
                    if (tab > 0) {
                        val w = line.substring(0, tab).trim().lowercase()
                        val f = line.substring(tab + 1).trim().toIntOrNull() ?: 10
                        if (w.length >= 2) map[w] = f
                    }
                }
            }
        } catch (_: Exception) {
        }
        synchronized(sharedLock) { sharedBaseWords = map }
        return map
    }

    private fun loadBaseBigramsAsset(): HashMap<String, HashMap<String, Int>> {
        sharedBaseBigrams?.let { return it }
        val map = HashMap<String, HashMap<String, Int>>(1500)
        try {
            ctx.assets.open("t9_bigrams.txt").bufferedReader(Charsets.UTF_8).use { br ->
                br.forEachLine { line ->
                    val t1 = line.indexOf('\t')
                    val t2 = if (t1 > 0) line.indexOf('\t', t1 + 1) else -1
                    if (t1 > 0 && t2 > t1 + 1) {
                        val w1 = line.substring(0, t1).trim().lowercase()
                        val w2 = line.substring(t1 + 1, t2).trim().lowercase()
                        val wt = line.substring(t2 + 1).trim().toIntOrNull() ?: 100
                        if (w1.isNotEmpty() && w2.length >= 2) {
                            map.getOrPut(w1) { HashMap() }[w2] = wt
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        synchronized(sharedLock) { sharedBaseBigrams = map }
        return map
    }

    private fun loadBaseTrigramsAsset(): HashMap<String, HashMap<String, Int>> {
        sharedBaseTrigrams?.let { return it }
        val map = HashMap<String, HashMap<String, Int>>(800)
        try {
            ctx.assets.open("t9_trigrams.txt").bufferedReader(Charsets.UTF_8).use { br ->
                br.forEachLine { line ->
                    val parts = line.split('\t')
                    if (parts.size == 4) {
                        val w1 = parts[0].trim().lowercase()
                        val w2 = parts[1].trim().lowercase()
                        val w3 = parts[2].trim().lowercase()
                        val wt = parts[3].trim().toIntOrNull() ?: 250
                        if (w1.isNotEmpty() && w2.isNotEmpty() && w3.length >= 2) {
                            map.getOrPut("$w1 $w2") { HashMap() }[w3] = wt
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        synchronized(sharedLock) { sharedBaseTrigrams = map }
        return map
    }

    private fun isCyrillicWord(w: String): Boolean {
        for (c in w) if (c !in 'а'..'я' && c != 'ё' && c != 'і' && c != 'ї' && c != 'є' && c != 'ґ' && c != '-') return false
        return true
    }

    private fun isLatinWord(w: String): Boolean {
        for (c in w) if (c.code > 0x024F || (!c.isLetter() && c != '\'' && c != '-')) return false
        return true
    }

    private fun indexStemsInto(w: String, ruStems: HashSet<String>, latStems: HashSet<String>) {
        if (w.length < 4) return
        if (isCyrillicWord(w)) {
            if (w.length >= 5) ruStems.add(w)
            for (suf in RU_SUFFIXES) {
                if (w.length - suf.length >= 4 && w.endsWith(suf)) {
                    ruStems.add(w.substring(0, w.length - suf.length))
                    break
                }
            }
        } else if (isLatinWord(w)) {
            if (w.length >= 5) latStems.add(w)
            for (suf in LAT_SUFFIXES) {
                if (w.length - suf.length >= 4 && w.endsWith(suf)) {
                    latStems.add(w.substring(0, w.length - suf.length))
                    break
                }
            }
        }
    }

    private fun isValidRussianOrthography(w: String): Boolean {
        if (w.contains("жы") || w.contains("шы") || w.contains("чя") || w.contains("щя") ||
            w.contains("чю") || w.contains("щю") || w.contains("ыы") || w.contains("йй") || w.contains("ьь")
        ) return false
        for (i in 0 until w.length - 2) {
            if (w[i] == w[i + 1] && w[i + 1] == w[i + 2]) return false
        }
        return true
    }

    private fun isLikelyValidInflection(low: String, snap: IndexSnapshot): Boolean {
        if (low.length < 5) return false
        if (isCyrillicWord(low)) {
            if (!isValidRussianOrthography(low)) return false
            for (suf in RU_SUFFIXES) {
                val stemLen = low.length - suf.length
                if (stemLen >= 4 && low.endsWith(suf)) {
                    if (low.substring(0, stemLen) in snap.ruStems) return true
                }
            }
        } else if (isLatinWord(low)) {
            for (suf in LAT_SUFFIXES) {
                val stemLen = low.length - suf.length
                if (stemLen >= 4 && low.endsWith(suf)) {
                    if (low.substring(0, stemLen) in snap.latStems) return true
                }
            }
        }
        return false
    }

    fun setKeyboard(kb: Keyboard?) {
        synchronized(geomLock) {
            wordCodePoints.clear()
            keyCoords.clear()
            exactKeyCenters.clear()
            nearMap.clear()

            activeKbId = kb?.id ?: ""
            activeDictMode = kb?.t9DictMode ?: 0
            activeDictIds = kb?.t9DictIds?.toList() ?: emptyList()

            if (kb == null) {
                activeScriptMask = 0
                seedStandardAdjacency()
                ensureLoaded()
                return
            }

            val punct = ".,!?;:()[]{}<>\"'«»—–-_/\\|@#$%^&*+=~`0123456789 \t\n"
            val pages = kb.letterPages
            var detectedMask = 0
            if (pages.isNotEmpty()) {
                val p0 = pages[0]
                val charRows = p0.rows.filter { row -> row.none { it.lower == "{SPACE}" || it.lower == "{ENTER}" } && row.isNotEmpty() }
                val totalRows = maxOf(1, charRows.size)
                val pageUnits = maxOf(1f, charRows.maxOfOrNull { r -> r.sumOf { it.weight.toDouble() }.toFloat() } ?: 10f)

                for ((ri, row) in charRows.withIndex()) {
                    val rowSum = row.sumOf { it.weight.toDouble() }.toFloat()
                    var x = ((pageUnits - rowSum).coerceAtLeast(0f)) / 2f
                    val ny = (ri + 0.5f) / totalRows.toFloat()
                    for (k in row) {
                        val nx = (x + k.weight / 2f) / pageUnits
                        x += k.weight
                        val low = k.lower
                        if (low.isNotEmpty() && !Keyboard.isSpecial(low)) {
                            val isSingleDigit = low.length == 1 && low[0] in '0'..'9'
                            if (!isSingleDigit) {
                                collectWordCodePoints(low, punct)
                                detectedMask = detectedMask or Store.scriptMaskForWord(low)
                                if (low.length == 1) {
                                    val ch = low[0].lowercaseChar()
                                    if (ch !in punct && !keyCoords.containsKey(ch)) {
                                        keyCoords[ch] = nx to ny
                                    }
                                }
                            }
                            val up = k.effUpper()
                            if (up.isNotEmpty() && !Keyboard.isSpecial(up)) {
                                collectWordCodePoints(up, punct, skipDigits = true)
                            }
                            for (h in k.hold) {
                                if (h.isNotEmpty() && !Keyboard.isSpecial(h)) {
                                    collectWordCodePoints(h, punct, skipDigits = true)
                                }
                            }
                            for (uh in k.effUpperHold()) {
                                if (uh.isNotEmpty() && !Keyboard.isSpecial(uh)) {
                                    collectWordCodePoints(uh, punct, skipDigits = true)
                                }
                            }
                        }
                    }
                }

                for (pi in 1 until pages.size) {
                    for (row in pages[pi].rows) {
                        for (k in row) {
                            if (k.lower.isNotEmpty() && !Keyboard.isSpecial(k.lower)) {
                                collectWordCodePoints(k.lower, punct, skipDigits = true)
                                detectedMask = detectedMask or Store.scriptMaskForWord(k.lower)
                                collectWordCodePoints(k.effUpper(), punct, skipDigits = true)
                            }
                            for (h in k.hold) {
                                if (h.isNotEmpty() && !Keyboard.isSpecial(h)) collectWordCodePoints(h, punct, skipDigits = true)
                            }
                        }
                    }
                }
            }

            activeScriptMask = detectedMask
            if (keyCoords.isNotEmpty()) {
                rebuildAdjacencyFromCoords()
            } else {
                seedStandardAdjacency()
            }
        }
        ensureLoaded()
    }

    fun updateExactKeyCenters(centers: Map<Char, Pair<Float, Float>>) {
        if (centers.isEmpty()) return
        synchronized(geomLock) {
            exactKeyCenters.clear()
            exactKeyCenters.putAll(centers)
            keyCoords.putAll(centers)
            rebuildAdjacencyFromCoords()
        }
    }

    private fun rebuildAdjacencyFromCoords() {
        nearMap.clear()
        val list = keyCoords.entries.toList()
        for (i in list.indices) {
            val (c1, p1) = list[i]
            for (j in i + 1 until list.size) {
                val (c2, p2) = list[j]
                val dx = p1.first - p2.first
                val dy = (p1.second - p2.second) * 0.60f
                val d = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (d <= 0.175f) addNear(c1, c2)
            }
        }
    }

    private fun collectWordCodePoints(text: String, punct: String, skipDigits: Boolean = false) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val step = Character.charCount(cp)
            val isPunct = cp < 128 && punct.indexOf(cp.toChar()) >= 0
            val isDigit = skipDigits && Character.isDigit(cp)
            if (!isPunct && !isDigit && !Character.isWhitespace(cp)) {
                wordCodePoints.add(cp)
            }
            i += step
        }
    }

    fun isWordChar(cp: Int): Boolean {
        if (Character.isLetter(cp) || cp == '\''.code || cp == '’'.code || cp == '-'.code) return true
        if (cp in 0x0300..0x036F) return true
        return synchronized(geomLock) { cp in wordCodePoints }
    }

    fun extractTrailingWord(beforeCursor: String): String {
        if (beforeCursor.isEmpty()) return ""
        var i = beforeCursor.length
        while (i > 0) {
            val cp = beforeCursor.codePointBefore(i)
            if (!isWordChar(cp)) break
            i -= Character.charCount(cp)
        }
        val raw = beforeCursor.substring(i)
        return raw.trim('-', '\'', '’')
    }

    /**
     * Extracts the raw trailing non-whitespace token before cursor so snippets with symbols/digits
     * (like "@@", "/ok", "!mail", "11", "спс") work reliably in both abc and ?123 modes.
     */
    fun extractTrailingToken(beforeCursor: String): String {
        if (beforeCursor.isEmpty()) return ""
        var i = beforeCursor.length
        while (i > 0) {
            val cp = beforeCursor.codePointBefore(i)
            if (Character.isWhitespace(cp)) break
            i -= Character.charCount(cp)
        }
        return beforeCursor.substring(i)
    }

    fun extractPreviousWord(beforeCursor: String): String =
        extractPreviousTwoWords(beforeCursor).second

    fun extractPreviousTwoWords(beforeCursor: String): Pair<String, String> {
        if (beforeCursor.isEmpty()) return "" to ""
        var i = beforeCursor.length
        while (i > 0) {
            val cp = beforeCursor.codePointBefore(i)
            if (!isWordChar(cp)) break
            i -= Character.charCount(cp)
        }

        fun readPrevWord(): String {
            var sawHardBreak = false
            while (i > 0) {
                val cp = beforeCursor.codePointBefore(i)
                if (isWordChar(cp)) break
                if (cp == '.'.code || cp == '!'.code || cp == '?'.code || cp == '\n'.code || cp == ';'.code) {
                    sawHardBreak = true
                }
                i -= Character.charCount(cp)
            }
            if (sawHardBreak || i <= 0) return ""
            val end = i
            while (i > 0) {
                val cp = beforeCursor.codePointBefore(i)
                if (!isWordChar(cp)) break
                i -= Character.charCount(cp)
            }
            return beforeCursor.substring(i, end).trim('-', '\'', '’')
        }

        val prev1 = readPrevWord()
        if (prev1.isEmpty()) return "" to ""
        val prev2 = readPrevWord()
        return prev2 to prev1
    }

    fun recordTouchCalibration(acceptedWord: String, taps: List<TouchTap>?) {
        val kbId = activeKbId
        if (taps == null || taps.isEmpty() || kbId.isEmpty()) return
        val low = acceptedWord.lowercase()
        if (low.length != taps.size) return
        val centers = synchronized(geomLock) {
            if (exactKeyCenters.isNotEmpty()) HashMap(exactKeyCenters) else HashMap(keyCoords)
        }
        if (centers.isEmpty()) return

        synchronized(learnedWords) {
            val kbMap = touchCalByKb.getOrPut(kbId) { HashMap() }
            for (i in low.indices) {
                val targetCh = low[i]
                val tap = taps[i]
                val center = centers[targetCh] ?: continue
                val dx = tap.nx - center.first
                val dy = tap.ny - center.second
                if (abs(dx) > 0.13f || abs(dy) > 0.13f) continue
                val cal = kbMap.getOrPut(targetCh) { TouchCalKey() }
                val alpha = if (cal.count < 25) 1f / (cal.count + 1f) else 0.04f
                val prevDx = cal.meanDx
                val prevDy = cal.meanDy
                cal.meanDx = (prevDx + alpha * (dx - prevDx)).coerceIn(-0.07f, 0.07f)
                cal.meanDy = (prevDy + alpha * (dy - prevDy)).coerceIn(-0.07f, 0.07f)
                val errX = dx - cal.meanDx
                val errY = dy - cal.meanDy
                cal.varX = (cal.varX * (1f - alpha) + errX * errX * alpha).coerceIn(0.0004f, 0.014f)
                cal.varY = (cal.varY * (1f - alpha) + errY * errY * alpha).coerceIn(0.0004f, 0.014f)
                cal.count = (cal.count + 1).coerceAtMost(5000)
                touchCalDirty = true
            }
        }
    }

    private fun calibratedTapCost(tap: TouchTap, targetCh: Char, useCalibration: Boolean): Float {
        val baseCenter = synchronized(geomLock) {
            exactKeyCenters[targetCh] ?: keyCoords[targetCh]
        } ?: return if (areNear(tap.ch, targetCh)) 0.62f else 1.05f

        val kbId = activeKbId
        val cal = if (useCalibration && kbId.isNotEmpty()) {
            synchronized(learnedWords) { touchCalByKb[kbId]?.get(targetCh) }
        } else null

        val cx = baseCenter.first + (if (cal != null && cal.count >= 4) cal.meanDx else 0f)
        val cy = baseCenter.second + (if (cal != null && cal.count >= 4) cal.meanDy else 0f)

        val dx = tap.nx - cx
        val dy = tap.ny - cy
        val sigX = if (cal != null && cal.count >= 6) sqrt(cal.varX).coerceIn(0.025f, 0.085f) else 0.052f
        val sigY = if (cal != null && cal.count >= 6) sqrt(cal.varY).coerceIn(0.030f, 0.110f) else 0.078f

        val z = hypot((dx / sigX).toDouble(), (dy / sigY).toDouble()).toFloat()
        return when {
            z <= 1.25f -> 0.24f
            z <= 2.10f -> 0.44f
            z <= 3.10f -> 0.72f
            areNear(tap.ch, targetCh) -> 0.78f
            else -> 1.08f
        }
    }

    fun markRejected(rawWord: String, prevWord: String = "") {
        val low = rawWord.trim().lowercase()
        if (low.length < 2) return
        synchronized(learnedWords) {
            if (rejectedWords.add(low)) rejectedDirty = true
            val pLow = prevWord.trim().lowercase()
            if (pLow.isNotEmpty()) {
                if (contextImmunity.add("$pLow\t$low")) immunityDirty = true
            }
        }
    }

    private fun isContextImmune(prevLow: String, wordLow: String): Boolean {
        if (prevLow.isEmpty()) return false
        synchronized(learnedWords) {
            return "$prevLow\t$wordLow" in contextImmunity
        }
    }

    fun learnWord(
        rawWord: String,
        prevWord: String = "",
        weight: Int = 1,
        explicit: Boolean = false,
        prev2Word: String = "",
        taps: List<TouchTap>? = null,
        calibrateTouch: Boolean = true
    ) {
        val low = rawWord.trim().lowercase()
        if (low.length < 2 || low.length > 32) return
        if (low.all { it.isDigit() }) return
        val snap = snapshot
        val p1Low = prevWord.trim().lowercase()
        val p2Low = prev2Word.trim().lowercase()

        if (calibrateTouch && taps != null && (explicit || (snap != null && snap.exactMap.containsKey(low)))) {
            recordTouchCalibration(low, taps)
        }

        synchronized(learnedWords) {
            if (p1Low.isNotEmpty() && p1Low.length <= 24) {
                val bMap = learnedBigrams.getOrPut(p1Low) { HashMap() }
                bMap[low] = (bMap[low] ?: 0) + weight
                bigramsDirty = true
            }
            if (p2Low.isNotEmpty() && p1Low.isNotEmpty() && p2Low.length <= 24 && p1Low.length <= 24) {
                val k12 = "$p2Low $p1Low"
                val tMap = learnedTrigrams.getOrPut(k12) { HashMap() }
                tMap[low] = (tMap[low] ?: 0) + weight
                trigramsDirty = true
            }

            if (snap != null) {
                val existingId = snap.exactMap[low]
                if (existingId != null && snap.authoritative[existingId]) {
                    return
                }
                if (!explicit && low !in rejectedWords && looksLikeTypoOfAuthoritative(low, snap)) {
                    return
                }
            }

            val cur = learnedWords[low] ?: 0
            val add = if (explicit) maxOf(weight, 2) else weight
            learnedWords[low] = cur + add
            learnedDirty = true
        }
    }

    private fun looksLikeTypoOfAuthoritative(low: String, snap: IndexSnapshot): Boolean {
        if (low.length < 3 || low.length > 18) return false
        val cands = collectSymSpellCandidates(low, snap, 24)
        for (id in cands) {
            if (!snap.authoritative[id] || snap.freqs[id] < 110) continue
            val cand = snap.words[id]
            if (abs(cand.length - low.length) > 1) continue
            if (spatialEditDistance(low, cand, null, 0.90f, useCalibration = false) <= 0.85f) return true
        }
        return false
    }

    fun unlearnWord(rawWord: String) {
        val low = rawWord.trim().lowercase()
        if (low.isEmpty()) return
        synchronized(learnedWords) {
            if (learnedWords.remove(low) != null) learnedDirty = true
            if (rejectedWords.remove(low)) rejectedDirty = true
            for ((_, bMap) in learnedBigrams) {
                if (bMap.remove(low) != null) bigramsDirty = true
            }
            for ((_, tMap) in learnedTrigrams) {
                if (tMap.remove(low) != null) trigramsDirty = true
            }
        }
        flushLearned()
    }

    fun flushLearned() {
        var wordsCopy: HashMap<String, Int>? = null
        var bigramsCopy: HashMap<String, HashMap<String, Int>>? = null
        var trigramsCopy: HashMap<String, HashMap<String, Int>>? = null
        var rejCopy: HashSet<String>? = null
        var immCopy: HashSet<String>? = null
        var calCopy: HashMap<String, HashMap<Char, TouchCalKey>>? = null

        synchronized(learnedWords) {
            if (learnedDirty) { wordsCopy = HashMap(learnedWords); learnedDirty = false }
            if (bigramsDirty) {
                bigramsCopy = HashMap<String, HashMap<String, Int>>(learnedBigrams.size).also { m ->
                    for ((k, v) in learnedBigrams) m[k] = HashMap(v)
                }
                bigramsDirty = false
            }
            if (trigramsDirty) {
                trigramsCopy = HashMap<String, HashMap<String, Int>>(learnedTrigrams.size).also { m ->
                    for ((k, v) in learnedTrigrams) m[k] = HashMap(v)
                }
                trigramsDirty = false
            }
            if (rejectedDirty) { rejCopy = HashSet(rejectedWords); rejectedDirty = false }
            if (immunityDirty) { immCopy = HashSet(contextImmunity); immunityDirty = false }
            if (touchCalDirty) {
                calCopy = HashMap<String, HashMap<Char, TouchCalKey>>(touchCalByKb.size).also { m ->
                    for ((kbId, km) in touchCalByKb) {
                        val inner = HashMap<Char, TouchCalKey>(km.size)
                        for ((ch, v) in km) inner[ch] = TouchCalKey(v.meanDx, v.meanDy, v.varX, v.varY, v.count)
                        m[kbId] = inner
                    }
                }
                touchCalDirty = false
            }
        }
        if (wordsCopy == null && bigramsCopy == null && trigramsCopy == null && rejCopy == null && immCopy == null && calCopy == null) return
        loadExecutor.execute {
            wordsCopy?.let { store.saveLearnedWords(it) }
            bigramsCopy?.let { store.saveLearnedBigrams(it) }
            trigramsCopy?.let { store.saveLearnedTrigrams(it) }
            rejCopy?.let { store.saveRejectedWords(it) }
            immCopy?.let { store.saveContextImmunity(it) }
            calCopy?.let { store.saveTouchCalibration(it) }
        }
    }

    private fun bigramWeight(prevLow: String, candLow: String): Int {
        if (prevLow.isEmpty()) return 0
        val bBase = sharedBaseBigrams?.get(prevLow)?.get(candLow) ?: 0
        val bUser = synchronized(learnedWords) { learnedBigrams[prevLow]?.get(candLow) ?: 0 } * 95
        return bBase + bUser
    }

    private fun trigramWeight(prev2Low: String, prev1Low: String, candLow: String): Int {
        if (prev2Low.isEmpty() || prev1Low.isEmpty()) return 0
        val k12 = "$prev2Low $prev1Low"
        val tBase = sharedBaseTrigrams?.get(k12)?.get(candLow) ?: 0
        val tUser = synchronized(learnedWords) { learnedTrigrams[k12]?.get(candLow) ?: 0 } * 150
        return tBase + tUser
    }

    private fun grammarAgreementScore(prev1: String, cand: String): Float {
        if (prev1.isEmpty() || cand.length < 2) return 0f
        return when (prev1) {
            "я" -> when {
                cand.endsWith("ю") || cand.endsWith("у") || cand.endsWith("юсь") || cand.endsWith("усь") -> 2.1f
                cand == "буду" || cand == "могу" || cand == "хочу" || cand == "знаю" || cand == "думаю" || cand == "вижу" || cand == "люблю" -> 2.8f
                cand.endsWith("ешь") || cand.endsWith("ишь") || cand.endsWith("ёшь") -> -3.4f
                cand.endsWith("ете") || cand.endsWith("ите") || cand.endsWith("ёте") -> -3.0f
                cand.endsWith("ем") || cand.endsWith("им") || cand.endsWith("ём") -> -2.2f
                else -> 0f
            }
            "ты", "ти" -> when {
                cand.endsWith("ешь") || cand.endsWith("ишь") || cand.endsWith("ёшь") || cand.endsWith("єш") || cand.endsWith("иш") -> 2.4f
                cand == "будешь" || cand == "можешь" || cand == "хочешь" || cand == "знаешь" || cand == "будеш" || cand == "можеш" -> 2.8f
                cand == "могу" || cand == "хочу" || cand == "знаю" || cand == "буду" || cand == "думаю" -> -3.2f
                cand.endsWith("ете") || cand.endsWith("ите") -> -2.6f
                else -> 0f
            }
            "он", "він" -> when {
                cand == "был" || cand == "був" || cand == "сказал" || cand == "сделал" || cand == "может" || cand == "знает" || cand == "хочет" -> 2.5f
                cand.endsWith("ет") || cand.endsWith("ит") || cand.endsWith("ёт") || cand.endsWith("ить") -> 1.3f
                cand == "была" || cand == "были" || cand == "было" || cand == "була" || cand == "були" -> -3.2f
                cand.endsWith("ешь") || cand.endsWith("ишь") -> -3.4f
                else -> 0f
            }
            "она", "вона" -> when {
                cand == "была" || cand == "була" || cand == "сказала" || cand == "сделала" || cand == "может" || cand == "знает" -> 2.5f
                cand == "был" || cand == "были" || cand == "было" || cand == "був" || cand == "були" -> -3.2f
                cand.endsWith("ешь") || cand.endsWith("ишь") -> -3.4f
                else -> 0f
            }
            "мы", "ми" -> when {
                cand.endsWith("ем") || cand.endsWith("им") || cand.endsWith("ём") || cand.endsWith("ємо") || cand.endsWith("имо") -> 2.2f
                cand == "были" || cand == "були" || cand == "будем" || cand == "можем" || cand == "хотим" || cand == "знаем" -> 2.6f
                cand.endsWith("ешь") || cand.endsWith("ишь") || cand == "могу" || cand == "хочу" -> -3.0f
                else -> 0f
            }
            "вы", "ви" -> when {
                cand.endsWith("ете") || cand.endsWith("ите") || cand.endsWith("ёте") || cand.endsWith("єте") -> 2.2f
                cand == "были" || cand == "були" || cand == "будете" || cand == "можете" || cand == "хотите" || cand == "знаете" -> 2.6f
                cand.endsWith("ешь") || cand.endsWith("ишь") -> -3.0f
                else -> 0f
            }
            "они", "вони" -> when {
                cand.endsWith("ют") || cand.endsWith("ут") || cand.endsWith("ят") || cand.endsWith("ат") || cand.endsWith("ють") -> 2.0f
                cand == "были" || cand == "були" || cand == "будут" || cand == "могут" || cand == "хотят" || cand == "знают" -> 2.6f
                cand == "был" || cand == "была" || cand == "было" -> -3.0f
                else -> 0f
            }
            "ich" -> when {
                cand == "bin" || cand == "habe" || cand == "kann" || cand == "will" || cand == "muss" || cand == "möchte" || cand == "werde" || cand == "weiß" -> 3.0f
                cand.endsWith("e") && cand.length >= 4 -> 1.1f
                cand == "bist" || cand == "hast" || cand == "kannst" || cand == "willst" || cand == "musst" || cand == "seid" || cand == "sind" -> -3.8f
                else -> 0f
            }
            "du" -> when {
                cand == "bist" || cand == "hast" || cand == "kannst" || cand == "willst" || cand == "musst" || cand == "möchtest" || cand == "wirst" || cand == "weißt" -> 3.0f
                cand.endsWith("st") && cand.length >= 4 -> 1.8f
                cand == "bin" || cand == "habe" || cand == "haben" || cand == "sind" || cand == "ist" -> -3.6f
                else -> 0f
            }
            "er", "sie", "es" -> when {
                cand == "ist" || cand == "hat" || cand == "kann" || cand == "will" || cand == "muss" || cand == "wird" || cand == "war" || cand == "gibt" -> 2.6f
                cand == "bin" || cand == "bist" || cand == "hast" || cand == "kannst" -> -3.5f
                else -> 0f
            }
            "wir" -> when {
                cand == "sind" || cand == "haben" || cand == "können" || cand == "wollen" || cand == "müssen" || cand == "werden" || cand == "waren" -> 2.8f
                cand.endsWith("en") && cand.length >= 4 -> 1.2f
                cand == "bin" || cand == "bist" || cand == "hast" || cand == "ist" || cand == "hat" -> -3.4f
                else -> 0f
            }
            "ihr" -> when {
                cand == "seid" || cand == "habt" || cand == "könnt" || cand == "wollt" || cand == "müsst" || cand == "werdet" -> 2.8f
                cand == "bin" || cand == "bist" || cand == "hast" -> -3.2f
                else -> 0f
            }
            "i" -> when {
                cand == "am" || cand == "have" || cand == "was" || cand == "do" || cand == "don't" || cand == "can" || cand == "will" || cand == "would" -> 2.4f
                cand == "is" || cand == "are" || cand == "does" || cand == "has" || cand == "were" -> -3.4f
                else -> 0f
            }
            "you", "we", "they" -> when {
                cand == "are" || cand == "were" || cand == "have" || cand == "do" || cand == "don't" -> 2.2f
                cand == "am" || cand == "is" || cand == "was" || cand == "has" || cand == "does" -> -3.2f
                else -> 0f
            }
            "he", "she", "it" -> when {
                cand == "is" || cand == "was" || cand == "has" || cand == "does" || cand == "doesn't" -> 2.2f
                cand == "am" || cand == "are" || cand == "were" -> -3.2f
                else -> 0f
            }
            "a" -> if (cand[0] in "aeiou") -1.8f else 0.4f
            "an" -> if (cand[0] in "aeiouh") 1.5f else -2.0f
            "yo" -> if (cand == "soy" || cand == "estoy" || cand == "tengo" || cand == "quiero" || cand == "puedo" || cand == "creo") 2.6f else 0f
            "je" -> if (cand == "suis" || cand == "peux" || cand == "veux" || cand == "sais" || cand == "pense" || cand == "dois" || cand == "ne") 2.4f else 0f
            "tu" -> if (cand == "es" || cand == "as" || cand == "peux" || cand == "veux" || cand == "sais" || cand == "sei" || cand == "hai") 2.4f else 0f
            "io" -> if (cand == "sono" || cand == "ho" || cand == "posso" || cand == "voglio" || cand == "penso") 2.5f else 0f
            "eu" -> if (cand == "sou" || cand == "estou" || cand == "tenho" || cand == "quero" || cand == "posso" || cand == "acho" || cand == "não") 2.4f else 0f
            "ja" -> if (cand == "jestem" || cand == "mam" || cand == "mogę" || cand == "chcę" || cand == "wiem" || cand == "myślę") 2.5f else 0f
            "én" -> if (cand == "vagyok" || cand == "tudok" || cand == "akarok" || cand == "nem") 2.4f else 0f
            "ben" -> if (cand == "iyiyim" || cand == "bilmiyorum" || cand == "istiyorum" || cand == "de") 2.4f else 0f
            "mi", "vi", "li", "ŝi", "ĝi", "ni", "ili" -> if (cand.endsWith("as") || cand.endsWith("is") || cand.endsWith("os") || cand.endsWith("us")) 1.5f else 0f
            else -> 0f
        }
    }

    fun predictNextWords(prevWord: String, capitalizeFirst: Boolean = false, prev2Word: String = ""): List<String> {
        val p1 = prevWord.trim().lowercase()
        val p2 = prev2Word.trim().lowercase()
        if (p1.isEmpty()) return emptyList()
        val combined = HashMap<String, Int>()

        if (p2.isNotEmpty()) {
            val k12 = "$p2 $p1"
            sharedBaseTrigrams?.get(k12)?.forEach { (w, wt) -> combined[w] = (combined[w] ?: 0) + wt * 3 }
            synchronized(learnedWords) {
                learnedTrigrams[k12]?.forEach { (w, c) -> combined[w] = (combined[w] ?: 0) + c * 420 }
            }
        }
        sharedBaseBigrams?.get(p1)?.forEach { (w, wt) -> combined[w] = (combined[w] ?: 0) + wt }
        synchronized(learnedWords) {
            learnedBigrams[p1]?.forEach { (w, c) -> combined[w] = (combined[w] ?: 0) + c * 150 }
        }
        if (combined.isEmpty()) return emptyList()
        val sorted = combined.entries.sortedByDescending { it.value }.take(3).map { it.key }
        return if (capitalizeFirst) {
            sorted.map { w -> w.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() } }
        } else {
            sorted
        }
    }

    private fun areNear(a: Char, b: Char): Boolean {
        if (a == b) return true
        return synchronized(geomLock) { nearMap[a]?.contains(b) == true }
    }

    private fun keyDistance(a: Char, b: Char): Float {
        if (a == b) return 0f
        val pair = synchronized(geomLock) {
            val p1 = keyCoords[a]
            val p2 = keyCoords[b]
            if (p1 != null && p2 != null) p1 to p2 else null
        } ?: return if (areNear(a, b)) 0.12f else 0.45f
        val dx = pair.first.first - pair.second.first
        val dy = (pair.first.second - pair.second.second) * 0.60f
        return hypot(dx.toDouble(), dy.toDouble()).toFloat()
    }

    private fun spatialEditDistance(
        a: String,
        b: String,
        taps: List<TouchTap>?,
        maxCost: Float,
        useCalibration: Boolean
    ): Float {
        val la = a.length
        val lb = b.length
        if (abs(la - lb) > 3) return maxCost + 1f
        val dp = Array(la + 1) { FloatArray(lb + 1) }
        for (i in 0..la) dp[i][0] = i.toFloat()
        for (j in 0..lb) dp[0][j] = j.toFloat()

        val useTaps = taps != null && taps.size == la
        for (i in 1..la) {
            var rowMin = Float.MAX_VALUE
            val ca = a[i - 1]
            val tap = if (useTaps) taps!![i - 1] else null
            for (j in 1..lb) {
                val cb = b[j - 1]
                val subCost = when {
                    ca == cb -> 0f
                    isPhoneticPair(ca, cb) -> 0.42f
                    tap != null -> calibratedTapCost(tap, cb, useCalibration)
                    else -> {
                        val d = keyDistance(ca, cb)
                        when {
                            d <= 0.115f -> 0.34f
                            d <= 0.175f -> 0.56f
                            else -> 1.05f
                        }
                    }
                }
                val delCost = if (i >= 2 && ca == a[i - 2]) 0.30f else 0.88f
                val insCost = if (j >= 2 && cb == b[j - 2]) 0.32f else 0.88f

                var best = minOf(
                    dp[i - 1][j] + delCost,
                    dp[i][j - 1] + insCost,
                    dp[i - 1][j - 1] + subCost
                )
                if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) {
                    val tr = dp[i - 2][j - 2] + 0.38f
                    if (tr < best) best = tr
                }
                dp[i][j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > maxCost + 0.45f) return maxCost + 1f
        }
        return dp[la][lb]
    }

    private fun collectSymSpellCandidates(low: String, snap: IndexSnapshot, limit: Int): ArrayList<Int> {
        val n = snap.words.size
        val buf = seenBufLocal.get()!!
        if (buf.arr.size < n) buf.arr = IntArray(n)
        buf.epoch++
        if (buf.epoch == Int.MAX_VALUE) {
            buf.arr.fill(0)
            buf.epoch = 1
        }
        val seenEpoch = buf.arr
        val ep = buf.epoch
        val out = ArrayList<Int>(limit)

        val len = low.length
        val d1Len = minOf(len, 16)
        val fullH = hash64(if (len <= 16) low else low.substring(0, 16))
        val safeFull = if (fullH == 0L) 1L else fullH

        val stripped = stripDiacriticsAndPunct(low)
        snap.strippedMap[stripped]?.let { arr ->
            for (id in arr) {
                if (seenEpoch[id] != ep) {
                    seenEpoch[id] = ep
                    out.add(id)
                }
            }
        }
        val digStripped = stripDigraphs(stripped)
        if (digStripped != stripped) {
            snap.strippedMap[digStripped]?.let { arr ->
                for (id in arr) {
                    if (seenEpoch[id] != ep) {
                        seenEpoch[id] = ep
                        out.add(id)
                    }
                }
            }
        }

        snap.del1.collect(safeFull, out, seenEpoch, ep, limit)
        if (d1Len >= 2) {
            for (i in 0 until d1Len) {
                val h = hash64Skip1(low, d1Len, i)
                val sh = if (h == 0L) 1L else h
                snap.exactMap[low.removeRange(i, i + 1)]?.let { id ->
                    if (seenEpoch[id] != ep) { seenEpoch[id] = ep; out.add(id) }
                }
                snap.del1.collect(sh, out, seenEpoch, ep, limit)
                if (out.size >= limit) return out
            }
        }

        if (len >= 9 && out.size < limit) {
            val tStart = maxOf(0, len - 8)
            val fullTail = hash64Range(low, tStart, len, -1)
            snap.tailDel1.collect(if (fullTail == 0L) 1L else fullTail, out, seenEpoch, ep, limit)
            for (i in tStart until len) {
                val h = hash64Range(low, tStart, len, i)
                snap.tailDel1.collect(if (h == 0L) 1L else h, out, seenEpoch, ep, limit)
                if (out.size >= limit) return out
            }
        }

        val d2Len = minOf(len, 10)
        if (len >= 4 && out.size < limit) {
            snap.del2.collect(safeFull, out, seenEpoch, ep, limit)
            for (i in 0 until d2Len) {
                val h = hash64Skip1(low, d2Len, i)
                snap.del2.collect(if (h == 0L) 1L else h, out, seenEpoch, ep, limit)
                if (out.size >= limit) return out
            }
            for (i in 0 until d2Len) {
                for (j in i + 1 until d2Len) {
                    val h = hash64Skip2(low, d2Len, i, j)
                    snap.del2.collect(if (h == 0L) 1L else h, out, seenEpoch, ep, limit)
                    if (out.size >= limit) return out
                }
            }
        }

        return out
    }

    private class SplitCandidate(
        val text: String,
        val score: Float,
        val highConfidence: Boolean
    )

    /**
     * Precision missed-space splitter:
     * - Scale-invariant across both built-in base dict and 50k frequency packs (uses dictionary percentiles).
     * - Prevents false splits of prefixed words (по-, на-, за-, пере-, при-, раз-, un-, ver-, etc.).
     * - Reliably splits real concatenated pairs ("дваслова" -> "два слова", "незнаю" -> "не знаю",
     *   "ядумаю" -> "я думаю", "какдела" -> "как дела", "ещераз" -> "ещё раз", "helloworld" -> "hello world").
     */
    private fun findMissedSpaceSplit(low: String, prev1Low: String, snap: IndexSnapshot): SplitCandidate? {
        val len = low.length
        if (len < 4 || len > 26) return null

        val p10 = snap.freqP10.coerceAtLeast(1)
        val p20 = snap.freqP20.coerceAtLeast(1)
        val p35 = snap.freqP35.coerceAtLeast(1)
        val p50 = snap.freqP50.coerceAtLeast(1)

        fun resolvePart(part: String, allowSingleLeft: Boolean, allowSingleRight: Boolean): Pair<String, Int>? {
            if (part.length == 1) {
                if (allowSingleLeft && (part in SINGLE_LETTER_STRONG || part in SINGLE_LETTER_PREP)) {
                    return part to p10
                }
                if (allowSingleRight && part in SINGLE_LETTER_RIGHT) {
                    return part to p10
                }
                return null
            }
            val exactId = snap.exactMap[part]
            if (exactId != null && snap.authoritative[exactId]) {
                return snap.words[exactId] to snap.freqs[exactId]
            }
            // Allow diacritic-stripped match (e.g. "ещераз" -> "ещё раз")
            val stripped = stripDiacriticsAndPunct(part)
            val sIds = snap.strippedMap[stripped]
            if (sIds != null) {
                for (sid in sIds) {
                    if (snap.authoritative[sid]) {
                        return snap.words[sid] to snap.freqs[sid]
                    }
                }
            }
            return null
        }

        var best: SplitCandidate? = null
        for (cut in 1 until len) {
            val rawL = low.substring(0, cut)
            val rawR = low.substring(cut)
            if (rawL in PURE_PREFIXES) continue

            val resL = resolvePart(rawL, allowSingleLeft = true, allowSingleRight = false) ?: continue
            val resR = resolvePart(rawR, allowSingleLeft = false, allowSingleRight = true) ?: continue
            val (wL, fL) = resL
            val (wR, fR) = resR

            val bi = bigramWeight(wL, wR)
            val prevBi = if (prev1Low.isNotEmpty()) bigramWeight(prev1Low, wL) else 0
            val gramLR = grammarAgreementScore(wL, wR)
            val hasStrongBigram = bi >= 80
            val hasAnyBigram = bi > 0

            // Strict guardrails against false splits of real/prefixed words:
            var highConf = false
            when {
                // Case 1: Single-letter right word (e.g. "ктоя" -> "кто я"): ONLY with proven bigram!
                rawR.length == 1 -> {
                    if (!hasAnyBigram || fL < p20) continue
                    highConf = hasStrongBigram
                }
                // Case 2: Single-letter left word
                rawL.length == 1 -> {
                    if (rawR.length < 3) continue
                    if (rawL in SINGLE_LETTER_PREP) {
                        // Prepositions like в/с/к/о/у are also common Russian prefixes -> demand bigram OR top-10% noun/pronoun!
                        if (!hasAnyBigram && fR < p10) continue
                        highConf = hasStrongBigram || (fR >= p10 && gramLR >= 0f && rawR.length >= 4)
                    } else {
                        // Strong standalone pronouns/conjunctions (я, и, а, i, a): e.g. "ядумаю", "язнаю", "iam"
                        if (!hasAnyBigram && fR < p20) continue
                        highConf = hasAnyBigram || (fR >= p10 && gramLR >= 0f)
                    }
                }
                // Case 3: Prefix-like left word (по, на, за, под, про, не, in, on, to, auf, ein...)
                rawL in PREFIX_LIKE_WORDS -> {
                    if (rawR.length < 3 && !hasAnyBigram) continue
                    if (!hasAnyBigram && fR < p20) continue
                    highConf = hasStrongBigram || (hasAnyBigram && fR >= p35) || (rawL == "не" && fR >= p20)
                }
                // Case 4: Two normal words of length >= 2
                else -> {
                    val minLen = minOf(rawL.length, rawR.length)
                    if (minLen == 2) {
                        // 2-letter + word (e.g. "тыгде", "мытут", "онбыл", "данет")
                        if (!hasAnyBigram && (fL < p20 || fR < p20)) continue
                        highConf = hasAnyBigram || (fL >= p10 && fR >= p20 && gramLR >= 0f)
                    } else {
                        // Both words length >= 3 (e.g. "дваслова", "какдела", "приветкак", "добрыйдень", "helloworld")
                        val thresh = if (hasAnyBigram) p50 else p35
                        if (fL < thresh || fR < thresh) continue
                        highConf = hasAnyBigram || (fL >= p20 && fR >= p20) || (minLen >= 4 && fL >= p35 && fR >= p35)
                    }
                }
            }

            // Score on the SAME scale as single-word candidates (average log-freq, not summed!)
            val avgLn = (ln((fL + 1).toDouble()).toFloat() + ln((fR + 1).toDouble()).toFloat()) * 0.5f
            val biBonus = if (bi > 0) ln((bi + 1).toDouble()).toFloat() * 0.90f else 0f
            val prevBonus = if (prevBi > 0) ln((prevBi + 1).toDouble()).toFloat() * 0.55f else 0f
            val lenBalanceBonus = if (rawL.length >= 3 && rawR.length >= 3) 0.55f else 0f
            val splitPenalty = if (highConf) 1.55f else 2.65f
            val sc = avgLn * 1.10f + biBonus + prevBonus + gramLR * 0.60f + lenBalanceBonus - splitPenalty

            if (best == null || sc > best.score) {
                best = SplitCandidate("$wL $wR", sc, highConf)
            }
        }
        return best
    }

    private fun findAccidentalSpaceJoin(prevLow: String, currLow: String, snap: IndexSnapshot): String? {
        if (prevLow.isEmpty() || currLow.isEmpty()) return null
        if (prevLow.length + currLow.length < 4 || prevLow.length + currLow.length > 22) return null
        val prevId = snap.exactMap[prevLow]
        val currId = snap.exactMap[currLow]
        val prevStrong = prevId != null && snap.authoritative[prevId] && snap.freqs[prevId] >= 120
        val currStrong = currId != null && snap.authoritative[currId] && snap.freqs[currId] >= 120
        if (prevStrong && currStrong && bigramWeight(prevLow, currLow) > 0) return null

        val joined = prevLow + currLow
        val jId = snap.exactMap[joined]
        if (jId != null && snap.authoritative[jId] && snap.freqs[jId] >= 120) {
            if (!prevStrong || !currStrong) return snap.words[jId]
        }
        val hyphened = "$prevLow-$currLow"
        val hId = snap.exactMap[hyphened]
        if (hId != null && snap.authoritative[hId] && snap.freqs[hId] >= 140) {
            return snap.words[hId]
        }
        return null
    }

    private fun findLookbackPairFix(
        prev2Low: String,
        prev1Low: String,
        currLow: String,
        snap: IndexSnapshot
    ): String? {
        if (prev1Low.length < 2 || currLow.length < 2) return null
        synchronized(learnedWords) {
            if (prev1Low in rejectedWords) return null
        }
        if (isContextImmune(prev2Low, prev1Low)) return null
        if (bigramWeight(prev1Low, currLow) >= 160 || trigramWeight(prev2Low, prev1Low, currLow) > 0) return null

        val currId = snap.exactMap[currLow] ?: return null
        if (!snap.authoritative[currId]) return null

        val prevCands = collectSymSpellCandidates(prev1Low, snap, 30)
        var bestWord: String? = null
        var bestBoost = 0
        for (id in prevCands) {
            val candPrev = snap.words[id]
            if (candPrev == prev1Low || !snap.authoritative[id]) continue
            if (abs(candPrev.length - prev1Low.length) > 1) continue
            val d = spatialEditDistance(prev1Low, candPrev, null, 0.72f, useCalibration = false)
            if (d > 0.68f) continue
            val bi = bigramWeight(candPrev, currLow)
            val tri = trigramWeight(prev2Low, candPrev, currLow)
            val boost = bi + tri * 3
            if (boost >= 500 && boost > bestBoost) {
                bestBoost = boost
                bestWord = candPrev
            }
        }
        return if (bestWord != null) "$bestWord $currLow" else null
    }

    private fun applyCase(typed: String, cand: String): String {
        if (typed.isEmpty() || cand.isEmpty()) return cand
        val letters = typed.filter { it.isLetter() }
        return when {
            letters.length >= 2 && letters.all { it.isUpperCase() } -> cand.uppercase()
            typed[0].isUpperCase() -> cand.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            else -> cand
        }
    }

    fun predict(
        rawWord: String,
        prevWord: String = "",
        taps: List<TouchTap>? = null,
        systemExtras: List<String> = emptyList(),
        systemKnown: Boolean = false,
        prev2Word: String = "",
        cfg: T9Config = T9Config()
    ): T9Result {
        ensureLoaded()
        val typed = rawWord.trim()
        if (typed.isEmpty()) return T9Result(emptyList())
        val low = typed.lowercase()

        val snip = store.lookupSnippet(low)
        if (snip != null) {
            return T9Result(
                suggestions = listOf(snip),
                autoCorrect = snip,
                literalTyped = typed,
                isSnippet = true
            )
        }

        val snap = snapshot ?: return T9Result(emptyList())
        val prev1Low = prevWord.trim().lowercase()
        val prev2Low = prev2Word.trim().lowercase()

        val exactId = snap.exactMap[low]
        val learnedCnt = synchronized(learnedWords) { learnedWords[low] ?: 0 }
        val exactKnown = exactId != null || learnedCnt >= 2 || systemKnown
        val isRejected = synchronized(learnedWords) { low in rejectedWords }
        val isImmuneHere = isRejected || isContextImmune(prev1Low, low)

        var pairReplace: String? = null
        if (cfg.contextRealWord && prev1Low.isNotEmpty()) {
            findAccidentalSpaceJoin(prev1Low, low, snap)?.let { joined ->
                pairReplace = applyCase(prevWord, joined)
            }
        }

        if (cfg.contextRealWord && pairReplace == null && exactKnown && prev1Low.isNotEmpty()) {
            findLookbackPairFix(prev2Low, prev1Low, low, snap)?.let { fixedPair ->
                pairReplace = applyCase(prevWord, fixedPair)
            }
        }

        var diacriticAuto: String? = null
        if (cfg.autoDiacritics && !isImmuneHere && low.length >= 2) {
            val stripped = stripDiacriticsAndPunct(low)
            val candIds = snap.strippedMap[stripped] ?: run {
                val dg = stripDigraphs(stripped)
                if (dg != stripped) snap.strippedMap[dg] else null
            }
            if (candIds != null) {
                var bestDWord: String? = null
                var bestDScore = Float.NEGATIVE_INFINITY
                for (id in candIds) {
                    val w = snap.words[id]
                    if (w == low || !snap.authoritative[id]) continue
                    val freq = snap.freqs[id]
                    val exactFreq = exactId?.let { snap.freqs[it] } ?: 0
                    val ctxBoost = bigramWeight(prev1Low, w) + trigramWeight(prev2Low, prev1Low, w) * 3
                    val validUpgrade = !exactKnown ||
                        (freq >= exactFreq + 18) ||
                        (ctxBoost >= 200 && bigramWeight(prev1Low, low) == 0)
                    if (validUpgrade) {
                        val sc = ln((freq + 1).toDouble()).toFloat() + ln((ctxBoost + 1).toDouble()).toFloat()
                        if (sc > bestDScore) {
                            bestDScore = sc
                            bestDWord = w
                        }
                    }
                }
                if (bestDWord != null) {
                    diacriticAuto = applyCase(typed, bestDWord)
                }
            }
        }

        if (low.length <= 2) {
            val out = ArrayList<String>(4)
            if (diacriticAuto != null) out.add(diacriticAuto)
            val ids = snap.prefixMap[low]
            if (ids != null) {
                for (id in ids) {
                    val w = snap.words[id]
                    if (w == low) continue
                    val cased = applyCase(typed, w)
                    if (out.none { it.equals(cased, ignoreCase = true) }) out.add(cased)
                    if (out.size >= 3) break
                }
            }
            return T9Result(
                suggestions = out,
                autoCorrect = diacriticAuto,
                literalTyped = if (diacriticAuto != null) typed else null,
                replacePrevWord = pairReplace
            )
        }

        val completions = ArrayList<Pair<String, Float>>()
        val pKey = low.substring(0, 3)
        snap.prefixMap[pKey]?.let { ids ->
            for (id in ids) {
                val w = snap.words[id]
                if (w.length > low.length && w.startsWith(low)) {
                    val bi = bigramWeight(prev1Low, w)
                    val tri = trigramWeight(prev2Low, prev1Low, w)
                    val gram = grammarAgreementScore(prev1Low, w)
                    val lenPen = (w.length - low.length) * 0.20f
                    val sc = ln((snap.freqs[id] + 1).toDouble()).toFloat() +
                        (if (bi > 0) ln((bi + 1).toDouble()).toFloat() * 0.7f else 0f) +
                        (if (tri > 0) ln((tri + 1).toDouble()).toFloat() * 1.4f else 0f) +
                        gram * 0.6f - lenPen
                    completions.add(w to sc)
                }
            }
        }
        synchronized(learnedWords) {
            for ((lw, lc) in learnedWords) {
                if (lc >= 2 && lw.length > low.length && lw.startsWith(low) && !snap.exactMap.containsKey(lw)) {
                    val lf = (25 + lc * 28).coerceAtMost(460)
                    val sc = ln((lf + 1).toDouble()).toFloat() - (lw.length - low.length) * 0.20f
                    completions.add(lw to sc)
                }
            }
        }
        completions.sortByDescending { it.second }

        if (exactKnown) {
            var realWordAuto: String? = diacriticAuto
            val ranked = ArrayList<String>(4)
            if (diacriticAuto != null) ranked.add(diacriticAuto)

            if (cfg.contextRealWord && realWordAuto == null && !isImmuneHere && (prev1Low.isNotEmpty() || prev2Low.isNotEmpty())) {
                val typedBi = bigramWeight(prev1Low, low)
                val typedTri = trigramWeight(prev2Low, prev1Low, low)
                val typedGram = grammarAgreementScore(prev1Low, low)
                val typedCtxScore = typedBi + typedTri * 3

                if (typedCtxScore < 80 || typedGram < -1.5f) {
                    val nearIds = collectSymSpellCandidates(low, snap, 32)
                    var bestRw: String? = null
                    var bestRwMargin = 0f
                    for (id in nearIds) {
                        val cand = snap.words[id]
                        if (cand == low || !snap.authoritative[id]) continue
                        if (abs(cand.length - low.length) > 1) continue
                        val dist = spatialEditDistance(low, cand, taps, 0.72f, useCalibration = cfg.touchCalibration)
                        if (dist > 0.68f) continue
                        val cBi = bigramWeight(prev1Low, cand)
                        val cTri = trigramWeight(prev2Low, prev1Low, cand)
                        val cGram = grammarAgreementScore(prev1Low, cand)
                        val cCtx = cBi + cTri * 3
                        val margin = (if (cCtx > 0) ln((cCtx + 1).toDouble()).toFloat() * 2.2f else 0f) +
                            (cGram - typedGram) * 1.6f - dist * 4.5f
                        if ((cCtx >= 360 || (cGram >= 2.0f && typedGram <= -2.0f)) && margin > 4.2f && margin > bestRwMargin) {
                            bestRwMargin = margin
                            bestRw = cand
                        }
                    }
                    if (bestRw != null) {
                        val cased = applyCase(typed, bestRw)
                        realWordAuto = cased
                        if (ranked.none { it.equals(cased, ignoreCase = true) }) ranked.add(0, cased)
                    }
                }
            }

            if (pairReplace != null && ranked.none { it.equals(pairReplace, ignoreCase = true) }) {
                ranked.add(0, pairReplace!!)
            }
            for ((w, _) in completions) {
                val cased = applyCase(typed, w)
                if (ranked.none { it.equals(cased, ignoreCase = true) }) ranked.add(cased)
                if (ranked.size >= 3) break
            }
            return T9Result(
                suggestions = ranked.take(3),
                autoCorrect = realWordAuto,
                literalTyped = if (realWordAuto != null) typed else null,
                replacePrevWord = pairReplace
            )
        }

        val scored = ArrayList<Triple<String, Float, Float>>()
        val seenWords = HashSet<String>()
        val maxCost = if (low.length <= 4) 1.30f else if (low.length <= 7) 1.95f else 2.60f
        val symIds = collectSymSpellCandidates(low, snap, 88)

        fun evaluateCandidateId(id: Int) {
            val cand = snap.words[id]
            if (cand == low || !seenWords.add(cand)) return
            val isStrippedMatch = stripDiacriticsAndPunct(cand) == stripDiacriticsAndPunct(low)
            val dist = if (isStrippedMatch) {
                0.14f
            } else {
                spatialEditDistance(low, cand, taps, maxCost, useCalibration = cfg.touchCalibration)
            }
            if (dist > maxCost) return

            val freqScore = ln((snap.freqs[id] + 1).toDouble()).toFloat() * 1.15f
            val bi = bigramWeight(prev1Low, cand)
            val tri = trigramWeight(prev2Low, prev1Low, cand)
            val ctxScore = (if (bi > 0) ln((bi + 1).toDouble()).toFloat() * 1.25f else 0f) +
                (if (tri > 0) ln((tri + 1).toDouble()).toFloat() * 2.20f else 0f)
            val gramScore = grammarAgreementScore(prev1Low, cand) * 1.05f
            val prefixBonus = if (cand[0] == low[0]) 0.85f else if (areNear(low[0], cand[0])) 0.25f else 0f
            val authBonus = if (snap.authoritative[id]) 0.70f else 0f

            val total = freqScore + ctxScore + gramScore + prefixBonus + authBonus - dist * 5.65f
            scored.add(Triple(cand, total, dist))
        }

        for (id in symIds) evaluateCandidateId(id)

        val overlayHits = ArrayList<Pair<String, Int>>()
        synchronized(learnedWords) {
            for ((lw, lc) in learnedWords) {
                if (lc >= 2 && abs(lw.length - low.length) <= 1 && !snap.exactMap.containsKey(lw)) {
                    overlayHits.add(lw to lc)
                }
            }
        }
        for ((lw, lc) in overlayHits) {
            if (lw == low || !seenWords.add(lw)) continue
            val dist = spatialEditDistance(low, lw, taps, minOf(maxCost, 1.15f), useCalibration = cfg.touchCalibration)
            if (dist <= minOf(maxCost, 1.15f)) {
                val lf = (25 + lc * 28).coerceAtMost(460)
                val bi = bigramWeight(prev1Low, lw)
                val tri = trigramWeight(prev2Low, prev1Low, lw)
                val ctxScore = (if (bi > 0) ln((bi + 1).toDouble()).toFloat() * 1.25f else 0f) +
                    (if (tri > 0) ln((tri + 1).toDouble()).toFloat() * 2.20f else 0f)
                val total = ln((lf + 1).toDouble()).toFloat() * 1.15f + ctxScore - dist * 5.65f
                scored.add(Triple(lw, total, dist))
            }
        }

        for (rawEx in systemExtras) {
            val ex = rawEx.trim().lowercase()
            if (ex.length < 2 || ex == low || !seenWords.add(ex)) continue
            val dist = spatialEditDistance(low, ex, taps, maxCost, useCalibration = cfg.touchCalibration)
            if (dist > maxCost) continue
            val dictId = snap.exactMap[ex]
            val freq = if (dictId != null) snap.freqs[dictId] else 100
            val bi = bigramWeight(prev1Low, ex)
            val tri = trigramWeight(prev2Low, prev1Low, ex)
            val ctxScore = (if (bi > 0) ln((bi + 1).toDouble()).toFloat() * 1.25f else 0f) +
                (if (tri > 0) ln((tri + 1).toDouble()).toFloat() * 2.20f else 0f)
            val gramScore = grammarAgreementScore(prev1Low, ex) * 1.05f
            val total = ln((freq + 1).toDouble()).toFloat() * 1.10f + ctxScore + gramScore + 0.35f - dist * 5.65f
            scored.add(Triple(ex, total, dist))
        }

        scored.sortByDescending { it.second }
        val bestSingleDist = scored.firstOrNull()?.third ?: 99f
        val likelyValidInflection = isLikelyValidInflection(low, snap)

        // Only evaluate missed-space split if the typed word is NOT a valid inflection and NOT a close 1-typo word!
        val splitCand = if (!likelyValidInflection && bestSingleDist > 0.85f) {
            findMissedSpaceSplit(low, prev1Low, snap)
        } else null

        if (splitCand != null) {
            scored.add(Triple(splitCand.text, splitCand.score, 0.90f))
            scored.sortByDescending { it.second }
        }

        val finalSugs = ArrayList<String>(4)
        if (pairReplace != null && finalSugs.none { it.equals(pairReplace, ignoreCase = true) }) {
            finalSugs.add(pairReplace!!)
        }
        if (diacriticAuto != null && finalSugs.none { it.equals(diacriticAuto, ignoreCase = true) }) {
            finalSugs.add(diacriticAuto)
        }
        for ((w, _, _) in scored) {
            val cased = applyCase(typed, w)
            if (finalSugs.none { it.equals(cased, ignoreCase = true) }) finalSugs.add(cased)
            if (finalSugs.size >= 3) break
        }
        if (finalSugs.size < 3) {
            for ((w, _) in completions) {
                val cased = applyCase(typed, w)
                if (finalSugs.none { it.equals(cased, ignoreCase = true) }) finalSugs.add(cased)
                if (finalSugs.size >= 3) break
            }
        }

        val top = scored.firstOrNull()
        val allowAuto = !isImmuneHere && !likelyValidInflection

        val autoTarget: String? = when {
            !allowAuto -> null
            diacriticAuto != null -> diacriticAuto
            top != null -> {
                val (bestWord, _, bestDist) = top
                val isSplit = bestWord.contains(' ')
                if (isSplit) {
                    if (splitCand != null && splitCand.highConfidence && bestSingleDist > 0.90f) {
                        applyCase(typed, bestWord)
                    } else null
                } else {
                    val bestId = snap.exactMap[bestWord]
                    val bestFreq = bestId?.let { snap.freqs[it] } ?: 90
                    val bestBi = bigramWeight(prev1Low, bestWord)
                    val bestTri = trigramWeight(prev2Low, prev1Low, bestWord)
                    val highConfidence = when {
                        bestDist <= 0.48f -> bestFreq >= 30 || bestBi > 0 || bestTri > 0
                        bestDist <= 0.85f -> bestFreq >= 50 || bestBi >= 100 || bestTri > 0
                        bestDist <= 1.25f -> low.length >= 4 && (bestFreq >= 85 || bestBi >= 150 || bestTri > 0)
                        bestDist <= 1.75f -> low.length >= 6 && (bestFreq >= 120 || bestBi >= 180 || bestTri > 0)
                        else -> false
                    }
                    if (highConfidence) applyCase(typed, bestWord) else null
                }
            }
            else -> null
        }

        return T9Result(
            suggestions = finalSugs.take(3),
            autoCorrect = autoTarget,
            literalTyped = if (finalSugs.isNotEmpty()) typed else null,
            replacePrevWord = pairReplace
        )
    }
}
