package com.smartglasses.app.reading

import java.text.Normalizer

/**
 * Does a sentence contain dosing content: an amount of medicine, how often, or "take N"? English, Hindi
 * and Marathi, digits (either script) and number words. Pure. Greedy on purpose: it only decides whether
 * one of the MODEL's answers may be spoken, and refusing a harmless "500 ml bottle" costs less than
 * speaking a made-up dose. Words never match across a full stop.
 */
object DosingText {
    // \b doesn't work next to Devanagari vowel signs.
    private const val B = """(?<![\p{L}\p{M}\p{N}])"""
    private const val E = """(?![\p{L}\p{M}\p{N}])"""
    private const val WORD = """[\p{L}\p{M}\p{N}]+"""
    private const val GAP = """[\s\-]+"""

    private const val EN_NUMBER = "one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|" +
        "twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|half|quarter"
    /** Without the nukta dot (डेढ़ = डेढ), as [plain] leaves the text. */
    private const val DEVANAGARI_NUMBER = "एक|दो|दोन|तीन|चार|पाँच|पांच|पाच|छह|छः|छे|सहा|सात|आठ|नौ|नऊ|दस|दहा|ग्यारह|अकरा|बारह|बारा|पंद्रह|पंधरा|बीस|वीस|पच्चीस|पंचवीस|" +
        "तीस|चालीस|चाळीस|पचास|पन्नास|साठ|सत्तर|अस्सी|नब्बे|सौ|शंभर|हजार|आधा|आधी|आधे|अर्धा|अर्धी|अर्धे|डेढ|दीड|ढाई|अडीच|सवा|पाव|" +
        "(?:एक|दोन|तीन|चार|पाच|सहा|सात|आठ|नऊ|दीड|अडीच)शे"
    private const val NUMBER = """(?:\d+(?:[.,/]\d+)*|$EN_NUMBER|$DEVANAGARI_NUMBER)"""

    private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    // ---- amounts ----
    private const val EN_UNIT = "mg|mgs|milligrams?|mcg|µg|μg|ug|micrograms?|ml|mls|millilit(?:er|re)s?|cc|g|gm|gms|grams?|iu|units?|puffs?|" +
        "teaspoons?|tablespoons?|teaspoonfuls?|tablespoonfuls?|spoonfuls?|tsp|tbsp"
    private const val DEVANAGARI_UNIT = """मि\.?\s?ग्र[ाॅ]\.?|एम\s?जी|मिल[िी]ग्र[ाॅ]म|माइक्रोग्राम|मायक्रोग्रॅम|एमसीजी|मि\.?\s?ली\.?|मिली|मिल[िी]ल[िी]टर|एम\s?एल|ग्र[ाॅ]म|य[ूु]निट(?:्स)?|पफ"""
    private val AMOUNT = r("""$B$NUMBER\s*-?\s*(?:$EN_UNIT|$DEVANAGARI_UNIT)$E""")

    /** One word may stand between: "two paracetamol tablets", but not "3 people with tablets". */
    private const val EN_OTHER = "(?:people|persons?|men|women|child|children|kids|hands?|phones?|laptops?|and|or|with|by|near|on|in|at|the|of)"
    private const val DEVANAGARI_OTHER = "(?:लोग|लोक|व्यक्ति|व्यक्ती|आदमी|माणसं|माणसे|औरत|बच्चे|मुलं|मुले|और|व|आणि|या|किंवा)"
    private const val EN_PIECE = "tablets?|tabs?|pills?|capsules?|sachets?|lozenges?"
    /** The stem; endings vary (गोलियों, गोळ्यांचा, कैप्सूलें). */
    private const val DEVANAGARI_PIECE = """(?:गोली|गोलि|गोळी|गोळ्य|ट[ैेॅ]ब्?लेट|क[ैॅ]प्सूल)[\p{L}\p{M}]*"""
    private val PIECES = r("""$B$NUMBER$GAP(?:of$GAP(?:the|these|those|this|your)$GAP)?(?:(?!$EN_OTHER$E|$DEVANAGARI_OTHER$E)$WORD$GAP)?(?:(?:$EN_PIECE)$E|$DEVANAGARI_PIECE)""")
    /** Not "a 3 foot drop" or "one drop ahead": that is a warning. */
    private val DROPS = r("""$B$NUMBER$GAP(?:(?:eye|ear|nasal|more)$GAP)?(?:drops$E|drop$E(?!$GAP(?:off|ahead|down|in front))|(?:बूंद|बूँद|थेंब)[\p{L}\p{M}]*)""")

