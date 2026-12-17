package com.smartglasses.app.lang

/** One fixed phrase in all three languages. {0}, {1}... are filled in by [invoke]. */
class Phrase(val key: String, val en: String, val hi: String, val mr: String) {
    fun raw(l: Lang) = when (l) { Lang.EN -> en; Lang.HI -> hi; Lang.MR -> mr }
    operator fun invoke(l: Lang, vararg args: Any): String {
        var s = raw(l)
        args.forEachIndexed { i, a -> s = s.replace("{$i}", a.toString()) }
        return s
    }
}

/**
 * EVERY fixed phrase the glasses speak, side by side. Nothing is spoken from a string anywhere
 * else in the app. PhrasesTest checks that each one exists in all three languages with the same
 * placeholders and that docs/PHRASES_REVIEW.md (the list for checking the wording) is up to date.
 *
 * The Hindi and Marathi wording is a first version: awaiting review by a native speaker.
 */
object Phrases {
    private val table = LinkedHashMap<String, Phrase>()
    val ALL: Collection<Phrase> get() = table.values

    private fun p(key: String, en: String, hi: String, mr: String) =
        Phrase(key, en, hi, mr).also { check(table.put(key, it) == null) { "duplicate phrase $key" } }

    // ---- status ----
    val CONNECTED = p("connected", "Glasses connected.", "चश्मा जुड़ गया।", "चष्मा जोडला गेला.")
    val DISCONNECTED = p("disconnected", "Glasses disconnected.", "चश्मे का कनेक्शन टूट गया।", "चष्म्याचं कनेक्शन तुटलं.")
    val AI_READY = p("ai_ready", "AI ready.", "एआई तैयार है।", "एआय तयार आहे.")

    // ---- battery (glasses) ----
    val BATTERY = p("battery", "Battery {0} percent.", "बैटरी {0} प्रतिशत।", "बॅटरी {0} टक्के.")
    val BATTERY_CHARGING = p("battery_charging", "Battery charging.", "बैटरी चार्ज हो रही है।", "बॅटरी चार्ज होत आहे.")
    val BATTERY_LOW = p("battery_low", "Battery low, {0} percent. Please charge the glasses.",
        "बैटरी कम है, {0} प्रतिशत। चश्मा चार्ज कीजिए।", "बॅटरी कमी आहे, {0} टक्के. चष्मा चार्ज करा.")

    // ---- proximity ----
    val PROX_ON = p("prox_on", "Proximity on.", "नज़दीकी चेतावनी चालू।", "जवळच्या वस्तूंची सूचना चालू.")
    val PROX_OFF = p("prox_off", "Proximity off.", "नज़दीकी चेतावनी बंद।", "जवळच्या वस्तूंची सूचना बंद.")
    val CRITICAL_PROMPT = p("critical_prompt", "Something very close. Want to know what it is?",
        "कुछ बहुत पास है। जानना है कि वह क्या है?", "काहीतरी खूप जवळ आहे. ते काय आहे हे जाणून घ्यायचं आहे का?")
    val OBJECT_CLOSE = p("object_close", "Object very close.", "कोई चीज़ बहुत पास है।", "एखादी वस्तू खूप जवळ आहे.")
    val OBJECT_CLOSE_AT = p("object_close_at", "Object very close, {0}.", "कोई चीज़ बहुत पास है, {0}।", "एखादी वस्तू खूप जवळ आहे, {0}.")

