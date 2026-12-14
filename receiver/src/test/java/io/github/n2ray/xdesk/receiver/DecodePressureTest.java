package io.github.n2ray.xdesk.receiver;

import org.junit.Test;
import static org.junit.Assert.*;

public class DecodePressureTest {
    @Test public void projectorTuningOnlyTargetsTheKnownAvcComponent() {
        assertTrue(MoonlightCodec.projector("OMX.MS.AVC.Decoder"));
        assertTrue(MoonlightCodec.projector("omx.ms.avc.decoder"));
        assertFalse(MoonlightCodec.projector("OMX.MS.HEVC.Decoder"));
        assertFalse(MoonlightCodec.projector("OMX.MS.AVC.Decoder.secure"));
        assertFalse(MoonlightCodec.projector("c2.qti.avc.decoder"));
    }

    @Test public void requestsAtSustainedLagAndResyncsAgainOnlyAfterCooldown() {
        DecodePressure p = new DecodePressure();
        for (int i = 0; i < 7; i++) p.output(75_000_000L, 3);
        assertFalse(p.requestKey(1, 4));
        p.output(75_000_000L, 3);
        assertTrue(p.requestKey(2, 4));
        assertFalse(p.requestKey(3, 4));
        assertTrue(p.requestKey(650_000_002L, 4));
        assertTrue(p.resyncAtKey(700_000_000L, 4));
        for (int i = 0; i < 3; i++) p.output(150_000_000L, 4);
        assertFalse(p.requestKey(3_699_999_999L, 7));
        assertFalse(p.resyncAtKey(3_699_999_999L, 4));
        assertTrue(p.requestKey(3_700_000_000L, 4));
        assertTrue(p.resyncAtKey(3_700_000_001L, 4));
    }

    @Test public void cancelWhenOutputCatchesUpBeforeKey() {
        DecodePressure p = new DecodePressure();
        for (int i = 0; i < 3; i++) p.output(150_000_000L, 4);
        assertTrue(p.requestKey(1, 4));
        p.output(40_000_000L, 2);
        assertFalse(p.resyncAtKey(2, 4));
        assertFalse(p.requestKey(3, 2));
    }

    @Test public void sparseDesktopAndNormal60HzDoNotReset() {
        DecodePressure p = new DecodePressure();
        for (int i = 1; i < 200; i++) {
            p.output(450_000_000L, 1);
            p.output(38_000_000L, 3);
            assertFalse(p.requestKey(i, 3));
        }
    }

    @Test public void aBurstIsNotAStallAndCatchUpKeepsReferences() {
        DecodePressure p = new DecodePressure();
        for (int i = 0; i < 10; i++) {
            assertFalse(p.requestKey(i, 9));
            assertFalse(p.requestKey(i, 3));
        }
        for (int i = 0; i < 3; i++) assertFalse(p.requestKey(20 + i, 8));
        assertTrue(p.requestKey(23, 11));
        assertFalse(p.requestKey(24, 12));
        assertFalse(p.resyncAtKey(25, 2));
        assertFalse(p.requestKey(26, 3));
    }

    @Test public void deepQueueWaitsForKeyAndAllowsLaterRecovery() {
        DecodePressure p = new DecodePressure();
        for (int i = 1; i < 4; i++) assertFalse(p.requestKey(i, 10));
        assertTrue(p.requestKey(4, 10));
        assertTrue(p.resyncAtKey(5, 12));
        assertFalse(p.requestKey(6, 12));
        assertFalse(p.resyncAtKey(7, 12));
    }

}
