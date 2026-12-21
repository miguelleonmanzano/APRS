package es.aprsnavigator.app.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GpsStatusLogicTest {

    @Test
    public void trackerDisconnectedIsRedAndUnknown() {
        ConnectionSnapshot s = new ConnectionSnapshot();
        s.state = ConnectionSnapshot.State.DISCONNECTED;
        s.trackerGpsHasStatus = true;
        s.trackerGpsStatusAt = 5000L;
        s.trackerGpsFix = true;
        s.trackerGpsSats = 9;
        s.trackerOwnPositionAt = 5000L;

        GpsIndicatorState state = GpsStatusLogic.tracker(s, 6000L);
        assertFalse(state.ok);
        assertEquals(-1, state.satellites);
    }

    @Test
    public void trackerStatusWithFixShowsSatsInGreen() {
        ConnectionSnapshot s = connected();
        s.trackerGpsHasStatus = true;
        s.trackerGpsStatusAt = 10_000L;
        s.trackerGpsFix = true;
        s.trackerGpsSats = 11;

        GpsIndicatorState state = GpsStatusLogic.tracker(s, 12_000L);
        assertTrue(state.ok);
        assertEquals(11, state.satellites);
        assertTrue(state.hasSatellites());
    }

    @Test
    public void trackerStatusWithoutFixIsRedButKeepsReportedSats() {
        ConnectionSnapshot s = connected();
        s.trackerGpsHasStatus = true;
        s.trackerGpsStatusAt = 10_000L;
        s.trackerGpsFix = false;
        s.trackerGpsSats = 4;

        GpsIndicatorState state = GpsStatusLogic.tracker(s, 12_000L);
        assertFalse(state.ok);
        assertEquals(4, state.satellites);
    }

    @Test
    public void trackerStatusExpiresInsteadOfFallingBackToOldBeacons() {
        ConnectionSnapshot s = connected();
        s.trackerGpsHasStatus = true;
        s.trackerGpsStatusAt = 10_000L;
        s.trackerGpsFix = true;
        s.trackerGpsSats = 9;
        s.trackerOwnPositionAt = 10_500L;

        long expired = 10_000L + GpsStatusLogic.TRACKER_STATUS_FRESH_MS + 1L;
        GpsIndicatorState state = GpsStatusLogic.tracker(s, expired);
        assertFalse("Sin estado fresco de un tracker con NUS no debe quedar verde por balizas", state.ok);
        assertEquals(-1, state.satellites);
    }

    @Test
    public void bleKissTrackerWithoutStatusUsesOwnPositionAndHasNoSatCount() {
        ConnectionSnapshot s = connected();
        s.trackerOwnPositionAt = 100_000L;

        GpsIndicatorState state = GpsStatusLogic.tracker(s, 100_000L + 60_000L);
        assertTrue(state.ok);
        assertEquals(-1, state.satellites);
        assertFalse(state.hasSatellites());
    }

    @Test
    public void bleKissTrackerPositionExpiresAfterWindow() {
        ConnectionSnapshot s = connected();
        s.trackerOwnPositionAt = 100_000L;

        long expired = 100_000L + GpsStatusLogic.TRACKER_POSITION_FRESH_MS + 1L;
        GpsIndicatorState state = GpsStatusLogic.tracker(s, expired);
        assertFalse(state.ok);
        assertEquals(-1, state.satellites);
    }

    @Test
    public void connectedWithoutAnyEvidenceIsRedAndUnknown() {
        GpsIndicatorState state = GpsStatusLogic.tracker(connected(), 50_000L);
        assertFalse(state.ok);
        assertFalse(state.hasSatellites());
    }

    @Test
    public void mobileWithoutPermissionOrProviderIsRedZero() {
        GpsIndicatorState noPerm = GpsStatusLogic.mobile(false, true, 1000L, 9, 12);
        assertFalse(noPerm.ok);
        assertEquals(0, noPerm.satellites);

        GpsIndicatorState disabled = GpsStatusLogic.mobile(true, false, 1000L, 9, 12);
        assertFalse(disabled.ok);
        assertEquals(0, disabled.satellites);
    }

    @Test
    public void mobileRecentFixIsGreenWithUsedSats() {
        GpsIndicatorState state = GpsStatusLogic.mobile(true, true,
                GpsStatusLogic.MOBILE_FIX_FRESH_MS, 7, 18);
        assertTrue(state.ok);
        assertEquals(7, state.satellites);
    }

    @Test
    public void mobileStaleOrMissingFixIsRedWithVisibleSats() {
        GpsIndicatorState stale = GpsStatusLogic.mobile(true, true,
                GpsStatusLogic.MOBILE_FIX_FRESH_MS + 1L, 7, 12);
        assertFalse(stale.ok);
        assertEquals(12, stale.satellites);

        GpsIndicatorState none = GpsStatusLogic.mobile(true, true, Long.MAX_VALUE, 0, 3);
        assertFalse(none.ok);
        assertEquals(3, none.satellites);

        GpsIndicatorState noSignal = GpsStatusLogic.mobile(true, true, Long.MAX_VALUE, 0, 0);
        assertFalse(noSignal.ok);
        assertEquals(0, noSignal.satellites);
    }

    private static ConnectionSnapshot connected() {
        ConnectionSnapshot s = new ConnectionSnapshot();
        s.state = ConnectionSnapshot.State.CONNECTED;
        return s;
    }
}
