package com.smartglasses.app.ai

/** What the wearer answered to "Want to know what it is?". [wire] = CMD_PROX_ANSWER payload. */
enum class YesNo(val wire: Int) { UNKNOWN(0), YES(1), NO(2) }

/**
 * Finds yes / no in what the speech recogniser heard, in English, Hindi or Marathi. Whole
 * words only ("know" is not "no"), any case, anywhere in the sentence. A clear refusal
 * wins over a yes word in the same sentence ("ok, leave it").
 */
object YesNoMatcher {
    /** The recogniser may write Hindi / Marathi in either script, so those words are listed in both. */
    val YES = listOf(
        "yes", "yeah", "yep", "ok", "okay", "sure", "show", "what", "what is it", "describe",
        "haan", "ha", "ho", "हाँ", "हां", "हा", "हो", "जी", "होय",
        "यस", "येस", "ओके", "ठीक है",  // English, as Hindi / Marathi recognition writes it
    )
    val NO = listOf(
        "no", "nope", "ignore", "leave it",
        "nahi", "nako", "नहीं", "नही", "नाही", "नको", "मत", "नो",
    )

    private val SEPARATORS = Regex("""[^\p{L}\p{M}\p{N}]+""")

    private fun words(s: String) = " " + s.lowercase().replace(SEPARATORS, " ").trim() + " "

    fun match(heard: String?): YesNo {
        val text = words(heard ?: return YesNo.UNKNOWN)
        fun has(list: List<String>) = list.any { text.contains(words(it)) }
        return when {
            has(NO) -> YesNo.NO
            has(YES) -> YesNo.YES
            else -> YesNo.UNKNOWN
        }
    }
}
