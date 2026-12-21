package app.keymaker

/**
 * Complete offline New Ithkuil (TNIL / Ithkuil IV) morphological parser and script generator
 * ported directly from `@zsnout/ithkuil` (`v8.zsnout.com/ithkuil/script`) and mapped 1-to-1
 * to the OpenType (`ccmp` / `mark` / `mkmk`) glyph tables of `IthkuilBasic.ttf`.
 */
object IthkuilScriptConverter {

    // ==================== 1. FONT GLYPH MAPS (100% verified against IthkuilBasic.ttf) ====================

    private val DIAC_TO_FONT: Map<String, String> = hashMapOf(
        "DOT" to "a",
        "HORIZ_BAR" to "ä",
        "VERT_BAR" to "ï",
        "DIAG_BAR" to "i",
        "TWO_PART_DIAG_BAR" to "äi",
        "HORIZ_WITH_TOP_LINE" to "ë",
        "HORIZ_WITH_BOTTOM_LINE" to "e",
        "VERT_WITH_LEFT_LINE" to "ü",
        "VERT_WITH_RIGHT_LINE" to "u",
        "CURVE_TO_LEFT" to "ò",
        "CURVE_TO_RIGHT" to "ó",
        "CURVE_TO_TOP" to "o",
        "CURVE_TO_BOTTOM" to "ö",
        "CURVE_TO_BOTTOM_WITH_LINE" to "ő",
        "CURVE_TO_LEFT_WITH_DOT" to "aò",
        "CURVE_TO_RIGHT_WITH_DOT" to "aó",
        // Vowel aliases (matching CORE_DIACRITICS)
        "a" to "a",
        "ä" to "ä",
        "e" to "e",
        "ë" to "ë",
        "i" to "i",
        "o" to "o",
        "ö" to "ö",
        "u" to "u",
        "ü" to "ü"
    )

    private fun coreToFont(name: String): String = when (name) {
        "STANDARD_PLACEHOLDER" -> "}"
        "ALPHABETIC_PLACEHOLDER" -> "{"
        "STRESSED_SYLLABLE_PLACEHOLDER" -> "|"
        "TONAL_PLACEHOLDER" -> "Z"
        "BIAS" -> "Ʃ"
        "ḑ" -> "ḍ"
        "ṭ" -> "ţ"
        "ḷ" -> "ļ"
        "ẓ" -> "ż"
        else -> name
    }

    private fun extToFont(name: String?): String = when (name) {
        null, "", "_" -> ""
        "CORE_GEMINATE" -> "="
        "EXTENSION_GEMINATE" -> "≈"
        "p_WITH_LINE" -> "P"
        "d_WITH_LINE" -> "D"
        "g_WITH_LINE" -> "G"
        "r_FLIPPED" -> "ɹ"
        "'" -> "ʔ"
        "EJECTIVE", "\"" -> "ʖ"
        "VELARIZED", "¿" -> "ʕ"
        "ḑ" -> "ḍ"
        "ṭ" -> "ţ"
        "ḷ" -> "ļ"
        "ẓ" -> "ż"
        else -> name
    }

    private fun diacToFont(name: String?): String =
        if (name.isNullOrEmpty()) "" else (DIAC_TO_FONT[name] ?: "")

    // Primary Character tables (exact port of script/primary/*)
    private val PRIMARY_TOP_LEFT: Map<String, Map<String, String?>> = hashMapOf(
        "M" to hashMapOf("DEL" to null, "PRX" to "s", "ICP" to "t", "ATV" to "d", "GRA" to "m", "DPL" to "n"),
        "G" to hashMapOf("DEL" to "p", "PRX" to "g", "ICP" to "ž", "ATV" to "ḑ", "GRA" to "v", "DPL" to "x"),
        "N" to hashMapOf("DEL" to "š", "PRX" to "EXTENSION_GEMINATE", "ICP" to "w", "ATV" to "h", "GRA" to "f", "DPL" to "ř"),
        "A" to hashMapOf("DEL" to "b", "PRX" to "k", "ICP" to "c", "ATV" to "č", "GRA" to "ż", "DPL" to "j")
    )

    private fun primaryBottomRight(func: String, ver: String, isDuplex: Boolean, stem: Int): String? {
        val s = stem.coerceIn(0, 3)
        return when (func) {
            "DYN" -> when (ver) {
                "CPT" -> if (isDuplex) arrayOf("ḑ", "r", "ř", "v")[s] else arrayOf("ţ", "s", "x", "f")[s]
                else -> if (isDuplex) arrayOf("d_WITH_LINE", "n", "ň", "ž")[s] else arrayOf("d", "m", "CORE_GEMINATE", "t")[s]
            }
            else -> when (ver) {
                "CPT" -> if (isDuplex) arrayOf("č", "r_FLIPPED", "g_WITH_LINE", "h")[s] else arrayOf("k", "l", "g", "EXTENSION_GEMINATE")[s]
                else -> if (isDuplex) arrayOf("c", "z", "p_WITH_LINE", "w")[s] else arrayOf("b", null, "p", "š")[s]
            }
        }
    }

    private val CA_BOTTOM_LEFT_DIACRITIC: Map<String, String> = hashMapOf(
        "SS" to "DIAG_BAR",
        "SC" to "VERT_BAR",
        "SF" to "HORIZ_BAR",
        "DS" to "HORIZ_WITH_TOP_LINE",
        "DC" to "VERT_WITH_RIGHT_LINE",
        "DF" to "CURVE_TO_BOTTOM",
        "FS" to "CURVE_TO_TOP",
        "FC" to "TWO_PART_DIAG_BAR",
        "FF" to "CURVE_TO_BOTTOM_WITH_LINE"
    )

    private fun affiliationEssenceDiacritic(essence: String, affiliation: String): String? =
        if (essence == "RPV") {
            when (affiliation) {
                "CSL" -> "HORIZ_WITH_BOTTOM_LINE"
                "ASO" -> "VERT_WITH_LEFT_LINE"
                "VAR" -> "CURVE_TO_TOP"
                "COA" -> "CURVE_TO_BOTTOM"
                else -> null
            }
        } else {
            when (affiliation) {
                "ASO" -> "DIAG_BAR"
                "VAR" -> "VERT_BAR"
                "COA" -> "HORIZ_BAR"
                else -> null
            }
        }

    private val CONTEXT_DIACRITIC: Map<String, String> = hashMapOf(
        "FNC" to "DOT",
        "RPS" to "HORIZ_BAR",
        "AMG" to "DIAG_BAR"
    )

    private val PRIMARY_UNDERPOSED_DIACRITIC: Map<String, String> = hashMapOf(
        "UNF/K" to "DOT",
        "FRM" to "HORIZ_BAR",
        "1" to "VERT_BAR",
        "2" to "HORIZ_WITH_BOTTOM_LINE"
    )

    // Affix degrees 0..9 + CA stacking (exact port of AFFIX_DEGREES)
    private val AFFIX_DEGREE_DIACRITICS = arrayOf(
        "CURVE_TO_RIGHT",         // 0
        "DOT",                    // 1
        "HORIZ_WITH_BOTTOM_LINE", // 2
        "VERT_WITH_RIGHT_LINE",   // 3
        "CURVE_TO_TOP",           // 4
        "DIAG_BAR",               // 5
        "CURVE_TO_BOTTOM",        // 6
        "VERT_WITH_LEFT_LINE",    // 7
        "HORIZ_WITH_TOP_LINE",    // 8
        "HORIZ_BAR"               // 9
    )

    // Quaternary tables (exact port of script/quaternary/index.tsx)
    private val CASE_SCOPE_DIACRITIC: Map<String, String?> = hashMapOf(
        "CCN" to null, "CCA" to "DOT", "CCS" to "DIAG_BAR",
        "CCQ" to "CURVE_TO_TOP", "CCP" to "CURVE_TO_BOTTOM", "CCV" to "HORIZ_BAR"
    )
    private val MOOD_DIACRITIC: Map<String, String?> = hashMapOf(
        "FAC" to null, "SUB" to "DOT", "ASM" to "DIAG_BAR",
        "SPC" to "CURVE_TO_TOP", "COU" to "CURVE_TO_BOTTOM", "HYP" to "HORIZ_BAR"
    )
    private val CASE_TO_EXT = arrayOf(null, "d", "š", "g", "p", "t", "k", "b", "m")
    private val ILLOCUTION_TO_EXT: Map<String, String> = hashMapOf(
        "ASR" to "s", "DIR" to "ḑ", "DEC" to "f", "IRG" to "ř",
        "VRF" to "v", "ADM" to "ţ", "POT" to "x", "HOR" to "n", "CNJ" to "z"
    )
    private val VALIDATION_TO_EXT: Map<String, String> = hashMapOf(
        "OBS" to "s", "REC" to "ḑ", "PUP" to "f", "RPR" to "ř",
        "IMA" to "v", "CVN" to "ţ", "ITU" to "x", "INF" to "n", "USP" to "z"
    )
    private val QUATERNARY_DIACRITIC_MAP = arrayOf(
        null, "DOT", "HORIZ_BAR", "CURVE_TO_LEFT", "CURVE_TO_RIGHT",
        "HORIZ_WITH_BOTTOM_LINE", "HORIZ_WITH_TOP_LINE", "CURVE_TO_TOP", "CURVE_TO_BOTTOM"
    )

    // Tertiary tables (exact IthkuilBasic.ttf Lookup 5 ligatures + LEVEL_TO_DIACRITIC_MAP)
    private val VALENCE_GLYPHS: Map<String, String> = hashMapOf(
        "MNO" to "≡", "PRL" to "≡az", "CRO" to "≡za", "RCP" to "≡zz",
        "CPL" to "≡sa", "DUP" to "≡as", "DEM" to "≡af", "CNG" to "≡av", "PTI" to "≡sf"
    )
    private val TERTIARY_SEGMENT_GLYPHS: Map<String, String> = hashMapOf(
        // Phases
        "PUN" to "⋮aïa", "ITR" to "⋮sïa", "REP" to "⋮aïs", "ITM" to "⋮sïs", "RCT" to "⋮aïz",
        "FRE" to "⋮pïs", "FRG" to "⋮sïp", "VAC" to "⋮pïa", "FLC" to "⋮aïp",
        // Effects
        "1:BEN" to "⋮aia", "2:BEN" to "⋮sia", "3:BEN" to "⋮ais", "SLF:BEN" to "⋮sis", "UNK" to "⋮zia",
        "SLF:DET" to "⋮aiz", "3:DET" to "⋮sim", "2:DET" to "⋮mia", "1:DET" to "⋮aim",
        // Aspects (36)
        "RTR" to "⋮aäi", "PRS" to "⋮aäţ", "HAB" to "⋮aäḍ", "PRG" to "⋮säi", "IMM" to "⋮säţ",
        "PCS" to "⋮säḍ", "REG" to "⋮fäa", "SMM" to "⋮fäi", "ATP" to "⋮fäz",
        "RSM" to "⋮iäa", "CSS" to "⋮ţäa", "PAU" to "⋮ḍäa", "RGR" to "⋮iäs", "PCL" to "⋮ţäs",
        "CNT" to "⋮ḍäs", "ICS" to "⋮aäf", "EXP" to "⋮iäf", "IRP" to "⋮zäf",
        "PMP" to "⋮aäk", "CLM" to "⋮aäg", "DLT" to "⋮aä≈", "TMP" to "⋮aäš", "XPD" to "⋮aäp",
        "LIM" to "⋮aät", "EPD" to "⋮aäř", "PTC" to "⋮aäx", "PPR" to "⋮aä=",
        "DCL" to "⋮käa", "CCL" to "⋮gäa", "CUL" to "⋮≈äa", "IMD" to "⋮šäa", "TRD" to "⋮päa",
        "TNS" to "⋮täa", "ITC" to "⋮řäa", "MTV" to "⋮xäa", "SQN" to "⋮=äa"
    )
    private val LEVEL_DIACRITIC: Map<String, String> = hashMapOf(
        "MIN" to "DOT", "SBE" to "HORIZ_WITH_TOP_LINE", "IFR" to "VERT_WITH_LEFT_LINE",
        "DFT" to "CURVE_TO_TOP", "EQU" to "DIAG_BAR", "SUR" to "CURVE_TO_BOTTOM",
        "SPL" to "VERT_WITH_RIGHT_LINE", "SPQ" to "HORIZ_WITH_BOTTOM_LINE", "MAX" to "HORIZ_BAR"
    )

    // Bias tables (exact port of script/bias/index.tsx + generate/adjunct/bias.ts)
    private val BIAS_EXTENSIONS = arrayOf(
        null, "l", "z", "s", "k", "g", "EXTENSION_GEMINATE", "CORE_GEMINATE",
        "d", "t", "š", "p", "x", "ř", "ţ", "f"
    )
    private val BIAS_SCRIPT_ORDER = listOf(
        "ACC", "ACH", "ADS", "ANN", "ANP", "APB", "APH", "ARB", "ATE", "CMD", "CNV", "COI",
        "CRP", "CRR", "CTP", "CTV", "DCC", "DEJ", "DES", "DFD", "DIS", "DLC", "DOL", "DPB",
        "DRS", "DUB", "EUH", "EUP", "EXA", "EXG", "MNF", "FOR", "FSC", "GRT", "IDG", "IFT",
        "IPL", "IPT", "IRO", "ISP", "IVD", "MAN", "OPT", "PES", "PPT", "PPX", "PPV", "PSC",
        "PSM", "RAC", "RFL", "RSG", "RPU", "RVL", "SAT", "SGS", "SKP", "SOL", "STU", "TRP", "VEX"
    )
    private val BIAS_ITHKUIL_TO_CODE: Map<String, String> = hashMapOf(
        "lf" to "ACC", "mçt" to "ACH", "lļ" to "ADS", "drr" to "ANN", "lst" to "ANP", "řs" to "APB",
        "vvz" to "APH", "xtļ" to "ARB", "ňj" to "ATE", "pļļ" to "CMD", "rrj" to "CNV", "ššč" to "COI",
        "gžž" to "CRP", "ňţ" to "CRR", "kšš" to "CTP", "gvv" to "CTV", "gzj" to "DCC", "žžg" to "DEJ",
        "mřř" to "DES", "cč" to "DFD", "kff" to "DIS", "żmm" to "DLC", "řřx" to "DOL", "ffx" to "DPB",
        "pfc" to "DRS", "mmf" to "DUB", "gzz" to "EUH", "vvt" to "EUP", "kçç" to "EXA", "rrs" to "EXG",
        "lzp" to "FOR", "žžj" to "FSC", "mmh" to "GRT", "pšš" to "IDG", "vvr" to "IFT", "vll" to "IPL",
        "žžv" to "IPT", "mmž" to "IRO", "lçp" to "ISP", "řřn" to "IVD", "msk" to "MAN", "pss" to "MNF",
        "ççk" to "OPT", "ksp" to "PES", "mll" to "PPT", "llh" to "PPX", "sl" to "PPV", "žžt" to "PSC",
        "nnţ" to "PSM", "kll" to "RAC", "llm" to "RFL", "msf" to "RSG", "šštļ" to "RPU", "mmļ" to "RVL",
        "ļţ" to "SAT", "ltç" to "SGS", "rnž" to "SKP", "ňňs" to "SOL", "ļļč" to "STU", "llč" to "TRP", "ksk" to "VEX"
    )

