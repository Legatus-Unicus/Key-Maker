package app.keymaker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.TreeSet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ImportResult(
    val keyboard: Keyboard,
    val importedFont: String?,
    val fontReused: Boolean,
    val missingFont: String?,
    val hasBg: Boolean
)

class BackupPreview(
    val keyboardsCount: Int,
    val fontsCount: Int,
    val customDictsCount: Int,
    val learnedWordsCount: Int,
    val notesCount: Int,
    val bgCount: Int
)

class BackupImportResult(
    val keyboardsCount: Int,
    val fontsCount: Int,
    val dictsCount: Int,
    val notesCount: Int,
    val replaced: Boolean
)

object Cmap {
    private fun u16(b: ByteBuffer, o: Int): Int = b.getShort(o).toInt() and 0xFFFF

    private fun ok(c: Int): Boolean {
        if (c <= 0x20 || c > 0x10FFFF) return false
        if (c in 0x7F..0xA0 || c == 0xAD) return false
        if (c in 0xD800..0xDFFF || c == 0xFFFE || c == 0xFFFF || c == 0xFEFF) return false
        if (c in 0x200B..0x200F || c in 0x2028..0x202F || c in 0x2060..0x206F || c in 0xFE00..0xFE0F) return false
        return true
    }

    fun chars(f: File): List<Int> = try {
        parse(ByteBuffer.wrap(f.readBytes()))
    } catch (e: Exception) {
        emptyList()
    }

    private fun parse(b: ByteBuffer): List<Int> {
        val set = TreeSet<Int>()
        var base = 0
        if (b.getInt(0) == 0x74746366) base = b.getInt(12)
        val n = u16(b, base + 4)
        var cm = -1
        for (i in 0 until n) {
            val r = base + 12 + i * 16
            if (b.getInt(r) == 0x636D6170) cm = b.getInt(r + 8)
        }
        if (cm < 0) return emptyList()
        val num = u16(b, cm + 2)
        for (i in 0 until num) {
            val off = cm + b.getInt(cm + 4 + i * 8 + 4)
            val format = u16(b, off)
            if (format == 4) {
                val segX2 = u16(b, off + 6)
                val seg = segX2 / 2
                val endO = off + 14
                val startO = endO + segX2 + 2
                for (s in 0 until seg) {
                    val e = u16(b, endO + 2 * s)
                    val st = u16(b, startO + 2 * s)
                    if (e < st || e - st > 20000) continue
                    for (c in st..e) if (ok(c)) set.add(c)
                }
            } else if (format == 12) {
                val ng = b.getInt(off + 12)
                for (g in 0 until ng) {
                    val st = b.getInt(off + 16 + g * 12)
                    val e = b.getInt(off + 20 + g * 12)
                    if (e < st || e - st > 70000) continue
                    for (c in st..e) if (ok(c)) set.add(c)
                }
            }
        }
        return set.take(4000)
    }
}

class Store(private val ctx: Context) {
    private val fontsDir = File(ctx.filesDir, "fonts").apply { mkdirs() }
    private val dictsDir = File(ctx.filesDir, "t9_dicts").apply { mkdirs() }
    private val prefs = ctx.getSharedPreferences("keymaker", Context.MODE_PRIVATE)

    companion object {
        private val cache = HashMap<String, Typeface>()
        private val bgCache = HashMap<String, Bitmap>()
    }

    // ---------- fonts ----------
    fun fontNames(): List<String> =
        fontsDir.listFiles()?.filter { it.isFile }?.map { it.name }?.sorted() ?: emptyList()

    fun fontFile(name: String) = File(fontsDir, name)

    fun typeface(name: String?): Typeface? {
        if (name == null) return null
        cache[name]?.let { return it }
        return try {
            val t = Typeface.createFromFile(File(fontsDir, name))
            cache[name] = t
            t
        } catch (e: Exception) {
            null
        }
    }

    fun deleteFont(name: String) {
        File(fontsDir, name).delete()
        cache.remove(name)
        val ns = globalNoteStyle()
        if (ns.font == name) {
            ns.font = null
            saveGlobalNoteStyle(ns)
        }
    }

    fun fontScripts(name: String): List<String> =
        FontLayout.scripts(Cmap.chars(File(fontsDir, name)).toHashSet())

