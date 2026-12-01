package edu.ustc.classroom;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import edu.ustc.classroom.service.BusinessException;
import edu.ustc.classroom.service.LoginThrottle;
import org.junit.jupiter.api.Test;

class LoginThrottleTest {
    @Test
    void delaysOnlyAfterThresholdAndSuccessResets() {
        var throttle = new LoginThrottle(60, 900);
        throttle.recordFailure("User");
        assertThatCode(() -> throttle.requireReady("user")).doesNotThrowAnyException();
        for (int attempt = 0; attempt < 4; attempt++) { throttle.recordFailure("user"); }
        assertThatThrownBy(() -> throttle.requireReady("user")).isInstanceOf(BusinessException.class);
        throttle.recordSuccess("user");
        assertThatCode(() -> throttle.requireReady("user")).doesNotThrowAnyException();
    }
    @Test
    void nullUsernamesAreIgnored() {
        var throttle = new LoginThrottle(60, 900);
        throttle.recordFailure(null);
        throttle.recordSuccess(null);
        assertThatCode(() -> throttle.requireReady(null)).doesNotThrowAnyException();
    }
}
