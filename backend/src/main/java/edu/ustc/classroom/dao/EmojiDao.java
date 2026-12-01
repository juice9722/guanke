package edu.ustc.classroom.dao;

import edu.ustc.classroom.domain.Feedback;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;

public interface EmojiDao {
    Feedback add(Feedback feedback);
    Optional<Feedback> findById(Long id);
    List<Feedback> findByClassroom(Long classroomId);
    Slice<Feedback> findByUser(String username, Pageable pageable);
    long countRecent(Long classroomId, String username, Instant since);
    Optional<Feedback> update(Long id, String emoji);
    boolean deleteById(Long id);
}
