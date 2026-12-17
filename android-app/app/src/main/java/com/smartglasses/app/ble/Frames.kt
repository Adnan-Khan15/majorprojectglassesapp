package com.smartglasses.app.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Protocol v2 frame layouts, byte-for-byte the same as
 * esp32-firmware/lib/glasses_core/src/glasses_frames.h. All fields little-endian.
 * FramesTest.kt asserts the same byte strings as the firmware's native tests.
 */
object Frames {
    const val IMG_HDR_V1_LEN = 6
    const val IMG_HDR_V2_LEN = 16
    const val IMG_FLAG_QUESTION = 0x01
    const val IMG_FLAG_RETRIED = 0x02
    const val IMG_FLAG_RESEND = 0x04
    /** Chunks follow as AUDIO_UP notifications on [STREAM_IMAGE] (fast mode). */
    const val IMG_FLAG_NOTIFY = 0x08
    /** SHOW photo answering a critical proximity prompt (described like a tap). */
    const val IMG_FLAG_PROXIMITY = 0x10

    const val AUDIO_HDR_LEN = 8
    const val AUDIO_FLAG_START = 0x01
    const val AUDIO_FLAG_END = 0x02
    const val CODEC_RAW = 0
    const val CODEC_ADPCM = 1
    const val STREAM_QUESTION = 1
    const val STREAM_SPEECH = 2
    const val STREAM_THROUGHPUT = 3
    const val STREAM_MIC_TEST = 4
    const val STREAM_IMAGE = 5
    /** Mic audio of a critical prompt's listen window ("yes" / "no"). */
    const val STREAM_PROX_ANSWER = 6

    const val TOF_LIVE_IMAGE_ID = 0xFFFF
    const val MODE_TAP = 0
    const val MODE_QUESTION = 1
    const val MODE_PHONE = 2
    const val MODE_PROXIMITY = 3
    /** EVT_PHOTO_CAPTURED only: the photo asked for with [CMD_CAPTURE_HIRES]. */
    const val MODE_HIRES = 4
    /** Language menu: the mic audio of its listen window. */
    const val STREAM_MENU = 7
    /** The high-res photo of [CMD_CAPTURE_HIRES]: continues the interaction of the photo before it. */
    const val IMG_FLAG_HIRES = 0x20

    // TOF flags (tof_filter.h)
    const val TOF_FLAG_VALID = 1
    const val TOF_FLAG_OUT_OF_RANGE = 2
    const val TOF_FLAG_TIMEOUT = 4
    const val TOF_FLAG_NO_SENSOR = 8

    // Commands
    const val CMD_CAPTURE = 0x01
    const val CMD_STOP_PLAYBACK = 0x02
    const val CMD_SET_VOLUME = 0x03
    const val CMD_PLAY_TONE = 0x04
    const val CMD_GET_CAPS = 0x05
    const val CMD_PING = 0x06
    const val CMD_RESEND_IMAGE = 0x07
    const val CMD_ABORT_IMAGE = 0x08
    const val CMD_THROUGHPUT_UP = 0x09
    const val CMD_THROUGHPUT_DOWN = 0x0A
    const val CMD_SET_PARAM = 0x0B
    const val CMD_MIC_MONITOR = 0x0C
    const val CMD_TOF_READ = 0x0D
    const val CMD_EARCON = 0x0E
    const val CMD_MIC_TEST = 0x0F
    /** u8: 0 off, 1 on, 2 query; answered with EVT_PROX_STATE. */
    const val CMD_PROXIMITY = 0x10
    /** [ProxConfig] (PROX_CONFIG_LEN bytes), applied all at once or rejected with ERR_BAD_VALUE. */
    const val CMD_PROX_CONFIG = 0x11
    /** The critical prompt's question has finished playing (glasses or phone): the glasses may open the mic. */
    const val CMD_PROX_ASKED = 0x12
    /** u8: 0 nothing recognised, 1 yes, 2 no. */
    const val CMD_PROX_ANSWER = 0x13
    /** One photo at the largest size that works, then back to VGA. ERR_BUSY / ERR_CAMERA if it can't be taken. */
    const val CMD_CAPTURE_HIRES = 0x14
    /** u8 on, u8 timeout_s (1-120): while on, taps only select. Answered with EVT_MENU. */
    const val CMD_MENU = 0x15
    /** u8 seconds (1-8): open the mic once the glasses' speaker is silent. */
    const val CMD_MENU_LISTEN = 0x16
    /** -: the glasses answer with EVT_BATTERY. Asked once per connection; after that they report by themselves. */
    const val CMD_BATTERY_READ = 0x17
    const val EVT_BATTERY = 0x17
    /** battery.h: below 10 %, with hysteresis (not low again until 13 %). */
    const val BAT_FLAG_LOW = 0x01
    /** No plausible voltage (no battery, divider not connected). */
    const val BAT_FLAG_UNKNOWN = 0x02
    /** On a charger (0.9.1+): the voltage says nothing about the level, so there is no percent. */
    const val BAT_FLAG_CHARGING = 0x04
    const val BAT_PCT_UNKNOWN = 0xFF
    const val MENU_PHASE_OPEN = 0
    const val MENU_PHASE_TAPS = 1
    const val MENU_PHASE_ENDED = 2
    const val MENU_END_PHONE = 1
    const val MENU_END_TIMEOUT = 2
    const val MENU_END_ALERT = 4
    const val PROX_QUERY = 2

