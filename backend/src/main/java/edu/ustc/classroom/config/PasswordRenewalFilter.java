package edu.ustc.classroom.config;

import edu.ustc.classroom.service.AccountPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public class PasswordRenewalFilter extends OncePerRequestFilter {
    private static final Set<String> ALLOWED = Set.of("/api/me", "/ui/me", "/api/me/password", "/ui/me/password",
            "/api/me/password/verify", "/ui/me/password/verify", "/api/auth/logout", "/logout", "/account",
            "/account.js", "/password-feedback.js", "/style.css", "/workspace.css", "/studio.css", "/error");
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                              FilterChain chain) throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (authentication != null && authentication.getPrincipal() instanceof AccountPrincipal principal
                && principal.passwordChangeRequired() && !ALLOWED.contains(path)
                && !path.startsWith("/vendor/")) {
            if (path.startsWith("/api/") || path.startsWith("/ui/")) {
                response.setStatus(403);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write("{\"message\":\"请先修改管理员重置的临时密码\",\"code\":\"PASSWORD_CHANGE_REQUIRED\"}");
            } else { response.sendRedirect("/account?password-required"); }
            return;
        }
        chain.doFilter(request, response);
    }
}
