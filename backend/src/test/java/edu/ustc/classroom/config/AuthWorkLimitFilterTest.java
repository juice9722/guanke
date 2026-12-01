package edu.ustc.classroom.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AuthWorkLimitFilterTest {
    @Test
    void rejectsThirdConcurrentAuthenticationFromOneAddress() throws Exception {
        var filter = new AuthWorkLimitFilter(new Semaphore(4));
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> runHeld(filter, request(), entered, release));
            var second = executor.submit(() -> runHeld(filter, request(), entered, release));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

            var response = new MockHttpServletResponse();
            var invoked = new AtomicBoolean();
            filter.doFilter(request(), response, (request, result) -> invoked.set(true));

            assertThat(invoked).isFalse();
            assertThat(response.getStatus()).isEqualTo(429);
            assertThat(response.getHeader("Retry-After")).isEqualTo("2");
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private static MockHttpServletRequest request() {
        var request = new MockHttpServletRequest();
        request.setMethod("POST");
        request.setRequestURI("/api/auth/login");
        request.setServletPath("/api/auth/login");
        request.setRemoteAddr("192.0.2.10");
        return request;
    }

    private static void runHeld(AuthWorkLimitFilter filter, MockHttpServletRequest request,
                                CountDownLatch entered, CountDownLatch release) {
        try {
            filter.doFilter(request, new MockHttpServletResponse(), (ignoredRequest, ignoredResponse) -> {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) { throw new IOException("test release timed out"); }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("test interrupted", interrupted);
                }
            });
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }
}
