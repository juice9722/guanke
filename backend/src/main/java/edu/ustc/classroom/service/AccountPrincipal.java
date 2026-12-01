package edu.ustc.classroom.service;

import java.util.Collection;
import java.util.List;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

public record AccountPrincipal(String username, String password, String role, long version, boolean passwordChangeRequired)
        implements UserDetails {
    public AccountPrincipal(String username, String password, String role, long version) {
        this(username, password, role, version, false);
    }
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role));
    }
    @Override
    public String getPassword() { return password; }
    @Override
    public String getUsername() { return username; }
}
