package edu.ustc.classroom.dao;

import edu.ustc.classroom.domain.Teaching;
import edu.ustc.classroom.domain.Teaching.EventView;
import java.util.List;
import java.util.Optional;

public interface TeachingDao {
    List<Teaching.Group> groups(String user);
    Optional<Teaching.Group> group(String id, boolean lock);
    Optional<String> groupByCode(String code);
    void addGroup(Teaching.Group group);
    void renameGroup(String id, String name);
    void joining(String id, boolean open);
    boolean member(String groupId, String user);
    List<Teaching.Member> members(String groupId);
    void membership(String groupId, String user, boolean active);
    List<Teaching.Lesson> lessons(String groupId);
    boolean otherActiveLesson(String groupId, long lessonId);
    Optional<Teaching.Lesson> lesson(long id, boolean lock);
    void addLesson(long id, String groupId);
    void lessonState(long id, String state);
    void topic(long id, String topic);
    Optional<Teaching.Event> event(String id);
    Optional<Teaching.Event> duplicate(long lessonId, String author, String key);
    void addEvent(Teaching.Event event, String requestKey);
    void eventState(String id, String state);
    List<Teaching.Event> events(long lessonId, String user, boolean teacher, int page, EventView view);
    java.util.Map<String, Teaching.Event> latestResponses(List<String> requestIds);
    List<Teaching.Event> pendingRequests(long lessonId, int limit);
    long pendingRequestCount(long lessonId);
    List<Teaching.Count> requestCounts(long lessonId, String user, boolean owner);
    List<Teaching.Minute> erasedTrend(long lessonId);
    List<Teaching.Count> feelings(long lessonId);
    List<Teaching.Count> requests(long lessonId);
    List<Teaching.Count> answers(String checkId);
    List<String> repliedChecks(long lessonId, String author);
    long eventCount(long lessonId);
    List<Teaching.Event> openChecks(long lessonId);
    List<Teaching.Event> reportEvents(long lessonId);
    List<Teaching.Event> statistics(java.time.Instant from, java.time.Instant to, String owner, String course, String group, Long lesson, String kind);
}
