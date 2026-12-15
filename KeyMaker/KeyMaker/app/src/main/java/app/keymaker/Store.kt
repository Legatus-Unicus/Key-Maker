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
        val k = FontLayout.build(fontName.substringBeforeLast('.'), fontName, chars, script)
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
        val h = JSONArray()
        for (s in k.hold) h.put(s)
        o.put("h", h)
        return o
    }

    private fun parseKey(o: JSONObject): Key {
        val hold = mutableListOf<String>()
        val h = o.optJSONArray("h")
        if (h != null) for (i in 0 until h.length()) hold.add(h.getString(i))
        return Key(o.optString("l", ""), o.optString("u", ""), hold, o.optDouble("w", 1.0).toFloat())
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
        o.put("kh", t.keyHeight); o.put("gap", t.gap); o.put("rad", t.radius)
        o.put("ts", t.textScale); o.put("ka", t.keyAlpha); o.put("img", t.bgImage ?: ""); o.put("tb", t.toolbar)
        return o
    }

    private fun parseTheme(o: JSONObject?): Theme {
        val t = Theme()
        if (o == null) return t
        t.bg = o.optInt("bg", t.bg); t.key = o.optInt("key", t.key); t.fn = o.optInt("fn", t.fn)
        t.accent = o.optInt("ac", t.accent); t.text = o.optInt("tx", t.text)
        t.keyHeight = o.optInt("kh", t.keyHeight); t.gap = o.optInt("gap", t.gap); t.radius = o.optInt("rad", t.radius)
        t.textScale = o.optInt("ts", t.textScale); t.keyAlpha = o.optInt("ka", t.keyAlpha)
        val img = o.optString("img", "")
        t.bgImage = if (img.isEmpty()) null else img
        t.toolbar = o.optBoolean("tb", true)
        return t
    }

    // ---------- keyboards ----------
    private fun parseKb(o: JSONObject): Keyboard {
        val id = o.optString("id", "").ifEmpty { UUID.randomUUID().toString() }
        val name = o.optString("name", "Клавиатура").ifBlank { "Клавиатура" }
        val font = if (o.isNull("font")) null else o.optString("font", "").ifEmpty { null }
        val inSw = o.optBoolean("sw", true)
        if (o.has("letters")) {
            val syms = mutableListOf<Page>()
            val sa = o.optJSONArray("symbols")
            if (sa != null) for (i in 0 until sa.length()) syms.add(parsePage(sa.getJSONArray(i)))
            if (syms.isEmpty()) syms.addAll(Defaults.symbolPages())
            return Keyboard(id, name, font, parsePage(o.getJSONArray("letters")), syms, parseTheme(o.optJSONObject("theme")), inSw)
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
        return Keyboard(id, name, font, letters, syms, Theme(), inSw)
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
        val sa = JSONArray()
        for (p in k.symbols) sa.put(pageJson(p))
        o.put("symbols", sa)
        o.put("theme", themeJson(k.theme))
        o.put("sw", k.inSwitcher)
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
            val fName = k.font
            val fFile = if (fName != null) File(fontsDir, fName).takeIf { it.isFile } else null
            val bName = k.theme.bgImage
            val bFile = if (bName != null) File(ctx.filesDir, "bg/" + bName).takeIf { it.isFile } else null

            val meta = JSONObject()
            meta.put("format", "keymaker-kb")
            meta.put("version", 1)
            meta.put("keyboard", kbToJson(k))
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
            kb.name = kb.name.ifBlank { "Импортированная клавиатура" }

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

            saveKeyboard(kb)
            ImportResult(kb, importedFont, fontReused, missingFont, hasBg)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- notes ----------
    fun notes(): MutableList<Note> {
        val a = readArr("notes.json")
        val out = mutableListOf<Note>()
        for (i in 0 until a.length()) {
            try {
                val o = a.getJSONObject(i)
                out.add(
                    Note(
                        o.getString("id"), o.getString("title"), o.getString("text"),
                        if (o.isNull("font")) null else o.getString("font"), o.getLong("time"),
                        o.optInt("bg", 0xFFFFF8E7.toInt()), o.optInt("fg", 0xFF1B1B1B.toInt()),
                        o.optDouble("size", 22.0).toFloat(), o.optString("spans", "[]")
                    )
                )
            } catch (e: Exception) {
            }
        }
        return out.sortedByDescending { it.time }.toMutableList()
    }

    fun note(id: String): Note? = notes().firstOrNull { it.id == id }

    private fun writeNotes(list: List<Note>) {
        val a = JSONArray()
        for (n in list) {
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
            a.put(o)
        }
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
}
