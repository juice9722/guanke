package edu.ustc.classroom.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import org.junit.Test;

public class InputFeedbackTest {
    @Test public void loginPasswordChecksLengthWithoutChangingLegacyPasswordPolicy() {
        assertEquals("密码应不少于8个字符", InputFeedback.loginPassword(""));
        assertEquals("密码应不少于8个字符", InputFeedback.loginPassword("a".repeat(7)));
        assertNull(InputFeedback.loginPassword("a".repeat(8)));
        assertNull(InputFeedback.loginPassword("a".repeat(64)));
        assertEquals("密码过长，请减少字符后重试", InputFeedback.loginPassword("a".repeat(65)));
        assertNull(InputFeedback.loginPassword("字".repeat(24)));
        assertEquals("密码过长，请减少字符后重试", InputFeedback.loginPassword("字".repeat(25)));
    }

    @Test public void classAndLessonNameBoundariesUseTrimmedInput() {
        for (String label : new String[]{"班级名称", "课堂名称"}) {
            assertEquals(label + "应不少于1个字", InputFeedback.name(" \t\n", label, 100));
            assertNull(InputFeedback.name("  一  ", label, 100));
            assertNull(InputFeedback.name("一".repeat(100), label, 100));
            assertEquals(label + "应不多于100个字", InputFeedback.name("一".repeat(101), label, 100));
        }
    }
}
