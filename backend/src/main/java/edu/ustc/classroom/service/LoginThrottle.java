package edu.ustc.classroom.service;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Limits repeated login failures with a temporary delay shared by case variants of a username. */
@Component
public class LoginThrottle {
    private static final int MAX_ENTRIES = 50_000;
    private static final int DELAY_THRESHOLD = 5;
    private final long baseSeconds;
    private final long maxSeconds;
    private final int capacity;
    private final Clock clock;
    private Instant overflowUntil = Instant.MIN;
    private final Map<String, Attempt> failures = new HashMap<>();
    private record Attempt(int count, Instant last) { }
    @Autowired
    public LoginThrottle(@Value("${app.login-throttle.base-seconds:2}") long baseSeconds,
                         @Value("${app.login-throttle.max-seconds:900}") long maxSeconds) {
        this(baseSeconds, maxSeconds, MAX_ENTRIES, Clock.systemUTC());
    }
    LoginThrottle(long baseSeconds, long maxSeconds, int capacity, Clock clock) {
        if (baseSeconds < 0 || maxSeconds < 1 || maxSeconds > 86_400 || baseSeconds > maxSeconds || capacity < 1) {
            throw new IllegalArgumentException("Invalid login throttle limits");
        }
        this.baseSeconds = baseSeconds;
        this.maxSeconds = maxSeconds;
        this.capacity = capacity;
        this.clock = java.util.Objects.requireNonNull(clock);
    }
    public synchronized void requireReady(String username) {
        if (username == null) { return; }
        String name = normalize(username);
        Instant now = clock.instant();
        var attempt = failures.get(name);
        if (attempt != null && expired(attempt, now)) {
            failures.remove(name);
            attempt = null;
        }
        if (attempt == null) {
            if (now.isBefore(overflowUntil)) { reject(); }
            return;
        }
        long delay = attempt.count() < DELAY_THRESHOLD ? 0
                : (long) Math.min(maxSeconds, Math.scalb((double) baseSeconds, attempt.count() - DELAY_THRESHOLD));
        if (delay > 0 && now.isBefore(attempt.last().plusSeconds(delay))) {
            reject();
        }
    }
    public synchronized void recordFailure(String username) {
        if (username == null) { return; }
        String name = normalize(username);
        Instant now = clock.instant();
        var previous = failures.get(name);
        if (previous != null && !expired(previous, now)) {
            failures.put(name, new Attempt(Math.min(DELAY_THRESHOLD + 63, previous.count() + 1), now));
            return;
        }
        if (failures.size() >= capacity) {
            failures.entrySet().removeIf(entry -> expired(entry.getValue(), now));
        }
        if (!failures.containsKey(name) && failures.size() >= capacity) {
            // Saturation must not erase penalties. Briefly brake new keys until space expires.
            overflowUntil = now.plusSeconds(Math.max(1, baseSeconds));
            return;
        }
        failures.put(name, new Attempt(1, now));
    }
    public synchronized void recordSuccess(String username) {
        if (username != null) { failures.remove(normalize(username)); }
    }
    private boolean expired(Attempt attempt, Instant now) {
        return !now.isBefore(attempt.last().plusSeconds(4 * maxSeconds));
    }
    private String normalize(String username) {
        return username.strip().toLowerCase(Locale.ROOT);
    }
    private void reject() {
        throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "尝试过于频繁，请稍后再试");
    }
}