    // ==================== 2. GRAMMAR CONSTANTS (exact port of generate/*) ====================

    private val ALL_AFFILIATIONS = listOf("CSL", "COA", "ASO", "VAR")
    private val ALL_CONFIGURATIONS = listOf(
        "UPX", "DPX",
        "MSS", "MSC", "MSF", "MDS", "MDC", "MDF", "MFS", "MFC", "MFF",
        "DSS", "DSC", "DSF", "DDS", "DDC", "DDF", "DFS", "DFC", "DFF"
    )
    private val ALL_EXTENSIONS = listOf("DEL", "PRX", "ICP", "ATV", "GRA", "DPL")
    private val ALL_PERSPECTIVES = listOf("M", "G", "N", "A")
    private val ALL_ESSENCES = listOf("NRM", "RPV")

    private val ALL_VALENCES = listOf("MNO", "PRL", "CRO", "RCP", "CPL", "DUP", "DEM", "CNG", "PTI")
    private val ALL_PHASES = listOf("PUN", "ITR", "REP", "ITM", "RCT", "FRE", "FRG", "VAC", "FLC")
    private val ALL_EFFECTS = listOf("1:BEN", "2:BEN", "3:BEN", "SLF:BEN", "UNK", "SLF:DET", "3:DET", "2:DET", "1:DET")
    private val ALL_LEVELS = listOf("MIN", "SBE", "IFR", "DFT", "EQU", "SUR", "SPL", "SPQ", "MAX")
    private val ALL_ASPECTS = listOf(
        "RTR", "PRS", "HAB", "PRG", "IMM", "PCS", "REG", "SMM", "ATP",
        "RSM", "CSS", "PAU", "RGR", "PCL", "CNT", "ICS", "EXP", "IRP",
        "PMP", "CLM", "DLT", "TMP", "XPD", "LIM", "EPD", "PTC", "PPR",
        "DCL", "CCL", "CUL", "IMD", "TRD", "TNS", "ITC", "MTV", "SQN"
    )
    private val ALL_MOODS = listOf("FAC", "SUB", "ASM", "SPC", "COU", "HYP")
    private val ALL_CASE_SCOPES = listOf("CCN", "CCA", "CCS", "CCQ", "CCP", "CCV")
    private val ALL_ILLOCUTIONS = listOf("ASR", "DIR", "DEC", "IRG", "VRF", "ADM", "POT", "HOR", "CNJ")
    private val ALL_VALIDATIONS = listOf("OBS", "REC", "PUP", "RPR", "USP", "IMA", "CVN", "ITU", "INF")
    private val ALL_VALIDATIONS_DIACRITIC_ORDER = listOf("OBS", "REC", "PUP", "RPR", "IMA", "CVN", "ITU", "INF", "USP")

    private val ALL_CASES_SKIPPING_DEGREE_8: List<String?> = listOf(
        "THM", "INS", "ABS", "AFF", "STM", "EFF", "ERG", "DAT", "IND",
        "POS", "PRP", "GEN", "ATT", "PDC", "ITP", "OGN", "IDP", "PAR",
        "APL", "PUR", "TRA", "DFR", "CRS", "TSP", "CMM", "CMP", "CSD",
        "FUN", "TFM", "CLA", "RSL", "CSM", "CON", "AVR", "CVS", "SIT",
        "PRN", "DSP", "COR", "CPS", "COM", "UTL", "PRD", null, "RLT",
        "ACT", "ASI", "ESS", "TRM", "SEL", "CFM", "DEP", null, "VOC",
        "LOC", "ATD", "ALL", "ABL", "ORI", "IRL", "INV", null, "NAV",
        "CNR", "ASS", "PER", "PRO", "PCV", "PCR", "ELP", null, "PLM"
    )
    private val ALL_CASES_SET: Set<String> = ALL_CASES_SKIPPING_DEGREE_8.filterNotNull().toHashSet()
    private val ALL_CASES_LIST: List<String> = ALL_CASES_SKIPPING_DEGREE_8.filterNotNull()

    private val REGISTER_ITHKUIL_TO_CODE: Map<String, String> = hashMapOf(
        "ha" to "DSV:START", "hai" to "DSV:END",
        "he" to "PNT:START", "hei" to "PNT:END",
        "hi" to "SPF:START", "hiu" to "SPF:END",
        "ho" to "EXM:START", "hoi" to "EXM:END",
        "hu" to "CGT:START", "hui" to "CGT:END",
        "hü" to "END:END"
    )

    // Referents (ordered longest-first for greedy matching, matching ALL_REFERENTS.slice().reverse())
    private val REFERENTS_NORMAL: List<Pair<String, String>> = listOf(
        "PVS:DET" to "ňň", "PVS:BEN" to "nn", "PVS:NEU" to "mm",
        "Obv:DET" to "řř", "Obv:BEN" to "rr", "Obv:NEU" to "ll",
        "Rdp:DET" to "kh", "Rdp:BEN" to "ph", "Rdp:NEU" to "th",
        "Mx:DET" to "j", "Mx:BEN" to "č", "Mx:NEU" to "c",
        "pi:DET" to "v", "pi:BEN" to "f", "pi:NEU" to "ż",
        "mi:DET" to "ḑ", "mi:BEN" to "ţ", "mi:NEU" to "z",
        "pa:DET" to "g", "pa:BEN" to "k", "pa:NEU" to "ň",
        "ma:DET" to "b", "ma:BEN" to "p", "ma:NEU" to "m",
        "2p:DET" to "d", "2p:BEN" to "t", "2p:NEU" to "n",
        "2m:DET" to "ž", "2m:BEN" to "š", "2m:NEU" to "s",
        "1m:DET" to "ř", "1m:BEN" to "r", "1m:NEU" to "l"
    )
    private val REFERENTS_AFFIX: List<Pair<String, String>> = listOf(
        "PVS:DET" to "ňç", "PVS:BEN" to "nç", "PVS:NEU" to "mç",
        "Obv:DET" to "řç", "Obv:BEN" to "rç", "Obv:NEU" to "lç",
        "Rdp:DET" to "kh", "Rdp:BEN" to "ph", "Rdp:NEU" to "th",
        "Mx:DET" to "j", "Mx:BEN" to "č", "Mx:NEU" to "c",
        "pi:DET" to "v", "pi:BEN" to "f", "pi:NEU" to "ż",
        "mi:DET" to "ḑ", "mi:BEN" to "ţ", "mi:NEU" to "z",
        "pa:DET" to "g", "pa:BEN" to "k", "pa:NEU" to "ň",
        "ma:DET" to "b", "ma:BEN" to "p", "ma:NEU" to "m",
        "2p:DET" to "d", "2p:BEN" to "t", "2p:NEU" to "n",
        "2m:DET" to "ž", "2m:BEN" to "š", "2m:NEU" to "s",
        "1m:DET" to "ř", "1m:BEN" to "r", "1m:NEU" to "l"
    )
    private val REF_CODE_TO_NORMAL: Map<String, String> = REFERENTS_NORMAL.toMap()

    // VowelForm table (exact port of parse/vowel-form.ts)
    private class VForm(val sequence: Int, val degree: Int, val hasGlottalStop: Boolean = false)

    private val VFORM_MAP: Map<String, VForm> = hashMapOf(
        "ae" to VForm(1, 0), "a" to VForm(1, 1), "ä" to VForm(1, 2), "e" to VForm(1, 3), "i" to VForm(1, 4),
        "ëi" to VForm(1, 5), "ö" to VForm(1, 6), "o" to VForm(1, 7), "ü" to VForm(1, 8), "u" to VForm(1, 9),

        "ea" to VForm(2, 0), "ai" to VForm(2, 1), "au" to VForm(2, 2), "ei" to VForm(2, 3), "eu" to VForm(2, 4),
        "ëu" to VForm(2, 5), "ou" to VForm(2, 6), "oi" to VForm(2, 7), "iu" to VForm(2, 8), "ui" to VForm(2, 9),

        "üo" to VForm(3, 0), "ia" to VForm(3, 1), "uä" to VForm(3, 1), "ie" to VForm(3, 2), "uë" to VForm(3, 2),
        "io" to VForm(3, 3), "üä" to VForm(3, 3), "iö" to VForm(3, 4), "üë" to VForm(3, 4), "eë" to VForm(3, 5),
        "uö" to VForm(3, 6), "öë" to VForm(3, 6), "uo" to VForm(3, 7), "öä" to VForm(3, 7), "ue" to VForm(3, 8),
        "ië" to VForm(3, 8), "ua" to VForm(3, 9), "iä" to VForm(3, 9),

        "üö" to VForm(4, 0), "ao" to VForm(4, 1), "aö" to VForm(4, 2), "eo" to VForm(4, 3), "eö" to VForm(4, 4),
        "oë" to VForm(4, 5), "öe" to VForm(4, 6), "oe" to VForm(4, 7), "öa" to VForm(4, 8), "oa" to VForm(4, 9)
    )

    private fun parseVowelForm(raw: String): VForm? {
        val hasG = raw.contains('\'')
        val clean = raw.replace("'", "")
        if (clean.isEmpty()) return null
        val key = if (clean.length == 2 && clean[0] == clean[1]) clean.substring(0, 1) else clean
        val base = VFORM_MAP[key] ?: return null
        return VForm(base.sequence, base.degree, hasG)
    }

    // ==================== 3. COMPLETE CA GENERATOR & LOOKUP TABLE (3,840 exact forms) ====================

    private data class CaData(
        val affiliation: String = "CSL",
        val configuration: String = "UPX",
        val extension: String = "DEL",
        val perspective: String = "M",
        val essence: String = "NRM"
    )

    private val ILLEGAL_CONSONANT_RE = Regex(
        "[dt][szšžcżčjḑţ]|[kg][xň]|[cżčj][szšžç]|ç[szšžżjļh]|[szšžcżčjxļh]ç|m[pb][fvtd]|" +
            "(?:m[pb]|n[tdkg]|ň[kg])[szšžcżčjç]|ň[kgxy]|x[szšžçgļňyhř]|[bdghç]ļ|ļ[hļszšžç]|" +
            "[ļxç]h\$|[rh]ř|s[šzž]|z[šžs]|š[zžs]|ž[šzs]|bp|pb|kg|gk|dp|pd|fv|ţḑ|sz|šž|vf|ḑţ|" +
            "zs|žš|cż|żc|čj|jč|čc|jc|čż|jż|šc|šż|žc|žż|sż|nc|nč|nż|nj|ngḑ|np|nb|řr|nf(?!\$)|nv(?!\$)|[wy](?!\$)"
    )

    private fun isLegalConsonantForm(s: String): Boolean = !ILLEGAL_CONSONANT_RE.containsMatchIn(s)

    private val CFG_TO_ITH: Map<String, String> = hashMapOf(
        "UPX" to "", "DPX" to "s",
        "DSS" to "c", "DSC" to "ks", "DSF" to "ps", "DDS" to "ţs", "DDC" to "fs", "DDF" to "š",
        "DFS" to "č", "DFC" to "kš", "DFF" to "pš",
        "MSS" to "t", "MSC" to "k", "MSF" to "p", "MDS" to "ţ", "MDC" to "f", "MDF" to "ç",
        "MFS" to "z", "MFC" to "ž", "MFF" to "ż"
    )

    private fun caToIthkuil(ca: CaData): String {
        val cfg = CFG_TO_ITH[ca.configuration] ?: ""
        val isUpx = ca.configuration == "UPX"
        val ext = when (ca.extension) {
            "PRX" -> if (isUpx) "d" else "t"
            "ICP" -> if (isUpx) "g" else "k"
            "ATV" -> if (isUpx) "b" else "p"
            "GRA" -> if (isUpx) "gz" else "g"
            "DPL" -> if (isUpx) "bz" else "b"
            else -> ""
        }
        val affAlone = cfg.isEmpty() && ext.isEmpty() && ca.perspective == "M" && ca.essence == "NRM"
        val aff = when (ca.affiliation) {
            "COA" -> if (affAlone) "rļ" else "r"
            "ASO" -> if (affAlone) "nļ" else "l"
            "VAR" -> if (affAlone) "ň" else "ř"
            else -> ""
        }
        val peAlone = aff.isEmpty() && cfg.isEmpty() && ext.isEmpty()
        val pre = aff + cfg + ext
        val afterKpt = pre.isNotEmpty() && (pre.last() == 'k' || pre.last() == 'p' || pre.last() == 't')
        val pe = when (ca.perspective) {
            "G" -> if (ca.essence == "RPV") "ř" else "r"
            "M" -> when {
                ca.essence == "RPV" -> if (peAlone) "tļ" else "l"
                peAlone -> "l"
                else -> ""
            }
            else -> if (ca.essence == "NRM") {
                if (ca.perspective == "N") (if (peAlone) "v" else "w") else (if (peAlone) "j" else "y")
            } else {
                if (ca.perspective == "N") (if (afterKpt) "h" else "m") else (if (afterKpt) "ç" else "n")
            }
        }
        var s = pre + pe
        s = s.replace("pp", "mp").replace("tt", "nt").replace("kk", "nk").replace("ll", "pļ")
            .replace("pb", "mb").replace("kg", "ng").replace("çy", "nd")
            .replace("rr", "ns").replace("rř", "nš").replace("řr", "ňs").replace("řř", "ňš")
        s = s.replace(Regex("(.)gm"), "$1x")
            .replace(Regex("(.)gn"), "$1ň")
            .replace("nň", "ňn")
            .replace(Regex("(.)çx"), "$1xw")
            .replace(Regex("(.)bm"), "$1v")
            .replace(Regex("(.)bn"), "$1ḑ")
            .replace("fv", "vw")
            .replace("ţḑ", "ḑy")
        return s
    }