    // ---- errors ----
    val NO_PHOTO = p("no_photo", "I couldn't get a photo. Please try again.", "फ़ोटो नहीं मिली। फिर से कोशिश कीजिए।", "फोटो मिळाला नाही. पुन्हा प्रयत्न करा.")
    val NO_PHOTO_AT_ALL = p("no_photo_at_all", "I couldn't get a photo. Connect the glasses, or pick a photo first.",
        "फ़ोटो नहीं मिली। चश्मा जोड़िए, या पहले कोई फ़ोटो चुनिए।", "फोटो मिळाला नाही. चष्मा जोडा, किंवा आधी एखादा फोटो निवडा.")
    val NOT_CONNECTED = p("not_connected", "The glasses aren't connected.", "चश्मा जुड़ा हुआ नहीं है।", "चष्मा जोडलेला नाही.")
    val LANGUAGE_IN_APP = p("language_in_app", "Please change the language in the app's settings.", "भाषा ऐप की सेटिंग्स में बदलिए।", "भाषा ॲपच्या सेटिंग्जमध्ये बदला.")
    val DIDNT_CATCH = p("didnt_catch", "I didn't catch that, please try again.", "बात समझ नहीं आई, फिर से बोलिए।", "मला समजलं नाही, पुन्हा बोला.")
    val STARTING_UP = p("starting_up", "I'm still starting up, about {0} seconds.", "अभी शुरू हो रहा है, लगभग {0} सेकंड।", "अजून सुरू होत आहे, सुमारे {0} सेकंद.")
    val NO_MODEL = p("no_model", "I can't answer questions until the AI model is set up.",
        "एआई मॉडल लगाने के बाद ही सवालों के जवाब मिलेंगे।", "एआय मॉडेल बसवल्यानंतरच प्रश्नांची उत्तरं मिळतील.")
    val COULDNT_WORK_OUT = p("couldnt_work_out", "Sorry, I couldn't work that out. Please try again.",
        "माफ़ कीजिए, जवाब नहीं मिल पाया। फिर से कोशिश कीजिए।", "माफ करा, उत्तर मिळालं नाही. पुन्हा प्रयत्न करा.")
    val TOOK_TOO_LONG = p("took_too_long", "Sorry, that took too long. Please try again.",
        "माफ़ कीजिए, बहुत देर लग गई। फिर से कोशिश कीजिए।", "माफ करा, खूप वेळ लागला. पुन्हा प्रयत्न करा.")
    val WENT_WRONG = p("went_wrong", "Sorry, something went wrong. Please try again.",
        "माफ़ कीजिए, कुछ गड़बड़ हो गई। फिर से कोशिश कीजिए।", "माफ करा, काहीतरी चुकलं. पुन्हा प्रयत्न करा.")

    // ---- distance ----
    val NO_DISTANCE = p("no_distance", "I couldn't get a reliable distance.", "दूरी ठीक से नहीं मिली।", "अंतर नीट मिळालं नाही.")
    val ABOUT_CM = p("about_cm", "about {0} centimetres", "लगभग {0} सेंटीमीटर", "सुमारे {0} सेंटीमीटर")
    val ABOUT_1_M = p("about_1_m", "about 1 metre", "लगभग 1 मीटर", "सुमारे 1 मीटर")
    val ABOUT_M = p("about_m", "about {0} metres", "लगभग {0} मीटर", "सुमारे {0} मीटर")
    val ABOUT_1_INCH = p("about_1_inch", "about 1 inch", "लगभग 1 इंच", "सुमारे 1 इंच")
    val ABOUT_INCHES = p("about_inches", "about {0} inches", "लगभग {0} इंच", "सुमारे {0} इंच")
    val ABOUT_FEET = p("about_feet", "about {0} feet", "लगभग {0} फ़ुट", "सुमारे {0} फूट")
    val ABOUT_HALF_FEET = p("about_half_feet", "about {0} and a half feet", "लगभग साढ़े {0} फ़ुट", "सुमारे साडे {0} फूट")
    val ITS_AWAY = p("its_away", "It's {0} away.", "यह {0} दूर है।", "ते {0} अंतरावर आहे.")
    val ON_LEFT = p("on_left", "It's on your left. Turn left and ask again for the distance.",
        "यह आपके बाईं ओर है। दूरी के लिए बाईं ओर मुड़कर फिर पूछिए।", "ते तुमच्या डावीकडे आहे. अंतरासाठी डावीकडे वळून पुन्हा विचारा.")
    val ON_RIGHT = p("on_right", "It's on your right. Turn right and ask again for the distance.",
        "यह आपके दाईं ओर है। दूरी के लिए दाईं ओर मुड़कर फिर पूछिए।", "ते तुमच्या उजवीकडे आहे. अंतरासाठी उजवीकडे वळून पुन्हा विचारा.")
    val ABOVE = p("above", "It's above the middle of your view. Tilt your head up and ask again for the distance.",
        "यह थोड़ा ऊपर है। दूरी के लिए सिर ऊपर करके फिर पूछिए।", "ते थोडं वर आहे. अंतरासाठी डोकं वर करून पुन्हा विचारा.")
    val BELOW = p("below", "It's below the middle of your view. Tilt your head down and ask again for the distance.",
        "यह थोड़ा नीचे है। दूरी के लिए सिर नीचे करके फिर पूछिए।", "ते थोडं खाली आहे. अंतरासाठी डोकं खाली करून पुन्हा विचारा.")

