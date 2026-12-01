package edu.ustc.classroom.web;

import edu.ustc.classroom.service.AccountService;
import edu.ustc.classroom.service.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class WebController {
    private static final String REGISTRATION_ROLE = "registrationRole";
    private static final String TEACHER_INVITATION = "teacherInvitation";
    private static final String ADMIN_INVITATION = "adminInvitation";
    private final AccountService accounts;
    private final String supportEmail;

    public WebController(AccountService accounts, @Value("${app.support-email:}") String supportEmail) {
        this.accounts = accounts;
        this.supportEmail = supportEmail.trim();
        if (!this.supportEmail.isEmpty() && (this.supportEmail.length() > 254
                || !this.supportEmail.matches("[A-Za-z0-9._+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+"))) {
            throw new IllegalArgumentException("Support email must be one valid address");
        }
    }

    @ModelAttribute("supportEmail")
    String supportEmail() { return supportEmail; }

    @GetMapping("/")
    String index(Authentication authentication) {
        boolean administrator = authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
        return administrator ? "redirect:/users" : "redirect:/studio";
    }

    @GetMapping("/studio")
    String studio() { return "studio"; }

    @GetMapping("/admin")
    String admin() { return "redirect:/users"; }

    @GetMapping("/statistics")
    String statistics() { return "redirect:/combined-statistics"; }

    @GetMapping("/combined-statistics")
    String combinedStatistics(Authentication authentication, Model model) {
        boolean administrator = authentication.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        model.addAttribute("audience", administrator ? "admin" : "teacher");
        return "combined-statistics";
    }

    @GetMapping("/admin/login")
    String adminLogin(@RequestParam(required = false) String logout, Model model) {
        model.addAttribute("admin", true);
        return logout == null ? "login" : "logged-out";
    }

    @GetMapping("/admin/register")
    String adminRegister(HttpSession session, Model model) {
        clearRegistration(session);
        model.addAttribute("stage", "ADMIN_INVITATION");
        return "register";
    }

    @PostMapping("/admin/register/invitation")
    String verifyAdminInvitation(@RequestParam String invitation, HttpServletRequest request, Model model) {
        clearRegistration(request.getSession());
        try {
            accounts.validateAdminInvitation(invitation);
            request.changeSessionId();
            request.getSession().setAttribute(REGISTRATION_ROLE, "ADMIN");
            request.getSession().setAttribute(ADMIN_INVITATION, invitation);
            return "redirect:/admin/register/account";
        } catch (BusinessException exception) {
            model.addAttribute("stage", "ADMIN_INVITATION");
            model.addAttribute("error", exception.getMessage());
            return "register";
        }
    }

    @GetMapping("/admin/register/account")
    String adminRegistrationAccount(HttpSession session, Model model) {
        if (!hasAdminInvitation(session)) { return "redirect:/admin/register"; }
        model.addAttribute("stage", "ADMIN_ACCOUNT");
        return "register";
    }

    @PostMapping({"/admin/register", "/admin/register/account"})
    String adminRegister(@RequestParam String username, @RequestParam String password,
                         @RequestParam String confirmPassword, HttpSession session, Model model) {
        if (!hasAdminInvitation(session)) { return "redirect:/admin/register"; }
        model.addAttribute("stage", "ADMIN_ACCOUNT");
        if (!password.equals(confirmPassword)) {
            model.addAttribute("error", "两次输入的密码不一致");
            return "register";
        }
        try {
            accounts.registerAdministrator(username, password, (String) session.getAttribute(ADMIN_INVITATION));
            clearRegistration(session);
            return "redirect:/admin/login?registered";
        } catch (BusinessException exception) {
            model.addAttribute("error", exception.getMessage());
        } catch (DataIntegrityViolationException conflict) {
            model.addAttribute("error", "用户名已存在");
        }
        return "register";
    }

    @GetMapping("/analysis")
    String analysis() { return "dashboard"; }

    @GetMapping("/users")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    String users() { return "users"; }

    @GetMapping("/login")
    String login(@RequestParam(required = false) String logout, Model model) {
        model.addAttribute("admin", false);
        return logout == null ? "login" : "logged-out";
    }

    @GetMapping("/teacher/login")
    String legacyTeacherLogin() { return "redirect:/login"; }

    @GetMapping("/register")
    String registrationChoice(HttpSession session, Model model) {
        clearRegistration(session);
        model.addAttribute("stage", "INVITATION");
        return "register";
    }

    @PostMapping("/register/teacher-invitation")
    String verifyTeacherInvitation(@RequestParam String invitation, HttpServletRequest request, Model model) {
        clearRegistration(request.getSession());
        try {
            accounts.validateTeacherInvitation(invitation);
            request.changeSessionId();
            request.getSession().setAttribute(REGISTRATION_ROLE, "TEACHER");
            request.getSession().setAttribute(TEACHER_INVITATION, invitation);
            return "redirect:/register/account";
        } catch (BusinessException exception) {
            model.addAttribute("stage", "INVITATION");
            model.addAttribute("error", exception.getMessage());
            return "register";
        }
    }

    @GetMapping("/register/account")
    String registrationAccount(HttpSession session, Model model) {
        if (!hasTeacherInvitation(session)) {
            return "redirect:/register";
        }
        model.addAttribute("stage", "ACCOUNT");
        return "register";
    }

    @PostMapping("/register/account")
    String registerAccount(@RequestParam(required = false) String username, @RequestParam(required = false) String realName, @RequestParam String password,
                           @RequestParam String confirmPassword, HttpSession session, Model model,
                           HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) {
        if (!hasTeacherInvitation(session)) {
            return "redirect:/register";
        }
        if (!password.equals(confirmPassword)) {
            model.addAttribute("stage", "ACCOUNT");
            model.addAttribute("error", "两次输入的密码不一致");
            return "register";
        }
        try {
            if (realName != null) {
                String invitation = (String) session.getAttribute(TEACHER_INVITATION);
                var registered = username == null ? accounts.registerRealName(realName, password, true, invitation)
                        : accounts.registerNamedUser(username, realName, password, true, invitation);
                clearRegistration(session);
                if (username != null) {
                    var principal = accounts.loadUserByUsername(registered.username());
                    var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                            .authenticated(principal, null, principal.getAuthorities()));
                    request.changeSessionId();
                    org.springframework.security.core.context.SecurityContextHolder.setContext(context);
                    new org.springframework.security.web.context.HttpSessionSecurityContextRepository().saveContext(context, request, response);
                    return "redirect:/studio";
                }
                model.addAttribute("stage", "SUCCESS");
                model.addAttribute("loginAccount", registered.username());
                return "register";
            }
            accounts.registerTeacher(username, password,
                    (String) session.getAttribute(TEACHER_INVITATION));
            clearRegistration(session);
            return "redirect:/login?registered";
        } catch (BusinessException exception) {
            model.addAttribute("error", exception.getMessage());
        } catch (DataIntegrityViolationException conflict) {
            model.addAttribute("error", "用户名已存在");
        }
        model.addAttribute("enteredUsername", username);
        model.addAttribute("enteredRealName", realName);
        model.addAttribute("stage", "ACCOUNT");
        return "register";
    }

    @GetMapping("/teacher/register")
    String legacyTeacherRegister() { return "redirect:/register"; }

    @GetMapping("/account")
    String account(Authentication authentication, Model model) {
        boolean administrator = authentication.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        model.addAttribute("audience", administrator ? "admin" : "teacher");
        return "account";
    }

    private static boolean hasTeacherInvitation(HttpSession session) {
        return "TEACHER".equals(session.getAttribute(REGISTRATION_ROLE))
                && session.getAttribute(TEACHER_INVITATION) instanceof String invitation && !invitation.isBlank();
    }

    private static boolean hasAdminInvitation(HttpSession session) {
        return "ADMIN".equals(session.getAttribute(REGISTRATION_ROLE))
                && session.getAttribute(ADMIN_INVITATION) instanceof String invitation && !invitation.isBlank();
    }

    private static void clearRegistration(HttpSession session) {
        session.removeAttribute(REGISTRATION_ROLE);
        session.removeAttribute(TEACHER_INVITATION);
        session.removeAttribute(ADMIN_INVITATION);
    }
}
