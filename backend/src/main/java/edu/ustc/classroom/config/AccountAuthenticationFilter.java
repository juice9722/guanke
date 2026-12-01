package edu.ustc.classroom.config;

import edu.ustc.classroom.service.AccountPrincipal;
import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.BusinessException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public class AccountAuthenticationFilter extends OncePerRequestFilter {
    private final AccountService accounts;
    private final boolean api;
    public AccountAuthenticationFilter(AccountService accounts, boolean api) {
        this.accounts = accounts;
        this.api = api;
    }
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        var context = SecurityContextHolder.getContext();
        if (api) {
            String header = request.getHeader("Authorization");
            if (header != null && header.startsWith("Bearer ")) {
                try {
                    var principal = accounts.authenticateToken(header.substring(7));
                    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            principal, null, principal.getAuthorities()));
                } catch (BusinessException exception) {
                    response.sendError(401, "Session expired");
                    return;
                } catch (org.springframework.dao.DataAccessException unavailable) {
                    response.sendError(503, "Account service unavailable");
                    return;
                }
            }
        } else if (context.getAuthentication() != null
                && context.getAuthentication().getPrincipal() instanceof AccountPrincipal principal
                && !accounts.isCurrent(principal)) {
            SecurityContextHolder.clearContext();
            var session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            response.sendRedirect("ADMIN".equals(principal.role()) ? "/admin/login?expired" : "/login?expired");
            return;
        }
        chain.doFilter(request, response);
    }
}
