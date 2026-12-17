// Proximity mode on the glasses: continuous VL53L0X ranging on a background task, zone
// logic from lib/glasses_core/proximity.c, beeps on the speaker, the critical prompt and
// sensor-fault recovery. Runs entirely on the board: works with the phone disconnected.
//
// Always OFF at boot (battery): the sensor stays idle and the ranging task sleeps until
// the mode is turned on by a triple tap, the app (CMD_PROXIMITY) or the console.
// Audio priority: speech > critical alert > beeps. Beeps pause while speech plays, while
// the button is down, and while the mic records, so they never reach the mic stream.
#pragma once
#include <stddef.h>
#include <stdint.h>
#include "proximity.h"

namespace prox {

void begin();
bool on();
/** Turns the mode on/off (earcon + EVT_PROX_STATE). Turning off cancels an active prompt. */
void setOn(bool on, uint8_t source);
/** Sends EVT_PROX_STATE with the current state and what last changed it. */
void sendState();
/**
 * Main loop: consumes readings, beeps, runs the prompt. gesture = button down or a press still
 * waiting for the multi-tap window. Returns what the main loop must do itself: PROX_ACT_OPEN_MIC
 * (then listenBegin() or resolve()), PROX_ACT_CLOSE_MIC, PROX_ACT_SHOW (capture; already resolved).
 */
prox_act_t poll(bool buttonDown, bool gesture, bool recording);

/** A prompt is pending or shown. */
bool promptActive();
/** The alert has played and the prompt is still open: tap = SHOW. */
bool promptShown();
/** The prompt wants the mic open right now. */
bool listening();
/** The mic stream for the answer has started. */
void listenBegin();
/** CMD_PROX_ASKED: the phone's question has finished playing. */
void asked();
/** CMD_PROX_ANSWER: what the phone recognised. */
void answer(uint8_t a);
/** Ends the prompt (EVT_PROX_ALERT with the choice if it had been shown). */
void resolve(prox_choice_t choice);

/** CMD_PROX_CONFIG payload. False (nothing changed) if the values are invalid. */
bool applyWire(const uint8_t* p, size_t n);
/** Re-reads the config after settings changed (console `set`). */
void applySettings();

// Console helpers
/** Replaces readings with a distance just inside the critical zone for ms (turns the mode on). */
void simulateCritical(uint32_t ms);
/** Prints live distance / zone / speed for s seconds. */
void live(uint16_t seconds);
void printStatus();

}  // namespace prox
