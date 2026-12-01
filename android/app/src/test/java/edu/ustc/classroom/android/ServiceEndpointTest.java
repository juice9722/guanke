package edu.ustc.classroom.android;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ServiceEndpointTest {
    private static final String PRODUCTION = "https://guanke.juiceworks.xyz";

    @Test public void releaseIgnoresEveryLegacySavedAddressClass() {
        for (String saved : new String[]{null, "", "https://old-school.example", "http://10.0.2.2:8080",
                "https://old-school.example/api", "not an origin"}) {
            assertEquals(PRODUCTION, new ServiceEndpoint(false, false, PRODUCTION, saved).origin());
        }
    }

    @Test public void onlineReleaseRequiresPackagedHttpsOrigin() {
        for (String packaged : new String[]{null, "", " ", "http://10.0.2.2:8080", PRODUCTION + "/api"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new ServiceEndpoint(false, false, packaged, PRODUCTION));
        }
    }

    @Test public void releaseRejectsOtherOriginsBeforeClientCreation() {
        var endpoint = new ServiceEndpoint(false, false, PRODUCTION, "https://old-school.example");
        for (String requested : new String[]{"https://old-school.example", "http://guanke.juiceworks.xyz",
                PRODUCTION + ":444", PRODUCTION + "/api", "", null}) {
            assertThrows(IllegalArgumentException.class, () -> endpoint.requireAllowedOrigin(requested));
        }
    }

    @Test public void releaseUsesPackagedAddressForEquivalentHttpsOrigins() {
        var endpoint = new ServiceEndpoint(false, false, PRODUCTION + "/", null);
        assertEquals(PRODUCTION, endpoint.requireAllowedOrigin("https://GUANKE.juiceworks.xyz:443/"));
        assertEquals(PRODUCTION, endpoint.requireAllowedOrigin(PRODUCTION));
    }

    @Test public void previewHasNoNetworkOriginEvenWhenLegacyConfigurationExists() {
        var endpoint = new ServiceEndpoint(false, true, "", PRODUCTION);
        assertTrue(endpoint.previewOnly());
        assertEquals("", endpoint.origin());
        assertFalse(endpoint.canRestoreSession(PRODUCTION));
        assertThrows(IllegalArgumentException.class, () -> endpoint.requireAllowedOrigin(PRODUCTION));
        assertThrows(IllegalArgumentException.class, () -> endpoint.requireAllowedOrigin(""));
    }

    @Test public void debugRetainsSavedEnvironmentAndAllowsLocalHttp() {
        var endpoint = new ServiceEndpoint(true, false, PRODUCTION, "http://10.0.2.2:8080");
        assertEquals("http://10.0.2.2:8080", endpoint.origin());
        assertEquals("http://10.0.2.2:8080", endpoint.requireAllowedOrigin(endpoint.origin() + "/"));
        assertEquals("https://test-school.example", endpoint.requireAllowedOrigin("https://test-school.example"));
    }

    @Test public void debugWithoutSavedEnvironmentUsesPackagedOrEmptyAddress() {
        assertEquals(PRODUCTION, new ServiceEndpoint(true, false, PRODUCTION, null).origin());
        var empty = new ServiceEndpoint(true, false, "", null);
        assertEquals("", empty.origin());
        assertFalse(empty.canRestoreSession(PRODUCTION));
    }

    @Test public void malformedDebugSavedAddressRemainsEditableAndCannotRestoreSession() {
        var endpoint = new ServiceEndpoint(true, false, PRODUCTION, "legacy malformed value");
        assertEquals("legacy malformed value", endpoint.origin());
        assertFalse(endpoint.canRestoreSession(PRODUCTION));
        assertThrows(IllegalArgumentException.class, () -> endpoint.requireAllowedOrigin(endpoint.origin()));
    }

    @Test public void sessionsMustBelongToCurrentOrigin() {
        var endpoint = new ServiceEndpoint(false, false, PRODUCTION, "https://old-school.example");
        assertTrue(endpoint.canRestoreSession(PRODUCTION));
        assertTrue(endpoint.canRestoreSession("https://GUANKE.juiceworks.xyz:443/"));
        for (String session : new String[]{null, "", "https://old-school.example", PRODUCTION + ":444",
                PRODUCTION + "/api", "http://guanke.juiceworks.xyz"}) {
            assertFalse(endpoint.canRestoreSession(session));
        }
    }
}
