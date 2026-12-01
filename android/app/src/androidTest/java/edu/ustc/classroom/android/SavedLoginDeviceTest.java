package edu.ustc.classroom.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import java.time.Instant;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class SavedLoginDeviceTest {
    private Context context;
    private SavedLogin saved;
    @Before public void prepare() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        saved = new SavedLogin(context);
        saved.clear();
    }
    @After public void clear() { saved.clear(); }
    private SavedLogin.Session fixture(Instant expiry) {
        return new SavedLogin.Session("http://10.0.2.2:8080", "synthetic-login",
                "a".repeat(43), expiry.toString());
    }
    @Test public void encryptedSessionSurvivesStoreRecreationWithoutPersistingPlainCredentials() throws Exception {
        var session = fixture(Instant.now().plusSeconds(600));
        saved.save(session);
        String ciphertext = context.getSharedPreferences("saved-login", Context.MODE_PRIVATE).getString("session", "");
        assertFalse(ciphertext.contains(session.username()));
        assertFalse(ciphertext.contains(session.token()));
        assertFalse(ciphertext.contains("password"));
        assertEquals(session, new SavedLogin(context).load());
        saved.clear();
        assertNull(new SavedLogin(context).load());
    }
    @Test public void expiredOrTamperedCredentialsAreRemovedInsteadOfRestored() throws Exception {
        saved.save(fixture(Instant.now().minusSeconds(1)));
        assertNull(saved.load());
        assertFalse(saved.exists());
        saved.save(fixture(Instant.now().plusSeconds(600)));
        var preferences = context.getSharedPreferences("saved-login", Context.MODE_PRIVATE);
        String encrypted = preferences.getString("session", "");
        preferences.edit().putString("session", encrypted.substring(0, encrypted.length() / 2)).commit();
        assertNull(saved.load());
        assertFalse(saved.exists());
    }
    @Test public void restoreUsesTheServerRoleAndLogoutRevokesTheStoredBearer() throws Exception {
        String username = "saved-" + java.util.UUID.randomUUID().toString().substring(0, 12);
        var client = new ApiClient("http://10.0.2.2:8080", username, "fixture-pass8");
        client.register("合成同名学生", null);
        assertEquals("STUDENT", client.login(true));
        saved.save(client.session());
        var restored = ApiClient.restore(new SavedLogin(context).load());
        assertEquals("STUDENT", restored.role());
        assertEquals("合成同名学生", restored.realName());
        assertEquals(username, restored.username());
        restored.json("/auth/logout", "{}");
        var failure = assertThrows(ApiClient.HttpFailure.class, () -> ApiClient.restore(saved.load()));
        assertTrue(failure.getMessage().contains("401") || failure.status == 401);
    }
}
