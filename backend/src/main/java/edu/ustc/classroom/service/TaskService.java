package edu.ustc.classroom.service;

import edu.ustc.classroom.domain.AnalysisTask;
import edu.ustc.classroom.repository.TaskRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TaskService {
    private static final int MAX_ATTEMPTS = 3;
    private final TaskRepository tasks;
    private final ClassroomService classrooms;
    private final MediaRetentionService retention;
    private final int capacity;
    private final edu.ustc.classroom.dao.ExpressionTrialDao expressionTrials;
    private final VisionResultValidator visionResults;
    public TaskService(TaskRepository tasks, ClassroomService classrooms, MediaRetentionService retention,
                       @Value("${app.max-pending-tasks}") int capacity,
                       edu.ustc.classroom.dao.ExpressionTrialDao expressionTrials,
                       VisionResultValidator visionResults) {
        this.tasks = tasks;
        this.classrooms = classrooms;
        this.retention = retention;
        this.capacity = capacity;
        this.expressionTrials = expressionTrials;
        this.visionResults = visionResults;
    }
    @Transactional
    public AnalysisTask create(Long classroomId, String key, MediaStore.StoredMedia media) {
        classrooms.lock(classroomId);
        if (key == null || !key.matches("[a-zA-Z0-9_-]{8,80}")) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "幂等键必须为8–80位字母、数字、横线或下划线");
        }
        var existing = tasks.findByClassroomIdAndRequestKey(classroomId, key);
        if (existing.isPresent()) {
            if (expressionTrials.contains(existing.get().getId())) {
                throw new BusinessException(HttpStatus.CONFLICT, "此请求标识已用于其他类型的分析");
            }
            return checkHash(existing.get(), media.hash());
        }
        if (tasks.countByClassroomIdAndStatus(classroomId, "PENDING") >= capacity) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "待处理任务已满");
        }
        var task = new AnalysisTask();
        task.setId(UUID.randomUUID().toString());
        task.setClassroomId(classroomId);
        task.setRequestKey(key);
        task.setContentHash(media.hash());
        task.setMediaPath(media.path());
        task.setStatus("PENDING");
        task.setCreatedAt(Instant.now());
        task.setUpdatedAt(task.getCreatedAt());
        tasks.saveAndFlush(task);
        retention.register(task.getId(), task.getCreatedAt());
        return task;
    }
    public AnalysisTask findDuplicate(Long classroomId, String key, String hash) {
        var task = tasks.findByClassroomIdAndRequestKey(classroomId, key)
                .orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT, "并发提交冲突，请重试"));
        if (expressionTrials.contains(task.getId())) { throw new BusinessException(HttpStatus.CONFLICT, "请求类型冲突"); }
        return checkHash(task, hash);
    }
    private AnalysisTask checkHash(AnalysisTask task, String hash) {
        if (!task.getContentHash().equals(hash)) {
            throw new BusinessException(HttpStatus.CONFLICT, "同一个幂等键不能用于不同文件");
        }
        return task;
    }
    public AnalysisTask require(String id) {
        return tasks.findById(id).orElseThrow(
                () -> new BusinessException(HttpStatus.NOT_FOUND, "任务不存在"));
    }
    public List<AnalysisTask> list(Long classroomId) {
        classrooms.require(classroomId);
        return tasks.findVisionTasks(classroomId);
    }
    @Transactional
    public Optional<AnalysisTask> claim() {
        var candidate = tasks.findFirstByStatusOrderByCreatedAtAsc("PENDING");
        if (candidate.isPresent() && expressionTrials.contains(candidate.get().getId())) {
            var retired = candidate.get();
            retired.setStatus("FAILED");
            retired.setErrorCode("ANALYSIS_MODE_RETIRED");
            retired.setUpdatedAt(Instant.now());
            return Optional.empty();
        }
        if (candidate.isPresent() && !retention.canProcess(candidate.get().getId(), Instant.now())) {
            var expired = candidate.get();
            expired.setStatus("FAILED");
            expired.setErrorCode("MEDIA_RETENTION_EXPIRED");
            expired.setUpdatedAt(Instant.now());
            return Optional.empty();
        }
        candidate.ifPresent(task -> {
            task.setStatus("RUNNING");
            task.setAttempts(task.getAttempts() + 1);
            task.setUpdatedAt(Instant.now());
        });
        return candidate;
    }
    @Transactional
    public void complete(String id, String result) {
        var task = require(id);
        if (!task.getStatus().equals("RUNNING")) {
            return;
        }
        requireCurrentMode(task);
        visionResults.parse(result);
        task.setResultJson(result);
        task.setStatus("SUCCEEDED");
        task.setErrorCode(null);
        task.setUpdatedAt(Instant.now());
        retention.succeeded(id, task.getUpdatedAt());
    }
    @Transactional
    public void fail(String id, String code) {
        var task = require(id);
        task.setStatus("FAILED");
        task.setErrorCode(code);
        task.setUpdatedAt(Instant.now());
        retention.failed(id, task.getUpdatedAt());
    }
    @Transactional
    public void retry(String id) {
        var task = require(id);
        classrooms.lock(task.getClassroomId());
        requireCurrentMode(task);
        retention.requireRetryAvailable(id, Instant.now());
        if (!task.getStatus().equals("FAILED") || task.getAttempts() >= MAX_ATTEMPTS) {
            throw new BusinessException(HttpStatus.CONFLICT, "仅失败任务可重试，最多执行3次");
        }
        if (tasks.countByClassroomIdAndStatus(task.getClassroomId(), "PENDING") >= capacity) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "待处理任务已满");
        }
        task.setStatus("PENDING");
        task.setErrorCode(null);
        task.setUpdatedAt(Instant.now());
    }
    private void requireCurrentMode(AnalysisTask task) {
        if (expressionTrials.contains(task.getId())) {
            throw new BusinessException(HttpStatus.CONFLICT, "此分析方式已停止使用");
        }
    }
    @Transactional
    public void recover(Instant deadline) {
        for (var task : tasks.findByStatusAndUpdatedAtBefore("RUNNING", deadline)) {
            task.setStatus("FAILED");
            task.setErrorCode("WORKER_INTERRUPTED");
            task.setUpdatedAt(Instant.now());
            retention.failed(task.getId(), task.getUpdatedAt());
        }
    }
}
