package edu.ustc.classroom.repository;

import edu.ustc.classroom.domain.AccessToken;
import edu.ustc.classroom.domain.UserAccount;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TokenRepository extends JpaRepository<AccessToken, String> {
    @Query("select a "
            + "from AccessToken t, UserAccount a where t.username = a.username "
            + "and t.digest = :digest and t.expiresAt > :now")
    Optional<UserAccount> findActiveAccount(@Param("digest") String digest, @Param("now") Instant now);
    long countByUsername(String username);
    void deleteByUsername(String username);
    void deleteByUsernameAndExpiresAtBefore(String username, Instant cutoff);
}
