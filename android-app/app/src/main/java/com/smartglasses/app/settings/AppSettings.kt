package com.smartglasses.app.settings

import android.content.SharedPreferences
import com.smartglasses.app.ble.Frames
import com.smartglasses.app.lang.Lang
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SpeakOn { GLASSES, PHONE, BOTH }
enum class Units { METRIC, IMPERIAL }
enum class AnswerLength { BRIEF, DETAILED }
/** Which of the model's 3x3 grid cells count as "in the ToF cone" (see docs/TOF_TEST_PROTOCOL.md). */
enum class DistanceRegion { CENTER_ONLY, CENTER_COLUMN }
/** How hard speech is compressed for the glasses' small speaker. The peaks never pass the ceiling. */
enum class SpeechLevel { NORMAL, LOUD, EXTRA_LOUD }
enum class SttEngine { GEMMA_AUDIO, ANDROID_ON_DEVICE }
/** Clockwise rotation that makes the glasses' photos upright (depends on how the camera is mounted). */
enum class CameraRotation(val degrees: Int) { NONE(0), CW_90(90), CW_180(180), CW_270(270) }

/** One persisted setting, exposed as a StateFlow for Compose. */
class Pref<T>(
    private val prefs: SharedPreferences,
    private val key: String,
    private val default: T,
    private val read: SharedPreferences.(String, T) -> T,
    private val write: SharedPreferences.Editor.(String, T) -> Unit,
) {
    private val flow = MutableStateFlow(prefs.read(key, default))
    val state: StateFlow<T> = flow.asStateFlow()
    val value: T get() = flow.value
    fun set(v: T) {
        flow.value = v
        prefs.edit().apply { write(key, v) }.apply()
    }
}

/** Every user-adjustable setting in one place (Settings screen, M7). SharedPreferences-backed. */
class AppSettings(private val prefs: SharedPreferences) {
    private fun int(key: String, d: Int) = Pref(prefs, key, d, { k, v -> getInt(k, v) }, { k, v -> putInt(k, v) })
    private fun bool(key: String, d: Boolean) = Pref(prefs, key, d, { k, v -> getBoolean(k, v) }, { k, v -> putBoolean(k, v) })
    private fun float(key: String, d: Float) = Pref(prefs, key, d, { k, v -> getFloat(k, v) }, { k, v -> putFloat(k, v) })
    private inline fun <reified E : Enum<E>> enum(key: String, d: E) = Pref(prefs, key, d,
        { k, v -> runCatching { enumValueOf<E>(getString(k, v.name)!!) }.getOrDefault(v) }, { k, v -> putString(k, v.name) })

    val setupDone = bool("setup_done", false)
    val speakOn = enum("speak_on", SpeakOn.GLASSES)
    /** % of the glasses' loudness ceiling. */
    val glassesVolume = int("glasses_volume", 100)
    /** Loudness ceiling, % of full scale, at most [MAX_CEILING]; above 50 the UI warns. */
    val glassesCeiling = int("glasses_ceiling", 50)
    /** Glasses microphone gain x10 (10 = 1.0x). */
    val micGainX10 = int("mic_gain_x10", 10)
    val speechRate = float("speech_rate", 1.0f)
    /** Average loudness of speech at the same ceiling, see audio/SpeechLoudness. */
    val speechLevel = enum("speech_level", SpeechLevel.LOUD)
    val units = enum("units", Units.METRIC)
    val answerLength = enum("answer_length", AnswerLength.BRIEF)
    val holdMs = int("hold_ms", 500)
    val distanceRegion = enum("distance_region", DistanceRegion.CENTER_ONLY)
    /** ToF calibration: corrected = raw * scale + offset (from the Diagnostics walk-through). */
    val tofOffsetMm = int("tof_offset_mm", 0)
    val tofScale = float("tof_scale", 1.0f)
    /** Photos as sequence-numbered notifications (fast) instead of ACKed indications. */
    val fastPhotos = bool("fast_photos", true)
    /** Speak state changes (connected, model ready, ...) for a blind wearer. */
    val announceStates = bool("announce_states", true)
    val downloadWifiOnly = bool("download_wifi_only", true)
    val sttEngine = enum("stt_engine", SttEngine.GEMMA_AUDIO)
    /** The camera is mounted on its side on the glasses: photos arrive rotated 90° anticlockwise. */
    val cameraRotation = enum("camera_rotation", CameraRotation.CW_90)