    private fun attemptGemination(text: String): String {
        if (text.length == 1) return text + text
        if (text == "tļ") return "ttļ"
        if (Regex("^[tkpdgb][lrřwy]").containsMatchIn(text)) return "${text[0]}${text[0]}${text.substring(1)}"
        val sib = Regex("[sšzžçcčjż]").find(text)
        if (sib != null) {
            val idx = sib.range.first
            return text.substring(0, idx) + text[idx] + text.substring(idx)
        }
        if (Regex("^[fţvḑnmň]").containsMatchIn(text)) return "${text[0]}${text[0]}${text.substring(1)}"
        if (Regex("^[tkp][sšfţç]").containsMatchIn(text)) return "${text[0]}${text[1]}${text[1]}${text.substring(2)}"

        val endSubs = arrayOf(
            "pt" to "bbḑ", "pk" to "bbv", "kt" to "ggḑ", "kp" to "ggv", "tk" to "ḑvv", "tp" to "ddv",
            "pm" to "vvm", "pn" to "vvn", "km" to "xxm", "kn" to "xxn", "tm" to "ḑḑm", "tn" to "ḑḑn",
            "bm" to "mmw", "bn" to "mml", "gm" to "ňňw", "gn" to "ňňl", "dm" to "nnw", "dn" to "nnl"
        )
        for ((suf, rep) in endSubs) {
            if (text.endsWith(suf)) return text.dropLast(suf.length) + rep
        }
        if (text.isNotEmpty() && (text[0] == 'l' || text[0] == 'r' || text[0] == 'ř')) {
            val rest = attemptGemination(text.substring(1))
            val firstAttempt = text[0] + rest
            if (rest != text.substring(1) && isLegalConsonantForm(firstAttempt)) return firstAttempt
            return "${text[0]}${text[0]}${text.substring(1)}"
        }
        return text
    }

    private fun geminateCa(ca: String): String {
        val g = attemptGemination(ca)
        return if (g == ca && g.isNotEmpty()) "${g[0]}$g" else g
    }

    private val caTables: Pair<HashMap<String, CaData>, HashMap<String, CaData>> by lazy {
        val normal = HashMap<String, CaData>(4096)
        val gem = HashMap<String, CaData>(4096)
        for (aff in ALL_AFFILIATIONS) {
            for (cfg in ALL_CONFIGURATIONS) {
                for (ext in ALL_EXTENSIONS) {
                    for (pers in ALL_PERSPECTIVES) {
                        for (ess in ALL_ESSENCES) {
                            val data = CaData(aff, cfg, ext, pers, ess)
                            val form = caToIthkuil(data)
                            normal[form] = data
                            gem[geminateCa(form)] = data
                        }
                    }
                }
            }
        }
        normal to gem
    }

    // ==================== 4. EXACT LEXING REGEXES (from parse/lex/) ====================

    private const val RX_VOWEL = "[aeiouäëöü']"
    private const val RX_NON_GLOTTAL = "[aeiouäëöü]"
    private const val RX_CONS = "[pbtdkgfvţḑszšžçxhļcżčjmnňrlwyř_]"
    private const val RX_STD_CONS = "[pbtdkgfvţḑszšžçxļcżčjmnňrlř_]"
    private const val RX_SPEC_CONS = "[hwy]"
    private const val RX_GEM = "(?:pp|bb|tt|dd|kk|gg|ff|vv|ţţ|ḑḑ|ss|zz|šš|žž|çç|xx|ļļ|cc|żż|čč|jj|mm|nn|ňň|rr|ll|řř)"

    private const val RX_V = "$RX_VOWEL+"
    private const val RX_VG = "(?:$RX_VOWEL*'$RX_VOWEL*)"
    private const val RX_VNG = "(?:$RX_NON_GLOTTAL+(?!'))"
    private const val RX_C = "(?:$RX_STD_CONS$RX_CONS*)"
    private const val RX_N = "[\\d_]*\\d[\\d_]*"
    private const val RX_R = "(?:$RX_C|$RX_N)"
    private const val RX_H = "(?:$RX_SPEC_CONS$RX_CONS*)"
    private const val RX_CG = "(?:(?:$RX_STD_CONS$RX_CONS*)?$RX_GEM$RX_CONS*)"
    private const val RX_CNG = "(?:(?!$RX_CONS*$RX_GEM)$RX_STD_CONS$RX_CONS*)"
    private const val RX_RNG = "(?:$RX_CNG|$RX_N)"

    private val RE_NUMERIC = Regex("^$RX_N\$")
    private val RE_SHORTCUT_START = Regex("^(?:w|y|hl|hr|hm|hn)")
    private val RE_NON_SHORTCUT_FMT = Regex(
        "^(?:(hw|h)?($RX_V))?($RX_R)($RX_V)" +
            "(?:((?:$RX_RNG$RX_V)+)(?!(?:xx|xt|xp|x)(?=[aeiouäëöü']|\$))($RX_CG)|(?!(?:xx|xt|xp|x)(?=[aeiouäëöü']|\$))($RX_CNG))" +
            "((?:$RX_V$RX_RNG)*)(?:($RX_V)($RX_H))?($RX_V)?\$"
    )
    private val RE_CN_SHORTCUT_FMT = Regex(
        "^(?:(hw|h)?($RX_V))?($RX_R)($RX_V)(hl|hr|hm|hn|hň)((?:$RX_V$RX_R)*)($RX_V)?\$"
    )
    private val RE_SHORTCUT_FMT = Regex(
        "^(w|y|hl|hr|hm|hn)($RX_V)($RX_R)((?:$RX_VNG$RX_R)*$RX_VG$RX_R)?((?:$RX_V$RX_R)*)(?:($RX_V)($RX_H))?($RX_V)?\$"
    )
    private val RE_SINGLE_OR_DUAL_REF = Regex(
        "^(?:üo(hl|hm|hn|hň)|(ë?$RX_C(?:ë$RX_C)*))($RX_V)(?:(?:w|y)($RX_V)(?:($RX_C)ë?)?)?\$"
    )
    private val RE_COMB_REF = Regex(
        "^(?:a(hl|hm|hn|hň)|ë?($RX_C))($RX_V)(xx|xp|xt|x)((?:$RX_V$RX_RNG)*)($RX_V)?\$"
    )
    private val RE_MODULAR_ADJ = Regex(
        "^(w|y)?(?:($RX_V)($RX_H)(?:($RX_V)(n|ň))?)?($RX_V)\$"
    )
    private val RE_SINGLE_AFFIX_ADJ = Regex("^($RX_V)($RX_R)(a|u|e|i|o|ö)?\$")
    private val RE_MULTI_AFFIX_ADJ = Regex(
        "^ë?($RX_R)(?:($RX_VG)(h|hl|hr|hw)|($RX_VNG)(h|hw))((?:$RX_V$RX_R)+)(a|u|e|i|o|ö|ai)?\$"
    )
    private val RE_REGISTER_ADJ = Regex("^h($RX_V)\$")
    private val RE_SUPPLETIVE_ADJ = Regex("^(hl|hm|hn|hň)($RX_V)\$")
    private val RE_BIAS_ADJ = Regex("^$RX_C\$")
    private val RE_AFFIX_PAIR = Regex("([aeiouäëöü']+)([^aeiouäëöü']+)")
    private val RE_REV_AFFIX_PAIR = Regex("([^aeiouäëöü']+)([aeiouäëöü']+)")
    private val RE_CASE_AFFIX_CS = Regex("^[szčšžjl][wy]\$")
    private val RE_SYLLABLE = Regex("[aáeéëêoóuú][ií]|[aáeéëêiíoó][uú]|[aeiouäëöüáéíóúâêôû]")
    private val RE_STRESSED_CHAR = Regex("[áéíóúâêôû]")
    private val RE_SENTENCE_JUNCTURE = Regex("(^|[^\\p{L}\\d'ʼ’_])(çç|ç[waeiouäëöüìùáéíóúâêôû]|çë[\\p{L}\\d'ʼ’_])")

    // ==================== 5. WORD NORMALIZATION & STRESS (exact port of parse/transform.ts) ====================

    private enum class Stress { ZEROSYLLABIC, MONOSYLLABIC, PENULTIMATE, ULTIMATE, ANTEPENULTIMATE }

    private fun normalizeSpelling(raw: String): String {
        val sb = StringBuilder(raw.length)
        val low = raw.lowercase()
        var i = 0
        while (i < low.length) {
            val ch = low[i]
            val next = if (i + 1 < low.length) low[i + 1] else '\u0000'
            // Handle NFD combining sequences
            if (next == '\u0301' || next == '\u0308' || next == '\u0302' || next == '\u0300' ||
                next == '\u030C' || next == '\u0327' || next == '\u0323' || next == '\u0307' || next == '\u0355'
            ) {
                val combined = when ("$ch$next") {
                    "a\u0301" -> 'á'; "a\u0308" -> 'ä'; "a\u0302" -> 'â'
                    "e\u0301" -> 'é'; "e\u0308" -> 'ë'; "e\u0302" -> 'ê'
                    "i\u0301" -> 'í'; "i\u0300" -> 'i'
                    "o\u0301" -> 'ó'; "o\u0308" -> 'ö'; "o\u0302" -> 'ô'
                    "u\u0301" -> 'ú'; "u\u0308" -> 'ü'; "u\u0302" -> 'û'; "u\u0300" -> 'u'
                    "c\u030C" -> 'č'; "c\u0327" -> 'ç'
                    "t\u0327", "t\u0323" -> 'ţ'
                    "d\u0323", "d\u0327" -> 'ḑ'
                    "l\u0323", "l\u0327" -> 'ļ'
                    "s\u030C" -> 'š'; "z\u030C" -> 'ž'; "z\u0307", "z\u0323" -> 'ż'
                    "n\u030C", "n\u0327", "n\u0323" -> 'ň'
                    "r\u030C", "r\u0327", "r\u0355", "r\u0323" -> 'ř'
                    else -> null
                }
                if (combined != null) {
                    sb.append(combined)
                    i += 2
                    continue
                }
            }
            when (ch) {
                '\u200B' -> {}
                '’', 'ʼ', '‘' -> sb.append('\'')
                'ì', 'ı' -> sb.append('i')
                'ù' -> sb.append('u')
                'ṭ', 'ŧ', 'ț' -> sb.append('ţ')
                'ḍ', 'đ' -> sb.append('ḑ')
                'ł', 'ḷ' -> sb.append('ļ')
                'ẓ' -> sb.append('ż')
                'ṇ' -> sb.append('ň')
                'ṛ', 'ŗ' -> sb.append('ř')
                else -> sb.append(ch)
            }
            i++
        }
        var res = sb.toString()
        if (res.startsWith("'")) res = res.substring(1)
        return res
    }

    private fun stripStress(w: String): String {
        val sb = StringBuilder(w.length)
        for (c in w) {
            sb.append(
                when (c) {
                    'á' -> 'a'; 'é' -> 'e'; 'í' -> 'i'; 'ó' -> 'o'; 'ú' -> 'u'
                    'â' -> 'ä'; 'ê' -> 'ë'; 'ô' -> 'ö'; 'û' -> 'ü'
                    else -> c
                }
            )
        }
        return sb.toString()
    }

    private fun transformWord(raw: String, forcedStress: Stress? = null): Pair<String, Stress>? {
        val w = normalizeSpelling(raw)
        val syls = RE_SYLLABLE.findAll(w).map { it.value }.toList()
        val stress = if (forcedStress != null) {
            forcedStress
        } else if (syls.isEmpty()) {
            Stress.ZEROSYLLABIC
        } else if (syls.size == 1) {
            Stress.MONOSYLLABIC
        } else {
            val stressedIndices = syls.indices.filter { RE_STRESSED_CHAR.containsMatchIn(syls[it]) }
            if (stressedIndices.size > 1) return null
            if (stressedIndices.isEmpty()) {
                Stress.PENULTIMATE
            } else {
                when (syls.size - stressedIndices[0]) {
                    1 -> Stress.ULTIMATE
                    2 -> Stress.PENULTIMATE
                    3 -> Stress.ANTEPENULTIMATE
                    else -> return null
                }
            }
        }
        return stripStress(w) to stress
    }

    // ==================== 6. PARSED AST DATA STRUCTURES ====================

    private sealed class RootNode {
        class Plain(val cr: String) : RootNode()
        class Numeric(val digits: String) : RootNode()
        class CsRoot(val cs: String, val degree: Int) : RootNode()
        class PersonalRef(val referents: List<String>) : RootNode()
    }

    private sealed class AffixNode {
        class Plain(val cs: String, val type: Int, val degree: Int) : AffixNode()
        class CaStack(val ca: CaData) : AffixNode()
        class CaseAccessor(val caseCode: String, val type: Int, val isInverse: Boolean) : AffixNode()
        class CaseStack(val caseCode: String) : AffixNode()
        class Referential(val referents: List<String>, val perspective: String?, val caseCode: String) : AffixNode()
    }

    private sealed class ParsedWord {
        class Formative(
            val type: String, // "UNF/C", "UNF/K", "FRM"
            val concatenationType: Int = 0, // 0, 1, 2
            val stem: Int = 1,
            val version: String = "PRC",
            val root: RootNode,
            val context: String = "EXS",
            val specification: String = "BSC",
            val function: String = "STA",
            val slotVAffixes: MutableList<AffixNode> = mutableListOf(),
            val ca: CaData = CaData(),
            val slotVIIAffixes: MutableList<AffixNode> = mutableListOf(),
            val slotXIAffixes: MutableList<AffixNode> = mutableListOf(),
            val vn: String? = null,
            val mood: String? = null,
            val caseScope: String? = null,
            val caseCode: String? = null,
            val illocutionValidation: String? = null
        ) : ParsedWord()

