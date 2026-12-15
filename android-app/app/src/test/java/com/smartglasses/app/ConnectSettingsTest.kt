package com.smartglasses.app

import android.content.SharedPreferences
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.settings.AppSettings
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** What the app saves and sends again on every connection (flashing the merged .bin resets the board). */
class ConnectSettingsTest {
    /** SharedPreferences over a map: enough for AppSettings. */
    private fun prefs(store: MutableMap<String, Any?>): SharedPreferences {
        lateinit var editor: SharedPreferences.Editor
        editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, m, args ->
            when {
                m.name.startsWith("put") -> { store[args[0] as String] = args[1]; editor }
                m.name == "apply" -> null
                else -> error(m.name)
            }
        } as SharedPreferences.Editor
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, args ->
            when {
                m.name == "edit" -> editor
                m.name.startsWith("get") -> store[args[0] as String] ?: args[1]
                else -> error(m.name)
            }
        } as SharedPreferences
    }

    /** A board fresh from the merged .bin: ceiling 50 %, volume 100 %. */
    private val factory = Frames.Caps(
        protocol = 2, firmware = "0.7.2", features = 0x3FF, audioRate = 16000, samplesPerFrame = 400, codec = 1, tofType = 1,
        resetReason = 1, volume = 100, ceiling = 50, holdMs = 500, ringFrames = 80, prebufferFrames = 16, tofSamples = 5,
    )

    private fun List<ByteArray>.assertSends(cmd: ByteArray) =
        assertEquals("sent once: ${cmd.toList()}", 1, count { it.contentEquals(cmd) })

    @Test
    fun defaultsAreUnchangedAndStillSent() {
        val s = AppSettings(prefs(mutableMapOf()))
        assertEquals(50, s.glassesCeiling.value)
        assertEquals(10, s.micGainX10.value)
        // Even when the glasses already report 50 %: never skipped.
        val sent = s.connectCommands(factory)
        sent.assertSends(Frames.cmdSetParam(Frames.PARAM_CEILING, 50))
        sent.assertSends(Frames.cmdSetParam(Frames.PARAM_MIC_GAIN_X10, 10))
    }

    @Test
    fun savedCeilingAndMicGainAreSentAgainAfterAnAppRestart() {
        val store = mutableMapOf<String, Any?>()
        AppSettings(prefs(store)).apply { glassesCeiling.set(65); micGainX10.set(25) }
        val sent = AppSettings(prefs(store)).connectCommands(factory)
        sent.assertSends(Frames.cmdSetParam(Frames.PARAM_CEILING, 65))
        sent.assertSends(Frames.cmdSetParam(Frames.PARAM_MIC_GAIN_X10, 25))
        sent.assertSends(Frames.cmdU8(Frames.CMD_SET_VOLUME, 100))
    }

    @Test
    fun aCeilingAboveTheSafeMaximumIsLowered() {
        val store = mutableMapOf<String, Any?>("glasses_ceiling" to 100)  // 0.7.1 offered it
        val s = AppSettings(prefs(store))
        assertEquals(AppSettings.MAX_CEILING, s.glassesCeiling.value)
        assertEquals(AppSettings.MAX_CEILING, store["glasses_ceiling"])
        s.connectCommands(factory).assertSends(Frames.cmdSetParam(Frames.PARAM_CEILING, AppSettings.MAX_CEILING))
    }

    @Test
    fun ceilingIsSetBeforeTheVolumeAndOldFirmwareGetsNoProximityCommands() {
        val old = AppSettings(prefs(mutableMapOf())).connectCommands(factory.copy(features = 0x0F))
        assertArrayEquals(Frames.cmdSetParam(Frames.PARAM_CEILING, 50), old[0])
        assertArrayEquals(Frames.cmdU8(Frames.CMD_SET_VOLUME, 100), old[1])
        assertTrue(old.none { it.contentEquals(Frames.cmdProximityQuery()) })
    }
}
