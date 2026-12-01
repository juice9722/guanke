package edu.ustc.classroom.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.worker-enabled", havingValue = "true", matchIfMissing = true)
public class AccountCleanupWorker {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AccountCleanupWorker.class);
    private final AccountClosure closure;
    public AccountCleanupWorker(AccountClosure closure) { this.closure = closure; }
    @Scheduled(fixedDelay = 1500)
    public void run() {
        try { closure.processNext(); }
        catch (RuntimeException failure) {
            LOG.warn("Account cleanup attempt failed", failure);
            closure.failedAttempt();
        }
    }
}
