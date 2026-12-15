package com.smartglasses.app.reading

/** What kind of printed thing is in the photo. */
enum class PageKind { NONE, MEDICINE, PRESCRIPTION, LETTER, BILL, TEXT }

/** Words found on medicine labels and prescriptions, English / Hindi / Marathi. */
internal object LabelWords {
    private fun words(vararg w: String) = Regex("""(?<![\p{L}\p{M}])(?:${w.joinToString("|")})(?![\p{L}\p{M}])""", RegexOption.IGNORE_CASE)

    val FORM = words("tablets?", "capsules?", "caplets?", "syrup", "suspension", "injection", "ointment", "eye drops", "ear drops", "oral drops", "nasal drops",
        "cream", "gel", "lotion", "inhaler", "sachets?",
        "गोली", "गोलियाँ", "गोलियां", "टैबलेट", "टॅबलेट", "टॅब्लेट", "कैप्सूल", "कॅप्सूल", "सिरप", "मरहम", "मलम", "गोळी", "गोळ्या")
    /** Forms that only medicines have (a "cream" or "gel" may be a cosmetic). */
    val MEDICAL_FORM = words("tablets?", "capsules?", "caplets?", "syrup", "oral suspension", "injection", "ointment", "eye drops", "ear drops",
        "गोली", "गोलियाँ", "गोलियां", "टैबलेट", "टॅबलेट", "टॅब्लेट", "कैप्सूल", "कॅप्सूल", "सिरप", "गोळी", "गोळ्या")
    val PHARMACOPOEIA = Regex("""(?<![A-Za-z.])(?:I\.?P\.?|B\.?P\.?|U\.?S\.?P\.?)(?![A-Za-z])""")
    val RX = Regex("""(?<![A-Za-z])R[xX](?![A-Za-z])|℞""")
    val MEDICAL_OTHER = words("schedule [hgx]1?", "dosage", "medicine", "medicinal", "physician", "paediatric", "pediatric", "antibiotic", "दवा", "दवाई", "औषध", "औषधे", "खुराक", "मात्रा", "डोस")
    val EXPIRY = Regex("""(?<![A-Za-z])(?:expiry|expires?|exp|use\s*before|use\s*by|best\s*before)(?![A-Za-z])(?:\s*date)?\.?\s*(?:dt\.?|date)?|(?:एक्सपायरी|एक्सपायर|समाप्ति(?:\s*तिथि)?|अंतिम\s*तिथि|मुदत(?:\s*समाप्ती)?|कालबाह्य)(?![\p{L}\p{M}])""", RegexOption.IGNORE_CASE)
    val MANUFACTURED = Regex("""(?<![A-Za-z])(?:mfg|mfd|manufactured(?:\s*on)?|pkd|packed)(?![A-Za-z])(?:\.?\s*(?:date|dt))?\.?|(?:निर्माण|उत्पादन)(?:\s*(?:तिथि|दिनांक|तारीख))?(?![\p{L}\p{M}])""", RegexOption.IGNORE_CASE)
    val BATCH = Regex("""(?<![A-Za-z])(?:batch|b\.?\s?no|lot)(?![A-Za-z])(?:\.?\s*no)?\.?|(?:बैच|बॅच)(?![\p{L}\p{M}])""", RegexOption.IGNORE_CASE)
    val PRICE = Regex("""(?<![A-Za-z])(?:m\.?r\.?p|rs)(?![A-Za-z])|₹""", RegexOption.IGNORE_CASE)
    val FOOD = words("nutrition(?:al)?", "energy", "kcal", "calories", "protein", "carbohydrates?", "ingredients", "fssai", "sugars?", "पोषण", "सामग्री")
    val DOSE_STRENGTH = Regex("""(?<![\d.,A-Za-z])\d+(?:[.,]\d+)?\s*(?:mg|mcg|µg|μg|iu)(?![A-Za-z])""", RegexOption.IGNORE_CASE)

    val DOCTOR = Regex("""(?<![A-Za-z])Dr\.?\s+[A-Z]|(?:डॉ|डॉक्टर|डाॅ)\.?\s""")
    val CLINIC = words("clinic", "hospital", "nursing home", "medical cent(?:re|er)", "health cent(?:re|er)", "polyclinic", "dispensary", "अस्पताल", "क्लिनिक", "क्लीनिक", "रुग्णालय", "दवाखाना", "हॉस्पिटल")
    val PATIENT = words("patient", "age", "diagnosis", "advice", "follow[ -]?up", "मरीज", "रुग्ण", "रोगी", "वय", "उम्र")
    val LETTER = words("dear", "subject", "sincerely", "faithfully", "regards", "respected", "महोदय", "विषय", "आदरणीय", "प्रिय", "आपला", "भवदीय")
    val BILL = words("invoice", "bill no", "bill", "receipt", "total", "sub ?total", "gst(?:in)?", "amount", "qty", "बिल", "कुल", "एकूण", "रसीद", "पावती")
}

