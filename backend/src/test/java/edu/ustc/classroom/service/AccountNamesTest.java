package edu.ustc.classroom.service;

import edu.ustc.classroom.repository.AccountRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountNamesTest {
    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-10-24T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
    @Test void suggestionsAreDistinctCheckedAndNoOtherAccountDetailsAreReturned() {
        var repository = mock(AccountRepository.class);
        when(repository.existsById(anyString())).thenAnswer(call -> call.getArgument(0).equals("juice"));
        var names = new AccountNames(repository);
        var occupied = names.check("juice", "source");
        assertThat(occupied.available()).isFalse();
        assertThat(occupied.suggestions()).hasSize(3).doesNotHaveDuplicates()
                .allMatch(suggestion -> suggestion.matches("juice[0-9]{4}"));
        assertThat(names.check("available-name", "source").available()).isTrue();
        assertThat(names.check("available-name", "source").suggestions()).isEmpty();
        for (String invalid : java.util.List.of("ab", "Upper", "a".repeat(41), "bad@name")) {
            assertThatThrownBy(() -> names.check(invalid, "source")).isInstanceOf(BusinessException.class);
        }
    }
    @Test void perSourceAndGlobalBoundariesRecoverAtTheExactMinute() {
        var clock = new TestClock();
        var names = new AccountNames(mock(AccountRepository.class), clock);
        for (int source = 0; source < 10; source++) {
            for (int request = 0; request < 120; request++) { names.check("available", "source-" + source); }
            int exhausted = source;
            assertThatThrownBy(() -> names.check("available", "source-" + exhausted)).isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> names.check("available", "new-source")).isInstanceOf(BusinessException.class);
        clock.now = clock.now.plusSeconds(60);
        assertThat(names.check("available", "source-0").available()).isTrue();
    }
}
