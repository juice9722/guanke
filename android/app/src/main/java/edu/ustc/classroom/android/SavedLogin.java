package edu.ustc.classroom.android;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONException;
import org.json.JSONObject;

/** Only an encrypted, expiring bearer credential is persisted; passwords never enter this store. */
final class SavedLogin {
    private static final String ALIAS = "guanke-remembered-session-v1";
    private final android.content.SharedPreferences preferences;
    record Session(String origin, String username, String token, String expiresAt) { }
    SavedLogin(Context context) { preferences = context.getSharedPreferences("saved-login", Context.MODE_PRIVATE); }
    boolean exists() { return preferences.contains("session"); }
    void save(Session session) throws IOException {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] payload = new JSONObject().put("origin", session.origin()).put("username", session.username())
                    .put("token", session.token()).put("expiresAt", session.expiresAt()).toString().getBytes(StandardCharsets.UTF_8);
            String encrypted = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(cipher.doFinal(payload), Base64.NO_WRAP);
            if (!preferences.edit().putString("session", encrypted).commit()) { throw new IOException("无法保存登录状态"); }
        } catch (GeneralSecurityException | JSONException failure) { throw new IOException("无法安全保存登录状态", failure); }
    }
    Session load() {
        String stored = preferences.getString("session", "");
        if (stored.isEmpty()) { return null; }
        try {
            if (stored.length() > 4096) { throw new GeneralSecurityException("Oversized saved session"); }
            String[] parts = stored.split(":", 2);
            if (parts.length != 2) { throw new GeneralSecurityException("Invalid saved session"); }
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            var json = new JSONObject(new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8));
            var session = new Session(json.getString("origin"), json.getString("username"), json.getString("token"), json.getString("expiresAt"));
            if (!session.token().matches("[A-Za-z0-9_-]{43}")
                    || !java.time.Instant.parse(session.expiresAt()).isAfter(java.time.Instant.now())) { clear(); return null; }
            return session;
        } catch (GeneralSecurityException | JSONException | IllegalArgumentException | java.time.DateTimeException | IOException failure) {
            clear(); return null;
        }
    }
    void clear() {
        if (preferences.edit().remove("session").commit()) { return; }
        // If storage refuses the deletion, orphaned ciphertext must not restore an old session.
        try {
            var store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            store.deleteEntry(ALIAS);
        } catch (GeneralSecurityException | IOException failure) {
            throw new IllegalStateException("无法清除本机登录状态", failure);
        }
    }
    private SecretKey key() throws GeneralSecurityException, IOException {
        var store = KeyStore.getInstance("AndroidKeyStore");
        try { store.load(null); }
        catch (java.security.cert.CertificateException failure) { throw new GeneralSecurityException(failure); }
        var existing = store.getKey(ALIAS, null);
        if (existing instanceof SecretKey secret) { return secret; }
        var generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }
}