    fun importFont(uri: Uri): String? {
        var name = "font.ttf"
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) name = c.getString(i)
            }
        }
        name = name.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext != "ttf" && ext != "otf" && ext != "ttc") return null
        val f = File(fontsDir, name)
        val stream = ctx.contentResolver.openInputStream(uri) ?: return null
        stream.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        if (Cmap.chars(f).isEmpty()) {
            f.delete()
            return null
        }
        cache.remove(name)
        return name
    }

    fun keyboardFromFont(fontName: String, script: String?): Keyboard {
        val chars = Cmap.chars(File(fontsDir, fontName))
        val k = FontLayout.build(
            fontName.substringBeforeLast('.'),
            fontName,
            chars,
            script,
            globalKeyboardTheme(),
            globalControls(),
            newKeyboardNumberRowMode()
        )
        saveKeyboard(k)
        return k
    }

    // ---------- background images ----------
    fun importBg(kbId: String, uri: Uri): String? {
        return try {
            val dir = File(ctx.filesDir, "bg").apply { mkdirs() }
            val opts = BitmapFactory.Options()
            opts.inJustDecodeBounds = true
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            var sample = 1
            while (opts.outWidth / sample > 1600 || opts.outHeight / sample > 1600) sample *= 2
            val o2 = BitmapFactory.Options()
            o2.inSampleSize = sample
            val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) }
                ?: return null
            val name = kbId + "_" + System.currentTimeMillis() + ".jpg"
            File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            name
        } catch (e: Exception) {
            null
        }
    }

    fun bgBitmap(name: String?): Bitmap? {
        if (name == null) return null
        bgCache[name]?.let { return it }
        val f = File(ctx.filesDir, "bg/" + name)
        if (!f.exists()) return null
        val b = BitmapFactory.decodeFile(f.path) ?: return null
        bgCache[name] = b
        return b
    }

    // ---------- json helpers ----------
    private fun readArr(name: String): JSONArray = try {
        JSONArray(File(ctx.filesDir, name).readText())
    } catch (e: Exception) {
        JSONArray()
    }

    private fun writeArr(name: String, a: JSONArray) {
        File(ctx.filesDir, name).writeText(a.toString())
    }

    private fun keyJson(k: Key): JSONObject {
        val o = JSONObject()
        o.put("l", k.lower)
        o.put("u", k.upper)
        o.put("w", k.weight.toDouble())
        if (k.radius >= 0) o.put("r", k.radius)
        val h = JSONArray()
        for (s in k.hold) h.put(s)
        o.put("h", h)
        if (k.customUpperHold) {
            o.put("cuh", true)
            val uh = JSONArray()
            for (s in k.upperHold) uh.put(s)
            o.put("uh", uh)
        }
        return o
    }

    private fun parseKey(o: JSONObject): Key {
        val hold = mutableListOf<String>()
        val h = o.optJSONArray("h")
        if (h != null) for (i in 0 until h.length()) hold.add(h.getString(i))
        val cuh = o.optBoolean("cuh", false)
        val uHold = mutableListOf<String>()
        val uh = o.optJSONArray("uh")
        if (uh != null) for (i in 0 until uh.length()) uHold.add(uh.getString(i))
        return Key(
            o.optString("l", ""),
            o.optString("u", ""),
            hold,
            o.optDouble("w", 1.0).toFloat(),
            o.optInt("r", -1),
            uHold,
            cuh
        )
    }

    private fun pageJson(p: Page): JSONArray {
        val a = JSONArray()
        for (row in p.rows) {
            val r = JSONArray()
            for (k in row) r.put(keyJson(k))
            a.put(r)
        }
        return a
    }

    private fun parsePage(a: JSONArray): Page {
        val rows = mutableListOf<MutableList<Key>>()
        for (i in 0 until a.length()) {
            val r = a.getJSONArray(i)
            val row = mutableListOf<Key>()
            for (j in 0 until r.length()) row.add(parseKey(r.getJSONObject(j)))
            rows.add(row)
        }
        return Page(rows)
    }

    private fun themeJson(t: Theme): JSONObject {
        val o = JSONObject()
        o.put("bg", t.bg); o.put("key", t.key); o.put("fn", t.fn); o.put("ac", t.accent); o.put("tx", t.text)
        o.put("kh", t.keyHeight); o.put("gap", t.gap); o.put("rg", t.rowGap); o.put("rad", t.radius)
        o.put("ts", t.textScale); o.put("ps", t.popupScale); o.put("ka", t.keyAlpha); o.put("img", t.bgImage ?: ""); o.put("tb", t.toolbar)
        o.put("vib", t.vibration); o.put("pop", t.keyPopup)
        o.put("acs", t.autoCapStart); o.put("acp", t.autoCapSentence); o.put("ars", t.autoReturnFromSymbols); o.put("hh", t.holdHintMode)
        return o
    }

    private fun parseTheme(o: JSONObject?): Theme {
        val t = Theme()
        if (o == null) return t
        t.bg = o.optInt("bg", t.bg); t.key = o.optInt("key", t.key); t.fn = o.optInt("fn", t.fn)
        t.accent = o.optInt("ac", t.accent); t.text = o.optInt("tx", t.text)
        t.keyHeight = o.optInt("kh", t.keyHeight); t.gap = o.optInt("gap", t.gap); t.rowGap = o.optInt("rg", t.rowGap); t.radius = o.optInt("rad", t.radius)
        t.textScale = o.optInt("ts", t.textScale); t.popupScale = o.optInt("ps", t.popupScale); t.keyAlpha = o.optInt("ka", t.keyAlpha)
        val img = o.optString("img", "")
        t.bgImage = if (img.isEmpty()) null else img
        t.toolbar = o.optBoolean("tb", true)
        t.vibration = o.optBoolean("vib", true)
        t.keyPopup = o.optBoolean("pop", true)
        t.autoCapStart = o.optBoolean("acs", true)
        t.autoCapSentence = o.optBoolean("acp", true)
        t.autoReturnFromSymbols = o.optBoolean("ars", true)
        t.holdHintMode = o.optInt("hh", 1).coerceIn(0, 2)
        return t
    }

    // ---------- global keyboard settings ----------
    fun globalKeyboardTheme(): Theme {
        val raw = prefs.getString("global_kb_theme", null) ?: return Theme()
        return try {
            parseTheme(JSONObject(raw))
        } catch (e: Exception) {
            Theme()
        }
    }

    // 0 = без цифр, 1 = при зажатии верхнего ряда (по умолчанию), 2 = отдельный ряд цифр
    fun newKeyboardNumberRowMode(): Int =
        prefs.getInt("new_kb_num_mode", 1).coerceIn(0, 2)

    fun setNewKeyboardNumberRowMode(mode: Int) {
        prefs.edit().putInt("new_kb_num_mode", mode.coerceIn(0, 2)).apply()
    }

    fun saveGlobalKeyboardTheme(t: Theme) {
        prefs.edit().putString("global_kb_theme", themeJson(t).toString()).apply()
    }

    fun effectiveTheme(k: Keyboard): Theme {
        val base = k.effectiveTheme(globalKeyboardTheme())
        if (k.autoCapStartOverride == -1 && k.autoCapSentenceOverride == -1 && k.autoReturnSymOverride == -1) {
            return base
        }
        val res = base.copy()
        if (k.autoCapStartOverride != -1) res.autoCapStart = k.autoCapStartOverride == 1
        if (k.autoCapSentenceOverride != -1) res.autoCapSentence = k.autoCapSentenceOverride == 1
        if (k.autoReturnSymOverride != -1) res.autoReturnFromSymbols = k.autoReturnSymOverride == 1
        return res
    }

    fun applyGlobalThemeToAllKeyboards(t: Theme) {
        saveGlobalKeyboardTheme(t)
        val list = keyboards()
        for (k in list) {
            k.customTheme = false
            k.theme = t.copy()
            k.autoCapStartOverride = -1
            k.autoCapSentenceOverride = -1
            k.autoReturnSymOverride = -1
        }
        writeKeyboards(list)
    }

    fun applyGlobalSizeAndBehaviorToAllKeyboards(t: Theme) {
        saveGlobalKeyboardTheme(t)
        val list = keyboards()
        for (k in list) {
            if (k.customTheme) {
                k.theme.applyLayoutAndBehavior(t)
            } else {
                k.theme = t.copy()
            }
            k.autoCapStartOverride = -1
            k.autoCapSentenceOverride = -1
            k.autoReturnSymOverride = -1
        }
        writeKeyboards(list)
    }

    // ---------- global bottom & functional keys ----------
    fun globalControls(): GlobalControlsConfig {
        val raw = prefs.getString("global_kb_controls", null) ?: return GlobalControlsConfig()
        return try {
            val o = JSONObject(raw)
            val botArr = o.optJSONArray("bot")
            val bot = mutableListOf<Key>()
            if (botArr != null) {
                for (i in 0 until botArr.length()) bot.add(parseKey(botArr.getJSONObject(i)))
            }
            if (bot.isEmpty()) bot.addAll(Defaults.bottomLetters(4f))

            val le = mutableListOf<Key>()
            val leArr = o.optJSONArray("le")
            if (leArr != null) {
                for (i in 0 until leArr.length()) le.add(parseKey(leArr.getJSONObject(i)))
            } else {
                val sh = o.optJSONObject("sh")?.let { parseKey(it) } ?: Key("{SHIFT}", "", mutableListOf(), 1.0f)
                le.add(sh)
            }

            val re = mutableListOf<Key>()
            val reArr = o.optJSONArray("re")
            if (reArr != null) {
                for (i in 0 until reArr.length()) re.add(parseKey(reArr.getJSONObject(i)))
            } else {
                val bs = o.optJSONObject("bs")?.let { parseKey(it) } ?: Key("{BS}", "", mutableListOf(), 1.0f)
                re.add(bs)
            }
            GlobalControlsConfig(le, re, bot)
        } catch (e: Exception) {
            GlobalControlsConfig()
        }
    }

    fun saveGlobalControls(cfg: GlobalControlsConfig) {
        val o = JSONObject()
        val le = JSONArray()
        for (k in cfg.leftEdgeKeys) le.put(keyJson(k))
        o.put("le", le)
        val re = JSONArray()
        for (k in cfg.rightEdgeKeys) re.put(keyJson(k))
        o.put("re", re)
        val bot = JSONArray()
        for (k in cfg.bottomRow) bot.put(keyJson(k))
        o.put("bot", bot)
        prefs.edit().putString("global_kb_controls", o.toString()).apply()
    }

    fun applyGlobalControlsToKeyboard(
        kb: Keyboard,
        cfg: GlobalControlsConfig,
        applyToSymbols: Boolean = false,
        resetCustom: Boolean = false
    ) {
        fun applyBottomToPage(page: Page, forSymbols: Boolean) {
            val newBot = cfg.bottomRow.map { k ->
                val cp = k.copy()
                if (forSymbols && cp.lower == "{SYM}") cp.lower = "{ABC}"
                cp
            }.toMutableList()
            val navIdx = page.rows.indexOfLast { isNavKeyRow(it) }
            if (navIdx >= 0) {
                page.rows[navIdx] = newBot
            } else {
                page.rows.add(newBot)
            }
        }

        fun applyEdgesToLetterPage(page: Page) {
            val navIdx = page.rows.indexOfLast { isNavKeyRow(it) }
            val charRowsCount = if (navIdx >= 0) navIdx else page.rows.size
            if (charRowsCount <= 0) return

            // Prefer the row containing Shift/BS, otherwise the last character row above Space
            var targetIdx = -1
            for (rIdx in charRowsCount - 1 downTo 0) {
                val row = page.rows[rIdx]
                if (row.any { it.lower == "{SHIFT}" || it.lower == "{BS}" }) {
                    targetIdx = rIdx
                    break
                }
            }
            if (targetIdx < 0) targetIdx = charRowsCount - 1

            val row = page.rows[targetIdx]
            var leadEnd = 0
            while (leadEnd < row.size && Keyboard.isSpecial(row[leadEnd].lower)) leadEnd++
            if (kb.syncedLeftEdge > leadEnd && kb.syncedLeftEdge <= row.size) {
                leadEnd = kb.syncedLeftEdge
            }

            var trailStart = row.size
            while (trailStart > leadEnd && Keyboard.isSpecial(row[trailStart - 1].lower)) trailStart--
            if (kb.syncedRightEdge > (row.size - trailStart) && row.size - kb.syncedRightEdge >= leadEnd) {
                trailStart = row.size - kb.syncedRightEdge
            }

            val middle = row.subList(leadEnd, trailStart).toList()
            val rebuilt = mutableListOf<Key>()
            for (k in cfg.leftEdgeKeys) rebuilt.add(k.copy())
            rebuilt.addAll(middle)
            for (k in cfg.rightEdgeKeys) rebuilt.add(k.copy())
            page.rows[targetIdx] = rebuilt
        }

        for (lp in kb.letterPages) {
            applyBottomToPage(lp, false)
            applyEdgesToLetterPage(lp)
        }
        kb.syncedLeftEdge = cfg.leftEdgeKeys.size
        kb.syncedRightEdge = cfg.rightEdgeKeys.size
        if (resetCustom) kb.customControls = false

        if (applyToSymbols) {
            val bsTpl = cfg.rightEdgeKeys.firstOrNull { it.lower == "{BS}" } ?: cfg.rightEdgeKeys.lastOrNull()
            for (sp in kb.symbols) {
                applyBottomToPage(sp, true)
                if (bsTpl != null) {
                    val sNavIdx = sp.rows.indexOfLast { isNavKeyRow(it) }
                    val sCharCount = if (sNavIdx >= 0) sNavIdx else sp.rows.size
                    for (rIdx in 0 until sCharCount) {
                        val row = sp.rows[rIdx]
                        for (kIdx in row.indices) {
                            if (row[kIdx].lower == "{BS}") {
                                row[kIdx].weight = bsTpl.weight
                                row[kIdx].radius = bsTpl.radius
                                row[kIdx].hold = bsTpl.hold.toMutableList()
                            }
                        }
                    }
                }
            }
        }
    }

    fun syncGlobalControlsToDefaultKeyboards(cfg: GlobalControlsConfig) {
        saveGlobalControls(cfg)
        val list = keyboards()
        var changed = false
        for (k in list) {
            if (!k.customControls) {
                applyGlobalControlsToKeyboard(k, cfg, applyToSymbols = false, resetCustom = false)
                changed = true
            }
        }
        if (changed) writeKeyboards(list)
    }

    fun applyGlobalControlsToAllKeyboards(cfg: GlobalControlsConfig, applyToSymbols: Boolean = false) {
        saveGlobalControls(cfg)
        val list = keyboards()
        for (k in list) {
            applyGlobalControlsToKeyboard(k, cfg, applyToSymbols = applyToSymbols, resetCustom = true)
        }
        writeKeyboards(list)
    }

    // ---------- T9 config & dictionaries ----------
    fun t9Config(): T9Config {
        val raw = prefs.getString("t9_config", null) ?: return T9Config()
        return try {
            val o = JSONObject(raw)
            T9Config(
                enabled = o.optBoolean("en", true),
                autoCorrect = o.optBoolean("ac", true),
                learn = o.optBoolean("lr", true),
                useSystemSpell = o.optBoolean("sys", true)
            )
        } catch (e: Exception) {
            T9Config()
        }
    }

    fun saveT9Config(c: T9Config) {
        val o = JSONObject()
        o.put("en", c.enabled)
        o.put("ac", c.autoCorrect)
        o.put("lr", c.learn)
        o.put("sys", c.useSystemSpell)
        prefs.edit()
            .putString("t9_config", o.toString())
            .putLong("t9_ver", System.currentTimeMillis())
            .apply()
    }

    fun t9Version(): Long = prefs.getLong("t9_ver", 0L)

    fun bumpT9Version() {
        prefs.edit().putLong("t9_ver", System.currentTimeMillis()).apply()
    }

    fun customDicts(): MutableList<CustomDictInfo> {
        val a = readArr("t9_dicts.json")
        val out = mutableListOf<CustomDictInfo>()
        for (i in 0 until a.length()) {
            try {
                val o = a.getJSONObject(i)
                val fn = o.getString("fn")
                if (!File(dictsDir, fn).isFile) continue
                out.add(
                    CustomDictInfo(
                        id = o.getString("id"),
                        name = o.optString("name", tr("Словарь")),
                        fileName = fn,
                        wordCount = o.optInt("cnt", 0),
                        enabled = o.optBoolean("en", true)
                    )
                )
            } catch (_: Exception) {
            }
        }
        return out
    }

    private fun writeCustomDicts(list: List<CustomDictInfo>) {
        val a = JSONArray()
        for (d in list) {
            val o = JSONObject()
            o.put("id", d.id)
            o.put("name", d.name)
            o.put("fn", d.fileName)
            o.put("cnt", d.wordCount)
            o.put("en", d.enabled)
            a.put(o)
        }
        writeArr("t9_dicts.json", a)
        bumpT9Version()
    }

    private fun parseWordListText(rawText: String): LinkedHashMap<String, Int> {
        val map = LinkedHashMap<String, Int>()
        val lines = rawText.lineSequence()
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            // Try frequency pair format: "word\t123" or "word,123" or "word;123" or "word 123"
            val parts = line.split(Regex("[\\t,;\\s]+")).filter { it.isNotEmpty() }
            if (parts.size == 2 && parts[1].toIntOrNull() != null) {
                val w = cleanDictToken(parts[0])
                val freq = (parts[1].toIntOrNull() ?: 1).coerceIn(1, 50000)
                if (w != null) {
                    map[w] = maxOf(map[w] ?: 0, freq)
                }
            } else {
                for (tok in parts) {
                    val w = cleanDictToken(tok) ?: continue
                    map[w] = (map[w] ?: 0) + 1
                }
            }
            if (map.size >= 40000) break
        }
        return map
    }

    private fun cleanDictToken(raw: String): String? {
        var s = raw.trim()
        // Strip leading/trailing common ASCII/typographic punctuation while preserving letters, marks, PUA, apostrophe/hyphen inside
        val punct = ".,!?;:\"'«»()[]{}<>«»—–…/\\|@#$%^&*+=~`"
        while (s.isNotEmpty() && s.first() in punct) s = s.substring(1)
        while (s.isNotEmpty() && s.last() in punct) s = s.substring(0, s.length - 1)
        if (s.length < 2 || s.length > 48) return null
        if (s.all { it.isDigit() }) return null
        return s.lowercase()
    }

    private fun saveDictMap(name: String, words: Map<String, Int>): CustomDictInfo? {
        if (words.isEmpty()) return null
        val id = UUID.randomUUID().toString()
        val fn = id + ".txt"
        val sb = StringBuilder(words.size * 12)
        for ((w, freq) in words) {
            sb.append(w).append('\t').append(freq).append('\n')
        }
        File(dictsDir, fn).writeText(sb.toString(), Charsets.UTF_8)
        val info = CustomDictInfo(id, name.ifBlank { tr("Мой словарь") }, fn, words.size, true)
        val list = customDicts()
        list.add(0, info)
        writeCustomDicts(list)
        return info
    }

    fun importCustomDict(uri: Uri): CustomDictInfo? {
        return try {
            var dispName = tr("Словарь")
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) dispName = c.getString(i)
                }
            }
            val cleanName = dispName.substringBeforeLast('.').ifBlank { dispName }
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { readBounded(it, 15 * 1024 * 1024) }
                ?: return null
            if (bytes.isEmpty()) return null
            val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
            val words = parseWordListText(text)
            saveDictMap(cleanName, words)
        } catch (e: Exception) {
            null
        }
    }

    fun addManualDictWords(name: String, rawText: String): CustomDictInfo? {
        val words = parseWordListText(rawText)
        return saveDictMap(name.ifBlank { tr("Ручной словарь") }, words)
    }

    fun toggleCustomDict(id: String, enabled: Boolean) {
        val list = customDicts()
        for (d in list) if (d.id == id) d.enabled = enabled
        writeCustomDicts(list)
    }

    fun deleteCustomDict(id: String) {
        val list = customDicts()
        val target = list.firstOrNull { it.id == id }
        if (target != null) File(dictsDir, target.fileName).delete()
        writeCustomDicts(list.filter { it.id != id })
    }

    fun loadEnabledCustomDictWords(): HashMap<String, Int> {
        val out = HashMap<String, Int>()
        for (d in customDicts()) {
            if (!d.enabled) continue
            val f = File(dictsDir, d.fileName)
            if (!f.isFile) continue
            try {
                f.forEachLine(Charsets.UTF_8) { line ->
                    val tab = line.indexOf('\t')
                    if (tab > 0) {
                        val w = line.substring(0, tab)
                        val freq = line.substring(tab + 1).toIntOrNull() ?: 1
                        out[w] = maxOf(out[w] ?: 0, freq)
                    } else if (line.isNotBlank()) {
                        val w = line.trim()
                        out[w] = maxOf(out[w] ?: 0, 1)
                    }
                }
            } catch (_: Exception) {
            }
        }
        return out
    }

    private fun learnedFile() = File(ctx.filesDir, "t9_learned.txt")

    fun loadLearnedWords(): HashMap<String, Int> {
        val out = HashMap<String, Int>()
        val f = learnedFile()
        if (!f.isFile) return out
        try {
            f.forEachLine(Charsets.UTF_8) { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) {
                    val w = line.substring(0, tab)
                    val c = line.substring(tab + 1).toIntOrNull() ?: 1
                    if (w.length >= 2) out[w] = c
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun saveLearnedWords(map: Map<String, Int>) {
        try {
            val sb = StringBuilder(map.size * 12)
            // Keep top 12000 learned words so file stays tiny and instant
            val entries = if (map.size > 12000) {
                map.entries.sortedByDescending { it.value }.take(12000)
            } else {
                map.entries
            }
            for ((w, c) in entries) {
                sb.append(w).append('\t').append(c).append('\n')
            }
            learnedFile().writeText(sb.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    fun learnedWordCount(): Int = loadLearnedWords().count { it.value >= 2 }

    fun removeLearnedWord(word: String) {
        val map = loadLearnedWords()
        if (map.remove(word.lowercase()) != null) {
            saveLearnedWords(map)
            bumpT9Version()
        }
    }

    fun clearLearnedWords() {
        learnedFile().delete()
        bumpT9Version()
    }

    // ---------- keyboards ----------
    private fun parseKb(o: JSONObject): Keyboard {
        val id = o.optString("id", "").ifEmpty { UUID.randomUUID().toString() }
        val name = o.optString("name", tr("Клавиатура")).ifBlank { tr("Клавиатура") }
        val font = if (o.isNull("font")) null else o.optString("font", "").ifEmpty { null }
        val inSw = o.optBoolean("sw", true)
        if (o.has("letterPages") || o.has("letters")) {
            val lPages = mutableListOf<Page>()
            val lpa = o.optJSONArray("letterPages")
            if (lpa != null) {
                for (i in 0 until lpa.length()) lPages.add(parsePage(lpa.getJSONArray(i)))
            }
            if (lPages.isEmpty() && o.has("letters")) {
                lPages.add(parsePage(o.getJSONArray("letters")))
            }
            if (lPages.isEmpty()) lPages.add(Defaults.lettersBlank())

            val syms = mutableListOf<Page>()
            val sa = o.optJSONArray("symbols")
            if (sa != null) for (i in 0 until sa.length()) syms.add(parsePage(sa.getJSONArray(i)))
            if (syms.isEmpty()) syms.addAll(Defaults.symbolPages())
            val th = parseTheme(o.optJSONObject("theme"))
            val ct = if (o.has("ct")) o.optBoolean("ct", false) else !th.isDefaultStyle()
            val cc = o.optBoolean("cc", false)
            val sle = o.optInt("sle", -1)
            val sre = o.optInt("sre", -1)
            val acso = o.optInt("acso", -1)
            val acpo = o.optInt("acpo", -1)
            val arso = o.optInt("arso", -1)
            return Keyboard(id, name, font, lPages, syms, th, inSw, ct, cc, sle, sre, acso, acpo, arso)
        }
        // old format (v1): grid pages
        val rows = o.getInt("rows")
        val cols = o.getInt("cols")
        val pa = o.getJSONArray("pages")
        val pages = mutableListOf<Page>()
        for (p in 0 until pa.length()) {
            val arr = pa.getJSONArray(p)
            val rs = mutableListOf<MutableList<Key>>()
            for (r in 0 until rows) {
                val row = mutableListOf<Key>()
                for (c in 0 until cols) {
                    val idx = r * cols + c
                    row.add(Key(if (idx < arr.length()) arr.getString(idx) else ""))
                }
                rs.add(row)
            }
            pages.add(Page(rs))
        }
        val letters = if (pages.isEmpty()) Defaults.lettersBlank() else pages.removeAt(0)
        val syms = Defaults.symbolPages()
        syms.addAll(pages)
        return Keyboard(id, name, font, mutableListOf(letters), syms, Theme(), inSw, false, false)
    }

    fun ensureDefaultKeyboards() {
        if (prefs.getBoolean("default_qwerty_seeded", false)) return
        val existing = keyboards()
        val hasQwerty = existing.any { it.name.equals("QWERTY", ignoreCase = true) }
        if (!hasQwerty) {
            val q = Keyboard.qwerty("QWERTY", globalKeyboardTheme(), globalControls(), newKeyboardNumberRowMode())
            existing.add(q)
            writeKeyboards(existing)
            if (prefs.getString("active", null) == null) setActive(q.id)
        }
        prefs.edit().putBoolean("default_qwerty_seeded", true).apply()
    }

    fun keyboards(): MutableList<Keyboard> {
        val a = readArr("keyboards.json")
        val out = mutableListOf<Keyboard>()
        for (i in 0 until a.length()) {
            try {
                out.add(parseKb(a.getJSONObject(i)))
            } catch (e: Exception) {
            }
        }
        return out
    }

    private fun kbToJson(k: Keyboard): JSONObject {
        val o = JSONObject()
        o.put("id", k.id)
        o.put("name", k.name)
        o.put("font", k.font ?: JSONObject.NULL)
        o.put("letters", pageJson(k.letters))
        val lpa = JSONArray()
        for (p in k.letterPages) lpa.put(pageJson(p))
        o.put("letterPages", lpa)
        val sa = JSONArray()
        for (p in k.symbols) sa.put(pageJson(p))
        o.put("symbols", sa)
        o.put("theme", themeJson(k.theme))
        o.put("sw", k.inSwitcher)
        o.put("ct", k.customTheme)
        o.put("cc", k.customControls)
        if (k.syncedLeftEdge >= 0) o.put("sle", k.syncedLeftEdge)
        if (k.syncedRightEdge >= 0) o.put("sre", k.syncedRightEdge)
        if (k.autoCapStartOverride != -1) o.put("acso", k.autoCapStartOverride)
        if (k.autoCapSentenceOverride != -1) o.put("acpo", k.autoCapSentenceOverride)
        if (k.autoReturnSymOverride != -1) o.put("arso", k.autoReturnSymOverride)
        return o
    }

    private fun writeKeyboards(list: List<Keyboard>) {
        val a = JSONArray()
        for (k in list) a.put(kbToJson(k))
        writeArr("keyboards.json", a)
    }

    fun saveKeyboard(k: Keyboard) {
        val list = keyboards()
        val i = list.indexOfFirst { it.id == k.id }
        if (i >= 0) list[i] = k else list.add(k)
        writeKeyboards(list)
        if (prefs.getString("active", null) == null) setActive(k.id)
    }

    fun deleteKeyboard(id: String) {
        writeKeyboards(keyboards().filter { it.id != id })
    }

    fun reorderKeyboards(orderedIds: List<String>) {
        val list = keyboards()
        if (list.size <= 1) return
        val byId = LinkedHashMap<String, Keyboard>(list.size)
        for (k in list) byId[k.id] = k
        val reordered = ArrayList<Keyboard>(list.size)
        for (id in orderedIds) {
            byId.remove(id)?.let { reordered.add(it) }
        }
        for (rest in byId.values) reordered.add(rest)
        writeKeyboards(reordered)
    }

    fun setActive(id: String) {
        prefs.edit().putString("active", id).apply()
    }

    fun activeKeyboard(): Keyboard? {
        val list = keyboards()
        val id = prefs.getString("active", null)
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    fun switchableKeyboards(): List<Keyboard> = keyboards().filter { it.inSwitcher }

    fun setInSwitcher(id: String, enabled: Boolean) {
        val list = keyboards()
        for (k in list) {
            if (k.id == id) k.inSwitcher = enabled
        }
        writeKeyboards(list)
    }

    fun setSwitcherIds(ids: Set<String>) {
        val list = keyboards()
        for (k in list) {
            k.inSwitcher = k.id in ids
        }
        writeKeyboards(list)
    }

    // ---------- export / import keyboards ----------
    fun exportFileName(k: Keyboard): String {
        val clean = k.name
            .trim()
            .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim('.', ' ', '_')
            .ifEmpty { "keyboard" }
            .take(50)
        return clean + ".kmkb"
    }

    fun exportKeyboardToStream(k: Keyboard, out: OutputStream): Boolean {
        return try {
            val effTheme = effectiveTheme(k).copy()
            val exportKb = Keyboard(k.id, k.name, k.font, k.letterPages, k.symbols, effTheme, k.inSwitcher, true, k.customControls, k.syncedLeftEdge, k.syncedRightEdge)
            val fName = exportKb.font
            val fFile = if (fName != null) File(fontsDir, fName).takeIf { it.isFile } else null
            val bName = exportKb.theme.bgImage
            val bFile = if (bName != null) File(ctx.filesDir, "bg/" + bName).takeIf { it.isFile } else null

            val meta = JSONObject()
            meta.put("format", "keymaker-kb")
            meta.put("version", 1)
            meta.put("keyboard", kbToJson(exportKb))
            if (fFile != null) {
                meta.put("fontFileName", fFile.name)
                meta.put("fontEntry", "font/" + fFile.name)
            }
            if (bFile != null) {
                meta.put("bgFileName", bFile.name)
                meta.put("bgEntry", "bg/" + bFile.name)
            }

            ZipOutputStream(out.buffered()).use { zos ->
                zos.putNextEntry(ZipEntry("keyboard.json"))
                zos.write(meta.toString().toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                if (fFile != null) {
                    zos.putNextEntry(ZipEntry("font/" + fFile.name))
                    fFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
                if (bFile != null) {
                    zos.putNextEntry(ZipEntry("bg/" + bFile.name))
                    bFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun exportKeyboardToUri(k: Keyboard, uri: Uri): Boolean {
        val stream = ctx.contentResolver.openOutputStream(uri) ?: return false
        return stream.use { exportKeyboardToStream(k, it) }
    }

    fun exportKeyboardToCache(k: Keyboard): File? {
        return try {
            val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
            val existing = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
            if (existing.size > 15) {
                for (old in existing.drop(15)) old.delete()
            }
            val file = File(dir, exportFileName(k))
            val ok = file.outputStream().use { exportKeyboardToStream(k, it) }
            if (ok) file else { file.delete(); null }
        } catch (e: Exception) {
            null
        }
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray? {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            bos.write(buf, 0, n)
        }
        return bos.toByteArray()
    }

    private fun saveImportedFont(rawName: String, bytes: ByteArray): Pair<String, Boolean> {
        var clean = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
            .trim()
        val ext = clean.substringAfterLast('.', "").lowercase()
        if (ext != "ttf" && ext != "otf" && ext != "ttc") {
            clean = (if (clean.isEmpty()) "imported_font" else clean) + ".ttf"
        }
        val base = clean.substringBeforeLast('.').ifEmpty { "imported_font" }
        val finalExt = clean.substringAfterLast('.')
        var candidate = base + "." + finalExt
        var suffix = 2
        while (true) {
            val f = File(fontsDir, candidate)
            if (!f.exists()) {
                f.writeBytes(bytes)
                cache.remove(candidate)
                return candidate to false
            }
            if (f.length() == bytes.size.toLong() && f.readBytes().contentEquals(bytes)) {
                return candidate to true
            }
            candidate = base + "_" + suffix + "." + finalExt
            suffix++
        }
    }

    fun importKeyboard(uri: Uri): ImportResult? {
        return try {
            val raw = ctx.contentResolver.openInputStream(uri)?.use { readBounded(it, 50 * 1024 * 1024) }
                ?: return null
            if (raw.isEmpty()) return null

            val isZip = raw.size >= 4 &&
                raw[0] == 0x50.toByte() &&
                raw[1] == 0x4B.toByte() &&
                raw[2] == 0x03.toByte() &&
                raw[3] == 0x04.toByte()

            var jsonBytes: ByteArray? = null
            var fontBytes: ByteArray? = null
            var fontNameHint: String? = null
            var bgBytes: ByteArray? = null
            var bgNameHint: String? = null

            if (isZip) {
                val entries = LinkedHashMap<String, ByteArray>()
                var totalExtracted = 0
                ZipInputStream(ByteArrayInputStream(raw)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val name = entry.name.replace('\\', '/')
                            if (!name.startsWith("/") && !name.contains("..")) {
                                val data = readBounded(zis, 50 * 1024 * 1024 - totalExtracted) ?: return null
                                totalExtracted += data.size
                                entries[name] = data
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                jsonBytes = entries["keyboard.json"]
                    ?: entries.entries.firstOrNull { it.key.endsWith(".json", ignoreCase = true) }?.value
                    ?: return null

                val meta = JSONObject(String(jsonBytes, Charsets.UTF_8))
                val fEntry = meta.optString("fontEntry", "")
                if (fEntry.isNotEmpty() && entries.containsKey(fEntry)) {
                    fontBytes = entries[fEntry]
                    fontNameHint = meta.optString("fontFileName", "").ifEmpty { fEntry.substringAfterLast('/') }
                } else {
                    val found = entries.entries.firstOrNull { (k, _) ->
                        k.startsWith("font/") ||
                            k.endsWith(".ttf", true) ||
                            k.endsWith(".otf", true) ||
                            k.endsWith(".ttc", true)
                    }
                    if (found != null) {
                        fontBytes = found.value
                        fontNameHint = meta.optString("fontFileName", "").ifEmpty { found.key.substringAfterLast('/') }
                    }
                }

                val bEntry = meta.optString("bgEntry", "")
                if (bEntry.isNotEmpty() && entries.containsKey(bEntry)) {
                    bgBytes = entries[bEntry]
                    bgNameHint = meta.optString("bgFileName", "").ifEmpty { bEntry.substringAfterLast('/') }
                } else {
                    val foundBg = entries.entries.firstOrNull { (k, _) -> k.startsWith("bg/") }
                    if (foundBg != null) {
                        bgBytes = foundBg.value
                        bgNameHint = foundBg.key.substringAfterLast('/')
                    }
                }
            } else {
                jsonBytes = raw
            }

            val meta = JSONObject(String(jsonBytes, Charsets.UTF_8))
            val kbObj = if (meta.has("keyboard")) meta.getJSONObject("keyboard") else meta
            if (!kbObj.has("letters") && !kbObj.has("pages")) return null

            val kb = parseKb(kbObj)
            kb.id = UUID.randomUUID().toString()
            kb.name = kb.name.ifBlank { tr("Импортированная клавиатура") }

            var importedFont: String? = null
            var fontReused = false
            var missingFont: String? = null

            if (fontBytes != null && fontBytes.isNotEmpty()) {
                val (savedName, reused) = saveImportedFont(fontNameHint ?: kb.font ?: "font.ttf", fontBytes)
                kb.font = savedName
                importedFont = savedName
                fontReused = reused
            } else if (kb.font != null) {
                val existing = File(fontsDir, kb.font!!)
                if (existing.isFile) {
                    importedFont = kb.font
                    fontReused = true
                } else {
                    missingFont = kb.font
                    kb.font = null
                }
            }

            var hasBg = false
            if (bgBytes != null && bgBytes.isNotEmpty()) {
                val dir = File(ctx.filesDir, "bg").apply { mkdirs() }
                val rawExt = (bgNameHint ?: "bg.jpg").substringAfterLast('.', "jpg").lowercase()
                val ext = if (rawExt in listOf("jpg", "jpeg", "png", "webp")) rawExt else "jpg"
                val savedBg = kb.id + "_" + System.currentTimeMillis() + "." + ext
                File(dir, savedBg).writeBytes(bgBytes)
                kb.theme.bgImage = savedBg
                hasBg = true
            } else {
                kb.theme.bgImage = null
            }

            kb.customTheme = !kb.theme.isDefaultStyle()
            saveKeyboard(kb)
            ImportResult(kb, importedFont, fontReused, missingFont, hasBg)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- full backup export / import (.kmbak) ----------
    fun backupFileName(): String {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return "KeyMaker_backup_$date.kmbak"
    }

    private fun controlsToJson(cfg: GlobalControlsConfig): JSONObject {
        val o = JSONObject()
        val le = JSONArray()
        for (k in cfg.leftEdgeKeys) le.put(keyJson(k))
        o.put("le", le)
        val re = JSONArray()
        for (k in cfg.rightEdgeKeys) re.put(keyJson(k))
        o.put("re", re)
        val bot = JSONArray()
        for (k in cfg.bottomRow) bot.put(keyJson(k))
        o.put("bot", bot)
        return o
    }

    private fun parseControlsJson(o: JSONObject?): GlobalControlsConfig {
        if (o == null) return GlobalControlsConfig()
        val botArr = o.optJSONArray("bot")
        val bot = mutableListOf<Key>()
        if (botArr != null) {
            for (i in 0 until botArr.length()) bot.add(parseKey(botArr.getJSONObject(i)))
        }
        if (bot.isEmpty()) bot.addAll(Defaults.bottomLetters(4f))

        val le = mutableListOf<Key>()
        val leArr = o.optJSONArray("le")
        if (leArr != null) {
            for (i in 0 until leArr.length()) le.add(parseKey(leArr.getJSONObject(i)))
        } else {
            val sh = o.optJSONObject("sh")?.let { parseKey(it) } ?: Key("{SHIFT}", "", mutableListOf(), 1.0f)
            le.add(sh)
        }

        val re = mutableListOf<Key>()
        val reArr = o.optJSONArray("re")
        if (reArr != null) {
            for (i in 0 until reArr.length()) re.add(parseKey(reArr.getJSONObject(i)))
        } else {
            val bs = o.optJSONObject("bs")?.let { parseKey(it) } ?: Key("{BS}", "", mutableListOf(), 1.0f)
            re.add(bs)
        }
        return GlobalControlsConfig(le, re, bot)
    }

    private fun t9ConfigToJson(c: T9Config): JSONObject {
        val o = JSONObject()
        o.put("en", c.enabled)
        o.put("ac", c.autoCorrect)
        o.put("lr", c.learn)
        o.put("sys", c.useSystemSpell)
        return o
    }

    private fun parseT9ConfigJson(o: JSONObject?): T9Config {
        if (o == null) return T9Config()
        return T9Config(
            enabled = o.optBoolean("en", true),
            autoCorrect = o.optBoolean("ac", true),
            learn = o.optBoolean("lr", true),
            useSystemSpell = o.optBoolean("sys", true)
        )
    }

    private fun noteStyleToJson(s: NoteStyle): JSONObject {
        val o = JSONObject()
        o.put("bg", s.bg)
        o.put("fg", s.fg)
        o.put("size", s.size.toDouble())
        o.put("font", s.font ?: JSONObject.NULL)
        return o
    }

    private fun noteToJson(n: Note): JSONObject {
        val o = JSONObject()
        o.put("id", n.id)
        o.put("title", n.title)
        o.put("text", n.text)
        o.put("font", n.font ?: JSONObject.NULL)
        o.put("time", n.time)
        o.put("bg", n.bg)
        o.put("fg", n.fg)
        o.put("size", n.size.toDouble())
        o.put("spans", n.spans)
        o.put("cs", n.customStyle)
        o.put("fid", n.folderId ?: JSONObject.NULL)
        return o
    }

    private fun parseNoteJson(o: JSONObject): Note {
        val bg = o.optInt("bg", 0xFFFFF8E7.toInt())
        val fg = o.optInt("fg", 0xFF1B1B1B.toInt())
        val sz = o.optDouble("size", 22.0).toFloat()
        val cs = if (o.has("cs")) {
            o.optBoolean("cs", false)
        } else {
            bg != 0xFFFFF8E7.toInt() || fg != 0xFF1B1B1B.toInt() || sz != 22f
        }
        return Note(
            o.optString("id", "").ifEmpty { UUID.randomUUID().toString() },
            o.optString("title", ""),
            o.optString("text", ""),
            if (o.isNull("font")) null else o.optString("font", "").ifEmpty { null },
            o.optLong("time", System.currentTimeMillis()),
            bg,
            fg,
            sz,
            o.optString("spans", "[]"),
            cs,
            if (o.isNull("fid")) null else o.optString("fid", "").ifEmpty { null }
        )
    }

    fun exportAllToStream(out: OutputStream): Boolean {
        return try {
            val kbs = keyboards()
            val gTheme = globalKeyboardTheme()
            val gControls = globalControls()
            val t9Cfg = t9Config()
            val dicts = customDicts()
            val gNoteStyle = globalNoteStyle()
            val allNotes = notes()

            val kbArr = JSONArray()
            for (k in kbs) kbArr.put(kbToJson(k))

            val dictsArr = JSONArray()
            for (d in dicts) {
                val o = JSONObject()
                o.put("id", d.id)
                o.put("name", d.name)
                o.put("fn", d.fileName)
                o.put("cnt", d.wordCount)
                o.put("en", d.enabled)
                dictsArr.put(o)
            }

            val foldersArr = JSONArray()
            for (f in noteFolders()) {
                val fo = JSONObject()
                fo.put("id", f.id)
                fo.put("name", f.name)
                fo.put("color", f.color)
                fo.put("time", f.time)
                fo.put("pid", f.parentId ?: JSONObject.NULL)
                foldersArr.put(fo)
            }

            val notesArr = JSONArray()
            for (n in allNotes) notesArr.put(noteToJson(n))

            val meta = JSONObject()
            meta.put("format", "keymaker-backup")
            meta.put("version", 1)
            meta.put("exportedAt", System.currentTimeMillis())
            meta.put("activeKeyboardId", prefs.getString("active", null) ?: JSONObject.NULL)
            meta.put("keyboards", kbArr)
            meta.put("globalKeyboardTheme", themeJson(gTheme))
            meta.put("globalControls", controlsToJson(gControls))
            meta.put("newKeyboardNumberRowMode", newKeyboardNumberRowMode())
            meta.put("appLang", I18n.getSavedPref(ctx))
            meta.put("t9Config", t9ConfigToJson(t9Cfg))
            meta.put("customDicts", dictsArr)
            meta.put("globalNoteStyle", noteStyleToJson(gNoteStyle))
            meta.put("noteFolders", foldersArr)
            meta.put("notes", notesArr)

            // Collect all referenced background images
            val bgNames = LinkedHashSet<String>()
            gTheme.bgImage?.takeIf { it.isNotEmpty() }?.let { bgNames.add(it) }
            for (k in kbs) k.theme.bgImage?.takeIf { it.isNotEmpty() }?.let { bgNames.add(it) }

            ZipOutputStream(out.buffered()).use { zos ->
                zos.putNextEntry(ZipEntry("backup.json"))
                zos.write(meta.toString().toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                for (fName in fontNames()) {
                    val f = File(fontsDir, fName)
                    if (f.isFile) {
                        zos.putNextEntry(ZipEntry("fonts/" + f.name))
                        f.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }

                val bgDir = File(ctx.filesDir, "bg")
                for (bName in bgNames) {
                    val f = File(bgDir, bName)
                    if (f.isFile) {
                        zos.putNextEntry(ZipEntry("bg/" + f.name))
                        f.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }

                for (d in dicts) {
                    val f = File(dictsDir, d.fileName)
                    if (f.isFile) {
                        zos.putNextEntry(ZipEntry("t9_dicts/" + f.name))
                        f.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }

                val lf = learnedFile()
                if (lf.isFile && lf.length() > 0L) {
                    zos.putNextEntry(ZipEntry("t9_learned.txt"))
                    lf.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun exportAllToUri(uri: Uri): Boolean {
        val stream = ctx.contentResolver.openOutputStream(uri) ?: return false
        return stream.use { exportAllToStream(it) }
    }

    fun exportAllToCache(): File? {
        return try {
            val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
            val existing = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
            if (existing.size > 15) {
                for (old in existing.drop(15)) old.delete()
            }
            val file = File(dir, backupFileName())
            val ok = file.outputStream().use { exportAllToStream(it) }
            if (ok) file else { file.delete(); null }
        } catch (e: Exception) {
            null
        }
    }

    private fun readBackupArchive(uri: Uri): Pair<JSONObject, LinkedHashMap<String, ByteArray>>? {
        val raw = ctx.contentResolver.openInputStream(uri)?.use { readBounded(it, 100 * 1024 * 1024) }
            ?: return null
        if (raw.isEmpty()) return null

        val isZip = raw.size >= 4 &&
            raw[0] == 0x50.toByte() &&
            raw[1] == 0x4B.toByte() &&
            raw[2] == 0x03.toByte() &&
            raw[3] == 0x04.toByte()

        val entries = LinkedHashMap<String, ByteArray>()
        val jsonBytes: ByteArray
        if (isZip) {
            var totalExtracted = 0
            ZipInputStream(ByteArrayInputStream(raw)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.replace('\\', '/')
                        if (!name.startsWith("/") && !name.contains("..")) {
                            val data = readBounded(zis, 100 * 1024 * 1024 - totalExtracted) ?: return null
                            totalExtracted += data.size
                            entries[name] = data
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            jsonBytes = entries["backup.json"] ?: return null
        } else {
            jsonBytes = raw
        }

        val meta = JSONObject(String(jsonBytes, Charsets.UTF_8))
        if (meta.optString("format", "") != "keymaker-backup") return null
        return meta to entries
    }

    fun inspectBackup(uri: Uri): BackupPreview? {
        return try {
            val (meta, entries) = readBackupArchive(uri) ?: return null
            val kbCount = meta.optJSONArray("keyboards")?.length() ?: 0
            val fontCount = entries.keys.count { it.startsWith("fonts/") }
            val bgCount = entries.keys.count { it.startsWith("bg/") }
            val dictCount = meta.optJSONArray("customDicts")?.length() ?: 0
            val notesCount = meta.optJSONArray("notes")?.length() ?: 0
            val learnedBytes = entries["t9_learned.txt"]
            val learnedCount = if (learnedBytes != null) {
                String(learnedBytes, Charsets.UTF_8).lineSequence().count { line ->
                    val tab = line.indexOf('\t')
                    tab > 0 && (line.substring(tab + 1).toIntOrNull() ?: 0) >= 2
                }
            } else 0
            BackupPreview(kbCount, fontCount, dictCount, learnedCount, notesCount, bgCount)
        } catch (e: Exception) {
            null
        }
    }

    private fun saveImportedBg(rawName: String, bytes: ByteArray): String {
        val dir = File(ctx.filesDir, "bg").apply { mkdirs() }
        var clean = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_")
            .trim()
        if (clean.isEmpty()) clean = "bg_" + System.currentTimeMillis() + ".jpg"
        val base = clean.substringBeforeLast('.', clean).ifEmpty { "bg" }
        val ext = clean.substringAfterLast('.', "jpg").lowercase().let {
            if (it in listOf("jpg", "jpeg", "png", "webp")) it else "jpg"
        }
        var candidate = "$base.$ext"
        var suffix = 2
        while (true) {
            val f = File(dir, candidate)
            if (!f.exists()) {
                f.writeBytes(bytes)
                bgCache.remove(candidate)
                return candidate
            }
            if (f.length() == bytes.size.toLong() && f.readBytes().contentEquals(bytes)) {
                return candidate
            }
            candidate = "${base}_$suffix.$ext"
            suffix++
        }
    }

    fun importBackup(uri: Uri, replaceExisting: Boolean): BackupImportResult? {
        return try {
            val (meta, entries) = readBackupArchive(uri) ?: return null

            // 1. Import fonts
            val fontMap = HashMap<String, String>()
            var fontsCount = 0
            for ((entryName, bytes) in entries) {
                if (entryName.startsWith("fonts/") && bytes.isNotEmpty()) {
                    val orig = entryName.substringAfter("fonts/")
                    if (orig.isNotEmpty()) {
                        val (saved, _) = saveImportedFont(orig, bytes)
                        fontMap[orig] = saved
                        fontsCount++
                    }
                }
            }

            fun resolveFont(name: String?): String? {
                if (name.isNullOrEmpty()) return null
                val mapped = fontMap[name] ?: name
                return if (File(fontsDir, mapped).isFile) mapped else null
            }

            // 2. Import background images
            val bgMap = HashMap<String, String>()
            for ((entryName, bytes) in entries) {
                if (entryName.startsWith("bg/") && bytes.isNotEmpty()) {
                    val orig = entryName.substringAfter("bg/")
                    if (orig.isNotEmpty()) {
                        bgMap[orig] = saveImportedBg(orig, bytes)
                    }
                }
            }

            fun resolveBg(name: String?): String? {
                if (name.isNullOrEmpty()) return null
                val mapped = bgMap[name] ?: name
                return if (File(ctx.filesDir, "bg/$mapped").isFile) mapped else null
            }

            // 3. Global settings
            meta.optJSONObject("globalKeyboardTheme")?.let { gtObj ->
                val gt = parseTheme(gtObj)
                gt.bgImage = resolveBg(gt.bgImage)
                saveGlobalKeyboardTheme(gt)
            }
            meta.optJSONObject("globalControls")?.let { gcObj ->
                saveGlobalControls(parseControlsJson(gcObj))
            }
            if (meta.has("newKeyboardNumberRowMode")) {
                setNewKeyboardNumberRowMode(meta.optInt("newKeyboardNumberRowMode", 1))
            }
            if (meta.has("appLang")) {
                I18n.setSavedPref(ctx, meta.optString("appLang", "auto"))
            }
            meta.optJSONObject("t9Config")?.let { t9Obj ->
                saveT9Config(parseT9ConfigJson(t9Obj))
            }
            meta.optJSONObject("globalNoteStyle")?.let { nsObj ->
                val rawFont = if (nsObj.isNull("font")) null else nsObj.optString("font", "").ifEmpty { null }
                val ns = NoteStyle(
                    bg = nsObj.optInt("bg", 0xFFFFF8E7.toInt()),
                    fg = nsObj.optInt("fg", 0xFF1B1B1B.toInt()),
                    size = nsObj.optDouble("size", 22.0).toFloat(),
                    font = resolveFont(rawFont)
                )
                saveGlobalNoteStyle(ns)
            }

            // 4. Keyboards
            val importedKbs = mutableListOf<Keyboard>()
            val kbArr = meta.optJSONArray("keyboards")
            if (kbArr != null) {
                for (i in 0 until kbArr.length()) {
                    try {
                        val kb = parseKb(kbArr.getJSONObject(i))
                        kb.font = resolveFont(kb.font)
                        kb.theme.bgImage = resolveBg(kb.theme.bgImage)
                        importedKbs.add(kb)
                    } catch (_: Exception) {
                    }
                }
            }

            val backupActiveId = if (meta.isNull("activeKeyboardId")) null else meta.optString("activeKeyboardId", "").ifEmpty { null }
            if (replaceExisting) {
                writeKeyboards(importedKbs)
                val targetActive = importedKbs.firstOrNull { it.id == backupActiveId }?.id ?: importedKbs.firstOrNull()?.id
                if (targetActive != null) {
                    setActive(targetActive)
                } else {
                    prefs.edit().remove("active").apply()
                }
            } else {
                val existing = keyboards()
                val existingIds = existing.map { it.id }.toHashSet()
                for (kb in importedKbs) {
                    if (kb.id in existingIds) kb.id = UUID.randomUUID().toString()
                    existingIds.add(kb.id)
                    existing.add(kb)
                }
                writeKeyboards(existing)
                if (prefs.getString("active", null) == null && existing.isNotEmpty()) {
                    setActive(existing.first().id)
                }
            }

            // 5. Custom T9 dictionaries
            var dictsImported = 0
            val dictsArr = meta.optJSONArray("customDicts")
            val finalDicts = if (replaceExisting) {
                for (old in customDicts()) File(dictsDir, old.fileName).delete()
                mutableListOf()
            } else {
                customDicts()
            }
            if (dictsArr != null) {
                val existingIds = finalDicts.map { it.id }.toHashSet()
                for (i in 0 until dictsArr.length()) {
                    try {
                        val o = dictsArr.getJSONObject(i)
                        val origFn = o.optString("fn", "")
                        val data = entries["t9_dicts/$origFn"] ?: continue
                        var id = o.optString("id", "").ifEmpty { UUID.randomUUID().toString() }
                        var saveFn = origFn.ifEmpty { "$id.txt" }
                        if (!replaceExisting && (id in existingIds || File(dictsDir, saveFn).exists())) {
                            id = UUID.randomUUID().toString()
                            saveFn = "$id.txt"
                        }
                        File(dictsDir, saveFn).writeBytes(data)
                        finalDicts.add(
                            CustomDictInfo(
                                id = id,
                                name = o.optString("name", tr("Словарь")),
                                fileName = saveFn,
                                wordCount = o.optInt("cnt", 0),
                                enabled = o.optBoolean("en", true)
                            )
                        )
                        existingIds.add(id)
                        dictsImported++
                    } catch (_: Exception) {
                    }
                }
            }
            writeCustomDicts(finalDicts)

            // 6. Learned T9 words
            val learnedBytes = entries["t9_learned.txt"]
            if (learnedBytes != null) {
                if (replaceExisting) {
                    learnedFile().writeBytes(learnedBytes)
                } else {
                    val merged = loadLearnedWords()
                    String(learnedBytes, Charsets.UTF_8).lineSequence().forEach { line ->
                        val tab = line.indexOf('\t')
                        if (tab > 0) {
                            val w = line.substring(0, tab)
                            val c = line.substring(tab + 1).toIntOrNull() ?: 1
                            if (w.length >= 2) merged[w] = maxOf(merged[w] ?: 0, c)
                        }
                    }
                    saveLearnedWords(merged)
                }
            } else if (replaceExisting) {
                learnedFile().delete()
            }

            // 6b. Note folders
            val foldersArr = meta.optJSONArray("noteFolders")
            if (foldersArr != null) {
                val parsedFolders = mutableListOf<NoteFolder>()
                for (i in 0 until foldersArr.length()) {
                    try {
                        val fo = foldersArr.getJSONObject(i)
                        parsedFolders.add(
                            NoteFolder(
                                id = fo.optString("id", "").ifEmpty { UUID.randomUUID().toString() },
                                name = fo.optString("name", tr("Папка")).ifBlank { tr("Папка") },
                                color = fo.optInt("color", 0xFF5B7CFA.toInt()),
                                time = fo.optLong("time", System.currentTimeMillis()),
                                parentId = if (fo.isNull("pid")) null else fo.optString("pid", "").ifEmpty { null }
                            )
                        )
                    } catch (_: Exception) {
                    }
                }
                if (replaceExisting) {
                    writeNoteFolders(parsedFolders)
                } else {
                    val curFolders = noteFolders()
                    val curIds = curFolders.map { it.id }.toHashSet()
                    for (f in parsedFolders) {
                        if (f.id !in curIds) {
                            curFolders.add(f)
                            curIds.add(f.id)
                        }
                    }
                    writeNoteFolders(curFolders)
                }
            } else if (replaceExisting) {
                writeNoteFolders(emptyList())
            }

            // 7. Notes
            var notesImported = 0
            val notesArr = meta.optJSONArray("notes")
            if (notesArr != null) {
                val parsedNotes = mutableListOf<Note>()
                for (i in 0 until notesArr.length()) {
                    try {
                        val n = parseNoteJson(notesArr.getJSONObject(i))
                        n.font = resolveFont(n.font)
                        parsedNotes.add(n)
                    } catch (_: Exception) {
                    }
                }
                if (replaceExisting) {
                    writeNotes(parsedNotes)
                    notesImported = parsedNotes.size
                } else {
                    val curNotes = notes()
                    val curIds = curNotes.map { it.id }.toHashSet()
                    for (n in parsedNotes) {
                        if (n.id !in curIds) {
                            curNotes.add(n)
                            curIds.add(n.id)
                            notesImported++
                        }
                    }
                    writeNotes(curNotes)
                }
            }

            cache.clear()
            bgCache.clear()
            bumpT9Version()
            BackupImportResult(importedKbs.size, fontsCount, dictsImported, notesImported, replaceExisting)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- global note style ----------
    fun globalNoteStyle(): NoteStyle {
        val raw = prefs.getString("global_note_style", null) ?: return NoteStyle()
        return try {
            val o = JSONObject(raw)
            val font = if (o.isNull("font")) null else o.optString("font", "").ifEmpty { null }
            val validFont = if (font != null && File(fontsDir, font).isFile) font else null
            NoteStyle(
                bg = o.optInt("bg", 0xFFFFF8E7.toInt()),
                fg = o.optInt("fg", 0xFF1B1B1B.toInt()),
                size = o.optDouble("size", 22.0).toFloat(),
                font = validFont
            )
        } catch (e: Exception) {
            NoteStyle()
        }
    }

    fun saveGlobalNoteStyle(s: NoteStyle) {
        val o = JSONObject()
        o.put("bg", s.bg)
        o.put("fg", s.fg)
        o.put("size", s.size.toDouble())
        o.put("font", s.font ?: JSONObject.NULL)
        prefs.edit().putString("global_note_style", o.toString()).apply()
    }

    fun effectiveNoteStyle(n: Note): NoteStyle = n.effectiveStyle(globalNoteStyle())

    fun applyGlobalNoteStyleToAllNotes(s: NoteStyle) {
        saveGlobalNoteStyle(s)
        val list = notes()
        for (n in list) {
            n.customStyle = false
            n.bg = s.bg
            n.fg = s.fg
            n.size = s.size
            n.font = s.font
        }
        writeNotes(list)
    }

    // ---------- note folders ----------
    fun noteFolders(): MutableList<NoteFolder> {
        val a = readArr("note_folders.json")
        val out = mutableListOf<NoteFolder>()
        for (i in 0 until a.length()) {
            try {
                val o = a.getJSONObject(i)
                out.add(
                    NoteFolder(
                        id = o.getString("id"),
                        name = o.optString("name", tr("Папка")).ifBlank { tr("Папка") },
                        color = o.optInt("color", 0xFF5B7CFA.toInt()),
                        time = o.optLong("time", 0L),
                        parentId = if (o.isNull("pid")) null else o.optString("pid", "").ifEmpty { null }
                    )
                )
            } catch (_: Exception) {
            }
        }
        return out.sortedBy { it.time }.toMutableList()
    }

    fun noteFolder(id: String?): NoteFolder? =
        if (id == null) null else noteFolders().firstOrNull { it.id == id }

    fun childNoteFolders(parentId: String?, all: List<NoteFolder> = noteFolders()): List<NoteFolder> {
        if (parentId != null) return all.filter { it.parentId == parentId }
        val validIds = all.map { it.id }.toHashSet()
        return all.filter { it.parentId == null || it.parentId !in validIds }
    }

    fun noteFolderPath(folderId: String?, all: List<NoteFolder> = noteFolders()): List<NoteFolder> {
        if (folderId == null) return emptyList()
        val byId = all.associateBy { it.id }
        val out = ArrayList<NoteFolder>()
        val seen = HashSet<String>()
        var cur = byId[folderId]
        while (cur != null && seen.add(cur.id)) {
            out.add(0, cur)
            cur = cur.parentId?.let { byId[it] }
        }
        return out
    }

    fun descendantFolderIds(folderId: String, all: List<NoteFolder> = noteFolders()): Set<String> {
        val res = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        res.add(folderId)
        queue.add(folderId)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (f in all) {
                if (f.parentId == cur && res.add(f.id)) {
                    queue.add(f.id)
                }
            }
        }
        return res
    }

    fun folderStats(folderId: String, allFolders: List<NoteFolder> = noteFolders(), allNotes: List<Note> = notes()): Pair<Int, Int> {
        val desc = descendantFolderIds(folderId, allFolders)
        val subCount = desc.size - 1
        val noteCount = allNotes.count { it.folderId != null && it.folderId in desc }
        return subCount to noteCount
    }

    fun flattenedNoteFolders(excludeSubtreeOf: String? = null): List<Pair<NoteFolder, Int>> {
        val all = noteFolders()
        val excluded = if (excludeSubtreeOf != null) descendantFolderIds(excludeSubtreeOf, all) else emptySet()
        val out = ArrayList<Pair<NoteFolder, Int>>()
        val visited = HashSet<String>()

        fun dfs(parentId: String?, depth: Int) {
            for (f in childNoteFolders(parentId, all)) {
                if (f.id in excluded || !visited.add(f.id)) continue
                out.add(f to depth)
                dfs(f.id, depth + 1)
            }
        }
        dfs(null, 0)
        return out
    }

    private fun writeNoteFolders(list: List<NoteFolder>) {
        val a = JSONArray()
        for (f in list) {
            val o = JSONObject()
            o.put("id", f.id)
            o.put("name", f.name)
            o.put("color", f.color)
            o.put("time", f.time)
            o.put("pid", f.parentId ?: JSONObject.NULL)
            a.put(o)
        }
        writeArr("note_folders.json", a)
    }

    fun saveNoteFolder(f: NoteFolder) {
        val list = noteFolders()
        val i = list.indexOfFirst { it.id == f.id }
        if (i >= 0) list[i] = f else list.add(f)
        writeNoteFolders(list)
    }

    fun moveNoteFolder(folderId: String, newParentId: String?): Boolean {
        val all = noteFolders()
        if (newParentId != null && newParentId in descendantFolderIds(folderId, all)) return false
        var changed = false
        for (f in all) {
            if (f.id == folderId) {
                f.parentId = newParentId
                changed = true
                break
            }
        }
        if (changed) writeNoteFolders(all)
        return changed
    }

    fun deleteNoteFolder(id: String, deleteNotesInside: Boolean) {
        val allFolders = noteFolders()
        val target = allFolders.firstOrNull { it.id == id }
        val upParent = target?.parentId
        val allNotes = notes()

        if (deleteNotesInside) {
            val desc = descendantFolderIds(id, allFolders)
            writeNoteFolders(allFolders.filter { it.id !in desc })
            writeNotes(allNotes.filter { it.folderId == null || it.folderId !in desc })
        } else {
            val remaining = allFolders.filter { it.id != id }
            for (f in remaining) {
                if (f.parentId == id) f.parentId = upParent
            }
            writeNoteFolders(remaining)
            var changed = false
            for (n in allNotes) {
                if (n.folderId == id) {
                    n.folderId = upParent
                    changed = true
                }
            }
            if (changed) writeNotes(allNotes)
        }
    }

    fun moveNoteToFolder(noteId: String, folderId: String?) {
        val list = notes()
        for (n in list) {
            if (n.id == noteId) {
                n.folderId = folderId
                break
            }
        }
        writeNotes(list)
    }

    // ---------- notes ----------
    fun notes(): MutableList<Note> {
        val a = readArr("notes.json")
        val out = mutableListOf<Note>()
        for (i in 0 until a.length()) {
            try {
                out.add(parseNoteJson(a.getJSONObject(i)))
            } catch (e: Exception) {
            }
        }
        return out.sortedByDescending { it.time }.toMutableList()
    }

    fun note(id: String): Note? = notes().firstOrNull { it.id == id }

    private fun writeNotes(list: List<Note>) {
        val a = JSONArray()
        for (n in list) a.put(noteToJson(n))
        writeArr("notes.json", a)
    }

    fun saveNote(n: Note) {
        val list = notes()
        val i = list.indexOfFirst { it.id == n.id }
        if (i >= 0) list[i] = n else list.add(n)
        writeNotes(list)
    }

    fun deleteNote(id: String) {
        writeNotes(notes().filter { it.id != id })
    }

    // ---------- recent emojis ----------
    fun recentEmojis(): List<String> {
        val raw = prefs.getString("recent_emojis", "") ?: ""
        if (raw.isEmpty()) return emptyList()
        return raw.split('\n').filter { it.isNotEmpty() }
    }

    fun addRecentEmoji(emoji: String) {
        if (emoji.isEmpty()) return
        val list = recentEmojis().toMutableList()
        list.remove(emoji)
        list.add(0, emoji)
        val trimmed = if (list.size > 48) list.subList(0, 48) else list
        prefs.edit().putString("recent_emojis", trimmed.joinToString("\n")).apply()
    }
}