    // ---- answers ----
    val CANT_SEE = p("cant_see", "I can't see {0}.", "{0}: यह दिखाई नहीं दे रहा।", "{0}: हे दिसत नाही.")
    val CAN_SEE = p("can_see", "I can see {0}.", "यह दिख रहा है: {0}।", "हे दिसत आहे: {0}.")
    val SOMETHING = p("something", "something I can't make out", "कोई चीज़ जो साफ़ नहीं दिख रही", "नीट न दिसणारी एखादी वस्तू")
    val NOT_SURE = p("not_sure", "I'm not sure.", "पक्का पता नहीं।", "खात्री नाही.")
    val I_THINK = p("i_think", "I think {0}", "शायद: {0}", "कदाचित: {0}")
    val CANT_TELL_SAFE = p("cant_tell_safe", "I can't tell if it's safe.", "यह बताना मुमकिन नहीं कि यह सुरक्षित है या नहीं।",
        "हे सुरक्षित आहे की नाही हे सांगता येत नाही.")

    // ---- reading ----
    val READING = p("reading", "Reading…", "पढ़ा जा रहा है…", "वाचन सुरू आहे…")
    val NO_TEXT = p("no_text", "No text found. Hold it about a hand's length in front of your face.",
        "कोई लिखावट नहीं मिली। इसे चेहरे के सामने लगभग एक हाथ की लंबाई पर पकड़िए।", "मजकूर दिसला नाही. ते चेहऱ्यासमोर साधारण एका हाताच्या लांबीवर धरा.")
    val CUT_LEFT = p("cut_left", "Text is cut off on the left, move it slightly right.",
        "लिखावट बाईं ओर कट रही है, इसे थोड़ा दाईं ओर कीजिए।", "मजकूर डावीकडे कापला जात आहे, ते थोडं उजवीकडे घ्या.")
    val CUT_RIGHT = p("cut_right", "Text is cut off on the right, move it slightly left.",
        "लिखावट दाईं ओर कट रही है, इसे थोड़ा बाईं ओर कीजिए।", "मजकूर उजवीकडे कापला जात आहे, ते थोडं डावीकडे घ्या.")
    val CUT_TOP = p("cut_top", "Text is cut off at the top, move it slightly down.",
        "लिखावट ऊपर से कट रही है, इसे थोड़ा नीचे कीजिए।", "मजकूर वरून कापला जात आहे, ते थोडं खाली घ्या.")
    val CUT_BOTTOM = p("cut_bottom", "Text is cut off at the bottom, move it slightly up.",
        "लिखावट नीचे से कट रही है, इसे थोड़ा ऊपर कीजिए।", "मजकूर खालून कापला जात आहे, ते थोडं वर घ्या.")
    val PAGE_TOO_CLOSE = p("page_too_close", "Hold the paper further away, about an arm's half length.",
        "काग़ज़ को थोड़ा दूर पकड़िए, लगभग आधे हाथ की दूरी पर।", "कागद थोडा लांब धरा, साधारण अर्ध्या हाताच्या अंतरावर.")
    val TOO_BLURRY = p("too_blurry", "Too blurry. Hold it still.", "साफ़ नहीं दिख रहा। इसे स्थिर पकड़िए।", "अस्पष्ट दिसत आहे. ते स्थिर धरा.")
    val TURN_BOTTLE = p("turn_bottle", "Turn the bottle to read the other side.", "दूसरी तरफ़ पढ़ने के लिए बोतल घुमाइए।", "दुसरी बाजू वाचण्यासाठी बाटली फिरवा.")
    val HANDWRITTEN = p("handwritten", "This looks handwritten. I can't read handwriting reliably.",
        "यह हाथ से लिखा हुआ लगता है। हाथ की लिखावट भरोसे से नहीं पढ़ी जा सकती।", "हे हाताने लिहिलेलं वाटतं. हस्ताक्षर खात्रीने वाचता येत नाही.")
    val CANT_READ_CLEARLY = p("cant_read_clearly", "I can't read this clearly.", "यह साफ़ नहीं पढ़ा जा रहा।", "हे नीट वाचता येत नाही.")
    val READ_ALL_HINT = p("read_all_hint", "Hold and say 'read all' for the rest.", "बाकी सुनने के लिए बटन दबाकर बोलिए: सब पढ़ो।", "उरलेलं ऐकण्यासाठी बटण दाबून म्हणा: सगळं वाचा.")
    val PRINTED_TEXT = p("printed_text", "Printed text.", "छपी हुई लिखावट।", "छापील मजकूर.")
    val PRINTED_LETTER = p("printed_letter", "A printed letter.", "एक छपी हुई चिट्ठी।", "एक छापील पत्र.")
    val PRINTED_BILL = p("printed_bill", "A printed bill.", "एक छपा हुआ बिल।", "एक छापील बिल.")
    val NO_DEVANAGARI_VOICE = p("no_devanagari_voice", "There is Hindi or Marathi text, but this phone has no voice to read it.",
        "यहाँ हिंदी या मराठी लिखावट है, पर इस फ़ोन में उसे पढ़ने की आवाज़ नहीं है।", "इथे हिंदी किंवा मराठी मजकूर आहे, पण या फोनमध्ये तो वाचण्यासाठी आवाज नाही.")

