package edu.ustc.classroom.repository;

import edu.ustc.classroom.domain.AnalysisTask;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface TaskRepository extends JpaRepository<AnalysisTask, String> {
    Optional<AnalysisTask> findByClassroomIdAndRequestKey(Long classroomId, String requestKey);
    List<AnalysisTask> findTop100ByClassroomIdOrderByCreatedAtDesc(Long classroomId);
    @org.springframework.data.jpa.repository.Query(value = "SELECT a.* FROM analysis_task a WHERE a.classroom_id=:classroomId "
            + "AND NOT EXISTS (SELECT 1 FROM expression_trial e WHERE e.task_id=a.id) ORDER BY a.created_at DESC LIMIT 100", nativeQuery = true)
    List<AnalysisTask> findVisionTasks(Long classroomId);
    long countByClassroomIdAndStatus(Long classroomId, String status);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<AnalysisTask> findFirstByStatusOrderByCreatedAtAsc(String status);
    List<AnalysisTask> findByStatusAndUpdatedAtBefore(String status, Instant deadline);
}
