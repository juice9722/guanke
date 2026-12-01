package edu.ustc.classroom.web;

import edu.ustc.classroom.service.AccountClosure;
import java.security.Principal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AccountClosureController {
    private final AccountClosure closure;
    public AccountClosureController(AccountClosure closure) { this.closure = closure; }
    public record Confirmation(String password, Boolean confirmed) { }
    @PostMapping({"/api/me/closure", "/ui/me/closure"})
    AccountClosure.Receipt request(@RequestBody Confirmation input, Principal principal, jakarta.servlet.http.HttpServletRequest request) {
        var receipt = closure.request(principal.getName(), input.password(), input.confirmed());
        var session = request.getSession(false);
        if (session != null) { session.invalidate(); }
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        return receipt;
    }
    @GetMapping("/api/auth/closure-status/{id}")
    AccountClosure.Receipt status(@PathVariable String id) { return closure.status(id); }
}