    // ---- Language (lives on the phone; the glasses only play audio) ----
    val language = enum("language", Lang.EN)
    /** False until a language was picked (by voice, taps or in the app): then the glasses ask. */
    val languageChosen = bool("language_chosen", false)
    private val descriptionsHindi = bool("descriptions_hi", true)
    private val descriptionsMarathi = bool("descriptions_mr", true)
    private val descriptionsEnglish = bool("descriptions_en", true)
    /** "Descriptions in my language (experimental)", one switch per language. */
    fun descriptionsIn(l: Lang) = when (l) { Lang.EN -> descriptionsEnglish; Lang.HI -> descriptionsHindi; Lang.MR -> descriptionsMarathi }
    /** Languages whose "voice / recognition missing" note was already spoken. */
    fun missingNoteSpoken(l: Lang) = bool("missing_note_${l.code}", false)

    // ---- Reading (OCR) ----
    /** A tap on a label, prescription or page reads it. Off: a tap always describes; asking still reads. */
    val readingSummary = bool("reading_summary", true)
    /** A medicine strength is only spoken if both text recognisers read the same one. */
    val strictDoseCheck = bool("strict_dose_check", true)

    // ---- Proximity beeper (pushed to the glasses once per connection; they store them in NVS).
    // The on/off state is NOT here: the glasses own it (always off at boot).
    /** Presses closer together than this form a double / triple tap; a single tap waits this long. */
    val tapGapMs = int("tap_gap_ms", 400)
    val proxSlowMm = int("prox_slow_mm", 1200)
    val proxMediumMm = int("prox_medium_mm", 700)
    val proxFastMm = int("prox_fast_mm", 400)
    val proxCriticalMm = int("prox_critical_mm", 250)
    val proxHystMm = int("prox_hyst_mm", 50)
    val proxDebounceN = int("prox_debounce_n", 3)
    val proxCooldownS = int("prox_cooldown_s", 10)
    /** Closing faster than this raises SLOW / MEDIUM one zone; 0 = off. */
    val proxApproachMmS = int("prox_approach_mm_s", 1500)
    /** Critical prompt: how long the glasses listen for yes / no (2-8 s). */
    val proxListenS = int("prox_listen_s", 4)
    val proxBudgetMs = int("prox_budget_ms", 33)

    init {
        // 0.7.1 and older offered 100 %.
        if (glassesCeiling.value > MAX_CEILING) glassesCeiling.set(MAX_CEILING)
    }

    /**
     * Everything the app pushes once per connection. Volume, ceiling and mic gain go out every time, whatever
     * the glasses report: flashing the merged .bin puts the board back to its factory defaults.
     */
    fun connectCommands(caps: Frames.Caps): List<ByteArray> = buildList {
        if (caps.hasImageNotify) add(Frames.cmdSetParam(Frames.PARAM_IMAGE_MODE, if (fastPhotos.value) 1 else 0))
        add(Frames.cmdSetParam(Frames.PARAM_CEILING, glassesCeiling.value))
        add(Frames.cmdU8(Frames.CMD_SET_VOLUME, glassesVolume.value))
        add(Frames.cmdSetParam(Frames.PARAM_MIC_GAIN_X10, micGainX10.value))
        add(Frames.cmdSetParam(Frames.PARAM_HOLD_MS, holdMs.value))
        if (caps.hasProximity) {
            // Thresholds only. Never the on/off state: the glasses own it (off at boot), so a
            // reconnect can't switch the beeper back on behind the wearer's back.
            add(Frames.cmdSetParam(Frames.PARAM_TAP_GAP_MS, tapGapMs.value))
            proxConfig().takeIf { it.problem() == null }?.let { add(Frames.cmdProxConfig(it)) }
            add(Frames.cmdProximityQuery())
        }
    }

    companion object {
        /**
         * Highest ceiling the app offers, for the 1 W / 8 ohm speaker. Calculated from the MAX98357A datasheet,
         * not measured: output = dBFS + 2.1 dB + 9 dB gain (GAIN pin open), so a full-scale tone is ~1.6 W into
         * 8 ohm and power goes with the square of the level: 50 % ~0.4 W, 70 % ~0.8 W, 79 % = 1 W.
         * With GAIN tied to GND (12 dB) every figure doubles: stay at 50 % there.
         */
        const val MAX_CEILING = 70
    }

    fun proxConfig() = Frames.ProxConfig(
        slowMm = proxSlowMm.value, mediumMm = proxMediumMm.value, fastMm = proxFastMm.value,
        criticalMm = proxCriticalMm.value, hystMm = proxHystMm.value, debounceN = proxDebounceN.value,
        cooldownS = proxCooldownS.value, approachMmS = proxApproachMmS.value, listenS = proxListenS.value,
        budgetMs = proxBudgetMs.value,
    )
}
