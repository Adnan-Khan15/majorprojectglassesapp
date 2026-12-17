package com.smartglasses.app.assistant

import com.smartglasses.app.lang.Lang
import com.smartglasses.app.lang.Phrases
import com.smartglasses.app.lang.Utterance

/** The glasses' battery as last reported. [percent] / [millivolts] null = unknown. [atMs]: phone clock (elapsedRealtime). */
data class BatteryStatus(val percent: Int?, val millivolts: Int?, val low: Boolean, val atMs: Long)

/**
 * Decides what the wearer hears about the glasses' battery. Pure, so the rules are unit-tested:
 *  - On connecting: one sentence, "Glasses connected. Battery 76 percent." (with Settings → Announce status).
 *    A low battery is always said, also with Announce status off.
 *  - Later: "Battery low…" once when it drops below 10 %. The glasses keep it low until 13 %, so it
 *    can't repeat at the boundary; it is said again only after it has recovered and dropped again.
 *  - The routine reports every 5 minutes only update the app: nothing is spoken.
 */
class BatteryTracker {
    var status: BatteryStatus? = null
        private set
    private var connectDone = false
    private var wasLow = false

    /** The glasses disconnected: the next connection starts afresh. */
    fun reset() {
        status = null
        connectDone = false
        wasLow = false
    }

    /** A report from the glasses. True if the low-battery warning must be spoken now. */
    fun onReading(b: BatteryStatus): Boolean {
        status = b
        if (!connectDone) return false  // the connect announcement speaks for this one
        val warn = b.low && b.percent != null && !wasLow
        wasLow = b.low
        return warn
    }

    /**
     * The connect announcement, built from the reading at hand ([status], null if none came in time),
     * which from now on counts as already said.
     */
    fun connectAnnouncement(announceStates: Boolean, lang: Lang): Utterance {
        val b = status
        connectDone = true
        wasLow = b?.low == true && b.percent != null
        var u = if (announceStates) Utterance(Phrases.CONNECTED(lang), lang) else Utterance.EMPTY
        val pct = b?.percent ?: return u
        if (b.low) u += Utterance(Phrases.BATTERY_LOW(lang, pct), lang)
        else if (announceStates) u += Utterance(Phrases.BATTERY(lang, pct), lang)
        return u
    }

    companion object {
        fun lowWarning(percent: Int, lang: Lang) = Utterance(Phrases.BATTERY_LOW(lang, percent), lang)
    }
}