    const val PROX_SRC_BOOT = 0
    const val PROX_SRC_TRIPLE_TAP = 1
    const val PROX_SRC_PHONE = 2
    const val PROX_SRC_CONSOLE = 3
    const val PROX_ALERT_PROMPT = 0
    const val PROX_ALERT_SHOW = 1
    /** 2 (double tap) and 3 (timeout): firmware 0.7.0 only. */
    const val PROX_ALERT_V070_IGNORED = 2
    const val PROX_ALERT_V070_TIMEOUT = 3
    const val PROX_ALERT_CANCELLED = 4
    const val PROX_ALERT_IGNORED_VOICE = 5
    const val PROX_ALERT_NO_ANSWER = 6
    const val PROX_FAR_MM = 8190
    const val ERR_CAMERA = 1
    const val ERR_BUSY = 3
    const val ERR_BAD_VALUE = 7

    const val PARAM_HOLD_MS = 1
    const val PARAM_TOF_SAMPLES = 2
    const val PARAM_MIC_GAIN_X10 = 3
    const val PARAM_CEILING = 4
    const val PARAM_DATA_LEN = 5
    const val PARAM_IMAGE_MODE = 6
    const val PARAM_TAP_GAP_MS = 7

    const val CAPS_LEN = 25
    const val PROX_CONFIG_LEN = 16
    const val FEAT_PROXIMITY = 0x100
    const val FEAT_PROX_VOICE = 0x200
    const val FEAT_HIRES = 0x400
    const val FEAT_MENU = 0x800
    const val FEAT_BATTERY = 0x1000

