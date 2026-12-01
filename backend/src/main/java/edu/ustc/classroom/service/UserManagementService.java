package edu.ustc.classroom.service;

import edu.ustc.classroom.repository.AccountRepository;
import edu.ustc.classroom.repository.TokenRepository;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserManagementService {
    private final AccountRepository accounts;
    private final TokenRepository tokens;
    public record UserView(String username, String realName, String role, boolean enabled, Instant createdAt) { }
    public record UserPage(List<UserView> items, int page, int totalPages, long totalElements) { }
    public UserManagementService(AccountRepository accounts, TokenRepository tokens) {
        this.accounts = accounts;
        this.tokens = tokens;
    }
    @Transactional(readOnly = true)
    public UserPage list(String query, int page) {
        if (query == null || query.length() > 40 || page < 0 || page > 10000) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "搜索词最多40字，页码为0–10000");
        }
        var users = accounts.findByUsernameContainingIgnoreCase(query.strip(),
                PageRequest.of(page, 20, Sort.by("username")));
        return new UserPage(users.stream().map(account -> new UserView(account.getUsername(),
                account.registeredRealName(), account.getRole(), account.isEnabled(), account.getCreatedAt())).toList(),
                page, users.getTotalPages(), users.getTotalElements());
    }
    @Transactional
    public void setEnabled(String username, Boolean enabled) {
        if (enabled == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "必须明确指定账号状态");
        }
        var account = accounts.lockByUsername(username).orElseThrow(
                () -> new BusinessException(HttpStatus.NOT_FOUND, "账号不存在"));
        if (account.getClosedAt() != null) { throw new BusinessException(HttpStatus.CONFLICT, "注销中的账号不能重新启用"); }
        if (!List.of("STUDENT", "TEACHER").contains(account.getRole())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "不能在此更改管理员账号状态");
        }
        if (account.isEnabled() == enabled) {
            return;
        }
        account.setEnabled(enabled);
        account.setCredentialVersion(account.getCredentialVersion() + 1);
        accounts.save(account);
        tokens.deleteByUsername(username);
    }
}
