package edu.ustc.classroom.service;

import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.worker-enabled", havingValue = "true", matchIfMissing = true)
public class MediaCleanupWorker {
    private static final Logger LOG = LoggerFactory.getLogger(MediaCleanupWorker.class);
    private final MediaRetentionService retention;
    public MediaCleanupWorker(MediaRetentionService retention) { this.retention = retention; }
    @Scheduled(fixedDelayString = "${app.media-cleanup-interval-ms:5000}")
    public void clean() {
        try {
            var result = retention.cleanDue(Instant.now());
            if (result.needsAttention() > 0) { LOG.warn("New-upload media cleanup requires attention: {} tasks", result.needsAttention()); }
        } catch (RuntimeException failure) {
            LOG.warn("Media cleanup deferred: {}", failure.getClass().getSimpleName());
        }
    }
}
