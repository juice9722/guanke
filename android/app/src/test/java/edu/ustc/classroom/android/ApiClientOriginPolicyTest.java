package edu.ustc.classroom.android;

import org.junit.Test;
import static org.junit.Assume.assumeTrue;
import static org.junit.Assert.assertThrows;

public class ApiClientOriginPolicyTest {
    @Test public void previewReleaseRejectsClientBeforeHandlingCredentials() {
        assumeTrue(!BuildConfig.DEBUG && BuildConfig.PREVIEW_ONLY);
        assertThrows(IllegalArgumentException.class,
                () -> new ApiClient("https://guanke.juiceworks.xyz", null, null));
    }

    @Test public void onlineReleaseRejectsForeignOriginBeforeHandlingCredentials() {
        assumeTrue(!BuildConfig.DEBUG && !BuildConfig.PREVIEW_ONLY);
        assertThrows(IllegalArgumentException.class,
                () -> new ApiClient("https://untrusted-endpoint.invalid", null, null));
    }
}