    // ---- how often ----
    private val OFTEN = r("""$B(?:times?|once|twice|thrice)$GAP(?:(?:a|per|each|every|in a)\s+day|daily)$E|${B}every\s+(?:$NUMBER|few)(?:$GAP(?:to|or)?$GAP?$NUMBER)?\s*-?\s*(?:hours?|hrs?|h)$E|$B$NUMBER$GAP?hourly$E|$B$NUMBER\s+hours\s+apart$E""")
    private const val DEVANAGARI_TIMES = "(?:बार|दफा|वेळा|वेळ)"
    private const val DEVANAGARI_DAILY = """(?:दिन\s+(?:में|मे|भर\s+में)|रोज|रोजाना|प्रतिदिन|दररोज|दिवसातून|दिवसाला|दिवसभरात)"""
    private val OFTEN_DEVANAGARI = r("""$B$DEVANAGARI_DAILY\s+(?:$WORD$GAP){0,2}$DEVANAGARI_TIMES$E|$B$NUMBER\s+$DEVANAGARI_TIMES\s+$DEVANAGARI_DAILY$E|""" +
        """$B(?:हर|प्रत्येक|दर)\s+$NUMBER(?:$GAP(?:(?:से|ते)\s+)?$NUMBER)?\s*(?:घंट|घण्ट|तास)[\p{L}\p{M}]*|$B$NUMBER\s+(?:घंटे|घण्टे|तासां?)\s*(?:के\s+(?:अंतर|अंतराल)|च्या\s+अंतरा)""")
    /** 1-0-1 on a prescription; not a date. */
    private val SCHEDULE = Regex("""(?<![\d-])[0-4]-[0-4]-[0-4](?:-[0-4])?(?![\d-])""")

    // ---- the words themselves ----
    private val DOSE_WORD = r("""$B(?:dose|doses|dosage|dosages|overdose)$E|$B(?:खुराक|डोस|डोज|ओवरडोस|ओव्हरडोस)[\p{L}\p{M}]*|$B(?:दवा\s+की|दवाई\s+की|गोली\s+की|औषधाची|औषधाच्या|गोळीची)\s+मात्र[\p{L}\p{M}]*""")

    // ---- take N ----
    private const val EN_NOT_MEDICINE = "steps?|stairs?|turns?|lefts?|rights?|seats?|photos?|pictures?|shots?|buses|bus|trains?|taxis?|cabs?|minutes?|seconds?|hours?|days?|paces?|exits?|lanes?|people|persons?|" +
        "cm|centimet(?:er|re)s?|m|met(?:er|re)s?|feet|foot|inch|inches|doors?|roads?|paths?|lifts?|elevators?|escalators?|look|bites?|breaths?"
    private val TAKE = r(
        """$B(?:take|takes|taking|swallow|chew|inhale|inject)$GAP(?:(?:up to|at least|at most|about|only|just|no more than|not more than|another)$GAP)?$NUMBER$E(?!$GAP(?:$WORD$GAP){0,2}(?:$EN_NOT_MEDICINE)$E)""" +
            """|$B(?:take|taking|swallow|drink|have)$GAP(?:$WORD$GAP){0,3}?(?:tablets?|pills?|capsules?|medicines?|medication|syrup|spoons?)$E""" +
            """|$B(?:take|swallow|drink|use)$GAP(?:$WORD$GAP){0,3}?(?:before|after|with)\s+(?:food|meals?|eating|breakfast|lunch|dinner)$E""")
    private const val DEVANAGARI_VERB = "(?:लें|लो|लीजिए|लीजिये|खाएं|खाएँ|खाओ|खाइए|पिएं|पिएँ|पीएं|पिओ|निगलें|घ्या|घ्यावी|घ्यावे|घ्यावं|घ्यावा|घ्याव्यात|घ्यायची|घ्यायचे|घ्यायच्या|खा|खावी|खाव्यात|प्या)"
    private const val DEVANAGARI_NOT_MEDICINE = """(?:कदम|मोड|सीढ|पाऊल|पावल|वळण|फोटो|मिनट|मिनिट|साँस|सांस|श्वास|बस|टैक्सी|टॅक्सी|रिक्शा|रिक्षा|लिफ्ट|सीट|जागा|मीटर|फुट|फीट|फूट)"""
    private val TAKE_DEVANAGARI = r(
        """$B$NUMBER$E(?:$GAP(?!$DEVANAGARI_NOT_MEDICINE)$WORD){0,2}$GAP$DEVANAGARI_VERB$E""" +
            """|$B(?:गोल[िी]|गोळी|गोळ्या|दवा|दवाई|औषध|कैप्सूल|कॅप्सूल|सिरप|चम्मच|चमचा|चमचे)[\p{L}\p{M}]*$GAP(?:$WORD$GAP){0,3}$DEVANAGARI_VERB$E""")

    private val ALL = listOf(AMOUNT, PIECES, DROPS, OFTEN, OFTEN_DEVANAGARI, SCHEDULE, DOSE_WORD, TAKE, TAKE_DEVANAGARI)

    /** "5G" is a phone or a router, not five grams. */
    private val NETWORK = Regex("""\b[2-6]G\b""")

    private fun plain(s: String) =
        Normalizer.normalize(Numbers.normalise(NETWORK.replace(s, " ")), Normalizer.Form.NFD).replace("़", "").replace('’', '\'')

    fun found(s: String): Boolean = plain(s).let { t -> ALL.any { it.containsMatchIn(t) } }
}
