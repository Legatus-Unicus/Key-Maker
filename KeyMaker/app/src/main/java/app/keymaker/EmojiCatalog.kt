package app.keymaker

import android.content.Context
import android.graphics.Paint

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

    private val byCategory = HashMap<String, List<String>>()
    private var loaded = false

    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        val paint = Paint()
        val temp = LinkedHashMap<String, MutableList<String>>()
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
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        byCategory.clear()
        byCategory.putAll(temp)
        loaded = true
    }

    private fun hasGlyphSafe(paint: Paint, s: String): Boolean {
        return try {
            paint.hasGlyph(s)
        } catch (_: Exception) {
            true
        }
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
