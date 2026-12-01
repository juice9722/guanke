package edu.ustc.classroom.config;

import edu.ustc.classroom.service.AccountActions;
import edu.ustc.classroom.service.AccountPrincipal;
import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.BusinessException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public class AccountActionsFilter extends OncePerRequestFilter {
    private final AccountActions actions;
    private final AccountService accounts;
    public AccountActionsFilter(AccountActions actions, AccountService accounts) {
        this.actions = actions;
        this.accounts = accounts;
    }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                              FilterChain chain) throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AccountPrincipal principal)) {
            chain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean closing = "POST".equals(request.getMethod()) && (path.equals("/api/me/closure") || path.equals("/ui/me/closure"));
        try (var permit = actions.enter(principal.username(), closing)) {
            if (!accounts.isCurrent(principal)) {
                response.sendError(401);
                return;
            }
            chain.doFilter(request, response);
        } catch (BusinessException busy) {
            response.setStatus(busy.status().value());
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"message\":\"账号仍有操作正在完成，请稍后重试\"}");
        } catch (org.springframework.dao.DataAccessException unavailable) {
            response.sendError(503, "Account service unavailable");
        }
    }
}
