package edu.ustc.classroom.service;

import edu.ustc.classroom.dao.MediaRetentionDao;
import edu.ustc.classroom.dao.MediaRetentionDao.Policy;
import edu.ustc.classroom.dao.MediaRetentionDao.State;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MediaRetentionService {
    private final MediaRetentionDao dao;
    private final MediaStore media;
    public MediaRetentionService(MediaRetentionDao dao, MediaStore media) {
        this.dao = dao;
        this.media = media;
    }
    @Transactional
    public void register(String id, Instant now) { dao.register(id, now); }
    @Transactional
    public void succeeded(String id, Instant now) {
        // TIMESTAMP(6) must not round an immediately due deletion into the future.
        Instant due = now.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        dao.lock(id).policy().ifPresent(policy -> dao.update(id, State.DELETE_PENDING, due, 0, null, now));
    }
    @Transactional
    public void failed(String id, Instant now) {
        dao.lock(id).policy().ifPresent(policy -> {
            Instant deadline = now.plus(Duration.ofHours(24));
            Instant micros = deadline.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            Instant after = policy.deleteAfter() == null ? (micros.equals(deadline) ? micros : micros.plusNanos(1000)) : policy.deleteAfter();
            dao.update(id, State.RETRY_WINDOW, after, 0, null, now);
        });
    }
    @Transactional
    public boolean canProcess(String id, Instant now) {
        var policy = dao.lock(id).policy();
        return policy.isEmpty() || available(policy.get(), now);
    }
    @Transactional
    public void requireRetryAvailable(String id, Instant now) {
        if (!canProcess(id, now)) {
            throw new BusinessException(HttpStatus.CONFLICT, "原文件已超过保留期或已清理，请重新上传");
        }
    }
    public record RetentionView(State state, Instant deleteAfter, int cleanupAttempts) { }
    public RetentionView view(String id) {
        return dao.find(id).map(policy -> new RetentionView(policy.state(), policy.deleteAfter(), policy.attempts()))
                .orElse(new RetentionView(State.LEGACY_RETAINED, null, 0));
    }
    private boolean available(Policy policy, Instant now) {
        return (policy.state() == State.TEMPORARY || policy.state() == State.RETRY_WINDOW)
                && (policy.deleteAfter() == null || now.isBefore(policy.deleteAfter()));
    }
    public record Cleanup(int deleted, int deferred, int needsAttention) { }
    @Transactional
    public Cleanup cleanDue(Instant now) {
        int deleted = 0;
        int deferred = 0;
        int attention = 0;
        for (String id : dao.due(now)) {
            // Lock the task before its policy, matching retry and completion. Only committed terminal tasks are eligible.
            var task = dao.lock(id);
            var policy = task.policy().orElseThrow();
            if (!("SUCCEEDED".equals(task.status()) || "FAILED".equals(task.status()))
                    || policy.deleteAfter() == null || now.isBefore(policy.deleteAfter())
                    || policy.state() == State.DELETED || policy.state() == State.NEEDS_ATTENTION) {
                deferred++;
                continue;
            }
            try {
                if (task.path() != null && !task.path().isBlank()) { media.delete(task.path()); }
                dao.clearPath(id);
                dao.update(id, State.DELETED, policy.deleteAfter(), policy.attempts(), null, now);
                deleted++;
            } catch (IOException | IllegalArgumentException failure) {
                int attempts = policy.attempts() + 1;
                boolean exhausted = attempts >= 12;
                dao.update(id, exhausted ? State.NEEDS_ATTENTION : State.RETRY_DELETE, policy.deleteAfter(), attempts,
                        exhausted ? null : now.plusSeconds(Math.min(3600, 5L << Math.min(attempts, 9))), now);
                if (exhausted) { attention++; }
                else { deferred++; }
            }
        }
        return new Cleanup(deleted, deferred, attention);
    }
}
