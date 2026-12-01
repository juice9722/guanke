package edu.ustc.classroom.web;

import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.AccountNames;
import jakarta.servlet.http.HttpServletRequest;
import edu.ustc.classroom.service.BusinessException;
import java.security.Principal;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AccountController {
    private final AccountService accounts;
    private final AccountNames names;
    public record Credentials(String username, String password, Boolean rememberMe) { }
    public record TeacherInvitation(String invitation) { }
    public record Registration(String username, String realName, String password) { }
    public record TeacherRegistration(String username, String realName, String password, String invitation) { }
    public record PasswordVerification(String currentPassword) { }
    public record PasswordChange(String oldPassword, String newPassword) { }
    public record UsernameCheck(String username) { }
    public AccountController(AccountService accounts, AccountNames names) {
        this.accounts = accounts;
        this.names = names;
    }
    @PostMapping("/api/auth/username-availability")
    AccountNames.Availability available(@RequestBody UsernameCheck input, HttpServletRequest request) {
        return names.check(input == null ? null : input.username(), request.getRemoteAddr());
    }
    @PostMapping("/api/auth/register")
    ResponseEntity<?> register(@RequestBody Registration credentials) {
        try {
            if (credentials.realName() != null) {
                var registered = credentials.username() == null
                        ? accounts.registerRealName(credentials.realName(), credentials.password(), false, null)
                        : accounts.registerNamedUser(credentials.username(), credentials.realName(), credentials.password(), false, null);
                return ResponseEntity.status(201).body(registered);
            }
            accounts.register(credentials.username(), credentials.password());
        } catch (DataIntegrityViolationException conflict) {
            throw new BusinessException(HttpStatus.CONFLICT, "用户名已存在");
        }
        return ResponseEntity.status(201).body(Map.of("message", "注册成功，请登录"));
    }
    @PostMapping("/api/auth/login")
    AccountService.Login login(@RequestBody Credentials credentials) {
        return accounts.login(credentials.username(), credentials.password(), Boolean.TRUE.equals(credentials.rememberMe()));
    }
    @PostMapping("/api/auth/register-teacher")
    ResponseEntity<?> registerTeacher(@RequestBody TeacherRegistration request) {
        try {
            if (request.realName() != null) {
                var registered = request.username() == null
                        ? accounts.registerRealName(request.realName(), request.password(), true, request.invitation())
                        : accounts.registerNamedUser(request.username(), request.realName(), request.password(), true, request.invitation());
                return ResponseEntity.status(201).body(registered);
            }
            accounts.registerTeacher(request.username(), request.password(), request.invitation());
        } catch (DataIntegrityViolationException conflict) {
            throw new BusinessException(HttpStatus.CONFLICT, "用户名已存在");
        }
        return ResponseEntity.status(201).body(Map.of("message", "教师注册成功，请登录"));
    }
    @PostMapping("/api/auth/validate-teacher-invitation")
    Map<String, String> validateTeacherInvitation(@RequestBody TeacherInvitation request) {
        accounts.validateTeacherInvitation(request == null ? null : request.invitation());
        return Map.of("message", "教师邀请码有效");
    }
    @PostMapping("/api/auth/logout")
    Map<String, String> logout(@RequestHeader(value = "Authorization", defaultValue = "") String header) {
        if (header.startsWith("Bearer ")) {
            accounts.logout(header.substring(7));
        }
        return Map.of("message", "已退出");
    }
    @PostMapping({"/ui/me/password/verify", "/api/me/password/verify"})
    Map<String, String> verifyPassword(@RequestBody PasswordVerification request, Principal principal) {
        accounts.verifyCurrentPassword(principal.getName(), request == null ? null : request.currentPassword());
        return Map.of("message", "当前密码验证通过");
    }
    @PostMapping({"/api/me/password", "/ui/me/password"})
    Map<String, String> changePassword(@RequestBody PasswordChange request, Principal principal) {
        accounts.changePassword(principal.getName(), request.oldPassword(), request.newPassword());
        return Map.of("message", "密码已更新，所有旧登录均已失效，请重新登录");
    }
}