    // ---- medicine ----
    val MEDICINE_LABEL = p("medicine_label", "A medicine label.", "दवा का लेबल।", "औषधाचं लेबल.")
    val NO_MEDICINE = p("no_medicine", "I can't see a medicine label.", "दवा का लेबल नहीं दिख रहा।", "औषधाचं लेबल दिसत नाही.")
    val EXPIRES = p("expires", "Expires {0}.", "एक्सपायरी {0}।", "एक्सपायरी {0}.")
    val EXPIRED = p("expired", "This expired in {0}.", "इसकी एक्सपायरी {0} में निकल चुकी है।", "याची एक्सपायरी {0} मध्ये संपली आहे.")
    val UNCLEAR_NAME = p("unclear_name", "I couldn't read the name clearly. Please ask someone to check.",
        "नाम साफ़ नहीं पढ़ा गया। किसी से जाँच करवा लीजिए।", "नाव नीट वाचता आलं नाही. कृपया कोणाकडून तरी तपासून घ्या.")
    val UNCLEAR_DOSE = p("unclear_dose", "I couldn't read the dose clearly. Please ask someone to check.",
        "दवा की मात्रा साफ़ नहीं पढ़ी गई। किसी से जाँच करवा लीजिए।", "औषधाची मात्रा नीट वाचता आली नाही. कृपया कोणाकडून तरी तपासून घ्या.")
    val UNCLEAR_EXPIRY = p("unclear_expiry", "I couldn't read the expiry clearly. Please ask someone to check.",
        "एक्सपायरी साफ़ नहीं पढ़ी गई। किसी से जाँच करवा लीजिए।", "एक्सपायरी नीट वाचता आली नाही. कृपया कोणाकडून तरी तपासून घ्या.")
    val UNCLEAR_DIRECTIONS = p("unclear_directions", "I couldn't read the directions clearly. Please ask someone to check.",
        "लेने का तरीका साफ़ नहीं पढ़ा गया। किसी से जाँच करवा लीजिए।", "घेण्याची पद्धत नीट वाचता आली नाही. कृपया कोणाकडून तरी तपासून घ्या.")
    val DIRECTIONS_SAY = p("directions_say", "The printed directions say:", "छपे हुए निर्देश:", "छापील सूचना:")
    val NO_DOSE_ADVICE = p("no_dose_advice", "I can't give dosing advice. Please ask a doctor or pharmacist.",
        "दवा की मात्रा की सलाह नहीं दी जा सकती। डॉक्टर या दवा वाले से पूछिए।", "औषधाच्या मात्रेचा सल्ला देता येत नाही. डॉक्टर किंवा औषध विक्रेत्याला विचारा.")
    /** Spoken instead of an answer from the model that contains dosing content. */
    val NO_DOSING_FROM_MODEL = p("no_dosing_from_model", "I can't give dosing advice. Hold and say \"read this\" to hear what's printed on the label.",
        "दवा की मात्रा की सलाह नहीं दी जा सकती। लेबल पर क्या छपा है, यह सुनने के लिए बटन दबाए रखिए और बोलिए \"यह पढ़ो\"।",
        "औषधाच्या मात्रेचा सल्ला देता येत नाही. लेबलवर काय छापलं आहे ते ऐकण्यासाठी बटण दाबून ठेवा आणि म्हणा \"हे वाचा\".")
    val NO_DIRECTIONS = p("no_directions", "I can't see printed directions on it.", "इस पर लेने का तरीका छपा हुआ नहीं दिख रहा।", "त्यावर घेण्याची छापील पद्धत दिसत नाही.")

