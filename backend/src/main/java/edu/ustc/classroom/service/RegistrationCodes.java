package edu.ustc.classroom.service;

import edu.ustc.classroom.repository.AccountRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistrationCodes {
    private static final Pattern TEACHER_CODE_EDGES = Pattern.compile("^[\\s\\u200B\\uFEFF]+|[\\s\\u200B\\uFEFF]+$",
            Pattern.UNICODE_CHARACTER_CLASS);
    private final JdbcTemplate sql;
    private final AccountRepository accounts;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec teacherKey;
    public enum Role { TEACHER, ADMIN }
    public record Invitation(String id, String issuedBy, Instant createdAt, Instant expiresAt, String status,
                             boolean copyable) { }
    public record Issued(String id, String code, Instant expiresAt) { }
    public RegistrationCodes(JdbcTemplate sql, AccountRepository accounts,
                             @Value("${app.teacher-invitation-key:}") String key) {
        this.sql = sql;
        this.accounts = accounts;
        if (!key.isEmpty() && !key.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalArgumentException("教师邀请码密钥必须为64位十六进制");
        }
        teacherKey = key.isEmpty() ? null : new SecretKeySpec(HexFormat.of().parseHex(key), "HmacSHA256");
    }
    @Transactional
    public Issued issueTeacher(String actor) {
        accounts.lockByUsername(actor).filter(a -> a.isEnabled() && "ADMIN".equals(a.getRole()))
                .orElseThrow(() -> new BusinessException(HttpStatus.FORBIDDEN, "仅管理员可签发教师邀请码"));
        Instant now = Instant.now();
        int active = sql.queryForObject("SELECT COUNT(*) FROM registration_code WHERE target_role='TEACHER' AND issued_by=?"
                + " AND used_at IS NULL AND revoked_at IS NULL AND expires_at>?", Integer.class, actor, Timestamp.from(now));
        if (active >= 20) { throw new BusinessException(HttpStatus.CONFLICT, "有效邀请码已达20个，请先撤销不再使用的码"); }
        String id = UUID.randomUUID().toString();
        String code;
        if (teacherKey == null) {
            byte[] bytes = new byte[12];
            random.nextBytes(bytes);
            code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } else {
            code = teacherCode(id);
        }
        Instant expiry = now.plus(1, ChronoUnit.DAYS);
        sql.update("INSERT INTO registration_code (id,digest,target_role,issued_by,created_at,expires_at)"
                + " VALUES (?,?,'TEACHER',?,?,?)", id, digest(code), actor, Timestamp.from(now), Timestamp.from(expiry));
        return new Issued(id, code, expiry);
    }
    public List<Invitation> teachers(String actor) {
        Instant now = Instant.now();
        return sql.query("SELECT id,digest,issued_by,created_at,expires_at,used_at,revoked_at FROM registration_code"
                + " WHERE target_role='TEACHER' ORDER BY (used_at IS NULL AND revoked_at IS NULL AND expires_at>?) DESC,"
                + " created_at DESC,id LIMIT 50", (row, index) -> {
                    Instant expiry = row.getTimestamp("expires_at").toInstant();
                    String status = row.getTimestamp("used_at") != null ? "USED" : row.getTimestamp("revoked_at") != null
                            ? "REVOKED" : expiry.isAfter(now) ? "ACTIVE" : "EXPIRED";
                    String id = row.getString("id");
                    String issuer = row.getString("issued_by");
                    boolean copyable = "ACTIVE".equals(status) && actor.equals(issuer)
                            && teacherKey != null && digest(teacherCode(id)).equals(row.getString("digest"));
                    return new Invitation(id, issuer, row.getTimestamp("created_at").toInstant(), expiry, status, copyable);
                }, Timestamp.from(now));
    }
    public Issued revealTeacher(String actor, String id) {
        if (teacherKey == null) { throw unavailable(); }
        String code = teacherCode(id);
        return sql.query("SELECT expires_at FROM registration_code WHERE id=? AND digest=? AND target_role='TEACHER'"
                        + " AND issued_by=? AND used_at IS NULL AND revoked_at IS NULL AND expires_at>?",
                (row, index) -> new Issued(id, code, row.getTimestamp("expires_at").toInstant()),
                id, digest(code), actor, Timestamp.from(Instant.now())).stream().findFirst()
                .orElseThrow(RegistrationCodes::unavailable);
    }
    private static BusinessException unavailable() {
        return new BusinessException(HttpStatus.CONFLICT, "此邀请码无法再次查看，请刷新列表");
    }
    // The application key lets the issuer retrieve a code while the database holds only a digest.
    private String teacherCode(String id) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(teacherKey);
            byte[] bytes = mac.doFinal(("teacher-invitation:" + id).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(bytes, 12));
        } catch (java.security.GeneralSecurityException impossible) { throw new IllegalStateException(impossible); }
    }
    public void revokeTeacher(String id) {
        Timestamp now = Timestamp.from(Instant.now());
        int changed = sql.update("UPDATE registration_code SET revoked_at=? WHERE id=? AND target_role='TEACHER'"
                + " AND used_at IS NULL AND revoked_at IS NULL AND expires_at>?", now, id, now);
        if (changed == 0) { throw new BusinessException(HttpStatus.CONFLICT, "此邀请码已不可用，请刷新列表"); }
    }
    public void verify(Role role, String code) {
        String normalized = normalize(role, code);
        if (!validShape(normalized) || sql.queryForObject("SELECT COUNT(*) FROM registration_code WHERE digest=? AND target_role=?"
                + " AND used_at IS NULL AND revoked_at IS NULL AND expires_at>?", Integer.class,
                digest(normalized), role.name(), Timestamp.from(Instant.now())) != 1) {
            throw invalid(role);
        }
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(Role role, String code) {
        String normalized = normalize(role, code);
        if (!validShape(normalized)) { throw invalid(role); }
        Timestamp now = Timestamp.from(Instant.now());
        int changed = sql.update("UPDATE registration_code SET used_at=? WHERE digest=? AND target_role=?"
                + " AND used_at IS NULL AND revoked_at IS NULL AND expires_at>?", now, digest(normalized), role.name(), now);
        if (changed == 0) { throw invalid(role); }
    }
    private static String normalize(Role role, String code) {
        if (code == null || code.length() > 256) { return null; }
        return role == Role.TEACHER ? TEACHER_CODE_EDGES.matcher(code).replaceAll("") : code;
    }
    private static boolean validShape(String code) {
        return code != null && code.matches("[A-Za-z0-9_-]{16,64}");
    }
    private static BusinessException invalid(Role role) {
        return new BusinessException(HttpStatus.FORBIDDEN, role == Role.TEACHER
                ? "教师邀请码无效或已失效，请联系管理员获取新码" : "管理员注册码无效或已失效，请联系部署人员获取新码");
    }
    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
