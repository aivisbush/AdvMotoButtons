/* What the controller can be told to do, by a button combination
 * (chords.*) or by the phone app (ota.*). Call from the loop only.
 */
#pragma once

#include <Arduino.h>
#include "config.h"

void actionSetMode(Mode mode);
void actionSetDisplay(bool on);
// OLED contrast on boards with a screen, otherwise the LED (0 = off).
void actionSetBrightness(uint8_t brightness);
void actionSetOrientation(uint8_t orientation);
// Mode, brightness, screen and mounting; keeps the name, ID and bonds.
void actionRestoreDefaults();
void actionRestart();
// Settings, Bluetooth name and bonds, then restarts.
void actionFactoryReset();
