package edu.ustc.classroom.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginThrottleBoundaryTest {
    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-10-24T00:00:00Z");
        void advance(long seconds) { now = now.plusSeconds(seconds); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @Test void thresholdAndExactDeadlineShareCaseInsensitiveCounters() {
        var clock = new TestClock();
        var throttle = new LoginThrottle(2, 16, 2, clock);
        for (int i = 0; i < 4; i++) { throttle.recordFailure(" Alice "); }
        throttle.requireReady("alice");
        throttle.recordFailure("ALICE");
        assertThatThrownBy(() -> throttle.requireReady("alice")).isInstanceOf(BusinessException.class);
        clock.advance(1);
        assertThatThrownBy(() -> throttle.requireReady("ALICE")).isInstanceOf(BusinessException.class);
        clock.advance(1);
        throttle.requireReady("alice");
    }

    @Test void saturationPreservesPenaltiesAndBrakesNewNamesWithoutUnboundedStorage() {
        var clock = new TestClock();
        var throttle = new LoginThrottle(2, 16, 2, clock);
        for (int i = 0; i < 5; i++) { throttle.recordFailure("alice"); }
        throttle.recordFailure("bob");
        throttle.recordFailure("new-user");
        assertThatThrownBy(() -> throttle.requireReady("alice")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> throttle.requireReady("not-stored")).isInstanceOf(BusinessException.class);
        throttle.recordSuccess("bob");
        assertThatThrownBy(() -> throttle.requireReady("alice")).isInstanceOf(BusinessException.class);
        clock.advance(2);
        throttle.requireReady("not-stored");
        throttle.recordFailure("new-user");
        for (int i = 0; i < 4; i++) { throttle.recordFailure("new-user"); }
        assertThatThrownBy(() -> throttle.requireReady("new-user")).isInstanceOf(BusinessException.class);
    }

    @Test void expiredCapacityAndNormalizedSuccessAreReusable() {
        var clock = new TestClock();
        var throttle = new LoginThrottle(2, 16, 1, clock);
        for (int i = 0; i < 5; i++) { throttle.recordFailure("alice"); }
        throttle.recordSuccess(" ALICE ");
        throttle.requireReady("alice");
        throttle.recordFailure("bob");
        clock.advance(64);
        throttle.recordFailure("alice");
        for (int i = 0; i < 4; i++) { throttle.recordFailure("alice"); }
        assertThatThrownBy(() -> throttle.requireReady("alice")).isInstanceOf(BusinessException.class);
        clock.advance(64);
        throttle.requireReady(" ALICE ");
        throttle.recordFailure("alice");
        throttle.requireReady("alice");
    }

    @Test void concurrentFailuresAreNotLostAndExponentialWaitIsCapped() throws Exception {
        var clock = new TestClock();
        var throttle = new LoginThrottle(2, 16, 2, clock);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = IntStream.range(0, 100).<java.util.concurrent.Callable<Void>>mapToObj(i -> () -> {
                throttle.recordFailure("alice");
                return null;
            }).toList();
            for (var future : pool.invokeAll(tasks)) { future.get(); }
        }
        clock.advance(15);
        assertThatThrownBy(() -> throttle.requireReady("alice")).isInstanceOf(BusinessException.class);
        clock.advance(1);
        throttle.requireReady("alice");
        throttle.recordFailure(null);
        throttle.recordSuccess(null);
        throttle.requireReady(null);
    }
}