        class Referential(
            val suppletiveType: String? = null, // CAR, QUO, NAM, PHR
            val referents: List<String>? = null,
            val perspective: String? = null,
            val caseCode: String,
            val case2: String? = null,
            val referents2: List<String>? = null,
            val perspective2: String? = null,
            val specification: String? = null,
            val affixes: List<AffixNode> = emptyList(),
            val essence: String? = null
        ) : ParsedWord()

        class ModularAdjunct(
            val modType: String?, // "PARENT", "CONCAT", null
            val vn1: String,
            val cn: String? = null,
            val vn2: String? = null,
            val vn3: String? = null,
            val scope: String? = null
        ) : ParsedWord()

        class AffixualAdjunct(
            val affixes: List<AffixNode>,
            val scope: String?,
            val scope2: String? = null,
            val appliesToConcatOnly: Boolean = false
        ) : ParsedWord()

        class SuppletiveAdjunct(val supType: String, val caseCode: String) : ParsedWord()
        class RegisterAdjunct(val code: String) : ParsedWord()
        class BiasAdjunct(val code: String) : ParsedWord()
        class ParsingAdjunct(val stress: Stress) : ParsedWord()
        class NumericAdjunct(val digits: String) : ParsedWord()
    }

    // ==================== 7. MORPHOLOGICAL PARSERS (exact port of parse/*) ====================

    private fun parseCase(vf: VForm, isOver36: Boolean = vf.hasGlottalStop): String? {
        val idx = (if (isOver36) 36 else 0) + 9 * (vf.sequence - 1) + (vf.degree - 1)
        return ALL_CASES_SKIPPING_DEGREE_8.getOrNull(idx)
    }

    private fun parseIllVal(vf: VForm): String? {
        if (vf.sequence == 1) return ALL_VALIDATIONS.getOrNull(vf.degree - 1)
        if (vf.sequence == 2) {
            return when (vf.degree) {
                1 -> "DIR"; 2 -> "DEC"; 3 -> "IRG"; 4 -> "VRF"
                6 -> "ADM"; 7 -> "POT"; 8 -> "HOR"; 9 -> "CNJ"
                else -> null
            }
        }
        return null
    }

    private fun parseMoodOrScopeCn(cn: String): Pair<Int, Boolean>? = when (cn) {
        "h" -> 0 to false; "hl" -> 1 to false; "hr" -> 2 to false; "hm" -> 3 to false; "hn" -> 4 to false; "hň" -> 5 to false
        "w", "y" -> 0 to true; "hw" -> 1 to true; "hrw" -> 2 to true; "hmw" -> 3 to true; "hnw" -> 4 to true; "hňw" -> 5 to true
        else -> null
    }

    private fun parseNonAspectualVn(vf: VForm): String? {
        if (vf.degree == 0) return null
        return when (vf.sequence) {
            1 -> ALL_VALENCES.getOrNull(vf.degree - 1)
            2 -> ALL_PHASES.getOrNull(vf.degree - 1)
            3 -> ALL_EFFECTS.getOrNull(vf.degree - 1)
            4 -> ALL_LEVELS.getOrNull(vf.degree - 1)
            else -> null
        }
    }

    private fun parseAspect(vf: VForm): String? {
        if (vf.degree == 0) return null
        return ALL_ASPECTS.getOrNull((vf.sequence - 1) * 9 + (vf.degree - 1))
    }

    private fun parseReferentList(raw: String, isAffix: Boolean): Pair<List<String>, String?>? {
        var s = raw
        var perspective: String? = null
        val persList = listOf("tļ" to "G", "ļ" to "G", "ç" to "N", "x" to "N", "w" to "A", "y" to "A")
        for ((tok, p) in persList) {
            if (isAffix && p == "A") continue
            if (s.startsWith(tok)) { s = s.substring(tok.length); perspective = p; break }
            if (s.endsWith(tok)) { s = s.dropLast(tok.length); perspective = p; break }
        }
        val table = if (isAffix) REFERENTS_AFFIX else REFERENTS_NORMAL
        val out = ArrayList<String>()
        while (s.isNotEmpty()) {
            var matched = false
            for ((code, tok) in table) {
                if (s.startsWith(tok)) {
                    out.add(code)
                    s = s.substring(tok.length)
                    matched = true
                    break
                }
            }
            if (!matched) return null
        }
        if (out.isEmpty()) return null
        return out to perspective
    }

    private val INVALID_AFFIX_CS = hashSetOf("w", "y", "ç", "ļ", "ļw", "ļy")

    private fun parseAffix(vf: VForm, cs: String, isAlone: Boolean): AffixNode? {
        if (cs.isEmpty() || cs[0] == 'h' || cs[0] == 'w' || cs[0] == 'y') return null
        if (vf.sequence == 4 && vf.degree == 0) {
            val ca = caTables.first[cs] ?: return null
            return AffixNode.CaStack(ca)
        }
        if (RE_CASE_AFFIX_CS.matches(cs)) {
            val c = parseCase(vf, cs[1] == 'y') ?: return null
            if (cs[0] == 'l') return AffixNode.CaseStack(c)
            val inv = cs[0] == 'š' || cs[0] == 'ž' || cs[0] == 'j'
            val tp = when (cs[0]) {
                's', 'š' -> 1
                'z', 'ž' -> 2
                else -> 3
            }
            return AffixNode.CaseAccessor(c, tp, inv)
        }
        if (vf.sequence == 4) {
            val (refs, pers) = parseReferentList(cs, isAffix = true) ?: return null
            val c = ALL_CASES_LIST.getOrNull(vf.degree - 1) ?: return null
            return AffixNode.Referential(refs, pers, c)
        }
        if (vf.sequence == 3) {
            if (isAlone) {
                val (refs, pers) = parseReferentList(cs, isAffix = true) ?: return null
                val c = ALL_CASES_LIST.getOrNull(8 + vf.degree) ?: return null
                return AffixNode.Referential(refs, pers, c)
            }
            if (cs in INVALID_AFFIX_CS) return null
            return AffixNode.Plain(cs, 3, vf.degree)
        }
        if (cs in INVALID_AFFIX_CS) return null
        return AffixNode.Plain(cs, vf.sequence, vf.degree)
    }

    private fun parseAffixList(text: String, reversed: Boolean): MutableList<AffixNode>? {
        if (text.isEmpty()) return mutableListOf()
        val re = if (reversed) RE_REV_AFFIX_PAIR else RE_AFFIX_PAIR
        val matches = re.findAll(text).toList()
        if (matches.isEmpty()) return null
        val out = mutableListOf<AffixNode>()
        for (m in matches) {
            val vxStr = if (reversed) m.groupValues[2] else m.groupValues[1]
            val csStr = if (reversed) m.groupValues[1] else m.groupValues[2]
            val vf = parseVowelForm(vxStr) ?: return null
            val isAlone = matches.size == 1
            val af = parseAffix(vf, csStr, isAlone) ?: return null
            out.add(af)
        }
        return out
    }

    private fun parseReferential(word: String, stress: Stress): ParsedWord.Referential? {
        RE_SINGLE_OR_DUAL_REF.matchEntire(word)?.let { m ->
            val supRaw = m.groupValues[1]
            val ref1Raw = m.groupValues[2]
            val vc1 = parseVowelForm(m.groupValues[3])?.let { parseCase(it) } ?: return null
            val vc2 = if (m.groupValues[4].isNotEmpty()) {
                parseVowelForm(m.groupValues[4])?.let { parseCase(it) } ?: return null
            } else null
            val (refs2, pers2) = if (m.groupValues[5].isNotEmpty()) {
                parseReferentList(m.groupValues[5], isAffix = false) ?: return null
            } else (null to null)
            val ess = if (stress == Stress.ULTIMATE) "RPV" else null

            return if (supRaw.isNotEmpty()) {
                val st = when (supRaw) { "hm" -> "QUO"; "hn" -> "NAM"; "hň" -> "PHR"; else -> "CAR" }
                ParsedWord.Referential(suppletiveType = st, caseCode = vc1, case2 = vc2, referents2 = refs2, perspective2 = pers2, essence = ess)
            } else {
                val (refs1, pers1) = parseReferentList(ref1Raw.replace("ë", ""), isAffix = false) ?: return null
                ParsedWord.Referential(referents = refs1, perspective = pers1, caseCode = vc1, case2 = vc2, referents2 = refs2, perspective2 = pers2, essence = ess)
            }
        }

        RE_COMB_REF.matchEntire(word)?.let { m ->
            val supRaw = m.groupValues[1]
            val ref1Raw = m.groupValues[2]
            val vc1 = parseVowelForm(m.groupValues[3])?.let { parseCase(it) } ?: return null
            val spec = when (m.groupValues[4]) { "xx" -> "OBJ"; "xt" -> "CTE"; "xp" -> "CSV"; else -> "BSC" }
            val affs = if (m.groupValues[5].isNotEmpty()) parseAffixList(m.groupValues[5], reversed = false) ?: return null else emptyList()
            val vc2Raw = m.groupValues[6]
            val vc2 = when {
                vc2Raw.isEmpty() || vc2Raw == "a" -> null
                vc2Raw == "üa" -> "THM"
                else -> parseVowelForm(vc2Raw)?.let { parseCase(it) } ?: return null
            }
            val ess = if (stress == Stress.ULTIMATE) "RPV" else null
            return if (supRaw.isNotEmpty()) {
                val st = when (supRaw) { "hm" -> "QUO"; "hn" -> "NAM"; "hň" -> "PHR"; else -> "CAR" }
                ParsedWord.Referential(suppletiveType = st, caseCode = vc1, case2 = vc2, specification = spec, affixes = affs, essence = ess)
            } else {
                val (refs1, pers1) = parseReferentList(ref1Raw, isAffix = false) ?: return null
                ParsedWord.Referential(referents = refs1, perspective = pers1, caseCode = vc1, case2 = vc2, specification = spec, affixes = affs, essence = ess)
            }
        }
        return null
    }

    private fun parseAdjunct(word: String, stress: Stress): ParsedWord? {
        // 1. Bias
        if (RE_BIAS_ADJ.matches(word)) {
            BIAS_ITHKUIL_TO_CODE[word]?.let { return ParsedWord.BiasAdjunct(it) }
        }
        // 2. Numeric
        if (RE_NUMERIC.matches(word)) {
            return ParsedWord.NumericAdjunct(word.replace("_", ""))
        }
        // 3. Parsing
        when (word) {
            "a'" -> return ParsedWord.ParsingAdjunct(Stress.MONOSYLLABIC)
            "e'" -> return ParsedWord.ParsingAdjunct(Stress.ULTIMATE)
            "o'" -> return ParsedWord.ParsingAdjunct(Stress.PENULTIMATE)
            "u'" -> return ParsedWord.ParsingAdjunct(Stress.ANTEPENULTIMATE)
        }
        // 4. Register
        if (RE_REGISTER_ADJ.matches(word)) {
            REGISTER_ITHKUIL_TO_CODE[word]?.let { return ParsedWord.RegisterAdjunct(it) }
        }
        // 5. Suppletive
        RE_SUPPLETIVE_ADJ.matchEntire(word)?.let { m ->
            val st = when (m.groupValues[1]) { "hm" -> "QUO"; "hn" -> "NAM"; "hň" -> "PHR"; else -> "CAR" }
            val c = parseVowelForm(m.groupValues[2])?.let { parseCase(it) } ?: return null
            return ParsedWord.SuppletiveAdjunct(st, c)
        }
        // 6. Modular
        RE_MODULAR_ADJ.matchEntire(word)?.let { m ->
            val modType = when (m.groupValues[1]) { "w" -> "PARENT"; "y" -> "CONCAT"; else -> null }
            val g2 = m.groupValues[2]
            val g3 = m.groupValues[3]
            val g4 = m.groupValues[4]
            val g5 = m.groupValues[5]
            val g6 = m.groupValues[6]
            if (g2.isEmpty() && g4.isEmpty()) {
                val asp = parseVowelForm(g6)?.let { parseAspect(it) } ?: return null
                return ParsedWord.ModularAdjunct(modType, vn1 = asp)
            }
            val (cnIdx, isAsp1) = parseMoodOrScopeCn(g3) ?: return null
            val vf1 = parseVowelForm(g2) ?: return null
            val vn1 = (if (isAsp1) parseAspect(vf1) else parseNonAspectualVn(vf1)) ?: return null
            val vn2 = if (g4.isNotEmpty()) {
                val vf2 = parseVowelForm(g4) ?: return null
                (if (g5 == "n") parseAspect(vf2) else parseNonAspectualVn(vf2)) ?: return null
            } else null
            val cnName = if (cnIdx > 0) ALL_MOODS[cnIdx] else null
            return if (stress == Stress.ULTIMATE) {
                val sc = when (g6) {
                    "a" -> "CASE/MOOD+ILL/VAL"; "e" -> "CASE/MOOD"
                    "i", "u" -> "FORMATIVE"; "o" -> "ADJACENT"
                    else -> return null
                }
                ParsedWord.ModularAdjunct(modType, vn1, cnName, vn2, null, sc)
            } else {
                val vn3 = parseVowelForm(g6)?.let { parseNonAspectualVn(it) } ?: return null
                ParsedWord.ModularAdjunct(modType, vn1, cnName, vn2, vn3, null)
            }
        }
        // 7. Single-Affix Adjunct
        RE_SINGLE_AFFIX_ADJ.matchEntire(word)?.let { m ->
            val vf = parseVowelForm(m.groupValues[1]) ?: return null
            val af = parseAffix(vf, m.groupValues[2], isAlone = false) ?: return null
            val sc = when (m.groupValues[3]) {
                "a" -> "V:DOM"; "u" -> "V:SUB"; "e" -> "VII:DOM"; "i" -> "VII:SUB"; "o" -> "FORMATIVE"; "ö" -> "ADJACENT"; else -> null
            }
            return ParsedWord.AffixualAdjunct(listOf(af), sc, null, stress == Stress.ULTIMATE)
        }
        // 8. Multiple-Affix Adjunct
        RE_MULTI_AFFIX_ADJ.matchEntire(word)?.let { m ->
            val cs1 = m.groupValues[1]
            val vx1Str = m.groupValues[2].ifEmpty { m.groupValues[4] }
            val cz = if (m.groupValues[2].isNotEmpty()) "'" + m.groupValues[3] else m.groupValues[5]
            val vf1 = parseVowelForm(vx1Str) ?: return null
            val firstAf = parseAffix(vf1, cs1, isAlone = false) ?: return null
            val rest = parseAffixList(m.groupValues[6], reversed = false) ?: return null
            val allAffs = ArrayList<AffixNode>(rest.size + 1)
            allAffs.add(firstAf)
            allAffs.addAll(rest)
            val sc1 = when (cz) {
                "h" -> "V:DOM"; "'h" -> "V:SUB"; "'hl" -> "VII:DOM"; "'hr" -> "VII:SUB"; "hw" -> "FORMATIVE"; "'hw" -> "ADJACENT"; else -> null
            }
            val sc2 = when (m.groupValues[7]) {
                "a" -> "V:DOM"; "u" -> "V:SUB"; "e" -> "VII:DOM"; "i" -> "VII:SUB"; "o" -> "FORMATIVE"; "ö" -> "ADJACENT"; else -> null
            }
            return ParsedWord.AffixualAdjunct(allAffs, sc1, sc2, stress == Stress.ULTIMATE)
        }
        return null
    }

