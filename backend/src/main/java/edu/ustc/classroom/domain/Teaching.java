package edu.ustc.classroom.domain;

import java.time.Instant;

public final class Teaching {
    private Teaching() { }
    public enum EventView { ALL, MESSAGES, HISTORY, SELF_FEELINGS, SELF_REQUESTS, REQUESTS, SENT }
    public record Group(String id, String name, String owner, String joinCode, boolean joiningOpen,
                        int members, Instant createdAt, String rawName) {
        public Group(String id, String name, String owner, String joinCode, boolean joiningOpen,
                     int members, Instant createdAt) {
            this(id, name, owner, joinCode, joiningOpen, members, createdAt, name);
        }
    }
    public record Member(String username, boolean active, Instant joinedAt, String realName) { }
    public record Lesson(long id, String groupId, String name, String state, String topic,
                         Instant startedAt, Instant endedAt) { }
    public record Event(String id, long lessonId, String author, String kind, String code, String note,
                        String parentId, String state, Instant createdAt) { }
    public record Count(String code, long count) { }
    public record Notice(long sequence, long lessonId, String kind, String code, String classroom) { }
    public record Minute(String minute, String code, long count) { }
    public record Submission(String kind, String code, String note, String parentId, String requestKey) { }
}
