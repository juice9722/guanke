package edu.ustc.classroom.android;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class ServerAddressTest {
    @Test
    public void debugAllowsLocalHttpAndTrimsTrailingSlash() {
        assertEquals("http://10.0.2.2:8080", ServerAddress.normalize("http://10.0.2.2:8080/", true));
    }
    @Test(expected = IllegalArgumentException.class)
    public void releaseRejectsCleartextCredentials() {
        ServerAddress.normalize("http://example.com", false);
    }
    @Test(expected = IllegalArgumentException.class)
    public void embeddedCredentialsAreRejected() {
        ServerAddress.normalize("https://user:password@example.com", false);
    }

    @Test
    public void releaseAcceptsHttpsOriginAndRootSlash() {
        assertEquals("https://guanke.juiceworks.xyz",
                ServerAddress.normalize("  https://guanke.juiceworks.xyz/  ", false));
        assertEquals("https://example.com:443", ServerAddress.normalize("https://example.com:443", false));
    }

    @Test
    public void ipv6OriginsAndPortBoundariesAreAccepted() {
        assertEquals("https://[::1]:1", ServerAddress.normalize("https://[::1]:1/", false));
        assertEquals("https://example.com:65535", ServerAddress.normalize("https://example.com:65535", false));
    }

    @Test
    public void apiAndOtherPathsAreRejectedBeforeRequestConstruction() {
        for (String path : new String[]{"/api", "/api/", "/login", "/%61pi", "//"}) {
            org.junit.Assert.assertThrows(IllegalArgumentException.class,
                    () -> ServerAddress.normalize("https://example.com" + path, false));
        }
    }

    @Test
    public void missingOriginsAndUnsupportedComponentsAreRejected() {
        for (String address : new String[]{null, "", "  ", "example.com", "ftp://example.com",
                "https://example.com?key=value", "https://example.com#part", "https://"}) {
            org.junit.Assert.assertThrows(IllegalArgumentException.class,
                    () -> ServerAddress.normalize(address, false));
        }
    }

    @Test
    public void unusablePortsAreRejected() {
        for (String port : new String[]{"0", "65536", "-1", "", "abc"}) {
            org.junit.Assert.assertThrows(IllegalArgumentException.class,
                    () -> ServerAddress.normalize("https://example.com:" + port, false));
        }
    }
}
