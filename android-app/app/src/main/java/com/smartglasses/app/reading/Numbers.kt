package com.smartglasses.app.reading

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.lang.Utterance
import java.time.LocalDate

/**
 * Numbers as OCR prints them. Look-alikes are corrected ONLY inside something that already is a
 * number (5OO -> 500, l0 -> 10) and only for O/0 and l, I, |/1. S/5 and B/8 are never guessed:
 * that could turn one dose into another.
 */
object Numbers {
    private const val UNIT_WORDS = "mg|mcg|µg|μg|ug|gm|g|ml|iu|i\\.u\\.|units?|%"
    private val LOOKALIKE = Regex("""(?<![A-Za-z0-9])[0-9OoIl|]*[0-9][0-9OoIl|]*(?=$|[^A-Za-z0-9]|(?:$UNIT_WORDS)(?![A-Za-z]))""", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("""(?<![\d.,])\d+(?:[.,]\d+)*""")

    /** Amount + unit, e.g. "500 mg", "2.5ml", "0.05 %". */
    val QUANTITY = Regex("""(?<![\d.,/A-Za-z])(\d+(?:[.,]\d+)*)\s*($UNIT_WORDS)(?![A-Za-z])""", RegexOption.IGNORE_CASE)

    /** Devanagari digits -> 0-9, dashes -> "-", look-alikes inside numbers corrected. */
    fun normalise(s: String): String {
        val plain = buildString {
            for (c in s) append(when (c) {
                in '०'..'९' -> '0' + (c - '०')
                '–', '—', '−', '‐', '‑' -> '-'
                ' ' -> ' '
                else -> c
            })
        }
        return LOOKALIKE.replace(plain) { m ->
            m.value.map { when (it) { 'O', 'o' -> '0'; 'I', 'l', '|' -> '1'; else -> it } }.joinToString("")
        }
    }

    /** "0500" = "500", "1,000" = "1000", "2,5" = "2.5", "2.50" = "2.5". */
    fun canonical(n: String): String {
        var s = n.trim('.', ',')
        s = if (Regex("""\d{1,3}(,\d{3})+(\.\d+)?""").matches(s)) s.replace(",", "") else s.replace(',', '.')
        s = s.trimStart('0').ifEmpty { "0" }.let { if (it.startsWith(".")) "0$it" else it }
        return if (s.count { it == '.' } == 1) s.trimEnd('0').trimEnd('.') else s
    }

    fun canonicalUnit(u: String): String = when (val x = u.lowercase().replace(".", "")) {
        "gm" -> "g"
        "µg", "μg", "ug" -> "mcg"
        "unit" -> "units"
        else -> x
    }

    fun numbers(s: String): Set<String> = NUMBER.findAll(normalise(s)).map { canonical(it.value) }.toSet()
    fun quantities(s: String): Set<String> =
        QUANTITY.findAll(normalise(s)).map { canonical(it.groupValues[1]) + " " + canonicalUnit(it.groupValues[2]) }.toSet()

    /** Letters and digits only, lower case, look-alikes corrected: for "does this literally occur in that". */
    fun squash(s: String): String = normalise(s).lowercase().filter { it.isLetterOrDigit() || it in 'ऀ'..'ॿ' }
}

/**
 * The last gate before printed text is spoken: every number, unit and date must literally occur in
 * what the OCR read. It stops anything invented, by the model or by a bug. It can NOT notice a
 * misread ("2.5" read as "25"): that is what comparing the two recognisers is for.
 */
object SpokenGuard {
    private val NUMBER_WORDS = (
        "two three four five six seven eight nine ten eleven twelve fifteen twenty thirty forty fifty sixty seventy eighty ninety hundred thousand half quarter " +
            "twice thrice " +
            "दो तीन चार पाँच पांच छह छः सात आठ नौ दस बीस पचास सौ हज़ार हजार आधा आधी डेढ़ ढाई दोन पाच सहा नऊ दहा वीस पन्नास शंभर अर्धा अर्धी दीड अडीच"
        ).split(' ').toSet()
    private val UNITS = setOf("mg", "mcg", "ml", "g", "gm", "iu", "milligram", "milligrams", "millilitre", "millilitres", "milliliter", "gram", "grams",
        "मिग्रा", "मिलीग्राम", "मिली", "मिलीलीटर", "ग्राम", "मिलिग्रॅम", "ग्रॅम")

    private fun words(s: String) = Numbers.normalise(s).lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }

    /** Every number, amount + unit, number word and unit in [spoken] also occurs in [source]. */
    fun allows(spoken: String, source: String): Boolean {
        if (!Numbers.numbers(source).containsAll(Numbers.numbers(spoken))) return false
        if (!Numbers.quantities(source).containsAll(Numbers.quantities(spoken))) return false
        val src = words(source).toSet()
        return words(spoken).filter { it in NUMBER_WORDS || it in UNITS }.all { it in src || Numbers.quantities(spoken).any { q -> q.endsWith(" ${Numbers.canonicalUnit(it)}") } }
    }

