package edu.ustc.classroom.config;

import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.LoginThrottle;
import java.util.concurrent.Semaphore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.http.HttpMethod;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    private final Semaphore authenticationSlots = new Semaphore(4);
    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    @Order(1)
    SecurityFilterChain apiSecurity(HttpSecurity http, AccountService accounts, edu.ustc.classroom.service.AccountActions actions) throws Exception {
        // API credentials are sent explicitly; browser session cookies cannot authorize API writes.
        return http.securityMatcher("/api/**")
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(c -> c.disable())
                .addFilterBefore(new AccountAuthenticationFilter(accounts, true),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new AuthWorkLimitFilter(authenticationSlots),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new PasswordRenewalFilter(), org.springframework.security.web.authentication.www.BasicAuthenticationFilter.class)
                .addFilterAfter(new AccountActionsFilter(actions, accounts), PasswordRenewalFilter.class)
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/register-teacher",
                                "/api/auth/validate-teacher-invitation", "/api/auth/login", "/api/auth/username-availability").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/closure-status/*").permitAll()
                        .requestMatchers("/api/auth/**", "/api/me", "/api/me/**").authenticated()
                        .requestMatchers("/api/users/**").hasRole("ADMIN")
                        .requestMatchers("/api/teaching/statistics/**").hasAnyRole("TEACHER", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/planning/lessons/*/context").hasAnyRole("STUDENT", "TEACHER")
                        .requestMatchers("/api/teaching/**").hasAnyRole("STUDENT", "TEACHER")
                        .requestMatchers("/api/classrooms/*/feedback").hasAnyRole("STUDENT", "TEACHER")
                        .requestMatchers("/api/classrooms/**", "/api/tasks/**").hasRole("TEACHER")
                        .anyRequest().hasAnyRole("TEACHER", "ADMIN"))
                .httpBasic(b -> b.authenticationEntryPoint((request, response, exception) ->
                        response.sendError(exception instanceof AuthenticationServiceException ? 503 : 401)))
                .build();
    }

    @Bean
    SecurityFilterChain webSecurity(HttpSecurity http, AccountService accounts, LoginThrottle throttle,
                                    edu.ustc.classroom.service.AccountActions actions) throws Exception {
        return http.authorizeHttpRequests(a -> a
                        .requestMatchers("/login", "/register", "/register/**", "/teacher/login", "/teacher/register",
                                "/admin/login", "/admin/register", "/admin/register/**",
                                "/style.css", "/password-feedback.js", "/register-name.js", "/closure-status.js", "/auth-tools.js", "/vendor/**", "/assets/tabler/1.5.0/**", "/studio.css", "/webjars/echarts/**", "/actuator/health", "/error").permitAll()
                        .requestMatchers("/", "/account", "/account.js", "/ui/me", "/ui/me/**").hasAnyRole("TEACHER", "ADMIN")
                        .requestMatchers("/ui/teaching/join").denyAll()
                        .requestMatchers("/studio", "/studio.js", "/ui/teaching/groups/**",
                                "/ui/teaching/lessons/**").hasRole("TEACHER")
                        .requestMatchers("/analysis", "/dashboard.js", "/ui/classrooms/**", "/ui/tasks/**").hasRole("TEACHER")
                        .requestMatchers("/admin", "/statistics", "/statistics.js", "/users", "/users.js",
                                "/ui/admin/**", "/ui/users/**", "/ui/teaching/statistics/**").hasRole("ADMIN")
                        .anyRequest().hasAnyRole("TEACHER", "ADMIN"))
                .addFilterBefore(new AccountAuthenticationFilter(accounts, false),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new AuthWorkLimitFilter(authenticationSlots),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new PasswordRenewalFilter(), org.springframework.security.web.authentication.www.BasicAuthenticationFilter.class)
                .addFilterAfter(new AccountActionsFilter(actions, accounts), PasswordRenewalFilter.class)
                .formLogin(f -> f.loginPage("/login")
                        .failureHandler((request, response, exception) -> {
                            if (exception instanceof AuthenticationServiceException) {
                                response.sendError(503);
                            } else {
                                if (exception instanceof org.springframework.security.core.AuthenticationException) {
                                    throttle.recordFailure(request.getParameter("username"));
                                }
                                String entry = request.getParameter("entry");
                                response.sendRedirect("admin".equals(entry) ? "/admin/login?error" : "/login?error");
                            }
                        })
                        .successHandler((request, response, auth) -> {
                            throttle.recordSuccess(auth.getName());
                            boolean administrator = auth.getAuthorities().stream()
                                    .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
                            boolean adminEntry = "admin".equals(request.getParameter("entry"));
                            boolean student = auth.getAuthorities().stream()
                                    .anyMatch(a -> a.getAuthority().equals("ROLE_STUDENT"));
                            if (student && !adminEntry) {
                                new SecurityContextLogoutHandler().logout(request, response, auth);
                                response.sendRedirect("/login?error");
                                return;
                            }
                            if (administrator != adminEntry) {
                                new SecurityContextLogoutHandler().logout(request, response, auth);
                                response.sendRedirect(adminEntry ? "/admin/login?role-error" : "/login?role-error");
                                return;
                            }
                            boolean renewal = auth.getPrincipal() instanceof edu.ustc.classroom.service.AccountPrincipal principal
                                    && principal.passwordChangeRequired();
                            response.sendRedirect(renewal ? "/account?password-required" : administrator ? "/users" : "/studio");
                        }))
                .logout(l -> l.logoutSuccessHandler((request, response, auth) ->
                        response.sendRedirect(auth != null && auth.getAuthorities().stream()
                                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")) ? "/admin/login?logout"
                                : "/login?logout"))).build();
    }
}
