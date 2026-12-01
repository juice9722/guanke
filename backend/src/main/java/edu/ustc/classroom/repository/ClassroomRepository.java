package edu.ustc.classroom.repository;

import edu.ustc.classroom.domain.Classroom;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;
import java.util.Optional;

public interface ClassroomRepository extends JpaRepository<Classroom, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select room from Classroom room where room.id = :id")
    Optional<Classroom> lockById(Long id);
}
