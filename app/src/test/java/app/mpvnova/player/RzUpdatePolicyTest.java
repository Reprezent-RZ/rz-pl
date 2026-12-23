package app.mpvnova.player;

import org.junit.Test;
import static org.junit.Assert.*;

public class RzUpdatePolicyTest {
    private static final long NOW = 1700000000000L;

    @Test public void initialCheckIsDue() {
        assertTrue(RzUpdatePolicy.checkDue(NOW, 0));
    }

    @Test public void hourThrottlePersistsBetweenOpenings() {
        assertFalse(RzUpdatePolicy.checkDue(NOW + 1, NOW));
        assertFalse(RzUpdatePolicy.checkDue(NOW + RzUpdatePolicy.HOUR_MS - 1, NOW));
        assertTrue(RzUpdatePolicy.checkDue(NOW + RzUpdatePolicy.HOUR_MS, NOW));
        assertTrue(RzUpdatePolicy.checkDue(NOW - 1, NOW));
    }

    @Test public void snoozeLastsOneDayForOnlyThatVersion() {
        long until = NOW + RzUpdatePolicy.DAY_MS;
        assertFalse(RzUpdatePolicy.offerDue("v3.1", NOW, "", "v3.1", until));
        assertFalse(RzUpdatePolicy.offerDue("v3.1", until - 1, "", "v3.1", until));
        assertTrue(RzUpdatePolicy.offerDue("v3.1", until, "", "v3.1", until));
        assertTrue(RzUpdatePolicy.offerDue("v3.2", NOW, "", "v3.1", until));
    }

    @Test public void skippingDoesNotSuppressNewVersions() {
        assertFalse(RzUpdatePolicy.offerDue("v3.1", NOW, "v3.1", "", 0));
        assertTrue(RzUpdatePolicy.offerDue("v3.2", NOW, "v3.1", "", 0));
    }
}
