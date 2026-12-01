package edu.ustc.classroom;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class RegistrationFixtures {
    private RegistrationFixtures() { }
    static String issue(JdbcTemplate sql, String role) {
        return issue(sql, role, Instant.now().plusSeconds(3600));
    }
    static String issue(JdbcTemplate sql, String role, Instant expiry) {
        String id = UUID.randomUUID().toString();
        String code = id.replace("-", "");
        sql.update("INSERT INTO registration_code(id,digest,target_role,issued_by,created_at,expires_at) VALUES (?,?,?,?,?,?)",
                id, digest(code), role, "test-fixture", Timestamp.from(Instant.now()), Timestamp.from(expiry));
        return code;
    }
    private static String digest(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
