package edu.ustc.classroom.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class CombinedStatistics {
    private CombinedStatistics() { }
    public record Course(String id, String name, String owner, Instant createdAt) { }
    public record GroupChoice(String id, String name, String teacher, String teacherName) { }
    public record LessonChoice(long id, String name, String groupId) { }
    public record Scope(String courseId, String groupId, String teacher, Long lessonId) { }
    public record Bucket(LocalDate date, String code, long count, long anonymousCount) { }
    public record Statistics(LocalDate from, LocalDate to, String courseId, String groupId, String kind,
                             long total, long participants, long anonymousTotal, List<Bucket> buckets) { }
}