    // Short description of the package: built from this table only, never from the model's own words.
    val BOX = p("pack_box", "A {0}medicine box.", "{0}दवा का डिब्बा।", "{0}औषधाचा बॉक्स.")
    val STRIP = p("pack_strip", "A {0}medicine strip.", "{0}दवा का पत्ता।", "{0}औषधाची पट्टी.")
    val BOTTLE = p("pack_bottle", "A {0}medicine bottle.", "{0}दवा की बोतल।", "{0}औषधाची बाटली.")
    val TUBE = p("pack_tube", "A {0}medicine tube.", "{0}दवा की ट्यूब।", "{0}औषधाची ट्यूब.")
    val PACKET = p("pack_packet", "A {0}medicine packet.", "{0}दवा का पैकेट।", "{0}औषधाचं पाकीट.")
    val WHITE = p("colour_white", "white ", "सफ़ेद रंग, ", "पांढरा रंग, ")
    val BLUE = p("colour_blue", "blue ", "नीला रंग, ", "निळा रंग, ")
    val RED = p("colour_red", "red ", "लाल रंग, ", "लाल रंग, ")
    val GREEN = p("colour_green", "green ", "हरा रंग, ", "हिरवा रंग, ")
    val YELLOW = p("colour_yellow", "yellow ", "पीला रंग, ", "पिवळा रंग, ")
    val ORANGE = p("colour_orange", "orange ", "नारंगी रंग, ", "नारिंगी रंग, ")
    val PINK = p("colour_pink", "pink ", "गुलाबी रंग, ", "गुलाबी रंग, ")
    val PURPLE = p("colour_purple", "purple ", "बैंगनी रंग, ", "जांभळा रंग, ")
    val BROWN = p("colour_brown", "brown ", "भूरा रंग, ", "तपकिरी रंग, ")
    val BLACK = p("colour_black", "black ", "काला रंग, ", "काळा रंग, ")
    val SILVER = p("colour_silver", "silver ", "चाँदी जैसा रंग, ", "चंदेरी रंग, ")

    // ---- prescriptions ----
    val PRESCRIPTION = p("prescription", "A printed prescription.", "डॉक्टर की छपी हुई पर्ची।", "डॉक्टरांची छापील चिठ्ठी.")
    val MEDICINES_HANDWRITTEN = p("medicines_handwritten",
        "The medicines on this prescription look handwritten. I can't read handwriting reliably. Please ask someone to check.",
        "इस पर्ची पर दवाइयाँ हाथ से लिखी लगती हैं। हाथ की लिखावट भरोसे से नहीं पढ़ी जा सकती। किसी से जाँच करवा लीजिए।",
        "या चिठ्ठीवरची औषधं हाताने लिहिलेली वाटतात. हस्ताक्षर खात्रीने वाचता येत नाही. कृपया कोणाकडून तरी तपासून घ्या.")
    val SOME_MEDICINES_UNCLEAR = p("some_medicines_unclear", "Some medicine lines aren't clear. Please ask someone to check.",
        "दवाइयों की कुछ लाइनें साफ़ नहीं हैं। किसी से जाँच करवा लीजिए।", "औषधांच्या काही ओळी स्पष्ट नाहीत. कृपया कोणाकडून तरी तपासून घ्या.")

