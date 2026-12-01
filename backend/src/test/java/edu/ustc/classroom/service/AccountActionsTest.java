package edu.ustc.classroom.service;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccountActionsTest {
    @Test void closureWaitsForAuthorizedWorkAndBlocksLaterWorkOnlyForThatAccount() throws Exception {
        var actions = new AccountActions();
        var reading = actions.enter("alice", false);
        var starting = new CountDownLatch(1);
        var closing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var future = pool.submit(() -> {
                starting.countDown();
                try (var permit = actions.enter("alice", true)) {
                    closing.countDown();
                    if (!release.await(3, TimeUnit.SECONDS)) { throw new IllegalStateException("synthetic release timed out"); }
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(failure);
                }
            });
            assertThat(starting.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(closing.await(50, TimeUnit.MILLISECONDS)).isFalse();
            reading.close();
            reading = null;
            assertThat(closing.await(1, TimeUnit.SECONDS)).isTrue();
            try (var unrelated = actions.enter("bob", false)) { assertThat(unrelated).isNotNull(); }
            var attempted = new CountDownLatch(1);
            var entered = new CountDownLatch(1);
            var later = pool.submit(() -> {
                attempted.countDown();
                try (var permit = actions.enter("alice", false)) {
                    entered.countDown();
                    return true;
                }
            });
            assertThat(attempted.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(entered.await(50, TimeUnit.MILLISECONDS)).isFalse();
            release.countDown();
            future.get(2, TimeUnit.SECONDS);
            assertThat(later.get(2, TimeUnit.SECONDS)).isTrue();
        } finally {
            if (reading != null) { reading.close(); }
            release.countDown();
        }
    }
}