    private val VV_TO_STEM = arrayOf(null, 1, 1, 2, 2, null, 0, 0, 3, 3)
    private val VV_TO_VER = arrayOf(null, "PRC", "CPT", "PRC", "CPT", null, "CPT", "PRC", "CPT", "PRC")
    private val VR_TO_SPEC = arrayOf(null, "BSC", "CTE", "CSV", "OBJ", null, "OBJ", "CSV", "CTE", "BSC")
    private val VR_TO_CTX = arrayOf(null, "EXS", "FNC", "RPS", "AMG")

    private fun vvToViiShortcut(seq: Int): AffixNode.Plain? = when (seq) {
        2 -> AffixNode.Plain("r", 1, 4)
        3 -> AffixNode.Plain("t", 1, 4)
        4 -> AffixNode.Plain("t", 1, 5)
        else -> null
    }

    private fun vvToCaShortcut(ccType: Char, seq: Int): CaData = if (ccType == 'w') {
        when (seq) {
            2 -> CaData(perspective = "G")
            3 -> CaData(perspective = "N")
            4 -> CaData(perspective = "G", essence = "RPV")
            else -> CaData()
        }
    } else {
        when (seq) {
            1 -> CaData(extension = "PRX")
            2 -> CaData(essence = "RPV")
            3 -> CaData(perspective = "A")
            4 -> CaData(extension = "PRX", essence = "RPV")
            else -> CaData()
        }
    }

    private fun parseFormative(word: String, stress: Stress): ParsedWord.Formative? {
        if (RE_SHORTCUT_START.containsMatchIn(word)) {
            return buildShortcutFormative(word, stress)
        }
        return buildCnShortcutFormative(word, stress) ?: buildNonShortcutFormative(word, stress)
    }

    private fun buildShortcutFormative(word: String, stress: Stress): ParsedWord.Formative? {
        val m = RE_SHORTCUT_FMT.matchEntire(word) ?: return null
        val cc = m.groupValues[1]
        val concatType = when (cc) { "hl", "hm" -> 1; "hr", "hn" -> 2; else -> 0 }
        val scType = if (cc == "w" || cc == "hl" || cc == "hr") 'w' else 'y'
        val fType = when {
            concatType != 0 -> "UNF/C"
            stress == Stress.ULTIMATE || stress == Stress.MONOSYLLABIC -> "UNF/K"
            stress == Stress.ANTEPENULTIMATE -> "FRM"
            else -> "UNF/C"
        }
        val vv = parseVowelForm(m.groupValues[2]) ?: return null
        if (vv.degree == 5 || (vv.degree == 0 && vv.sequence >= 3)) return null

        val crRaw = m.groupValues[3]
        val root: RootNode = when {
            vv.degree == 0 -> {
                val (refs, _) = parseReferentList(crRaw, isAffix = false) ?: return null
                RootNode.PersonalRef(refs)
            }
            RE_NUMERIC.matches(crRaw) -> RootNode.Numeric(crRaw.replace("_", ""))
            else -> RootNode.Plain(crRaw)
        }

        val slotV = if (m.groupValues[4].isNotEmpty()) parseAffixList(m.groupValues[4], reversed = false) ?: return null else mutableListOf()
        val slotVII = if (m.groupValues[5].isNotEmpty()) parseAffixList(m.groupValues[5], reversed = false) ?: return null else mutableListOf()

        var mood: String? = null
        var caseScope: String? = null
        var vn: String? = null
        val vnRaw = m.groupValues[6]
        val cnRaw = m.groupValues[7]
        if (vnRaw.isNotEmpty() && cnRaw.isNotEmpty()) {
            val (cnIdx, isAsp) = parseMoodOrScopeCn(cnRaw) ?: return null
            if (fType == "UNF/K") mood = ALL_MOODS[cnIdx] else caseScope = ALL_CASE_SCOPES[cnIdx]
            val vf = parseVowelForm(vnRaw) ?: return null
            vn = (if (isAsp) parseAspect(vf) else parseNonAspectualVn(vf)) ?: return null
        }

        val vcRaw = m.groupValues[8]
        val caseCode: String? = if (fType == "UNF/K") null else {
            val vf = if (vcRaw.isNotEmpty()) parseVowelForm(vcRaw) ?: return null else VForm(1, 1)
            val over36 = if (concatType != 0) stress == Stress.ULTIMATE else vcRaw.contains('\'')
            parseCase(vf, over36) ?: return null
        }
        val illVal: String? = if (fType != "UNF/K" || vcRaw.isEmpty()) null else {
            parseVowelForm(vcRaw)?.let { parseIllVal(it) } ?: return null
        }

        val isRefRoot = root is RootNode.PersonalRef
        return ParsedWord.Formative(
            type = fType,
            concatenationType = concatType,
            stem = if (isRefRoot) 1 else (VV_TO_STEM[vv.degree] ?: 1),
            version = if (isRefRoot) (if (vv.sequence == 1) "PRC" else "CPT") else (VV_TO_VER[vv.degree] ?: "PRC"),
            root = root,
            slotVAffixes = slotV,
            ca = vvToCaShortcut(scType, if (isRefRoot) 1 else vv.sequence),
            slotVIIAffixes = slotVII,
            vn = vn,
            mood = mood,
            caseScope = caseScope,
            caseCode = caseCode,
            illocutionValidation = illVal
        )
    }

    private fun buildCnShortcutFormative(word: String, stress: Stress): ParsedWord.Formative? {
        val m = RE_CN_SHORTCUT_FMT.matchEntire(word) ?: return null
        val cc = m.groupValues[1]
        val concatType = when (cc) { "h" -> 1; "hw" -> 2; else -> 0 }
        val fType = when {
            concatType != 0 -> "UNF/C"
            stress == Stress.ULTIMATE || stress == Stress.MONOSYLLABIC -> "UNF/K"
            stress == Stress.ANTEPENULTIMATE -> "FRM"
            else -> "UNF/C"
        }
        val vv = if (m.groupValues[2].isNotEmpty()) parseVowelForm(m.groupValues[2]) ?: return null else null
        val vr = parseVowelForm(m.groupValues[4]) ?: return null
        val crRaw = m.groupValues[3]
        var affShortcut: AffixNode.Plain? = null
        val root: RootNode = when {
            vv?.degree == 5 -> RootNode.CsRoot(crRaw, vr.degree)
            vv?.degree == 0 && (vv.sequence == 1 || vv.sequence == 2) -> {
                val (refs, _) = parseReferentList(crRaw, isAffix = false) ?: return null
                RootNode.PersonalRef(refs)
            }
            vv?.degree == 0 -> return null
            RE_NUMERIC.matches(crRaw) -> RootNode.Numeric(crRaw.replace("_", ""))
            else -> {
                if (vv != null) affShortcut = vvToViiShortcut(vv.sequence)
                RootNode.Plain(crRaw)
            }
        }
        val (cnIdx, _) = parseMoodOrScopeCn(m.groupValues[5]) ?: return null
        val mood = if (fType == "UNF/K") ALL_MOODS[cnIdx] else null
        val caseScope = if (fType != "UNF/K") ALL_CASE_SCOPES[cnIdx] else null
        val slotVII = if (m.groupValues[6].isNotEmpty()) parseAffixList(m.groupValues[6], reversed = false) ?: return null else mutableListOf()
        if (affShortcut != null) slotVII.add(affShortcut)

        val vcRaw = m.groupValues[7]
        val caseCode: String? = if (fType == "UNF/K") null else {
            val vf = if (vcRaw.isNotEmpty()) parseVowelForm(vcRaw) ?: return null else VForm(1, 1)
            val over36 = if (concatType != 0) stress == Stress.ULTIMATE else (vcRaw.contains('\'') || m.groupValues[6].contains('\'') || vr.hasGlottalStop)
            parseCase(vf, over36) ?: return null
        }
        val illVal: String? = if (fType != "UNF/K" || vcRaw.isEmpty()) null else {
            parseVowelForm(vcRaw)?.let { parseIllVal(it) } ?: return null
        }
        val isCs = root is RootNode.CsRoot
        val isRef = root is RootNode.PersonalRef
        return ParsedWord.Formative(
            type = fType,
            concatenationType = concatType,
            stem = if (isCs || isRef) 1 else (vv?.let { VV_TO_STEM[it.degree] } ?: 1),
            version = when {
                vv == null -> "PRC"
                isRef -> if (vv.sequence == 1) "PRC" else "CPT"
                isCs -> if (vv.sequence == 1 || vv.sequence == 3) "PRC" else "CPT"
                else -> VV_TO_VER[vv.degree] ?: "PRC"
            },
            root = root,
            context = VR_TO_CTX[vr.sequence] ?: "EXS",
            specification = if (isCs) "BSC" else (VR_TO_SPEC[vr.degree] ?: "BSC"),
            function = if (isCs) (if ((vv?.sequence ?: 1) <= 2) "STA" else "DYN") else (if (vr.degree < 5) "STA" else "DYN"),
            slotVIIAffixes = slotVII,
            mood = mood,
            caseScope = caseScope,
            caseCode = caseCode,
            illocutionValidation = illVal
        )
    }

    private fun buildNonShortcutFormative(word: String, stress: Stress): ParsedWord.Formative? {
        val m = RE_NON_SHORTCUT_FMT.matchEntire(word) ?: return null
        val cc = m.groupValues[1]
        val concatType = when (cc) { "h" -> 1; "hw" -> 2; else -> 0 }
        val fType = when {
            concatType != 0 -> "UNF/C"
            stress == Stress.ULTIMATE || stress == Stress.MONOSYLLABIC -> "UNF/K"
            stress == Stress.ANTEPENULTIMATE -> "FRM"
            else -> "UNF/C"
        }
        val vv = if (m.groupValues[2].isNotEmpty()) parseVowelForm(m.groupValues[2]) ?: return null else null
        val vr = parseVowelForm(m.groupValues[4]) ?: return null
        val crRaw = m.groupValues[3]
        var affShortcut: AffixNode.Plain? = null
        val root: RootNode = when {
            vv?.degree == 5 -> RootNode.CsRoot(crRaw, vr.degree)
            vv?.degree == 0 && (vv.sequence == 1 || vv.sequence == 2) -> {
                val (refs, _) = parseReferentList(crRaw, isAffix = false) ?: return null
                RootNode.PersonalRef(refs)
            }
            vv?.degree == 0 -> return null
            RE_NUMERIC.matches(crRaw) -> RootNode.Numeric(crRaw.replace("_", ""))
            else -> {
                if (vv != null) affShortcut = vvToViiShortcut(vv.sequence)
                RootNode.Plain(crRaw)
            }
        }

        val slotV = if (m.groupValues[5].isNotEmpty()) parseAffixList(m.groupValues[5], reversed = true) ?: return null else mutableListOf()
        val ca = if (m.groupValues[6].isNotEmpty()) {
            caTables.second[m.groupValues[6]] ?: return null
        } else {
            caTables.first[m.groupValues[7]] ?: return null
        }
        val slotVII = if (m.groupValues[8].isNotEmpty()) parseAffixList(m.groupValues[8], reversed = false) ?: return null else mutableListOf()
        if (affShortcut != null) slotVII.add(affShortcut)

        var mood: String? = null
        var caseScope: String? = null
        var vn: String? = null
        val vnRaw = m.groupValues[9]
        val cnRaw = m.groupValues[10]
        if (vnRaw.isNotEmpty() && cnRaw.isNotEmpty()) {
            val (cnIdx, isAsp) = parseMoodOrScopeCn(cnRaw) ?: return null
            if (fType == "UNF/K") mood = ALL_MOODS[cnIdx] else caseScope = ALL_CASE_SCOPES[cnIdx]
            val vf = parseVowelForm(vnRaw) ?: return null
            vn = (if (isAsp) parseAspect(vf) else parseNonAspectualVn(vf)) ?: return null
        }

        val vcRaw = m.groupValues[11]
        val caseCode: String? = if (fType == "UNF/K") null else {
            val vf = if (vcRaw.isNotEmpty()) parseVowelForm(vcRaw) ?: return null else VForm(1, 1)
            val over36 = if (concatType != 0) stress == Stress.ULTIMATE else (
                vcRaw.contains('\'') || m.groupValues[5].contains('\'') ||
                    m.groupValues[8].contains('\'') || vnRaw.contains('\'') || vr.hasGlottalStop
                )
            parseCase(vf, over36) ?: return null
        }
        val illVal: String? = if (fType != "UNF/K" || vcRaw.isEmpty()) null else {
            parseVowelForm(vcRaw)?.let { parseIllVal(it) } ?: return null
        }

        val isCs = root is RootNode.CsRoot
        val isRef = root is RootNode.PersonalRef
        return ParsedWord.Formative(
            type = fType,
            concatenationType = concatType,
            stem = if (isCs || isRef) 1 else (vv?.let { VV_TO_STEM[it.degree] } ?: 1),
            version = when {
                vv == null -> "PRC"
                isRef -> if (vv.sequence == 1) "PRC" else "CPT"
                isCs -> if (vv.sequence == 1 || vv.sequence == 3) "PRC" else "CPT"
                else -> VV_TO_VER[vv.degree] ?: "PRC"
            },
            root = root,
            context = VR_TO_CTX[vr.sequence] ?: "EXS",
            specification = if (isCs) "BSC" else (VR_TO_SPEC[vr.degree] ?: "BSC"),
            function = if (isCs) (if ((vv?.sequence ?: 1) <= 2) "STA" else "DYN") else (if (vr.degree < 5) "STA" else "DYN"),
            slotVAffixes = slotV,
            ca = ca,
            slotVIIAffixes = slotVII,
            vn = vn,
            mood = mood,
            caseScope = caseScope,
            caseCode = caseCode,
            illocutionValidation = illVal
        )
    }

