package edu.ustc.classroom.android;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NotificationReconnectTest {
    @Test public void backoffCapsAndSuccessfulRecoveryRestoresNormalPolling() {
        var reconnect = new NotificationReconnect();
        assertTrue(reconnect.ready(0));
        reconnect.failed(0);
        assertFalse(reconnect.ready(4999));
        assertTrue(reconnect.ready(5000));
        reconnect.failed(5000);
        assertFalse(reconnect.ready(14999));
        assertTrue(reconnect.ready(15000));
        assertTrue(reconnect.recovered());
        assertTrue(reconnect.ready(15000));
        assertFalse(reconnect.recovered());
        for (int i = 1; i <= 1000; i++) {
            long now = i * 60_000L;
            reconnect.failed(now);
            if (i >= 5) {
                assertFalse(reconnect.ready(now + 59999));
                assertTrue(reconnect.ready(now + 60000));
            }
        }
        assertTrue(reconnect.recovered());
        assertTrue(reconnect.ready(60_000_001));
    }
}