    private fun le(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    private fun le(b: ByteArray): ByteBuffer = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

    // ---------------- image header ----------------

    data class ImageHeader(
        val version: Int,
        val imageId: Int?,         // null for v1
        val size: Long,
        val crc32: Long?,          // null for v1
        val width: Int?, val height: Int?,
        val flags: Int,
        val v1DistanceMm: Int?,    // v1 only: distance was in the header (null = no reading)
    )

    /** Parses a v1 (6 B) or v2 (16 B) CONTROL header; null if the length is neither. */
    fun parseImageHeader(b: ByteArray): ImageHeader? = when (b.size) {
        IMG_HDR_V1_LEN -> le(b).let { bb ->
            val size = bb.int.toLong() and 0xFFFF_FFFFL
            val mm = bb.short.toInt() and 0xFFFF
            ImageHeader(1, null, size, null, null, null, 0, mm.takeIf { it > 0 })
        }
        IMG_HDR_V2_LEN -> le(b).let { bb ->
            val ver = bb.get().toInt() and 0xFF
            val flags = bb.get().toInt() and 0xFF
            val id = bb.short.toInt() and 0xFFFF
            val size = bb.int.toLong() and 0xFFFF_FFFFL
            val crc = bb.int.toLong() and 0xFFFF_FFFFL
            val w = bb.short.toInt() and 0xFFFF
            val h = bb.short.toInt() and 0xFFFF
            if (ver != 2) null else ImageHeader(2, id, size, crc, w, h, flags, null)
        }
        else -> null
    }

    fun packImageHeaderV2(h: ImageHeader): ByteArray = le(IMG_HDR_V2_LEN).apply {
        put(2); put(h.flags.toByte()); putShort(h.imageId!!.toShort()); putInt(h.size.toInt())
        putInt(h.crc32!!.toInt()); putShort(h.width!!.toShort()); putShort(h.height!!.toShort())
    }.array()

    // ---------------- audio frames ----------------

    data class AudioHeader(
        val stream: Int, val flags: Int, val seq: Int,
        val predictor: Int, val stepIndex: Int, val codec: Int,
    ) {
        val isStart get() = flags and AUDIO_FLAG_START != 0
        val isEnd get() = flags and AUDIO_FLAG_END != 0
    }

    fun packAudio(h: AudioHeader, data: ByteArray): ByteArray = le(AUDIO_HDR_LEN + data.size).apply {
        put(h.stream.toByte()); put(h.flags.toByte()); putShort(h.seq.toShort())
        putShort(h.predictor.toShort()); put(h.stepIndex.toByte()); put(h.codec.toByte()); put(data)
    }.array()

    fun parseAudio(b: ByteArray): Pair<AudioHeader, ByteArray>? {
        if (b.size < AUDIO_HDR_LEN) return null
        val bb = le(b)
        val h = AudioHeader(
            stream = bb.get().toInt() and 0xFF,
            flags = bb.get().toInt() and 0xFF,
            seq = bb.short.toInt() and 0xFFFF,
            predictor = bb.short.toInt(),
            stepIndex = (bb.get().toInt() and 0xFF).coerceAtMost(88),
            codec = bb.get().toInt() and 0xFF,
        )
        return h to b.copyOfRange(AUDIO_HDR_LEN, b.size)
    }

    /** True if [seq] comes before [allowed] in 16-bit wrap-around order. */
    fun seqBefore(seq: Int, allowed: Int): Boolean = ((seq - allowed) and 0xFFFF).toShort() < 0

    // ---------------- events ----------------

    data class Caps(
        val protocol: Int, val firmware: String, val features: Int,
        val audioRate: Int, val samplesPerFrame: Int, val codec: Int, val tofType: Int,
        val resetReason: Int, val volume: Int, val ceiling: Int, val holdMs: Int,
        val ringFrames: Int, val prebufferFrames: Int, val tofSamples: Int,
        /** Byte 24 (reserved before firmware 0.7.0). Only meaningful with [hasProximity]. */
        val proximityOn: Boolean = false,
    ) {
        val hasCamera get() = features and 0x01 != 0
        val hasTof get() = features and 0x02 != 0
        val hasSpeaker get() = features and 0x04 != 0
        val hasMic get() = features and 0x08 != 0
        val hasImageNotify get() = features and 0x20 != 0
        val hasSpeechStream get() = features and 0x40 != 0
        val hasHoldToTalk get() = features and 0x80 != 0
        /** Firmware 0.7.0+: proximity beeper (CMD_PROXIMITY, EVT_PROX_*). Older firmware: hide the controls. */
        val hasProximity get() = features and FEAT_PROXIMITY != 0
        /** Firmware 0.7.1+: a critical prompt opens the mic for a spoken yes / no. */
        val hasProxVoice get() = features and FEAT_PROX_VOICE != 0
        /** Firmware 0.8.0+: [CMD_CAPTURE_HIRES]. */
        val hasHires get() = features and FEAT_HIRES != 0
        /** Firmware 0.8.0+: [CMD_MENU]. */
        val hasMenu get() = features and FEAT_MENU != 0
        /** Firmware 0.9.0+: battery level ([CMD_BATTERY_READ], [GlassesEvent.Battery]). */
        val hasBattery get() = features and FEAT_BATTERY != 0
        val brownoutReset get() = resetReason == 9
    }

    fun parseCaps(p: ByteArray): Caps? {
        if (p.size < CAPS_LEN) return null
        val bb = le(p)
        val proto = bb.get().toInt() and 0xFF
        val fw = "${bb.get().toInt() and 0xFF}.${bb.get().toInt() and 0xFF}.${bb.get().toInt() and 0xFF}"
        return Caps(
            protocol = proto, firmware = fw, features = bb.int,
            audioRate = bb.short.toInt() and 0xFFFF, samplesPerFrame = bb.short.toInt() and 0xFFFF,
            codec = bb.get().toInt() and 0xFF, tofType = bb.get().toInt() and 0xFF,
            resetReason = bb.get().toInt() and 0xFF, volume = bb.get().toInt() and 0xFF,
            ceiling = bb.get().toInt() and 0xFF, holdMs = bb.short.toInt() and 0xFFFF,
            ringFrames = bb.short.toInt() and 0xFFFF, prebufferFrames = bb.short.toInt() and 0xFFFF,
            tofSamples = bb.get().toInt() and 0xFF,
            proximityOn = (bb.get().toInt() and 0xFF) == 1,
        )
    }

    /** Parses an EVENT notification into a [GlassesEvent]; Unknown for types this app doesn't know. */
    fun parseEvent(b: ByteArray): GlassesEvent? {
        if (b.size < 5) return null
        val bb = le(b)
        val type = bb.get().toInt() and 0xFF
        val ms = bb.int.toLong() and 0xFFFF_FFFFL
        fun u8() = bb.get().toInt() and 0xFF
        fun u16() = bb.short.toInt() and 0xFFFF
        fun u32() = bb.int.toLong() and 0xFFFF_FFFFL
        fun has(n: Int) = bb.remaining() >= n
        return try {
            when (type) {
                0x01 -> GlassesEvent.ButtonDown(ms)
                0x02 -> GlassesEvent.ButtonUp(ms, u16())
                0x03 -> GlassesEvent.HoldDetected(ms)
                0x04 -> GlassesEvent.RecordStart(ms, u8())
                0x05 -> GlassesEvent.RecordStop(ms, u8(), u16(), u8())
                0x06 -> GlassesEvent.PhotoCaptured(ms, u16(), u32(), u16(), u16(), u8())
                0x07 -> GlassesEvent.Tof(ms, u16(), TofReading(u16(), u8(), u8(), u8(), u16()))
                0x08 -> GlassesEvent.PlayStarted(ms, u8())
                0x09 -> GlassesEvent.PlayDone(ms, u8(), u8(), u16())
                0x0A -> GlassesEvent.Underrun(ms, u8(), u16())
                0x0B -> GlassesEvent.Credits(ms, u8(), u16())
                0x0C -> GlassesEvent.Error(ms, u8(), ByteArray(bb.remaining()).also { bb.get(it) }.toString(Charsets.US_ASCII))
                0x0D -> parseCaps(ByteArray(bb.remaining()).also { bb.get(it) })?.let { GlassesEvent.CapsEvent(ms, it) }
                0x0E -> GlassesEvent.Pong(ms, u32())
                0x0F -> GlassesEvent.ThroughputResult(ms, u8() == 1, u32(), u16(), u16(), u32(), if (has(2)) u16() else 0)
                0x10 -> GlassesEvent.MicLevel(ms, bb.short / 100f, bb.short / 100f)
                0x11 -> GlassesEvent.ImageAborted(ms, u16(), u8())
                0x12 -> GlassesEvent.ProxState(ms, u8() == 1, u8())
                0x13 -> GlassesEvent.ProxAlert(ms, u8(), u16())
                0x14 -> GlassesEvent.TofFault(ms, u8() == 1, u16(), u16())
                0x15 -> GlassesEvent.ProxZone(ms, u8(), u16(), bb.short.toInt())
                0x16 -> GlassesEvent.Menu(ms, u8(), u8())
                EVT_BATTERY -> {
                    val mv = u16(); val pct = u8(); val flags = u8()
                    val unknown = flags and BAT_FLAG_UNKNOWN != 0
                    val charging = !unknown && flags and BAT_FLAG_CHARGING != 0
                    val level = !unknown && !charging && pct <= 100
                    GlassesEvent.Battery(ms, if (level) pct else null, if (unknown || mv == 0) null else mv, level && flags and BAT_FLAG_LOW != 0, charging)
                }
                else -> GlassesEvent.Unknown(ms, type)
            }
        } catch (e: java.nio.BufferUnderflowException) {
            null  // truncated event: ignore rather than crash
        }
    }

    // ---------------- commands ----------------

    fun cmd(op: Int, vararg payload: Byte) = byteArrayOf(op.toByte(), *payload)
    fun cmdU8(op: Int, v: Int) = byteArrayOf(op.toByte(), v.toByte())
    fun cmdU16(op: Int, v: Int) = le(3).put(op.toByte()).putShort(v.toShort()).array()
    fun cmdU32(op: Int, v: Long) = le(5).put(op.toByte()).putInt(v.toInt()).array()
    fun cmdTone(hz: Int, ms: Int) = le(5).put(CMD_PLAY_TONE.toByte()).putShort(hz.toShort()).putShort(ms.toShort()).array()
    fun cmdSetParam(param: Int, value: Int) = le(4).put(CMD_SET_PARAM.toByte()).put(param.toByte()).putShort(value.toShort()).array()

    // ---------------- proximity mode ----------------

    /** Twin of prox_wire_t (glasses_frames.h) + the validity rules of prox_config_valid (proximity.c). */
    data class ProxConfig(
        val slowMm: Int = 1200, val mediumMm: Int = 700, val fastMm: Int = 400, val criticalMm: Int = 250,
        val hystMm: Int = 50, val debounceN: Int = 3, val cooldownS: Int = 10,
        /** Closing faster than this raises SLOW / MEDIUM one zone (never into CRITICAL); 0 = off. */
        val approachMmS: Int = 1500,
        /** Critical prompt: how long the glasses listen for yes / no. */
        val listenS: Int = 4, val budgetMs: Int = 33,
    ) {
        /** Null if the glasses would accept it, otherwise why not (shown in Settings). */
        fun problem(): String? = when {
            hystMm !in 0..200 -> "Hysteresis must be 0-200 mm."
            criticalMm < 50 || slowMm > 2000 -> "Zones must lie between 50 mm and 2 m."
            slowMm <= mediumMm + hystMm || mediumMm <= fastMm + hystMm || fastMm <= criticalMm + hystMm ->
                "Each zone must start more than the hysteresis ($hystMm mm) closer than the one before."
            debounceN !in 1..10 -> "Readings before an alert must be 1-10."
            cooldownS !in 1..60 -> "Cooldown must be 1-60 s."
            approachMmS != 0 && approachMmS !in 300..5000 -> "Approach speed must be 300-5000 mm/s, or 0 (off)."
            listenS !in 2..8 -> "Listen window must be 2-8 s."
            budgetMs !in 20..100 -> "Ranging budget must be 20-100 ms."
            else -> null
        }
    }

    fun cmdProximity(on: Boolean) = cmdU8(CMD_PROXIMITY, if (on) 1 else 0)
    fun cmdProximityQuery() = cmdU8(CMD_PROXIMITY, PROX_QUERY)
    fun cmdProxAsked() = cmd(CMD_PROX_ASKED)
    fun cmdProxAnswer(answer: Int) = cmdU8(CMD_PROX_ANSWER, answer)

    fun cmdMenu(on: Boolean, timeoutS: Int = 0) = cmd(CMD_MENU, if (on) 1 else 0, timeoutS.toByte())

    fun cmdProxConfig(c: ProxConfig): ByteArray = le(1 + PROX_CONFIG_LEN).apply {
        put(CMD_PROX_CONFIG.toByte())
        putShort(c.slowMm.toShort()); putShort(c.mediumMm.toShort()); putShort(c.fastMm.toShort())
        putShort(c.criticalMm.toShort()); putShort(c.hystMm.toShort())
        put(c.debounceN.toByte()); put(c.cooldownS.toByte()); putShort(c.approachMmS.toShort())
        put(c.listenS.toByte()); put(c.budgetMs.toByte())
    }.array()
}

/** Capture-time distance reading as sent by the glasses (median of N samples). */
data class TofReading(
    val medianMm: Int,
    val flags: Int,
    val validCount: Int,
    val sampleCount: Int,
    val spreadMm: Int,
) {
    val isValid get() = flags and Frames.TOF_FLAG_VALID != 0 && medianMm > 0
    val noSensor get() = flags and Frames.TOF_FLAG_NO_SENSOR != 0

    companion object {
        /** v1 headers carried only a distance (0 = no reading). */
        fun fromV1(mm: Int?) = if (mm != null && mm > 0) TofReading(mm, Frames.TOF_FLAG_VALID, 1, 1, 0)
            else TofReading(0, Frames.TOF_FLAG_OUT_OF_RANGE, 0, 1, 0)
        val MISSING = TofReading(0, Frames.TOF_FLAG_TIMEOUT, 0, 0, 0)
    }
}

/** Things the glasses report on EVENT. [boardMs] is the board's millis() when it happened. */
sealed interface GlassesEvent {
    val boardMs: Long
    data class ButtonDown(override val boardMs: Long) : GlassesEvent
    data class ButtonUp(override val boardMs: Long, val heldMs: Int) : GlassesEvent
    data class HoldDetected(override val boardMs: Long) : GlassesEvent
    data class RecordStart(override val boardMs: Long, val stream: Int) : GlassesEvent
    data class RecordStop(override val boardMs: Long, val stream: Int, val frames: Int, val reason: Int) : GlassesEvent
    data class PhotoCaptured(override val boardMs: Long, val imageId: Int, val size: Long, val pressToCaptureMs: Int,
                             val rejectedFirstLen: Int, val mode: Int) : GlassesEvent
    data class Tof(override val boardMs: Long, val imageId: Int, val reading: TofReading) : GlassesEvent
    data class PlayStarted(override val boardMs: Long, val stream: Int) : GlassesEvent
    data class PlayDone(override val boardMs: Long, val stream: Int, val reason: Int, val underruns: Int) : GlassesEvent
    data class Underrun(override val boardMs: Long, val stream: Int, val count: Int) : GlassesEvent
    data class Credits(override val boardMs: Long, val stream: Int, val allowedSeq: Int) : GlassesEvent
    data class Error(override val boardMs: Long, val code: Int, val text: String) : GlassesEvent
    data class CapsEvent(override val boardMs: Long, val caps: Frames.Caps) : GlassesEvent
    data class Pong(override val boardMs: Long, val token: Long) : GlassesEvent
    data class ThroughputResult(override val boardMs: Long, val downlink: Boolean, val bytes: Long, val frames: Int,
                                val missing: Int, val durationMs: Long, val retries: Int) : GlassesEvent
    data class MicLevel(override val boardMs: Long, val rmsDbfs: Float, val peakDbfs: Float) : GlassesEvent
    data class ImageAborted(override val boardMs: Long, val imageId: Int, val reason: Int) : GlassesEvent
    /** Proximity mode on/off; [source] = Frames.PROX_SRC_* (boot, triple tap, phone, console). */
    data class ProxState(override val boardMs: Long, val on: Boolean, val source: Int) : GlassesEvent
    /** Critical prompt: [phase] = Frames.PROX_ALERT_* (0 prompt raised, 1 show, 4 cancelled, 5 said no, 6 no answer). */
    data class ProxAlert(override val boardMs: Long, val phase: Int, val distanceMm: Int) : GlassesEvent
    /** ToF sensor fault (true) or recovery (false) while ranging. */
    data class TofFault(override val boardMs: Long, val fault: Boolean, val failures: Int, val reinits: Int) : GlassesEvent
    /** Beep zone changed: 0 clear .. 4 critical; [distanceMm] 8190 = no target; [closingMmS] > 0 = getting closer. */
    data class ProxZone(override val boardMs: Long, val zone: Int, val distanceMm: Int, val closingMmS: Int) : GlassesEvent
    /** Language menu: [phase] = Frames.MENU_PHASE_*; [value] = number of taps, or why it ended. */
    data class Menu(override val boardMs: Long, val phase: Int, val value: Int) : GlassesEvent
    /** Battery level; [percent] and [millivolts] null = unknown (no battery, divider not connected). [low]: below 10 %. */
    data class Battery(override val boardMs: Long, val percent: Int?, val millivolts: Int?, val low: Boolean, val charging: Boolean = false) : GlassesEvent
    data class Unknown(override val boardMs: Long, val type: Int) : GlassesEvent
}
