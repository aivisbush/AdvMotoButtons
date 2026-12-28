#include "actions.h"
#include "inputs.h"
#include "settings.h"
#include "keymap.h"
#include "oled.h"
#include "led.h"
#include "ble_hid.h"
#include "debug.h"

void actionSetMode(Mode mode)
{
  settings.mode = mode;
  debugPrintf("Mode set to %s\n", getModeName(mode));
  keymapReleaseAll();
  settingsSave();
  ledShowMode();
}

void actionSetDisplay(bool on)
{
  settings.oledEnabled = on;
  keymapReleaseAll();
  oledSetEnabled(on);
  settingsSave();
  debugPrintf("Display %s\n", on ? "enabled" : "disabled");
}

void actionSetBrightness(uint8_t brightness)
{
  if (BOARD_HAS_OLED)
  {
    settings.oledContrast = brightness;
    oledSetContrast(brightness);
  }
  else
  {
    settings.ledBrightness = brightness;
    ledSetBrightness(brightness);
  }
  settingsSave();
  debugPrintf("Brightness %u\n", brightness);
}

void actionSetOrientation(uint8_t orientation)
{
  settings.orientation = orientation;
  keymapReleaseAll();
  inputsSetOrientation(orientation);
  settingsSave();
  debugPrintf("Orientation %u\n", orientation);
}

void actionRestoreDefaults()
{
  debugPrintln("Restoring default settings.");
  keymapReleaseAll();
  settingsApplyDefaults();
  inputsSetOrientation(settings.orientation);
  oledSetContrast(settings.oledContrast);
  oledSetEnabled(settings.oledEnabled);
  ledSetBrightness(settings.ledBrightness);
  settingsSave();
  ledShowMode();
}

void actionRestart()
{
  debugPrintln("Restarting controller...");
  oledShowTransient("Restarting", OLED_TRANSIENT_MS, OLED_PRIORITY_HIGH);
  delay(100);
  ESP.restart();
}

void actionFactoryReset()
{
  debugPrintln("Clearing settings and BLE bonds...");
  bool settingsCleared = settingsClear();
  bool bondsCleared = bleClearBonds();
  debugPrintf("Settings cleared: %d, BLE bonds cleared: %d\n", (int)settingsCleared, (int)bondsCleared);

  oledShowTransient("Reset done", OLED_TRANSIENT_MS, OLED_PRIORITY_HIGH);
  ledFlash(4);
  ledWait(OLED_TRANSIENT_MS);
  ESP.restart();
}
