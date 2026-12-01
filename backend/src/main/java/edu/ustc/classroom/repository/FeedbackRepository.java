package edu.ustc.classroom.repository;

import edu.ustc.classroom.domain.Feedback;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface FeedbackRepository extends JpaRepository<Feedback, Long> {
    List<Feedback> findTop500ByClassroomIdOrderByCreatedAtDesc(Long classroomId);
    Slice<Feedback> findByUsername(String username, Pageable pageable);
    long countByClassroomIdAndUsernameAndCreatedAtAfter(Long classroomId, String username, Instant since);
    @Modifying
    @Query("delete from Feedback f where f.id = :id")
    int deleteFeedback(Long id);
}