/** Decides what kind of print a page is, from patterns only. Pure. */
object TextClassifier {
    fun classify(page: OcrPage): PageKind {
        val text = Numbers.normalise(page.text)
        if (page.wordCount < 2) return PageKind.NONE
        val medicine = isMedicine(text)
        if (isPrescription(page, text)) return PageKind.PRESCRIPTION
        if (medicine) return PageKind.MEDICINE
        if (page.wordCount < ReadingLimits.DOCUMENT_WORDS) return PageKind.NONE
        return when {
            LabelWords.BILL.findAll(text).map { it.value.lowercase() }.distinct().count() >= 2 -> PageKind.BILL
            LabelWords.LETTER.findAll(text).map { it.value.lowercase() }.distinct().count() >= 2 -> PageKind.LETTER
            else -> PageKind.TEXT
        }
    }

    private fun has(r: Regex, t: String) = r.containsMatchIn(t)

    /** One clearly medical sign plus one more sign. Food labels also have Mfg, Exp, Batch and mg, so those alone don't count. */
    fun isMedicine(text: String): Boolean {
        val form = has(LabelWords.MEDICAL_FORM, text)
        val strength = has(LabelWords.DOSE_STRENGTH, text)
        val pharmacopoeia = has(LabelWords.PHARMACOPOEIA, text)
        val other = has(LabelWords.MEDICAL_OTHER, text) || has(LabelWords.RX, text)
        val packaging = listOf(LabelWords.EXPIRY, LabelWords.MANUFACTURED, LabelWords.BATCH).count { has(it, text) }
        if (has(LabelWords.FOOD, text) && !form && !pharmacopoeia) return false
        val medical = listOf(form, strength, pharmacopoeia, other).count { it }
        return medical >= 2 || (medical == 1 && packaging >= 1)
    }

    private fun isPrescription(page: OcrPage, text: String): Boolean {
        val lines = page.rows.count { PrescriptionParser.isMedicineLine(it.text) }
        val codes = page.rows.count { r -> PrescriptionParser.isMedicineLine(r.text) && DosageCodes.containsCode(r.text) }
        val header = listOf(has(LabelWords.DOCTOR, text), has(LabelWords.CLINIC, text), has(LabelWords.RX, text), has(LabelWords.PATIENT, text)).count { it }
        // "Dr. Reddy's", "Rx" and "schedule" are printed on boxes too; boxes have batch, Mfg and price.
        val packaging = listOf(LabelWords.MANUFACTURED, LabelWords.BATCH, LabelWords.PRICE, LabelWords.EXPIRY).count { has(it, text) }
        if (packaging >= 2 && codes == 0) return false
        return when {
            codes >= 1 && (header >= 1 || lines >= 2) -> true
            lines >= 1 && header >= 2 -> true
            else -> header >= 3  // a printed letterhead; the medicines may be handwritten
        }
    }
}

/** One instruction that would help the wearer get a readable photo. */
enum class Advice { NONE, NO_TEXT, CUT_LEFT, CUT_RIGHT, CUT_TOP, CUT_BOTTOM, PAGE_TOO_CLOSE, BLURRY, HANDWRITTEN, TURN_BOTTLE, UNCLEAR }

/** Picks one framing instruction. Pure. */
object FramingAdvisor {
    /** Why this page can't be read properly; NONE if it can. */
    fun check(page: OcrPage, kind: PageKind): Advice {
        if (page.wordCount == 0) return if (blurry(page)) Advice.BLURRY else Advice.NO_TEXT
        cut(page, kind).let { if (it != Advice.NONE) return it }
        val conf = page.meanConfidence ?: 1f
        if (conf >= ReadingLimits.HANDWRITING_CONFIDENCE) return Advice.NONE
        return when {
            blurry(page) -> Advice.BLURRY
            page.wordCount < ReadingLimits.DOCUMENT_WORDS && page.medianPrintHeight >= ReadingLimits.MIN_PRINT_PX -> Advice.HANDWRITTEN
            else -> Advice.UNCLEAR
        }
    }

    private fun blurry(page: OcrPage) = page.sharpness != null && page.sharpness < ReadingLimits.MIN_SHARPNESS

    /** Lines that run into an edge of the photo. At least two, so one background word doesn't count. */
    private fun cut(page: OcrPage, kind: PageKind): Advice {
        val mx = (page.width * 0.01f).toInt().coerceAtLeast(2)
        val my = (page.height * 0.01f).toInt().coerceAtLeast(2)
        val boxes = page.rows.map { it.box }
        val need = maxOf(2, boxes.size / 4)
        val left = boxes.count { it.left <= mx } >= need
        val right = boxes.count { it.right >= page.width - mx } >= need
        val top = boxes.any { it.top <= my }
        val bottom = boxes.any { it.bottom >= page.height - my }
        val sides = listOf(left, right, top, bottom).count { it }
        val wholePage = kind == PageKind.PRESCRIPTION || kind == PageKind.LETTER || kind == PageKind.BILL || kind == PageKind.TEXT
        return when {
            wholePage && (left || right) -> Advice.PAGE_TOO_CLOSE
            sides >= 2 && (left || right) -> Advice.PAGE_TOO_CLOSE.takeIf { wholePage } ?: if (left) Advice.CUT_LEFT else Advice.CUT_RIGHT
            left -> Advice.CUT_LEFT
            right -> Advice.CUT_RIGHT
            boxes.size <= 2 && top -> Advice.CUT_TOP
            boxes.size <= 2 && bottom -> Advice.CUT_BOTTOM
            else -> Advice.NONE
        }
    }
}
