package edu.ustc.classroom.service;

import edu.ustc.classroom.domain.AccessToken;
import edu.ustc.classroom.domain.UserAccount;
import edu.ustc.classroom.repository.AccountRepository;
import edu.ustc.classroom.repository.TokenRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService implements UserDetailsService {
    private static final Set<String> COMMON_PASSWORDS = Set.of(
            "password", "password123", "12345678", "123456789", "qwerty123", "admin123", "abcdefgh");
    private final AccountRepository accounts;
    private final TokenRepository tokens;
    private final PasswordEncoder encoder;
    private final SecureRandom random = new SecureRandom();
    private final String dummyPassword;
    private final RegistrationCodes invitations;
    private final LoginThrottle throttle;
    public record Login(String token, String username, String role, Instant expiresAt, String realName,
                        boolean passwordChangeRequired) { }
    public record Registration(String username, String realName, String message) { }
    @Transactional
    public Registration registerRealName(String realName, String password, boolean teacher, String invitation) {
        String name = validateRealName(realName);
        byte[] bytes = new byte[8];
        random.nextBytes(bytes);
        String login = (teacher ? "t" : "s") + HexFormat.of().formatHex(bytes);
        if (teacher) { invitations.consume(RegistrationCodes.Role.TEACHER, invitation); }
        create(login, password, teacher ? "TEACHER" : "STUDENT", false);
        accounts.findById(login).orElseThrow().setRealName(name);
        return new Registration(login, name, "注册成功，请保存登录账号");
    }
    @Transactional
    public Registration registerNamedUser(String username, String realName, String password,
                                          boolean teacher, String invitation) {
        String login = normalizeRegistration(username);
        String name = validateRealName(realName);
        if (teacher) { invitations.consume(RegistrationCodes.Role.TEACHER, invitation); }
        create(login, password, teacher ? "TEACHER" : "STUDENT", false);
        accounts.findById(login).orElseThrow().setRealName(name);
        return new Registration(login, name, "注册成功");
    }
    private String validateRealName(String realName) {
        String name = realName == null ? "" : realName.strip();
        if (name.isBlank() || name.length() > 40 || !name.matches("[\\p{L}\\p{M} ·.'-]+")) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "请输入真实姓名，最多40字");
        }
        return name;
    }
    public String displayName(String username) {
        return accounts.findById(username).map(UserAccount::getRealName).orElse(username);
    }
    public AccountService(AccountRepository accounts, TokenRepository tokens, PasswordEncoder encoder,
                          LoginThrottle throttle, RegistrationCodes invitations) {
        this.accounts = accounts;
        this.tokens = tokens;
        this.encoder = encoder;
        this.throttle = throttle;
        dummyPassword = encoder.encode("unavailable-account-password");
        this.invitations = invitations;
    }
    @Transactional
    public void register(String username, String password) {
        create(normalizeRegistration(username), password, "STUDENT", false);
    }
    @Transactional
    public void registerTeacher(String username, String password, String invitation) {
        String login = normalizeRegistration(username);
        invitations.consume(RegistrationCodes.Role.TEACHER, invitation);
        create(login, password, "TEACHER", false);
    }
    public void validateTeacherInvitation(String invitation) {
        invitations.verify(RegistrationCodes.Role.TEACHER, invitation);
    }
    @Transactional
    public void registerAdministrator(String username, String password, String invitation) {
        String login = normalizeRegistration(username);
        invitations.consume(RegistrationCodes.Role.ADMIN, invitation);
        create(login, password, "ADMIN", false);
    }
    public void validateAdminInvitation(String invitation) {
        invitations.verify(RegistrationCodes.Role.ADMIN, invitation);
    }
    @Transactional
    public void bootstrap(String username, String password, String role) {
        if (!accounts.existsById(username) && !accounts.isRetired(retiredLoginDigest(username))) {
            create(username, password, role, true);
        }
    }
    private void create(String username, String password, String role, boolean bootstrap) {
        if (bootstrap) { validatePassword(password); }
        else { validateNewPassword(username, password); }
        if (accounts.existsById(username) || accounts.isRetired(retiredLoginDigest(username))) {
            throw new BusinessException(HttpStatus.CONFLICT, "用户名已存在");
        }
        var account = new UserAccount();
        account.setUsername(username);
        account.setPasswordHash(encoder.encode(password));
        account.setRole(role);
        account.setCreatedAt(Instant.now());
        // Flush the unique constraint inside this transaction; the boundary maps races to 409.
        accounts.saveAndFlush(account);
    }
    @Override
    @Transactional(readOnly = true)
    public AccountPrincipal loadUserByUsername(String username) {
        // Reached through form login and HTTP Basic; a throttled username fails before password verification.
        throttle.requireReady(username);
        var account = accounts.findById(username).filter(UserAccount::isEnabled).orElseThrow(
                () -> new UsernameNotFoundException("账号或密码错误"));
        return principal(account);
    }
    @Transactional
    public Login login(String username, String password) {
        return login(username, password, false);
    }
    @Transactional
    public Login login(String username, String password, boolean rememberMe) {
        String name = normalize(username);
        throttle.requireReady(name);
        validatePassword(password);
        var account = accounts.lockByUsername(name).orElse(null);
        boolean matched = encoder.matches(password, account == null ? dummyPassword : account.getPasswordHash());
        if (account == null || !matched || !account.isEnabled()) {
            throttle.recordFailure(name);
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "账号或密码错误");
        }
        throttle.recordSuccess(name);
        Instant now = Instant.now();
        tokens.deleteByUsernameAndExpiresAtBefore(name, now);
        if (tokens.countByUsername(name) >= 8) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "登录设备已达上限，请退出旧设备或修改密码");
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var token = new AccessToken();
        token.setDigest(digest(secret));
        token.setUsername(name);
        token.setExpiresAt(rememberMe && !account.isPasswordChangeRequired()
                ? now.plus(7, ChronoUnit.DAYS) : now.plus(8, ChronoUnit.HOURS));
        tokens.save(token);
        return new Login(secret, name, account.getRole(), token.getExpiresAt(), account.getRealName(), account.isPasswordChangeRequired());
    }
    @Transactional(readOnly = true)
    public AccountPrincipal authenticateToken(String secret) {
        if (secret == null || !secret.matches("[A-Za-z0-9_-]{43}")) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "登录已失效");
        }
        return tokens.findActiveAccount(digest(secret), Instant.now()).filter(UserAccount::isEnabled).map(this::principal)
                .orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "登录已失效"));
    }
    @Transactional
    public void logout(String secret) {
        if (secret != null && secret.length() == 43) {
            tokens.deleteById(digest(secret));
        }
    }
    @Transactional(readOnly = true)
    public void verifyCurrentPassword(String username, String password) {
        var account = accounts.findById(username).orElseThrow(
                () -> new BusinessException(HttpStatus.UNAUTHORIZED, "账号不存在"));
        requireCurrentPassword(username, password, account);
    }
    private void requireCurrentPassword(String username, String password, UserAccount account) {
        // Verification grants no capability; the final write rechecks under the account lock.
        String key = "password:" + username;
        throttle.requireReady(key);
        boolean validShape = password != null && password.length() >= 8 && password.length() <= 64
                && password.getBytes(StandardCharsets.UTF_8).length <= 72;
        if (!validShape || !encoder.matches(password, account.getPasswordHash())) {
            throttle.recordFailure(key);
            throw new BusinessException(HttpStatus.BAD_REQUEST, "当前密码错误，请重新输入");
        }
        throttle.recordSuccess(key);
    }
    @Transactional
    public void changePassword(String username, String oldPassword, String newPassword) {
        var account = accounts.lockByUsername(username).orElseThrow(
                () -> new BusinessException(HttpStatus.UNAUTHORIZED, "账号不存在"));
        requireCurrentPassword(username, oldPassword, account);
        validateNewPassword(username, newPassword);
        if (encoder.matches(newPassword, account.getPasswordHash())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "新密码不能与旧密码相同");
        }
        account.setPasswordHash(encoder.encode(newPassword));
        account.setPasswordChangeRequired(false);
        account.setCredentialVersion(account.getCredentialVersion() + 1);
        accounts.save(account);
        tokens.deleteByUsername(username);
    }
    public boolean isCurrent(AccountPrincipal principal) {
        return accounts.findById(principal.username())
                .map(account -> account.isEnabled() && account.getCredentialVersion() == principal.version()).orElse(false);
    }
    private AccountPrincipal principal(UserAccount account) {
        return new AccountPrincipal(account.getUsername(), account.getPasswordHash(),
                account.getRole(), account.getCredentialVersion(), account.isPasswordChangeRequired());
    }
    private String normalize(String username) {
        String value = username == null ? "" : username.strip().toLowerCase(Locale.ROOT);
        if (!value.matches("[a-z0-9][a-z0-9_.-]{2,39}")) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "用户名为3–40位小写字母、数字、点、短横线或下划线");
        }
        return value;
    }
    private String normalizeRegistration(String username) {
        String value = username == null ? "" : username.strip();
        if (!value.matches("[a-z0-9][a-z0-9_.-]{2,39}")) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "用户名为3–40位小写字母、数字、点、短横线或下划线");
        }
        return value;
    }
    private void validatePassword(String password) {
        if (password == null || password.length() < 8 || password.length() > 64
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "密码为8–64个字符，UTF-8编码不超过72字节");
        }
    }
    void validateNewPassword(String username, String password) {
        if (password == null || password.length() < 8 || password.length() > 16) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "新密码需为8–16位");
        }
        boolean letters = password.codePoints().anyMatch(Character::isLetter);
        boolean digits = password.codePoints().anyMatch(Character::isDigit);
        boolean symbols = password.codePoints().anyMatch(codePoint -> !Character.isLetterOrDigit(codePoint));
        if ((letters ? 1 : 0) + (digits ? 1 : 0) + (symbols ? 1 : 0) < 2) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "新密码需包含字母、数字、符号中的至少两类");
        }
        String folded = password.toLowerCase(Locale.ROOT);
        if (COMMON_PASSWORDS.contains(folded) || folded.equals(username)
                || password.chars().distinct().limit(2).count() < 2) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "密码过于简单，请换一个密码");
        }
    }
    private String digest(String secret) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(secret.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
    public static String retiredLoginDigest(String username) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(("retired-login:" + username).getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
