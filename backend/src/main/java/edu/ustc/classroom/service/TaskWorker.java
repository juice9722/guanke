package edu.ustc.classroom.service;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

@Component
@ConditionalOnProperty(name = "app.worker-enabled", havingValue = "true", matchIfMissing = true)
public class TaskWorker {
    private static final Logger LOG = LoggerFactory.getLogger(TaskWorker.class);
    private final TaskService tasks;
    private final AiInferenceClient ai;
    private final int leaseSeconds;
    public TaskWorker(TaskService tasks, AiInferenceClient ai, @Value("${app.lease-seconds}") int leaseSeconds) {
        this.tasks = tasks;
        this.ai = ai;
        this.leaseSeconds = leaseSeconds;
    }
    @Scheduled(fixedDelay = 1500)
    public void process() {
        tasks.recover(Instant.now().minusSeconds(leaseSeconds));
        tasks.claim().ifPresent(task -> {
            try {
                String result = ai.analyze(task.getMediaPath());
                tasks.complete(task.getId(), result);
            } catch (RestClientResponseException exception) {
                tasks.fail(task.getId(), "AI_HTTP_" + exception.getStatusCode().value());
                LOG.warn("Task {} failed with AI status {}", task.getId(), exception.getStatusCode());
            } catch (RuntimeException exception) {
                tasks.fail(task.getId(), "AI_UNAVAILABLE_OR_INVALID_RESPONSE");
                LOG.warn("Task {} failed: {}", task.getId(), exception.getClass().getSimpleName());
            }
        });
    }
}
