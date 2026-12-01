package edu.ustc.classroom.service;

import edu.ustc.classroom.repository.AccountRepository;
import edu.ustc.classroom.repository.TokenRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountRecovery {
    private final AccountService authentication;
    private final AccountRepository accounts;
    private final TokenRepository tokens;
    private final PasswordEncoder encoder;
    private final JdbcTemplate sql;
    public AccountRecovery(AccountService authentication, AccountRepository accounts, TokenRepository tokens,
                           PasswordEncoder encoder, JdbcTemplate sql) {
        this.authentication = authentication;
        this.accounts = accounts;
        this.tokens = tokens;
        this.encoder = encoder;
        this.sql = sql;
    }
    @Transactional
    public void reset(String actor, String subject, String operatorPassword, String temporaryPassword, Boolean identityConfirmed) {
        var operator = accounts.lockByUsername(actor).filter(a -> a.isEnabled() && "ADMIN".equals(a.getRole()))
                .orElseThrow(() -> new BusinessException(HttpStatus.FORBIDDEN, "仅管理员可重置密码"));
        authentication.verifyCurrentPassword(operator.getUsername(), operatorPassword);
        if (!Boolean.TRUE.equals(identityConfirmed)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "请先核对账号本人的身份");
        }
        var account = accounts.lockByUsername(subject).orElseThrow(
                () -> new BusinessException(HttpStatus.NOT_FOUND, "账号不存在"));
        if (account.getClosedAt() != null) { throw new BusinessException(HttpStatus.CONFLICT, "注销中的账号不能重置密码"); }
        if ("ADMIN".equals(account.getRole())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "管理员账号不能通过此入口重置");
        }
        authentication.validateNewPassword(subject, temporaryPassword);
        account.setPasswordHash(encoder.encode(temporaryPassword));
        account.setPasswordChangeRequired(true);
        account.setCredentialVersion(account.getCredentialVersion() + 1);
        tokens.deleteByUsername(subject);
        sql.update("INSERT INTO account_audit(id,actor,subject,action,created_at) VALUES (?,?,?,?,?)",
                UUID.randomUUID().toString(), actor, subject, "PASSWORD_RESET", Timestamp.from(Instant.now()));
    }
}
