package com.bush.motobuttons;

/** The controller's settings as it reports them (Protocol.EVT_STATE). */
final class ControllerState {
    static final int MODE_DMD2 = 1;
    static final int MODE_OSMAND = 2;
    static final int MODE_MEDIA = 3;
    static final int MODE_LOCUS = 4;

    // Side of the three buttons, seen from the joystick.
    static final int BUTTONS_TOP = 0;
    static final int BUTTONS_LEFT = 1;
    static final int BUTTONS_BOTTOM = 2;
    static final int BUTTONS_RIGHT = 3;

    int mode;
    int brightness; // 0-255, LED or screen
    boolean screenOn;
    int orientation;

    /** null when the message is too short. */
    static ControllerState parse(byte[] event) {
        if (event.length < 6)
            return null;
        ControllerState state = new ControllerState();
        state.mode = event[2] & 0xFF;
        state.brightness = event[3] & 0xFF;
        state.screenOn = event[4] != 0;
        state.orientation = event[5] & 0xFF;
        return state;
    }

    int brightnessPercent() {
        return Math.round(brightness * 100 / 255f);
    }

    void setBrightnessPercent(int percent) {
        brightness = Math.round(percent * 255 / 100f);
    }

    String modeName() {
        switch (mode) {
            case MODE_DMD2: return "DMD2";
            case MODE_OSMAND: return "OsmAnd";
            case MODE_MEDIA: return "Media";
            case MODE_LOCUS: return "Locus";
            default: return "Mode " + mode;
        }
    }

    String mountingName() {
        switch (orientation) {
            case BUTTONS_TOP: return "buttons top";
            case BUTTONS_LEFT: return "buttons left";
            case BUTTONS_BOTTOM: return "buttons bottom";
            default: return "buttons right";
        }
    }
}
