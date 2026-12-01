package edu.ustc.classroom.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Version;
import java.time.Instant;

@Entity
public class UserAccount {
    @Id
    private String username;
    private String realName;
    public String getRealName() { return realName == null || realName.isBlank() ? username : realName; }
    public String registeredRealName() { return realName == null || realName.isBlank() ? null : realName; }
    public void setRealName(String realName) { this.realName = realName; }
    private String passwordHash;
    private String role;
    private boolean enabled = true;
    private boolean passwordChangeRequired;
    public boolean isPasswordChangeRequired() { return passwordChangeRequired; }
    public void setPasswordChangeRequired(boolean required) { passwordChangeRequired = required; }
    private long credentialVersion;
    @Version
    private Long rowVersion;
    private Instant createdAt;
    private Instant closedAt;
    public Instant getClosedAt() { return closedAt; }
    public void setClosedAt(Instant closedAt) { this.closedAt = closedAt; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public long getCredentialVersion() { return credentialVersion; }
    public void setCredentialVersion(long credentialVersion) { this.credentialVersion = credentialVersion; }
    public Long getRowVersion() { return rowVersion; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
