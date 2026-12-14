package com.termux.x11;

/** One sample per second of TCP streaming. The encoder thread owns this state. */
final class WirelessRate {
    private int calm;
    private boolean congested;

    int next(int current, int full, long busyNs, long peakNs, boolean behind) {
        // A single blocked frame may hide in an otherwise quiet second. Only sustained
        // socket pressure is allowed to trade resolution quality for sub-4 Mbps rates.
        boolean stalled = peakNs >= 250_000_000L || busyNs >= 750_000_000L;
        if (stalled) congested = true;
        if (behind || busyNs > 450_000_000L || peakNs >= 100_000_000L) {
            calm = 0;
            int floor = Math.min(full, congested ? 2_000_000 : 4_000_000);
            return Math.max(floor, (int) ((long) current * (stalled ? 5 : 7) / 10));
        }
        if (busyNs >= 150_000_000L || peakNs >= 40_000_000L) calm = 0;
        else if (++calm >= (congested ? 8 : 4)) {
            calm = 0;
            int next = (int) Math.min(full, (long) current * 115 / 100);
            if (next == full) congested = false;
            return next;
        }
        return current;
    }
}