    /**
     * The gate EVERY answer and description from the model passes before it is spoken. Dosing content (an
     * amount, how often, "take two") is never spoken: the wearer hears how to have the label read instead,
     * in their own language even if the model answered in English.
     */
    fun modelAnswer(text: String, answerLang: Lang, userLang: Lang): Utterance =
        if (DosingText.found(text)) Utterance(Phrases.NO_DOSING_FROM_MODEL(userLang), userLang) else Utterance(text, answerLang)

    /** [value] occurs letter for letter (spacing, case and number look-alikes aside). For names. */
    fun literal(value: String, source: String): Boolean =
        Numbers.squash(value).let { it.isNotEmpty() && Numbers.squash(source).contains(it) }
}

/** An expiry date as printed. Without a day it is valid to the END of its month. */
data class PrintedDate(val year: Int, val month: Int, val day: Int?, val printed: String) {
    fun lastValidDay(): LocalDate = if (day != null) LocalDate.of(year, month, day) else LocalDate.of(year, month, 1).plusMonths(1).minusDays(1)
    fun expired(today: LocalDate) = today.isAfter(lastValidDay())
    fun sameAs(o: PrintedDate) = year == o.year && month == o.month && (day == null || o.day == null || day == o.day)
}

object Dates {
    private val MONTH_NAMES = listOf(
        listOf("jan", "जन", "जाने"), listOf("feb", "फर", "फेब"), listOf("mar", "मार्च"), listOf("apr", "अप्र", "एप्र"),
        listOf("may", "मई", "मे"), listOf("jun", "जून"), listOf("jul", "जुल"), listOf("aug", "अग", "ऑग"),
        listOf("sep", "सित", "सप्ट"), listOf("oct", "अक्ट", "अक्टू", "ऑक्ट"), listOf("nov", "नव", "नोव"), listOf("dec", "दिस", "डिस"))

    private const val SEP = """\s*[/.\-]\s*"""
    private val DMY = Regex("""(?<!\d)(\d{1,2})$SEP(\d{1,2})$SEP(\d{4}|\d{2})(?!\d)""")
    private val YM = Regex("""(?<!\d)(20\d{2})$SEP(\d{1,2})(?!\d)""")
    private val MY = Regex("""(?<!\d)(\d{1,2})$SEP(20\d{2}|\d{2})(?!\d)""")
    private val NAMED = Regex("""(?:(?<!\d)(\d{1,2})[\s./\-]*)?([A-Za-zऀ-ॿ]{2,12})[\s.,/\-']*(20\d{2}|\d{2})(?!\d)""")

    private fun month(name: String): Int? = name.lowercase().let { n ->
        MONTH_NAMES.indexOfFirst { keys -> keys.any { n.startsWith(it) } }.takeIf { it >= 0 }?.plus(1)
    }
    private fun year(s: String) = s.toInt().let { if (it < 100) 2000 + it else it }
    private fun make(y: Int, m: Int, d: Int?, printed: String): PrintedDate? {
        if (m !in 1..12 || y !in 2000..2099) return null
        if (d != null && runCatching { LocalDate.of(y, m, d) }.isFailure) return null
        return PrintedDate(y, m, d, printed.trim())
    }

    /** The first date in [text]. Days come before months (Indian labels). Null if there is none or it isn't a real date. */
    fun first(text: String): PrintedDate? = all(text).firstOrNull()

    fun all(text: String): List<PrintedDate> {
        val t = Numbers.normalise(text)
        val found = mutableListOf<Pair<IntRange, PrintedDate?>>()
        fun add(r: Regex, f: (MatchResult) -> PrintedDate?) = r.findAll(t).forEach { m ->
            if (found.none { (range, _) -> m.range.first <= range.last && range.first <= m.range.last }) found += m.range to f(m)
        }
        add(DMY) { make(year(it.groupValues[3]), it.groupValues[2].toInt(), it.groupValues[1].toInt(), it.value) }
        NAMED.findAll(t).forEach { m ->
            val mo = month(m.groupValues[2]) ?: return@forEach
            if (found.none { (range, _) -> m.range.first <= range.last && range.first <= m.range.last }) {
                val d = m.groupValues[1].toIntOrNull()
                found += m.range to make(year(m.groupValues[3]), mo, d, m.value)
            }
        }
        add(YM) { make(it.groupValues[1].toInt(), it.groupValues[2].toInt(), null, it.value) }
        add(MY) { make(year(it.groupValues[2]), it.groupValues[1].toInt(), null, it.value) }
        return found.sortedBy { it.first.first }.mapNotNull { it.second }
    }

    /** Guard: [d] really is what its printed characters say, and those characters are in [source]. */
    fun verified(d: PrintedDate, source: String): Boolean =
        SpokenGuard.literal(d.printed, source) && first(d.printed)?.let { it.year == d.year && it.month == d.month && it.day == d.day } == true
}
