package com.termux.x11;

public class WirelessRateCheck {
    public static void main(String[] args) {
        WirelessRate rate = new WirelessRate();
        int max = 12_000_000;
        int b = rate.next(max, max, 0, 0, true);
        assert b == 8_400_000;
        assert rate.next(4_000_000, max, 0, 0, true) == 4_000_000;
        b = rate.next(4_000_000, max, 300_000_000L, 300_000_000L, false);
        assert b == 2_000_000;
        assert rate.next(b, max, 1_900_000_000L, 1_900_000_000L, false) == b;
        for (int i = 0; i < 7; i++) assert rate.next(b, max, 0, 0, false) == b;
        assert rate.next(b, max, 0, 45_000_000L, false) == b;
        for (int i = 0; i < 7; i++) assert rate.next(b, max, 0, 0, false) == b;
        assert rate.next(b, max, 0, 0, false) == 2_300_000;
        for (int i = 0; i < 160; i++) b = rate.next(b, max, 0, 0, false);
        assert b == max;
        assert rate.next(max, max, 0, 110_000_000L, false) == 8_400_000;
        System.out.println("WirelessRateCheck ok");
    }
}
