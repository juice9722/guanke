package edu.ustc.classroom.web;

import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.RegistrationCodes;
import edu.ustc.classroom.service.UserManagementService;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/api/users", "/ui/users"})
@PreAuthorize("hasRole('ADMIN')")
public class UserManagementController {
    private final UserManagementService users;
    private final AccountService accounts;
    private final edu.ustc.classroom.service.AccountRecovery recovery;
    private final edu.ustc.classroom.service.AccountClosure closure;
    private final RegistrationCodes invitations;
    public record AccountState(Boolean enabled) { }
    public record NewStudent(String username, String password) { }
    public record PasswordReset(String operatorPassword, String temporaryPassword, Boolean identityConfirmed) { }
    public UserManagementController(UserManagementService users, AccountService accounts,
                                    edu.ustc.classroom.service.AccountRecovery recovery,
                                    edu.ustc.classroom.service.AccountClosure closure, RegistrationCodes invitations) {
        this.users = users;
        this.accounts = accounts;
        this.recovery = recovery;
        this.closure = closure;
        this.invitations = invitations;
    }
    @GetMapping("/teacher-invitations")
    List<RegistrationCodes.Invitation> teacherInvitations(Principal actor) { return invitations.teachers(actor.getName()); }

    @PostMapping("/teacher-invitations")
    ResponseEntity<RegistrationCodes.Issued> issueTeacherInvitation(Principal actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(invitations.issueTeacher(actor.getName()));
    }

    @PostMapping("/teacher-invitations/{id}/reveal")
    ResponseEntity<RegistrationCodes.Issued> revealTeacherInvitation(@PathVariable UUID id, Principal actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(invitations.revealTeacher(actor.getName(), id.toString()));
    }

    @PostMapping("/teacher-invitations/{id}/revoke")
    Map<String, String> revokeTeacherInvitation(@PathVariable UUID id) {
        invitations.revokeTeacher(id.toString());
        return Map.of("status", "revoked");
    }
    public record CleanupRetry(String operatorPassword) { }
    @PostMapping("/closures/{id}/retry")
    edu.ustc.classroom.service.AccountClosure.Receipt retry(@PathVariable String id, @RequestBody CleanupRetry input,
                                                         java.security.Principal actor) {
        return closure.retry(actor.getName(), input.operatorPassword(), id);
    }
    @PostMapping("/{username}/password-reset")
    Map<String, String> reset(@PathVariable String username, @RequestBody PasswordReset request, java.security.Principal actor) {
        recovery.reset(actor.getName(), username, request.operatorPassword(), request.temporaryPassword(), request.identityConfirmed());
        return Map.of("message", "密码已重置；本人登录后须修改临时密码");
    }
    @GetMapping
    UserManagementService.UserPage list(@RequestParam(defaultValue = "") String query,
                                        @RequestParam(defaultValue = "0") int page) {
        return users.list(query, page);
    }
    @PostMapping
    Map<String, String> create(@RequestBody NewStudent request) {
        accounts.register(request.username(), request.password());
        return Map.of("status", "created");
    }
    @PostMapping("/{username}/state")
    Map<String, String> state(@PathVariable String username, @RequestBody AccountState state) {
        users.setEnabled(username, state.enabled());
        return Map.of("status", "updated");
    }
}