    // ---- dosage shorthand (the fixed table; see reading/DosageCodes.kt) ----
    val MORNING_N = p("dose_morning", "morning {0}", "सुबह {0}", "सकाळी {0}")
    val AFTERNOON_N = p("dose_afternoon", "afternoon {0}", "दोपहर {0}", "दुपारी {0}")
    val NIGHT_N = p("dose_night", "night {0}", "रात {0}", "रात्री {0}")
    val DOSE_NONE = p("dose_none", "none", "कुछ नहीं", "काही नाही")
    val DOSE_HALF = p("dose_half", "half", "आधी", "अर्धी")
    val ONCE_A_DAY = p("dose_od", "once a day", "दिन में एक बार", "दिवसातून एकदा")
    val TWICE_A_DAY = p("dose_bd", "twice a day", "दिन में दो बार", "दिवसातून दोनदा")
    val THREE_A_DAY = p("dose_tds", "three times a day", "दिन में तीन बार", "दिवसातून तीन वेळा")
    val FOUR_A_DAY = p("dose_qid", "four times a day", "दिन में चार बार", "दिवसातून चार वेळा")
    val AT_BEDTIME = p("dose_hs", "at bedtime", "सोते समय", "झोपताना")
    val WHEN_NEEDED = p("dose_sos", "only when needed", "सिर्फ़ ज़रूरत पड़ने पर", "फक्त गरज असेल तेव्हा")
    val BEFORE_FOOD = p("dose_ac", "before food", "खाने से पहले", "जेवणाआधी")
    val AFTER_FOOD = p("dose_pc", "after food", "खाने के बाद", "जेवणानंतर")
    val FOR_DAYS = p("dose_days", "for {0} days", "{0} दिन तक", "{0} दिवस")

    // ---- language choice ----
    val ASK_ENGLISH = p("ask_english", "For English, say English.", "English के लिए 'English' बोलिए।", "English साठी 'English' म्हणा.")
    val ASK_HINDI = p("ask_hindi", "For Hindi, say Hindi.", "हिंदी के लिए 'हिंदी' बोलिए।", "हिंदीसाठी 'हिंदी' म्हणा.")
    val ASK_MARATHI = p("ask_marathi", "For Marathi, say Marathi.", "मराठी के लिए 'मराठी' बोलिए।", "मराठीसाठी 'मराठी' म्हणा.")
    val ASK_TAPS = p("ask_taps", "Or tap once for English, twice for Hindi, three times for Marathi.",
        "या बटन दबाइए: English के लिए एक बार, हिंदी के लिए दो बार, मराठी के लिए तीन बार।",
        "किंवा बटण दाबा: English साठी एकदा, हिंदीसाठी दोनदा, मराठीसाठी तीनदा.")
    val LANGUAGE_SET = p("language_set", "{0} selected.", "{0} चुनी गई।", "{0} निवडली.")
    val VOICE_MISSING = p("voice_missing", "This phone has no offline {0} voice yet, so I will speak English. The app shows how to add it.",
        "इस फ़ोन में अभी {0} की ऑफ़लाइन आवाज़ नहीं है, इसलिए English में सुनाया जाएगा। आवाज़ जोड़ने का तरीका ऐप में है।",
        "या फोनमध्ये अजून {0} ऑफलाइन आवाज नाही, म्हणून English मध्ये ऐकवलं जाईल. आवाज कसा जोडायचा ते ॲपमध्ये आहे.")
    val RECOGNITION_MISSING = p("recognition_missing", "This phone can't recognise spoken {0} offline yet, so please use English commands. The app shows how to add it.",
        "यह फ़ोन अभी {0} में बोली बात ऑफ़लाइन नहीं समझ सकता, इसलिए English में बोलिए। इसे जोड़ने का तरीका ऐप में है।",
        "हा फोन अजून {0} मध्ये बोललेलं ऑफलाइन समजू शकत नाही, म्हणून English मध्ये बोला. ते कसं जोडायचं ते ॲपमध्ये आहे.")

    // ---- months (expiry dates) ----
    val MONTHS = listOf(
        p("month_1", "January", "जनवरी", "जानेवारी"), p("month_2", "February", "फ़रवरी", "फेब्रुवारी"),
        p("month_3", "March", "मार्च", "मार्च"), p("month_4", "April", "अप्रैल", "एप्रिल"),
        p("month_5", "May", "मई", "मे"), p("month_6", "June", "जून", "जून"),
        p("month_7", "July", "जुलाई", "जुलै"), p("month_8", "August", "अगस्त", "ऑगस्ट"),
        p("month_9", "September", "सितंबर", "सप्टेंबर"), p("month_10", "October", "अक्टूबर", "ऑक्टोबर"),
        p("month_11", "November", "नवंबर", "नोव्हेंबर"), p("month_12", "December", "दिसंबर", "डिसेंबर"),
    )
}
