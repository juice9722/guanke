package edu.ustc.classroom.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import org.springframework.web.filter.OncePerRequestFilter;

public class AuthWorkLimitFilter extends OncePerRequestFilter {
    private final Semaphore slots;
    // A single source cannot monopolize the shared authentication slots with slow requests.
    private static final int MAX_PER_ADDRESS = 2;
    private final Map<String, Integer> inFlight = new ConcurrentHashMap<>();
    private static final Set<String> PATHS = Set.of("/api/auth/register", "/api/auth/register-teacher",
            "/api/auth/validate-teacher-invitation", "/api/auth/login",
            "/api/me/password/verify", "/api/me/password", "/ui/me/password", "/ui/me/password/verify", "/api/me/closure", "/ui/me/closure", "/api/users", "/ui/users", "/register/account",
            "/register/teacher-invitation", "/admin/register", "/admin/register/invitation",
            "/admin/register/account", "/login");
    public AuthWorkLimitFilter(Semaphore slots) { this.slots = slots; }
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean reset = path.matches("/(api|ui)/users/[a-z0-9_.-]{3,40}/password-reset")
                || path.matches("/(api|ui)/users/closures/[a-f0-9-]{36}/retry");
        if (!request.getMethod().equals("POST") || !PATHS.contains(path) && !reset) {
            chain.doFilter(request, response);
            return;
        }
        String source = request.getRemoteAddr();
        if (!reserve(source)) {
            response.setHeader("Retry-After", "2");
            response.sendError(429, "Authentication busy; retry later");
            return;
        }
        boolean acquired = false;
        try {
            if (!slots.tryAcquire()) {
                response.setHeader("Retry-After", "2");
                response.sendError(429, "Authentication busy; retry later");
                return;
            }
            acquired = true;
            chain.doFilter(request, response);
        } finally {
            if (acquired) { slots.release(); }
            release(source);
        }
    }
    private boolean reserve(String source) {
        boolean[] reserved = {false};
        inFlight.compute(source, (address, count) -> {
            if (count != null && count >= MAX_PER_ADDRESS) { return count; }
            reserved[0] = true;
            return count == null ? 1 : count + 1;
        });
        return reserved[0];
    }
    private void release(String source) {
        inFlight.computeIfPresent(source, (address, count) -> count <= 1 ? null : count - 1);
    }
}
