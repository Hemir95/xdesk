package com.termux.x11;

/** JVM screen-sharing checks run without an external Android display. */
public final class TargetDisplay {
    public static android.view.Display real(android.hardware.display.DisplayManager dm) {
        return null;
    }
}
