/* Bluetooth HID: a keyboard report (six keys, no modifiers) plus a
 * consumer-control report for media keys. The keyboard declares only the
 * keys the modes use, with no letter Q, so Android does not take it for a
 * typing keyboard and keeps the on-screen keyboard. Bonding with Just Works
 * pairing; once bonded, advertising is restricted to bonded phones, see
 * BLE_WHITELIST_BONDED in config.h.
 */
#pragma once

#include <Arduino.h>
#include "config.h"

void bleBegin();
// Housekeeping for the whitelist fallback; call every loop.
void bleUpdate();
bool bleConnected();
void bleSendKeyboardReport(const uint8_t keys[KEY_REPORT_SIZE]);
// Press and release of one consumer usage.
void bleSendConsumerPulse(uint16_t usage);
bool bleClearBonds();
// Model Number = BLE_DEVICE_MODEL + controller ID; call after the ID changes.
void bleUpdateModel();
// Applies the saved Bluetooth name; phones must forget and re-pair to see it.
void bleUpdateName();