    private fun parseWord(raw: String, forcedStress: Stress? = null): ParsedWord? {
        val (word, stress) = transformWord(raw, forcedStress) ?: return null
        if (word.isEmpty()) return null
        return parseReferential(word, stress)
            ?: parseAdjunct(word, stress)
            ?: parseFormative(word, stress)
    }

    // ==================== 8. ADJUNCT CONSOLIDATION (exact port of consolidate.ts) ====================

    private fun vnToAffix(vn: String): AffixNode.Plain? {
        val vi = ALL_VALENCES.indexOf(vn); if (vi >= 0) return AffixNode.Plain("żk", 1, vi + 1)
        val pi = ALL_PHASES.indexOf(vn); if (pi >= 0) return AffixNode.Plain("bž", 1, pi + 1)
        val ei = ALL_EFFECTS.indexOf(vn); if (ei >= 0) return AffixNode.Plain("m", 1, ei + 1)
        val li = ALL_LEVELS.indexOf(vn); if (li >= 0) return AffixNode.Plain("řž", 1, li + 1)
        val ai = ALL_ASPECTS.indexOf(vn)
        if (ai >= 0) {
            val cs = arrayOf("mc", "mč", "mż", "mj")[ai / 9]
            return AffixNode.Plain(cs, 1, (ai % 9) + 1)
        }
        return null
    }

    private fun scopePrecedence(sc: String?): Int = when (sc) {
        "V:SUB" -> 0; "V:DOM" -> 1; "VII:SUB" -> 2; "VII:DOM" -> 3
        "CASE/MOOD" -> 4; "CASE/MOOD+ILL/VAL" -> 5; "FORMATIVE" -> 6; "ADJACENT" -> 7
        else -> 1
    }

    private fun mergeAdjunctsIntoFormative(adjuncts: List<ParsedWord>, fmt: ParsedWord.Formative) {
        if (adjuncts.isEmpty()) return
        val buckets = Array(8) { mutableListOf<AffixNode>() }
        for (adj in adjuncts) {
            when (adj) {
                is ParsedWord.ModularAdjunct -> {
                    val b = buckets[scopePrecedence(adj.scope ?: "CASE/MOOD")]
                    vnToAffix(adj.vn1)?.let { b.add(it) }
                    adj.vn2?.let { vnToAffix(it)?.let { a -> b.add(a) } }
                    adj.cn?.let { cnMood ->
                        val idx = ALL_MOODS.indexOf(cnMood)
                        if (idx > 0) {
                            val deg = if (fmt.type == "UNF/C") (5 + idx) % 10 else idx
                            b.add(AffixNode.Plain("bż", 1, deg))
                        }
                    }
                    adj.vn3?.let { vnToAffix(it)?.let { a -> b.add(a) } }
                }
                is ParsedWord.AffixualAdjunct -> {
                    if (adj.affixes.isNotEmpty()) {
                        buckets[scopePrecedence(adj.scope ?: "V:DOM")].add(adj.affixes[0])
                        if (adj.affixes.size > 1) {
                            val b2 = buckets[scopePrecedence(adj.scope2 ?: adj.scope ?: "V:DOM")]
                            for (i in 1 until adj.affixes.size) b2.add(adj.affixes[i])
                        }
                    }
                }
                else -> {}
            }
        }
        fmt.slotVAffixes.addAll(0, buckets[0])
        fmt.slotVAffixes.addAll(buckets[1])
        fmt.slotVIIAffixes.addAll(0, buckets[2])
        fmt.slotVIIAffixes.addAll(buckets[3])
        for (bi in 4..7) fmt.slotXIAffixes.addAll(buckets[bi])
    }

    // ==================== 9. SCRIPT CHARACTER REPRESENTATION & RENDERING TO IthkuilBasic.ttf ====================

    private class QuatSpec(val value: String?, val mood: String?, val caseScope: String?)

    private class SecChar(
        var core: String = "STANDARD_PLACEHOLDER",
        var rotated: Boolean = false,
        var top: String? = null,
        var bottom: String? = null,
        var superposed: String? = null,
        var underposed: String? = null,
        var right: String? = null,
        var left: String? = null
    ) {
        fun render(): String {
            val sb = StringBuilder()
            sb.append(coreToFont(core))
            if (rotated) sb.append('\'')
            val tExt = extToFont(top)
            val bExt = extToFont(bottom)
            if (tExt.isNotEmpty()) sb.append('^').append(tExt)
            if (bExt.isNotEmpty()) sb.append('_').append(bExt)
            val sup = diacToFont(superposed)
            val und = diacToFont(underposed)
            val rgt = diacToFont(right)
            val lft = diacToFont(left)
            if (sup.isNotEmpty()) sb.append(if (tExt.isNotEmpty()) "^^" else "^").append(sup)
            if (und.isNotEmpty()) sb.append(if (bExt.isNotEmpty()) "__" else "_").append(und)
            if (rgt.isNotEmpty()) sb.append('>').append(rgt)
            if (lft.isNotEmpty()) sb.append('<').append(lft)
            return sb.toString()
        }
    }

    private fun renderPrimary(fmt: ParsedWord.Formative): String {
        val sb = StringBuilder()
        sb.append(
            when (fmt.specification) {
                "CTE" -> ':'
                "CSV" -> '('
                "OBJ" -> ')'
                else -> '\\'
            }
        )
        val isDuplex = fmt.ca.configuration.startsWith("D")
        val topLeft = extToFont(PRIMARY_TOP_LEFT[fmt.ca.perspective]?.get(fmt.ca.extension))
        val botRight = extToFont(primaryBottomRight(fmt.function, fmt.version, isDuplex, fmt.stem))
        if (topLeft.isNotEmpty()) sb.append('^').append(topLeft)
        if (botRight.isNotEmpty()) sb.append('_').append(botRight)

        val sup = diacToFont(CONTEXT_DIACRITIC[fmt.context])
        val bottomKey = when {
            fmt.type == "UNF/C" && fmt.concatenationType == 1 -> "1"
            fmt.type == "UNF/C" && fmt.concatenationType == 2 -> "2"
            fmt.type == "UNF/K" -> "UNF/K"
            fmt.type == "FRM" -> "FRM"
            else -> ""
        }
        val und = diacToFont(PRIMARY_UNDERPOSED_DIACRITIC[bottomKey])
        val topRight = diacToFont(affiliationEssenceDiacritic(fmt.ca.essence, fmt.ca.affiliation))
        val botLeft = if (fmt.ca.configuration.length == 3) {
            diacToFont(CA_BOTTOM_LEFT_DIACRITIC[fmt.ca.configuration.substring(1)])
        } else ""

        if (sup.isNotEmpty()) sb.append(if (topLeft.isNotEmpty()) "^^" else "^").append(sup)
        if (und.isNotEmpty()) sb.append(if (botRight.isNotEmpty()) "__" else "_").append(und)
        if (topRight.isNotEmpty()) sb.append('>').append(topRight)
        if (botLeft.isNotEmpty()) sb.append('<').append(botLeft)
        return sb.toString()
    }

    private fun renderQuaternary(
        value: String?,
        mood: String? = null,
        caseScope: String? = null,
        accessorType: Int = 0,
        isInverse: Boolean = false,
        isSlotVII: Boolean = false
    ): String {
        var top: String? = null
        var bottom: String? = null
        if (value != null) {
            when {
                value in VALIDATION_TO_EXT -> {
                    top = ILLOCUTION_TO_EXT["ASR"]
                    bottom = VALIDATION_TO_EXT[value]
                }
                value in ILLOCUTION_TO_EXT -> {
                    top = ILLOCUTION_TO_EXT[value]
                }
                value in ALL_CASES_SET -> {
                    val idx = ALL_CASES_SKIPPING_DEGREE_8.indexOf(value)
                    if (idx >= 0) {
                        top = CASE_TO_EXT[idx / 9]
                        bottom = CASE_TO_EXT[idx % 9]
                    }
                }
            }
        }
        val sec = if (accessorType > 0) {
            SecChar(
                core = "STRESSED_SYLLABLE_PLACEHOLDER",
                top = top,
                bottom = bottom,
                superposed = when (accessorType) { 2 -> "DOT"; 3 -> "HORIZ_BAR"; else -> null },
                underposed = if (isInverse) {
                    if (isSlotVII) "CURVE_TO_RIGHT_WITH_DOT" else "CURVE_TO_RIGHT"
                } else {
                    if (isSlotVII) "CURVE_TO_LEFT_WITH_DOT" else "CURVE_TO_LEFT"
                }
            )
        } else {
            SecChar(
                core = "STRESSED_SYLLABLE_PLACEHOLDER",
                top = top,
                bottom = bottom,
                superposed = mood?.let { MOOD_DIACRITIC[it] },
                underposed = caseScope?.let { CASE_SCOPE_DIACRITIC[it] }
            )
        }
        return sec.render()
    }

    private fun renderTertiary(
        valence: String?,
        topSeg: String?,
        botSeg: String?,
        absLevel: String?,
        relLevel: String?
    ): String {
        val sb = StringBuilder()
        sb.append(VALENCE_GLYPHS[valence ?: "MNO"] ?: "≡")
        val topG = topSeg?.let { TERTIARY_SEGMENT_GLYPHS[it] } ?: ""
        val botG = botSeg?.let { TERTIARY_SEGMENT_GLYPHS[it] } ?: ""
        if (topG.isNotEmpty()) sb.append('^').append(topG)
        if (botG.isNotEmpty()) sb.append('_').append(botG)
        val absD = absLevel?.let { diacToFont(LEVEL_DIACRITIC[it]) } ?: ""
        val relD = relLevel?.let { diacToFont(LEVEL_DIACRITIC[it]) } ?: ""
        if (absD.isNotEmpty()) sb.append(if (topG.isNotEmpty()) "^^" else "^").append(absD)
        if (relD.isNotEmpty()) sb.append(if (botG.isNotEmpty()) "__" else "_").append(relD)
        return sb.toString()
    }

    private fun renderBias(code: String): String {
        val idx = BIAS_SCRIPT_ORDER.indexOf(code)
        if (idx < 0) return SecChar(core = "BIAS", rotated = true).render()
        val shape = BIAS_EXTENSIONS[idx % 16]
        val col = idx / 16
        val rotated = idx < 32
        val sec = SecChar(
            core = "BIAS",
            rotated = rotated,
            top = if (col % 2 == 1) shape else null,
            bottom = if (col % 2 == 0) shape else null,
            left = if (code == "DCC") "DOT" else null,
            right = if (code == "PSM") "DOT" else null
        )
        return sec.render()
    }

    private fun renderRegister(mode: String, type: String): String {
        if (mode == "standard" && (type == "NRR" || type == "DSV")) return ""
        val mIdx = when (mode) { "alphabetic" -> 1; "transcriptive" -> 2; "transliterative" -> 3; else -> 0 }
        val tIdx = when (type) { "DSV" -> 1; "PNT" -> 2; "CGT" -> 3; "EXM" -> 4; "SPF" -> 5; else -> 0 }
        return "·$mIdx$tIdx"
    }

    // ==================== 10. EXACT `textToSecondaries` (port of script/secondary/from-text.ts) ====================

    private const val UNSTRESSED_V = "aeiouäëöü"
    private const val CORE_STR = "_pbtdkgfvţḑszšžçxhļcżčjmnňrlř"
    private const val EXT_STR = "_pbtdkgfvţḑszšžçxhļcżčjmnňrlwyř'\"¿"

    private val RE_SEC_FULL: Regex = run {
        val uv = "[$UNSTRESSED_V]"
        val av = "[aeiouäëöüáéíóúâêôû]"
        val co = "[$CORE_STR]"
        val ex = "[_pbtdkgfvţḑszšžçxhļcżčjmnňrlwyř'\"¿]"
        val extOnly = "(?:$ex$ex?)"
        val letterCore = "(?:$ex?$co$ex?|$extOnly)"
        Regex("^(?:($ex$uv$ex)|($letterCore$uv$uv|$uv$uv$letterCore|$uv?$letterCore$uv?)|($uv$uv)|($av))")
    }
    private val RE_SEC_EXT_ONLY: Regex = run {
        val uv = "[$UNSTRESSED_V]"
        val av = "[aeiouäëöüáéíóúâêôû]"
        val ex = "[_pbtdkgfvţḑszšžçxhļcżčjmnňrlwyř'\"¿]"
        val extOnly = "(?:$ex$ex?)"
        Regex("^(?:($ex$uv$ex)|($extOnly$uv$uv|$uv$uv$extOnly|$uv?$extOnly$uv?)|($uv$uv)|($av))")
    }

