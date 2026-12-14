package com.termux.x11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class GamepadCheck {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static void report(ByteBuffer b, int buttons, int hat, int... axes) {
        check(b.getInt() == 12 && b.getShort() == 13, "UHID_INPUT2 size");
        check(b.getShort() == buttons && b.get() == hat, "buttons and hat");
        for (int i = 0; i < 6; i++)
            check((i < 4 ? b.getShort() : b.get() & 255) == axes[i], "axis " + i);
    }

    private static void neutral(ByteBuffer b) {
        report(b, 0, 8, 0, 0, 0, 0, 0, 0);
    }

    public static void main(String[] args) throws Exception {
        GamepadLayout layout = new GamepadLayout(GamepadLayout.STANDARD, "test");
        float[] box = new float[4];
        for (int i = 0; i < GamepadLayout.N; i++) {
            layout.box(i, 3200, 1440, 1, box);
            check(layout.hit(box[0], box[1], 3200, 1440, 1, false, new float[4]) == i,
                    GamepadLayout.CONTROLS[i].id);
        }
        check(GamepadLayout.hat(0, 0, 100) == 8 && GamepadLayout.hat(80, -80, 100) == 1, "D-pad");
        int[] axes = new int[2];
        GamepadLayout.stick(0.05f, 0, axes);
        check(axes[0] == 0 && axes[1] == 0, "dead zone");
        GamepadLayout.stick(1, -1, axes);
        check(Math.abs(Math.hypot(axes[0], axes[1]) - 32767) < 1, "diagonal");
        GamepadHid pad = new GamepadHid(args[0]);
        pad.open();
        pad.state(1 << (GamepadLayout.A - 1) | 1 << (GamepadLayout.R2 - 1),
                1, axes[0], axes[1], -40000, 40000, -1, 300);
        pad.end();
        pad.open();
        pad.state(1 << (GamepadLayout.R3 - 1), 8, 1, 2, 3, 4, 5, 6);
        pad.close();
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(Paths.get(args[0]))).order(ByteOrder.LITTLE_ENDIAN);
        check(b.getInt() == 11, "UHID_CREATE2");
        check(b.getInt(264) == 0x045e && b.getInt(268) == 0x028e, "Xbox identity");
        b.position(4380);
        neutral(b);
        report(b, 513, 1, axes[0], axes[1], -32768, 32767, 0, 255);
        neutral(b);
        neutral(b);
        report(b, 16384, 8, 1, 2, 3, 4, 5, 6);
        neutral(b);
        check(b.getInt() == 1 && b.remaining() == 4376, "single UHID_DESTROY");
        System.out.println("GamepadCheck ok");
    }
}
