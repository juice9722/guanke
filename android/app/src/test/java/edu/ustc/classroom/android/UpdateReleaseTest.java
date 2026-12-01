package edu.ustc.classroom.android;

import java.io.IOException;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class UpdateReleaseTest {
    private static final String DIGEST = "a".repeat(64);

    @Test
    public void acceptsOnlyANewerVersionAndDerivesItsDownloadPath() throws IOException {
        UpdateRelease release = UpdateRelease.validate(41, "0.4.34", 6_000_000L, DIGEST);
        assertEquals("/downloads/guanke-41.apk", release.apkPath());
        assertTrue(release.newerThan(40));
        assertFalse(release.newerThan(41));
        assertFalse(release.newerThan(42));
    }

    @Test
    public void rejectsUnboundedDownloadsAndMalformedReleaseMetadata() {
        assertThrows(IOException.class, () -> UpdateRelease.validate(41, "0.4.34", 0, DIGEST));
        assertThrows(IOException.class,
                () -> UpdateRelease.validate(41, "0.4.34", UpdateRelease.MAX_APK_BYTES + 1, DIGEST));
        assertThrows(IOException.class, () -> UpdateRelease.validate(2_147_483_648L, "0.4.34", 1, DIGEST));
        assertThrows(IOException.class, () -> UpdateRelease.validate("41", "0.4.34", 1, DIGEST));
        assertThrows(IOException.class, () -> UpdateRelease.validate(41, "0.4.34", 1.5, DIGEST));
        assertThrows(IOException.class, () -> UpdateRelease.validate(41, "https://example.invalid", 1, DIGEST));
        assertThrows(IOException.class, () -> UpdateRelease.validate(41, "0.4.34", 1, "a"));
    }
}