    private fun textToSecondaries(
        rawText: String,
        forcePlaceholderAfterFirst: Boolean = false,
        placeholder: String = "STANDARD_PLACEHOLDER",
        useGeminateMarkers: Boolean = true
    ): MutableList<SecChar> {
        val hadInitGlottal = rawText.startsWith("'") && (rawText.length == 1 || rawText[1] !in "aeiouäëöüáéíóúâêôû")
        var text = normalizeSpelling(rawText)
        if (hadInitGlottal) text = "'$text"
        text = text.replace(Regex("[^aeiouäëöüáéíóúâêôûpbtdkgfvţḑszšžçxhļcżčjmnňrlwyř'\"¿_]+"), " ").trim()

        val out = mutableListOf<SecChar>()
        var idx = 0
        while (text.isNotEmpty()) {
            val re = if (forcePlaceholderAfterFirst && idx > 0) RE_SEC_EXT_ONLY else RE_SEC_FULL
            val m = re.find(text) ?: break
            var src = m.value
            if (src.isEmpty()) break
            text = text.substring(src.length).trimStart()

            val sec = SecChar(core = placeholder)
            val allowCore = !(forcePlaceholderAfterFirst && idx > 0)
            idx++

            when {
                m.groupValues[1].isNotEmpty() -> {
                    sec.top = src[0].toString()
                    sec.right = src[1].toString()
                    sec.bottom = src[2].toString()
                }
                m.groupValues[2].isNotEmpty() -> {
                    if (src.isNotEmpty() && src[0] in UNSTRESSED_V) {
                        sec.superposed = src[0].toString()
                        src = src.substring(1)
                        if (src.isNotEmpty() && src[0] in UNSTRESSED_V) {
                            sec.right = src[0].toString()
                            src = src.substring(1)
                        }
                    }
                    if (src.isNotEmpty() && src.last() in UNSTRESSED_V) {
                        sec.underposed = src.last().toString()
                        src = src.dropLast(1)
                        if (src.isNotEmpty() && src.last() in UNSTRESSED_V) {
                            sec.right = src.last().toString()
                            src = src.dropLast(1)
                        }
                    }
                    when (src.length) {
                        1 -> {
                            val ch = src[0]
                            if (allowCore && ch in CORE_STR) sec.core = ch.toString()
                            else if (sec.underposed != null) sec.top = ch.toString()
                            else sec.bottom = ch.toString()
                        }
                        2 -> {
                            val c0 = src[0]; val c1 = src[1]
                            if (allowCore && c0 in CORE_STR) { sec.core = c0.toString(); sec.bottom = c1.toString() }
                            else if (allowCore && c1 in CORE_STR) { sec.top = c0.toString(); sec.core = c1.toString() }
                            else { sec.top = c0.toString(); sec.bottom = c1.toString() }
                        }
                        3 -> {
                            sec.top = src[0].toString()
                            sec.core = src[1].toString()
                            sec.bottom = src[2].toString()
                        }
                    }
                }
                m.groupValues[3].isNotEmpty() -> {
                    sec.superposed = src[0].toString()
                    sec.underposed = src[1].toString()
                }
                m.groupValues[4].isNotEmpty() -> {
                    val unstressed = stripStress(src)
                    if (unstressed != src) {
                        sec.core = "STRESSED_SYLLABLE_PLACEHOLDER"
                        sec.underposed = unstressed
                    } else {
                        sec.superposed = src
                    }
                }
            }

            if (useGeminateMarkers) {
                if (sec.core == sec.top) sec.top = "CORE_GEMINATE"
                else if (sec.core == sec.bottom) sec.bottom = "CORE_GEMINATE"
            }
            if (sec.top == "_") sec.top = null
            if (sec.core == "_") sec.core = placeholder
            if (sec.bottom == "_") sec.bottom = null
            out.add(sec)
        }
        return out
    }

    private fun referentListToString(refs: List<String>): String =
        refs.joinToString("") { REF_CODE_TO_NORMAL[it] ?: "" }

    private fun referentListToPersonalRoot(refs: List<String>): String {
        val sorted = refs.sortedDescending()
        val def = referentListToString(sorted)
        if (sorted.size <= 1 || isLegalConsonantForm(def)) return def
        // Try simple swaps for legal phonotactic cluster (matching referentListToPersonalReferenceRoot)
        if (sorted.size <= 4) {
            val perms = ArrayList<List<String>>()
            fun gen(cur: MutableList<String>, rem: List<String>) {
                if (rem.isEmpty()) { perms.add(cur.toList()); return }
                for (i in rem.indices) {
                    cur.add(rem[i])
                    gen(cur, rem.filterIndexed { idx, _ -> idx != i })
                    cur.removeAt(cur.size - 1)
                }
            }
            gen(mutableListOf(), sorted)
            for (p in perms) {
                val cand = referentListToString(p)
                if (isLegalConsonantForm(cand)) return cand
            }
        }
        return def
    }

    private fun affixToGlyphs(cs: String, degree: Int, isCaStack: Boolean, type: Int, slot: String): String {
        val secs = if (RE_NUMERIC.matches(cs)) {
            return convertNumber(cs)
        } else {
            textToSecondaries(cs, forcePlaceholderAfterFirst = true)
        }
        if (secs.isNotEmpty()) {
            val s0 = secs[0]
            s0.rotated = (slot == "vii")
            s0.superposed = when (type) { 2 -> "DOT"; 3 -> "HORIZ_BAR"; else -> null }
            s0.right = if (slot == "xi") "DOT" else null
            s0.underposed = if (isCaStack) "CURVE_TO_LEFT" else AFFIX_DEGREE_DIACRITICS[degree.coerceIn(0, 9)]
        }
        return secs.joinToString("") { it.render() }
    }

    // ==================== 11. FORMATIVE -> SCRIPT (exact port of script/construct/formative.ts) ====================

    private fun formativeToGlyphs(fmt: ParsedWord.Formative, useCaseIllValDiacritics: Boolean = true): String {
        val headParts = ArrayList<String>()
        headParts.add(renderPrimary(fmt))

        var initialCrSec: SecChar? = null
        val rootSecs = ArrayList<SecChar>()
        when (val r = fmt.root) {
            is RootNode.Numeric -> headParts.add(convertNumber(r.digits))
            is RootNode.PersonalRef -> {
                val secs = textToSecondaries(referentListToPersonalRoot(r.referents), forcePlaceholderAfterFirst = true)
                secs.forEachIndexed { i, sc ->
                    sc.rotated = true
                    if (i == 0) sc.superposed = "DOT"
                    rootSecs.add(sc)
                }
            }
            is RootNode.CsRoot -> {
                if (RE_NUMERIC.matches(r.cs)) {
                    headParts.add(convertNumber(r.cs))
                } else {
                    val secs = textToSecondaries(r.cs, forcePlaceholderAfterFirst = true)
                    secs.forEachIndexed { i, sc ->
                        sc.rotated = true
                        if (i == 0) sc.underposed = AFFIX_DEGREE_DIACRITICS[r.degree.coerceIn(0, 9)]
                        rootSecs.add(sc)
                    }
                }
            }
            is RootNode.Plain -> {
                val secs = textToSecondaries(r.cr, forcePlaceholderAfterFirst = true)
                if (useCaseIllValDiacritics && secs.isNotEmpty()) {
                    initialCrSec = secs[0]
                }
                rootSecs.addAll(secs)
            }
        }

        // Collect all affixes & grammatical categories into exact slots (matching formativeToScript)
        val vList = mutableListOf<AffixNode>()
        val viiList = mutableListOf<AffixNode>()
        val xiList = mutableListOf<AffixNode>()
        val valences = kotlin.collections.ArrayDeque<String>()
        val segments = kotlin.collections.ArrayDeque<String>()
        val relLevels = kotlin.collections.ArrayDeque<String>()
        val absLevels = kotlin.collections.ArrayDeque<String>()
        val moods = kotlin.collections.ArrayDeque<String>()
        val caseScopes = kotlin.collections.ArrayDeque<String>()
        val caseOrIvl = kotlin.collections.ArrayDeque<String>()
        val refAffixes = mutableListOf<AffixNode.Referential>()

        val sources = listOf(
            "v" to fmt.slotVAffixes.toList(),
            "vii" to fmt.slotVIIAffixes.toList(),
            "vii" to (if (fmt.vn != null && fmt.vn != "MNO") listOfNotNull(vnToAffix(fmt.vn)) else emptyList()),
            "vii" to run {
                val mcs = if (fmt.type == "UNF/K") fmt.mood else fmt.caseScope
                if (mcs != null && mcs != "FAC" && mcs != "CCN") {
                    val deg = if (fmt.type == "UNF/K") ALL_MOODS.indexOf(mcs) else (ALL_CASE_SCOPES.indexOf(mcs) + 5) % 10
                    listOf(AffixNode.Plain("bż", 1, deg))
                } else emptyList()
            },
            "vii" to run {
                if (fmt.type == "UNF/K") {
                    val iv = fmt.illocutionValidation
                    if (iv != null) {
                        val ii = ALL_ILLOCUTIONS.indexOf(iv)
                        val vi = ALL_VALIDATIONS.indexOf(iv)
                        when {
                            ii >= 0 -> listOf(AffixNode.Plain("nļ", 1, ii + 1))
                            vi >= 0 -> listOf(AffixNode.Plain("nļ", 2, vi + 1))
                            else -> emptyList()
                        }
                    } else emptyList()
                } else {
                    val cc = fmt.caseCode
                    if (cc != null) listOf(AffixNode.CaseStack(cc)) else emptyList()
                }
            },
            "xi" to fmt.slotXIAffixes.toList()
        )

        for ((slotName, list) in sources) {
            val target = when (slotName) { "v" -> vList; "xi" -> xiList; else -> viiList }
            for (af in list) {
                when (af) {
                    is AffixNode.CaStack -> target.add(af)
                    is AffixNode.Referential -> refAffixes.add(af)
                    is AffixNode.CaseAccessor -> target.add(af)
                    is AffixNode.CaseStack -> caseOrIvl.add(af.caseCode)
                    is AffixNode.Plain -> {
                        when {
                            af.cs == "żk" && af.degree != 0 && af.type == 1 ->
                                ALL_VALENCES.getOrNull(af.degree - 1)?.let { valences.add(it) }
                            (af.cs in setOf("bž", "m", "mc", "mč", "mż", "mj")) && af.degree != 0 && af.type == 1 -> {
                                val seg = when (af.cs) {
                                    "bž" -> ALL_PHASES.getOrNull(af.degree - 1)
                                    "m" -> ALL_EFFECTS.getOrNull(af.degree - 1)
                                    "mc" -> ALL_ASPECTS.getOrNull(af.degree - 1)
                                    "mč" -> ALL_ASPECTS.getOrNull(9 + af.degree - 1)
                                    "mż" -> ALL_ASPECTS.getOrNull(18 + af.degree - 1)
                                    else -> ALL_ASPECTS.getOrNull(27 + af.degree - 1)
                                }
                                if (seg != null) segments.add(seg)
                            }
                            af.cs == "řž" && af.degree != 0 && af.type != 3 -> {
                                ALL_LEVELS.getOrNull(af.degree - 1)?.let { lv ->
                                    if (af.type == 2) absLevels.add(lv) else relLevels.add(lv)
                                }
                            }
                            af.cs == "bż" && af.type == 1 -> {
                                when {
                                    af.degree in 1..5 -> moods.add(ALL_MOODS[af.degree])
                                    af.degree == 0 -> caseScopes.add("CCV")
                                    else -> ALL_CASE_SCOPES.getOrNull(af.degree - 5)?.let { caseScopes.add(it) }
                                }
                            }
                            af.cs == "nļ" && af.degree != 0 && af.type != 3 -> {
                                if (af.type == 1) ALL_ILLOCUTIONS.getOrNull(af.degree - 1)?.let { caseOrIvl.add(it) }
                                else ALL_VALIDATIONS.getOrNull(af.degree - 1)?.let { caseOrIvl.add(it) }
                            }
                            else -> target.add(af)
                        }
                    }
                }
            }
        }

        // Build tertiaries
        val tertGlyphs = ArrayList<String>()
        while (valences.isNotEmpty() || segments.isNotEmpty() || relLevels.isNotEmpty() || absLevels.isNotEmpty()) {
            tertGlyphs.add(
                renderTertiary(
                    valence = valences.removeFirstOrNull(),
                    topSeg = segments.removeFirstOrNull(),
                    botSeg = segments.removeFirstOrNull(),
                    absLevel = absLevels.removeFirstOrNull(),
                    relLevel = relLevels.removeFirstOrNull()
                )
            )
        }

        // Build quaternaries
        val quats = ArrayList<QuatSpec>()
        while (moods.isNotEmpty() || caseScopes.isNotEmpty() || caseOrIvl.isNotEmpty()) {
            quats.add(
                QuatSpec(
                    value = caseOrIvl.removeFirstOrNull(),
                    mood = moods.removeFirstOrNull(),
                    caseScope = caseScopes.removeFirstOrNull()
                )
            )
        }

        // Fold final Quaternary onto initialCrSec (exact Section 12.4.2 & zsnout default!)
        val finalQ = quats.lastOrNull()
        if (initialCrSec != null && finalQ != null && finalQ.caseScope == null && finalQ.mood == null) {
            val v = finalQ.value
            val canFold = if (fmt.type == "UNF/K") {
                (v in ILLOCUTION_TO_EXT && v != "ASR") || (v in VALIDATION_TO_EXT)
            } else {
                v in ALL_CASES_SET
            }
            if (canFold && v != null) {
                quats.removeAt(quats.lastIndex)
                when {
                    v in ILLOCUTION_TO_EXT -> {
                        val idx = ALL_ILLOCUTIONS.indexOf(v)
                        if (idx >= 0) initialCrSec.superposed = QUATERNARY_DIACRITIC_MAP[idx]
                    }
                    v in VALIDATION_TO_EXT -> {
                        val idx = ALL_VALIDATIONS_DIACRITIC_ORDER.indexOf(v)
                        if (idx >= 0) initialCrSec.underposed = QUATERNARY_DIACRITIC_MAP[idx]
                    }
                    else -> {
                        val idx = ALL_CASES_SKIPPING_DEGREE_8.indexOf(v)
                        if (idx >= 0) {
                            initialCrSec.superposed = QUATERNARY_DIACRITIC_MAP[idx / 9]
                            initialCrSec.underposed = QUATERNARY_DIACRITIC_MAP[idx % 9]
                        }
                    }
                }
            }
        }

        val sb = StringBuilder()
        for (hp in headParts) sb.append(hp)
        for (rs in rootSecs) sb.append(rs.render())

        // Affixes (Slot V -> Slot VII -> Slot XI)
        for ((slotName, aList) in listOf("v" to vList, "vii" to viiList, "xi" to xiList)) {
            for (af in aList) {
                when (af) {
                    is AffixNode.CaStack -> sb.append(affixToGlyphs(caToIthkuil(af.ca), 0, isCaStack = true, type = 1, slot = slotName))
                    is AffixNode.CaseAccessor -> sb.append(
                        renderQuaternary(af.caseCode, accessorType = af.type, isInverse = af.isInverse, isSlotVII = slotName == "vii")
                    )
                    is AffixNode.Plain -> sb.append(affixToGlyphs(af.cs, af.degree, isCaStack = false, type = af.type, slot = slotName))
                    else -> {}
                }
            }
        }

        for (tg in tertGlyphs) sb.append(tg)
        for (q in quats) sb.append(renderQuaternary(q.value, q.mood, q.caseScope))

        // Referential affixes
        for (ra in refAffixes) {
            if (ra.perspective == "G" || ra.perspective == "N") {
                sb.append(
                    formativeToGlyphs(
                        ParsedWord.Formative(
                            type = "UNF/C",
                            root = RootNode.PersonalRef(ra.referents),
                            ca = CaData(perspective = ra.perspective),
                            caseCode = ra.caseCode
                        ),
                        useCaseIllValDiacritics
                    )
                )
            } else {
                sb.append(renderQuaternary(ra.caseCode))
                val rSecs = textToSecondaries(referentListToPersonalRoot(ra.referents), forcePlaceholderAfterFirst = true)
                if (rSecs.isNotEmpty()) rSecs[0].superposed = "HORIZ_BAR"
                for (rs in rSecs) sb.append(rs.render())
            }
        }
        return sb.toString()
    }

