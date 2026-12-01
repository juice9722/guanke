package edu.ustc.classroom.repository;

import edu.ustc.classroom.domain.UserAccount;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface AccountRepository extends JpaRepository<UserAccount, String> {
    @Query(value = "SELECT COUNT(*) FROM retired_login WHERE username_digest=:digest", nativeQuery = true)
    long retiredCount(String digest);
    default boolean isRetired(String digest) { return retiredCount(digest) > 0; }
    org.springframework.data.domain.Page<UserAccount> findByUsernameContainingIgnoreCase(
            String username, org.springframework.data.domain.Pageable pageable);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from UserAccount a where a.username = :username")
    Optional<UserAccount> lockByUsername(String username);
}
