package edu.ustc.classroom.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

@Entity
public class AccessToken {
    @Id
    private String digest;
    private String username;
    private Instant expiresAt;

    public String getDigest() { return digest; }
    public void setDigest(String digest) { this.digest = digest; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
}