    // ==================== 12. POSITIONAL NUMERALS & ALPHABETIC MODE ====================

    fun convertNumber(digits: String): String {
        val clean = digits.filter { it.isDigit() }
        if (clean.isEmpty()) return ""
        val sb = StringBuilder()
        var pos = 0
        while (pos < clean.length) {
            if (sb.isNotEmpty()) sb.append(' ')
            val rem = clean.length - pos
            val chunkLen = if (rem % 4 == 0) 4 else rem % 4
            val chunk = clean.substring(pos, pos + chunkLen)
            pos += chunkLen
            val len = chunk.length
            sb.append(chunk[len - 1])
            if (len >= 2) sb.append('_').append(chunk[len - 2])
            if (len >= 3) sb.append('^').append(chunk[len - 3])
            if (len >= 4) sb.append('<').append(chunk[len - 4])
        }
        return sb.toString()
    }

    fun encodeAlphabetic(rawWord: String): String {
        val secs = textToSecondaries(rawWord, forcePlaceholderAfterFirst = false, placeholder = "ALPHABETIC_PLACEHOLDER")
        return secs.joinToString("") { it.render() }
    }

    // ==================== 13. FULL SENTENCE CONVERTER (exact port of script/from-text.ts) ====================

    fun convertText(input: String, forceAlphabetic: Boolean = false): String {
        if (input.isEmpty()) return ""
        return input.split('\n').joinToString("\n") { line ->
            convertLine(line, forceAlphabetic)
        }
    }

    private fun convertLine(rawLine: String, forceAlphabetic: Boolean): String {
        if (rawLine.isBlank()) return ""
        val preprocessed = rawLine
            .replace("c\u0327", "ç")
            .replace(RE_SENTENCE_JUNCTURE) { mr ->
                val prev = mr.groupValues[1]
                val junc = mr.groupValues[2]
                val tail = if (junc == "çç") "y" else junc.substring(if (junc.startsWith("çë")) 2 else 1)
                "$prev. $tail"
            }

        val sentences = preprocessed.split(Regex("[.!?]")).filter { it.isNotBlank() }
        if (sentences.isEmpty()) {
            // Preserve direct ?123 punctuation/dots if line had only punctuation
            return rawLine.filter { it == '·' || it.isDigit() || it == ' ' }
        }
        val sb = StringBuilder()
        for ((sIdx, sent) in sentences.withIndex()) {
            if (sIdx > 0) sb.append(" · ")
            sb.append(convertSentence(sent, forceAlphabetic))
        }
        // Preserve trailing dot if user typed explicit sentence punctuation or direct ·
        val trimmedEnd = rawLine.trimEnd()
        if (trimmedEnd.endsWith(".") || trimmedEnd.endsWith("!") || trimmedEnd.endsWith("?")) {
            sb.append(" ·")
        }
        return sb.toString()
    }

    private fun convertSentence(sentence: String, forceAlphabetic: Boolean): String {
        val rawTokens = sentence.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (rawTokens.isEmpty()) return ""

        // Expand hyphenated concatenation chains into sequential tokens
        val words = ArrayList<String>(rawTokens.size)
        for (tok in rawTokens) {
            if (tok.startsWith("·") || tok.startsWith("≡") || tok.startsWith("⋮") ||
                tok.startsWith("\\") || tok.startsWith("|") || tok.startsWith("{") || tok.startsWith("}")
            ) {
                words.add(tok)
            } else if (tok.contains('-')) {
                val parts = tok.split('-').filter { it.isNotEmpty() }
                words.addAll(parts)
            } else {
                words.add(tok)
            }
        }

        val out = ArrayList<String>()
        val pendingAdjuncts = ArrayList<ParsedWord>()
        var nextAlphabeticOpen: String? = null
        var nextAlphabeticClose: String? = null
        var waitingCarrierChain = false
        var forcedRegisterActive = false
        var pendingStress: Stress? = null
        var pendingStressIdx = -10

        for (index in words.indices) {
            val rawTok = words[index]

            // Pass through direct ?123 IthkuilBasic ligatures (`·`, `·01`..`·20`) & raw font codes
            if (rawTok.startsWith("·") || rawTok.startsWith("≡") || rawTok.startsWith("⋮") ||
                rawTok.startsWith("\\") || rawTok.startsWith("|") || rawTok.startsWith("{") || rawTok.startsWith("}")
            ) {
                out.add(rawTok)
                continue
            }

            // Strip harmless trailing commas/semicolons
            val word = rawTok.trim(',', ';', ':', '"', '“', '”', '«', '»', '(', ')')
            if (word.isEmpty()) continue

            if (forceAlphabetic) {
                out.add(encodeAlphabetic(word))
                continue
            }

            // Forced register syntax (h1, he0, H1, etc. from zsnout)
            val regCmd = Regex("^([hH])([aeuoi]?)([0123])\$").matchEntire(word)
            if (regCmd != null) {
                val rMode = arrayOf("standard", "alphabetic", "transcriptive", "transliterative")[regCmd.groupValues[3].toInt()]
                val rType = when (regCmd.groupValues[2]) {
                    "a" -> "DSV"; "e" -> "PNT"; "i" -> "SPF"; "o" -> "EXM"; "u" -> "CGT"; else -> "NRR"
                }
                val regG = renderRegister(rMode, rType)
                if (regG.isNotEmpty()) out.add(regG)
                forcedRegisterActive = (regCmd.groupValues[1] == "h")
                continue
            }

            if (forcedRegisterActive) {
                out.add(encodeAlphabetic(word))
                continue
            }

            // Single proper-noun / carrier alphabetic word
            if (nextAlphabeticOpen != null || nextAlphabeticClose != null) {
                val sb = StringBuilder()
                if (!nextAlphabeticOpen.isNullOrEmpty()) sb.append(nextAlphabeticOpen)
                sb.append(encodeAlphabetic(word))
                if (!nextAlphabeticClose.isNullOrEmpty()) sb.append(nextAlphabeticClose)
                out.add(sb.toString())
                nextAlphabeticOpen = null
                nextAlphabeticClose = null
                continue
            }

            val applyStress = if (pendingStressIdx == index - 1) pendingStress else null
            val parsed = parseWord(word, applyStress)

            if (parsed == null) {
                // Live typing fallback: render incomplete/foreign word alphabetically without breaking the rest!
                out.add(encodeAlphabetic(word))
                continue
            }

            when (parsed) {
                is ParsedWord.NumericAdjunct -> out.add(convertNumber(parsed.digits))
                is ParsedWord.BiasAdjunct -> out.add(renderBias(parsed.code))
                is ParsedWord.ParsingAdjunct -> {
                    pendingStress = parsed.stress
                    pendingStressIdx = index
                }
                is ParsedWord.RegisterAdjunct -> {
                    if (parsed.code != "END:END") {
                        val rType = parsed.code.substring(0, 3)
                        if (parsed.code.startsWith("DSV")) {
                            out.add(renderRegister("transcriptive", "DSV"))
                        } else if (parsed.code == "SPF:START") {
                            out.add(renderRegister("alphabetic", "SPF"))
                            nextAlphabeticOpen = ""
                            nextAlphabeticClose = renderRegister("alphabetic", "SPF")
                        } else {
                            out.add(renderRegister("standard", rType))
                        }
                    }
                }
                is ParsedWord.ModularAdjunct, is ParsedWord.AffixualAdjunct -> {
                    pendingAdjuncts.add(parsed)
                }
                is ParsedWord.Formative -> {
                    val isConcat = parsed.type == "UNF/C" && parsed.concatenationType in 1..2
                    if (isConcat) {
                        val forChild = ArrayList<ParsedWord>()
                        val it = pendingAdjuncts.iterator()
                        while (it.hasNext()) {
                            val adj = it.next()
                            val childOnly = when (adj) {
                                is ParsedWord.ModularAdjunct -> adj.modType == "CONCAT"
                                is ParsedWord.AffixualAdjunct -> adj.appliesToConcatOnly
                                else -> false
                            }
                            if (childOnly) { forChild.add(adj); it.remove() }
                        }
                        mergeAdjunctsIntoFormative(forChild, parsed)
                        out.add(formativeToGlyphs(parsed))
                    } else {
                        mergeAdjunctsIntoFormative(pendingAdjuncts, parsed)
                        pendingAdjuncts.clear()
                        out.add(formativeToGlyphs(parsed))
                    }

                    val isCarrierRoot = (parsed.root as? RootNode.Plain)?.cr == "s"
                    if (waitingCarrierChain) {
                        if (!isConcat) {
                            waitingCarrierChain = false
                            nextAlphabeticOpen = renderRegister("alphabetic", "NRR")
                            nextAlphabeticClose = renderRegister("alphabetic", "NRR")
                        }
                    } else if (isCarrierRoot) {
                        if (isConcat) {
                            waitingCarrierChain = true
                        } else {
                            nextAlphabeticOpen = renderRegister("alphabetic", "NRR")
                            nextAlphabeticClose = renderRegister("alphabetic", "NRR")
                        }
                    }
                }
                is ParsedWord.SuppletiveAdjunct -> {
                    val regG = suppletiveRegisterGlyph(parsed.supType)
                    out.add(regG + renderQuaternary(parsed.caseCode))
                    nextAlphabeticOpen = ""
                    nextAlphabeticClose = regG
                }
                is ParsedWord.Referential -> {
                    if (parsed.suppletiveType != null) {
                        val regG = suppletiveRegisterGlyph(parsed.suppletiveType)
                        val sb = StringBuilder()
                        sb.append(regG)
                        sb.append(renderQuaternary(parsed.caseCode))
                        out.add(sb.toString())
                        nextAlphabeticOpen = ""
                        nextAlphabeticClose = regG
                    } else {
                        val refs = parsed.referents ?: emptyList()
                        val useFormativeForm = parsed.essence == "RPV" ||
                            (parsed.perspective != null && parsed.perspective != "M") ||
                            (parsed.specification != null && parsed.specification != "BSC") ||
                            parsed.affixes.isNotEmpty() ||
                            pendingAdjuncts.isNotEmpty()
                        var didUseCase2 = false
                        val sb = StringBuilder()
                        if (useFormativeForm) {
                            val affs = parsed.affixes.toMutableList()
                            var mainCase = parsed.caseCode
                            if (parsed.case2 != null && parsed.referents2 == null) {
                                didUseCase2 = true
                                affs.add(AffixNode.CaseStack(parsed.caseCode))
                                mainCase = parsed.case2
                            }
                            val f = ParsedWord.Formative(
                                type = "UNF/C",
                                root = RootNode.PersonalRef(refs),
                                specification = parsed.specification ?: "BSC",
                                ca = CaData(perspective = parsed.perspective ?: "M", essence = parsed.essence ?: "NRM"),
                                slotVAffixes = affs,
                                caseCode = mainCase
                            )
                            mergeAdjunctsIntoFormative(pendingAdjuncts, f)
                            pendingAdjuncts.clear()
                            sb.append(formativeToGlyphs(f))
                        } else {
                            sb.append(renderQuaternary(parsed.caseCode))
                            val rSecs = textToSecondaries(referentListToString(refs), forcePlaceholderAfterFirst = true)
                            if (rSecs.isNotEmpty()) rSecs[0].superposed = "HORIZ_BAR"
                            for (rs in rSecs) sb.append(rs.render())
                        }
                        if (parsed.referents2 != null && parsed.case2 != null) {
                            if (parsed.perspective2 != null && parsed.perspective2 != "M") {
                                sb.append(
                                    formativeToGlyphs(
                                        ParsedWord.Formative(
                                            type = "UNF/C",
                                            root = RootNode.PersonalRef(parsed.referents2),
                                            ca = CaData(perspective = parsed.perspective2),
                                            caseCode = parsed.case2
                                        )
                                    )
                                )
                            } else {
                                sb.append(renderQuaternary(parsed.case2))
                                val r2Secs = textToSecondaries(referentListToString(parsed.referents2), forcePlaceholderAfterFirst = true)
                                if (r2Secs.isNotEmpty()) r2Secs[0].superposed = "HORIZ_BAR"
                                for (rs in r2Secs) sb.append(rs.render())
                            }
                        } else if (!didUseCase2 && parsed.case2 != null) {
                            sb.append(renderQuaternary(parsed.case2))
                        }
                        out.add(sb.toString())
                    }
                }
            }
        }

        // Flush trailing standalone adjuncts (when user is still typing the following formative!)
        if (pendingAdjuncts.isNotEmpty()) {
            val dummy = ParsedWord.Formative(type = "UNF/C", root = RootNode.Plain("s"))
            mergeAdjunctsIntoFormative(pendingAdjuncts, dummy)
            // Render without the dummy Primary + dummy `s` root
            val full = formativeToGlyphs(dummy, useCaseIllValDiacritics = false)
            val stripped = full.removePrefix("\\s")
            if (stripped.isNotEmpty()) out.add(stripped)
        }

        return out.joinToString(" ")
    }

    private fun suppletiveRegisterGlyph(supType: String): String = when (supType) {
        "QUO" -> renderRegister("transcriptive", "DSV")
        "NAM" -> renderRegister("transliterative", "SPF")
        "PHR" -> renderRegister("transcriptive", "PNT")
        else -> renderRegister("alphabetic", "NRR")
    }
}
