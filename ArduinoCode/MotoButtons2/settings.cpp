#include "settings.h"
#include "debug.h"
#include <Preferences.h>

static const char SETTINGS_NAMESPACE[] = "motobuttons";
static const char DEVICE_NAMESPACE[] = "mbdevice"; // not touched by a factory reset
static const char KEY_DEVICE_ID[] = "id";
static const char KEY_SCHEMA[] = "ver";
static const char KEY_MODE[] = "mode";
static const char KEY_ORIENTATION[] = "orient";
static const char KEY_OLED_ENABLED[] = "oled";
static const char KEY_OLED_CONTRAST[] = "contrast";
static const char KEY_LED_BRIGHTNESS[] = "ledbright";
static const char KEY_BLE_NAME[] = "blename";

// Schema 1 had mode, orient and oled with no version key.
// Schema 2 added the version key and the OLED contrast.
// Schema 3 added the RGB LED brightness.
// Schema 4 changed the default Bluetooth name from DMD-Remote3 to model + ID.
static const uint8_t SETTINGS_SCHEMA_VERSION = 4;

Settings settings;

static String loadText(const char *space, const char *key);

static bool isValidMode(uint8_t mode)
{
  return mode >= (uint8_t)Mode::DMD2 && mode <= (uint8_t)LAST_MODE;
}

void settingsApplyDefaults()
{
  settings.mode = DEFAULT_MODE;
  settings.orientation = DEFAULT_ORIENTATION;
  settings.oledEnabled = true;
  settings.oledContrast = OLED_DEFAULT_CONTRAST;
  settings.ledBrightness = RGB_LED_DEFAULT_BRIGHTNESS;
}

bool settingsLoad()
{
  settingsApplyDefaults();

  Preferences preferences;
  // Read-only open fails when the namespace has never been written.
  if (!preferences.begin(SETTINGS_NAMESPACE, true))
  {
    debugPrintln("No saved settings; writing defaults.");
    settingsSave();
    return false;
  }

  bool hasCoreKeys = preferences.isKey(KEY_MODE) && preferences.isKey(KEY_ORIENTATION) &&
                     preferences.isKey(KEY_OLED_ENABLED);
  uint8_t schema = preferences.getUChar(KEY_SCHEMA, hasCoreKeys ? 1 : 0);
  uint8_t savedMode = preferences.getUChar(KEY_MODE, (uint8_t)DEFAULT_MODE);
  uint8_t savedOrientation = preferences.getUChar(KEY_ORIENTATION, DEFAULT_ORIENTATION);
  bool savedOledEnabled = preferences.getBool(KEY_OLED_ENABLED, true);
  uint8_t savedContrast = preferences.getUChar(KEY_OLED_CONTRAST, OLED_DEFAULT_CONTRAST);
  uint8_t savedLedBrightness = preferences.getUChar(KEY_LED_BRIGHTNESS, RGB_LED_DEFAULT_BRIGHTNESS);
  preferences.end();

  if (schema == 0 || schema > SETTINGS_SCHEMA_VERSION || !hasCoreKeys ||
      !isValidMode(savedMode) || savedOrientation >= ORIENTATION_COUNT)
  {
    debugPrintf("Settings missing or invalid (schema %u); restoring defaults.\n", schema);
    settingsSave();
    return false;
  }

  settings.mode = (Mode)savedMode;
  settings.orientation = savedOrientation;
  settings.oledEnabled = savedOledEnabled;
  settings.oledContrast = savedContrast;
  settings.ledBrightness = savedLedBrightness;

  if (schema < SETTINGS_SCHEMA_VERSION)
  {
    debugPrintf("Migrating settings from schema %u to %u.\n", schema, SETTINGS_SCHEMA_VERSION);
    // A controller in use keeps its name, or DMD2 would lose it.
    if (schema < 4 && loadText(SETTINGS_NAMESPACE, KEY_BLE_NAME).isEmpty())
      bleNameSave(BLE_DMD_NAME);
    settingsSave();
  }
  return true;
}

bool settingsSave()
{
  Preferences preferences;
  if (!preferences.begin(SETTINGS_NAMESPACE, false))
  {
    debugPrintln("Failed to open settings for writing.");
    return false;
  }

  // NVS skips the flash write when a value is unchanged, so saving often is cheap.
  bool success = preferences.putUChar(KEY_SCHEMA, SETTINGS_SCHEMA_VERSION) == sizeof(uint8_t) &&
                 preferences.putUChar(KEY_MODE, (uint8_t)settings.mode) == sizeof(uint8_t) &&
                 preferences.putUChar(KEY_ORIENTATION, settings.orientation) == sizeof(uint8_t) &&
                 preferences.putBool(KEY_OLED_ENABLED, settings.oledEnabled) == sizeof(uint8_t) &&
                 preferences.putUChar(KEY_OLED_CONTRAST, settings.oledContrast) == sizeof(uint8_t) &&
                 preferences.putUChar(KEY_LED_BRIGHTNESS, settings.ledBrightness) == sizeof(uint8_t);
  preferences.end();

  debugPrintln(success ? "Settings saved." : "Failed to save settings.");
  return success;
}

bool settingsClear()
{
  Preferences preferences;
  if (!preferences.begin(SETTINGS_NAMESPACE, false))
    return false;

  bool cleared = preferences.clear();
  preferences.end();
  return cleared;
}

static String loadText(const char *space, const char *key)
{
  Preferences preferences;
  if (!preferences.begin(space, true))
    return "";
  String text = preferences.isKey(key) ? preferences.getString(key, "") : "";
  preferences.end();
  return text;
}

// Empty text removes the key.
static bool saveText(const char *space, const char *key, const String &text)
{
  Preferences preferences;
  if (!preferences.begin(space, false))
    return false;

  bool saved;
  if (text.isEmpty())
    saved = !preferences.isKey(key) || preferences.remove(key);
  else
    saved = preferences.putString(key, text) == text.length();
  preferences.end();
  return saved;
}

String deviceIdLoad()
{
  return loadText(DEVICE_NAMESPACE, KEY_DEVICE_ID);
}

bool deviceIdSave(const String &id)
{
  return saveText(DEVICE_NAMESPACE, KEY_DEVICE_ID, id);
}

String bleNameLoad()
{
  String name = loadText(SETTINGS_NAMESPACE, KEY_BLE_NAME);
  return name.isEmpty() ? String(BLE_DEVICE_MODEL) + deviceIdLoad() : name;
}

bool bleNameSave(const String &name)
{
  return saveText(SETTINGS_NAMESPACE, KEY_BLE_NAME, name);
}
