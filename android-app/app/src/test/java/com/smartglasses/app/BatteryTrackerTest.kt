package com.smartglasses.app

import com.smartglasses.app.assistant.BatteryStatus
import com.smartglasses.app.assistant.BatteryTracker
import com.smartglasses.app.lang.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryTrackerTest {
    private fun b(pct: Int?, low: Boolean = false) = BatteryStatus(pct, pct?.let { 3300 + it * 9 }, low, 0)

    @Test
    fun connectSaysConnectedAndPercentInOneSentence() {
        val t = BatteryTracker()
        assertFalse(t.onReading(b(76)))
        assertEquals("Glasses connected. Battery 76 percent.", t.connectAnnouncement(true, Lang.EN).text)
    }

    @Test
    fun connectWithoutAReadingSaysOnlyConnected() {
        val t = BatteryTracker()  // 0.8.x firmware, or no reading within 3 s
        assertEquals("Glasses connected.", t.connectAnnouncement(true, Lang.EN).text)
        val quiet = BatteryTracker()
        quiet.onReading(b(null))  // divider not connected: no number is ever said
        assertEquals("Glasses connected.", quiet.connectAnnouncement(true, Lang.EN).text)
    }

    @Test
    fun lowAtConnectIsSaidOnceEvenWithAnnouncementsOff() {
        val t = BatteryTracker()
        t.onReading(b(8, low = true))
        assertEquals("Battery low, 8 percent. Please charge the glasses.", t.connectAnnouncement(false, Lang.EN).text)
        assertFalse(t.onReading(b(7, low = true)))  // already said
        val normal = BatteryTracker()
        normal.onReading(b(50))
        assertTrue(normal.connectAnnouncement(false, Lang.EN).parts.isEmpty())
    }

    @Test
    fun routineReportsAreSilentAndLowIsSaidOncePerDrop() {
        val t = BatteryTracker()
        t.onReading(b(40))
        t.connectAnnouncement(true, Lang.EN)
        assertFalse(t.onReading(b(30)))
        assertFalse(t.onReading(b(11)))
        assertTrue(t.onReading(b(9, low = true)))
        assertFalse(t.onReading(b(9, low = true)))
        assertFalse(t.onReading(b(null)))             // one bad reading in between doesn't repeat the warning
        assertFalse(t.onReading(b(9, low = true)))
        assertFalse(t.onReading(b(11, low = true)))  // the glasses keep it low up to 13 %
        assertFalse(t.onReading(b(14)))               // charged a little
        assertTrue(t.onReading(b(9, low = true)))     // dropped again: said again
        assertEquals(9, t.status?.percent)
    }

    @Test
    fun onAChargerItSaysChargingAndNeverALevelOrLow() {
        val charging = BatteryStatus(null, 4005, low = false, atMs = 0, charging = true)
        val t = BatteryTracker()
        t.onReading(charging)
        assertEquals("Glasses connected. Battery charging.", t.connectAnnouncement(true, Lang.EN).text)
        val quiet = BatteryTracker()
        quiet.onReading(charging)
        assertTrue(quiet.connectAnnouncement(false, Lang.EN).parts.isEmpty())  // nothing to warn about
        assertTrue(BatteryTracker().apply { onReading(charging) }.connectAnnouncement(true, Lang.MR).text.contains("बॅटरी चार्ज होत आहे"))
    }

    @Test
    fun chargerInAndOutIsSilentUnlessStillLow() {
        val t = BatteryTracker()
        t.onReading(b(31))
        t.connectAnnouncement(true, Lang.EN)
        assertFalse(t.onReading(BatteryStatus(null, 4005, low = false, atMs = 0, charging = true)))  // the 31 -> 78 % case
        assertEquals(true, t.status?.charging)
        assertFalse(t.onReading(b(38)))                     // unplugged: a level again, nothing spoken
        assertFalse(t.onReading(BatteryStatus(null, 3700, low = true, atMs = 0, charging = true)))  // a stale low flag on a charger
        assertTrue(t.onReading(b(8, low = true)))           // unplugged too early: still low, said once
    }

    @Test
    fun disconnectStartsAfresh() {
        val t = BatteryTracker()
        t.onReading(b(9, low = true))
        t.connectAnnouncement(true, Lang.EN)
        t.reset()
        assertEquals(null, t.status)
        assertFalse(t.onReading(b(9, low = true)))  // held for the next connect announcement
        assertEquals("Glasses connected. Battery low, 9 percent. Please charge the glasses.", t.connectAnnouncement(true, Lang.EN).text)
    }

    @Test
    fun hindiAndMarathi() {
        val t = BatteryTracker()
        t.onReading(b(76))
        assertTrue(t.connectAnnouncement(true, Lang.HI).text.contains("बैटरी 76 प्रतिशत"))
        assertTrue(BatteryTracker.lowWarning(8, Lang.MR).text.startsWith("बॅटरी कमी आहे, 8 टक्के"))
    }
}
