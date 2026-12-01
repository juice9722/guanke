package edu.ustc.classroom.android;

import static org.junit.Assert.*;
import org.junit.Test;

public class ClassroomSelectionTest {
    @Test public void selectedClassroomBelongsToBothAccountAndService() {
        assertNotEquals(ClassroomSelection.accountKey("https://school.example", "teacher-a"),
                ClassroomSelection.accountKey("https://school.example", "teacher-b"));
        assertNotEquals(ClassroomSelection.accountKey("https://school.example", "teacher-a"),
                ClassroomSelection.accountKey("https://other.example", "teacher-a"));
        assertNotEquals(ClassroomSelection.accountKey("a", "bc"), ClassroomSelection.accountKey("ab", "c"));
    }

    @Test public void emptyGroupAndGroupWithoutLessonsHaveSeparateValidStates() {
        assertEquals(-1, ClassroomSelection.Selection.EMPTY.lessonId());
        assertEquals("group-1", new ClassroomSelection.Selection("group-1", -1).groupId());
        assertEquals(7, new ClassroomSelection.Selection("group-1", 7).lessonId());
    }

    @Test public void malformedSelectionNeverBecomesANetworkTarget() {
        for (long id : new long[]{-2, 0}) {
            assertThrows(IllegalArgumentException.class, () -> new ClassroomSelection.Selection("group-1", id));
        }
        assertThrows(IllegalArgumentException.class, () -> new ClassroomSelection.Selection("", 1));
        assertThrows(IllegalArgumentException.class, () -> new ClassroomSelection.Selection(null, -1));
        assertThrows(IllegalArgumentException.class, () -> ClassroomSelection.accountKey("", "teacher"));
        assertThrows(IllegalArgumentException.class, () -> ClassroomSelection.accountKey("https://school.example", ""));
    }
}
