package edu.ustc.classroom.dao;

import edu.ustc.classroom.domain.Feedback;
import edu.ustc.classroom.repository.FeedbackRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JpaEmojiDao implements EmojiDao {
    private final FeedbackRepository repository;
    public JpaEmojiDao(FeedbackRepository repository) { this.repository = repository; }
    @Override
    public Feedback add(Feedback feedback) {
        if (feedback.getId() != null) {
            throw new IllegalArgumentException("New feedback must not have an ID");
        }
        return repository.save(feedback);
    }
    @Override
    public Optional<Feedback> findById(Long id) { return repository.findById(id); }
    @Override
    public List<Feedback> findByClassroom(Long classroomId) {
        return repository.findTop500ByClassroomIdOrderByCreatedAtDesc(classroomId);
    }
    @Override
    public Slice<Feedback> findByUser(String username, Pageable pageable) {
        return repository.findByUsername(username, pageable);
    }
    @Override
    public long countRecent(Long classroomId, String username, Instant since) {
        return repository.countByClassroomIdAndUsernameAndCreatedAtAfter(classroomId, username, since);
    }
    @Override
    @Transactional
    public Optional<Feedback> update(Long id, String emoji) {
        return repository.findById(id).map(feedback -> {
            feedback.setEmoji(emoji);
            return repository.save(feedback);
        });
    }
    @Override
    @Transactional
    public boolean deleteById(Long id) { return repository.deleteFeedback(id) == 1; }
}
