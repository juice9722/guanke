package edu.ustc.classroom.service;

import edu.ustc.classroom.dao.TeachingDao;
import edu.ustc.classroom.domain.Teaching;
import edu.ustc.classroom.domain.Teaching.EventView;
import edu.ustc.classroom.repository.AccountRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TeachingService {
    private static final Map<String, Set<String>> CODES = Map.of(
            "FEELING", Set.of("ENGAGED", "CONFUSED", "BORED"),
            "REQUEST", Set.of("REPEAT", "SLOWER", "EXAMPLE", "QUESTION"),
            "RESPONSE", Set.of("AGAIN", "EXPLAIN", "SLOWING", "EXAMPLE_NOW", "LATER"),
            "CHECK", Set.of("UNDERSTANDING", "EXIT"),
            "ANSWER", Set.of("UNDERSTOOD", "PARTIAL", "UNCLEAR"));
    private final TeachingDao dao;
    private final ClassroomService classrooms;
    private final AccountRepository accounts;
    public TeachingService(TeachingDao dao, ClassroomService classrooms, AccountRepository accounts) {
        this.dao = dao;
        this.classrooms = classrooms;
        this.accounts = accounts;
    }
    public boolean teacher(String user) {
        return accounts.findById(user).filter(a -> a.isEnabled() && "TEACHER".equals(a.getRole())).isPresent();
    }
    private void requireTeacher(String user) {
        if (!teacher(user)) { throw denied(); }
    }
    private BusinessException denied() {
        return new BusinessException(HttpStatus.FORBIDDEN, "无权操作此班级或记录");
    }
    private BusinessException invalid(String message) {
        return new BusinessException(HttpStatus.BAD_REQUEST, message);
    }
    private BusinessException conflict(String message) {
        return new BusinessException(HttpStatus.CONFLICT, message);
    }
    private String text(String value, int max, boolean required) {
        if (value == null) { value = ""; }
        value = value.strip();
        if (value.length() > max || (required && value.isEmpty())) { throw invalid("内容长度应为" + (required ? 1 : 0) + "–" + max + "字"); }
        return value;
    }
    public List<Teaching.Group> groups(String user) {
        var groups = dao.groups(user);
        var names = new java.util.HashMap<String, String>();
        accounts.findAllById(groups.stream().map(Teaching.Group::owner).distinct().toList())
                .forEach(a -> names.put(a.getUsername(), a.getRealName()));
        names.put("_erased_", "已归档");
        return groups.stream().map(g -> new Teaching.Group(g.id(), groupDisplayName(g, names.getOrDefault(g.owner(), g.owner())), g.owner(),
                g.owner().equals(user) ? g.joinCode() : "", g.joiningOpen(), g.members(), g.createdAt(), g.name())).toList();
    }
    private String groupDisplayName(Teaching.Group group, String name) {
        String suffix = "（" + name + "）";
        return group.name().endsWith(suffix) ? group.name() : group.name() + suffix;
    }
    private Teaching.Group group(String id, String user, boolean owner, boolean lock) {
        var group = dao.group(id, lock).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "班级不存在"));
        if (!group.owner().equals(user) && (owner || !dao.member(id, user))) { throw denied(); }
        return group;
    }
    @Transactional
    public Teaching.Group createGroup(String user, String name) {
        requireTeacher(user);
        if (dao.groups(user).size() >= 100) { throw conflict("最多管理100个班级，请先整理已有班级"); }
        var item = new Teaching.Group(UUID.randomUUID().toString(), text(name, 100, true), user,
                UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(java.util.Locale.ROOT), true, 0, Instant.now());
        dao.addGroup(item);
        return item;
    }
    @Transactional
    public void renameGroup(String id, String user, String name) {
        requireTeacher(user);
        group(id, user, true, true);
        dao.renameGroup(id, text(name, 100, true));
    }
    @Transactional
    public void join(String user, String code) {
        if (teacher(user)) { throw invalid("教师管理自己创建的班级，学生通过邀请码加入"); }
        String id = dao.groupByCode(text(code, 12, true).toUpperCase(java.util.Locale.ROOT))
                .orElseThrow(() -> invalid("加入码不存在"));
        var item = dao.group(id, true).orElseThrow();
        if (dao.member(id, user)) { return; }
        if (!item.joiningOpen()) { throw conflict("教师已关闭加入入口"); }
        if (item.members() >= 120) { throw conflict("班级人数已达到120人上限"); }
        dao.membership(id, user, true);
    }
    @Transactional
    public void joining(String id, String user, Boolean open) {
        group(id, user, true, true);
        if (open == null) { throw invalid("请指定是否允许加入"); }
        dao.joining(id, open);
    }
    public List<Teaching.Member> members(String id, String user) {
        group(id, user, true, false);
        return dao.members(id);
    }
    @Transactional
    public void removeMember(String id, String user, String member) {
        group(id, user, true, true);
        if (!dao.member(id, member)) { throw new BusinessException(HttpStatus.NOT_FOUND, "成员不存在"); }
        dao.membership(id, member, false);
    }
    public List<Teaching.Lesson> lessons(String id, String user) {
        group(id, user, false, false);
        return dao.lessons(id);
    }
    @Transactional
    public Teaching.Lesson createLesson(String id, String user, String title) {
        var group = group(id, user, true, true);
        if (dao.lessons(id).size() >= 100) { throw conflict("每班最多100个课堂"); }
        long lessonId = classrooms.create(text(title, 100, true), Math.max(1, group.members())).getId();
        dao.addLesson(lessonId, id);
        return dao.lesson(lessonId, false).orElseThrow();
    }
    private Teaching.Lesson lesson(long id, String user, boolean owner, boolean lock) {
        var item = dao.lesson(id, false).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "课堂不存在"));
        // Membership removal and lesson writes share the group → lesson lock order.
        group(item.groupId(), user, owner, lock);
        return lock ? dao.lesson(id, true).orElseThrow() : item;
    }
    public void authorizeLessonContext(long id, String user) {
        lesson(id, user, false, false);
    }
    public void authorizeAnalysis(long id, String user) {
        if (dao.lesson(id, false).isPresent()) { lesson(id, user, true, false); }
        else if (!classrooms.ownsLegacy(id, user)) { throw denied(); }
    }
    public boolean managed(long id) { return dao.lesson(id, false).isPresent(); }
    @Transactional
    public void state(long id, String user, String next) {
        var current = lesson(id, user, true, true);
        if (current.state().equals(next)) { return; }
        boolean allowed = switch (current.state()) {
            case "READY" -> "LIVE".equals(next);
            case "LIVE" -> Set.of("PAUSED", "ENDED").contains(next == null ? "" : next);
            case "PAUSED" -> Set.of("LIVE", "ENDED").contains(next == null ? "" : next);
            case "ENDED" -> "ARCHIVED".equals(next);
            default -> false;
        };
        if (!allowed) { throw conflict("当前课堂状态不允许该操作"); }
        if ("LIVE".equals(next) && dao.otherActiveLesson(current.groupId(), id)) {
            throw conflict("请先结束本班正在进行的课堂");
        }
        try { dao.lessonState(id, next); }
        catch (DataIntegrityViolationException concurrentStart) {
            if (!"LIVE".equals(next)) { throw concurrentStart; }
            throw conflict("请先结束本班正在进行的课堂");
        }
        if ("LIVE".equals(next)) {
            String key = UUID.randomUUID().toString();
            dao.addEvent(new Teaching.Event(key, id, user, "LESSON", "LIVE", "", null, "RECORDED", Instant.now()), key);
        }
        if (Set.of("ENDED", "ARCHIVED").contains(next)) {
            dao.reportEvents(id).stream().filter(e -> "CHECK".equals(e.kind()) && "OPEN".equals(e.state()))
                    .forEach(e -> dao.eventState(e.id(), "CLOSED"));
        }
    }
    @Transactional
    public void topic(long id, String user, String topic) {
        var item = lesson(id, user, true, true);
        if (Set.of("ENDED", "ARCHIVED").contains(item.state())) { throw conflict("已结束的课堂不再更改知识点"); }
        dao.topic(id, text(topic, 100, true));
    }
    // A waiter must see the previous writer's result after acquiring the group and lesson locks.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Teaching.Event submit(long id, String user, Teaching.Submission input) {
        var current = lesson(id, user, false, true);
        String kind = text(input.kind(), 16, true);
        String code = text(input.code(), 24, true);
        String note = text(input.note(), 500, false);
        String parent = input.parentId() == null || input.parentId().isBlank() ? null : input.parentId();
        String key = text(input.requestKey(), 80, true);
        if (!key.matches("[a-zA-Z0-9:-]{8,80}")) { throw invalid("请求标识格式错误"); }
        if (!CODES.getOrDefault(kind, Set.of()).contains(code)) { throw invalid("不支持的 Emoji 类型"); }
        var prior = dao.duplicate(id, user, key);
        if (prior.isPresent()) {
            var old = prior.get();
            if (!old.kind().equals(kind) || !old.code().equals(code) || !old.note().equals(note)
                    || !Objects.equals(old.parentId(), parent)) { throw conflict("相同请求标识不能用于不同内容"); }
            return old;
        }
        boolean owner = dao.group(current.groupId(), false).orElseThrow().owner().equals(user);
        if (owner != Set.of("RESPONSE", "CHECK").contains(kind)) { throw denied(); }
        if (!"LIVE".equals(current.state()) && !("RESPONSE".equals(kind) && "ENDED".equals(current.state()))) {
            throw conflict("课堂尚未开始、已暂停或已结束；不能提交新的课堂反馈");
        }
        if (dao.eventCount(id) >= 20000) { throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "本课堂记录已达到上限"); }
        validateParent(id, kind, parent);
        if ("ANSWER".equals(kind) && dao.repliedChecks(id, user).contains(parent)) {
            throw conflict("你已回复本轮检查");
        }
        if ("REQUEST".equals(kind) && note.isEmpty()) { throw invalid("请填写需要调整的内容或知识点"); }
        if ("RESPONSE".equals(kind)) {
            if (parent == null) { throw invalid("请选择要回应的学生请求"); }
            var target = dao.event(parent).orElseThrow();
            Set<String> allowed = switch (target.code()) {
                case "REPEAT" -> Set.of("AGAIN");
                case "SLOWER" -> Set.of("SLOWING");
                case "EXAMPLE" -> Set.of("EXAMPLE_NOW");
                case "QUESTION" -> Set.of("EXPLAIN", "LATER");
                default -> Set.of();
            };
            if (!"REQUEST".equals(target.kind()) || !allowed.contains(code)) { throw invalid("请选择与学生请求对应的回应"); }
            if (!note.isEmpty()) { throw invalid("教师回应使用固定说明，无需输入文字"); }
            if ("WITHDRAWN".equals(target.state())) { throw conflict("此请求已撤回"); }
            if (!"PENDING".equals(target.state())) { throw conflict("此请求已回应，仅供查看"); }
        }
        String state = "REQUEST".equals(kind) ? "PENDING" : "CHECK".equals(kind) ? "OPEN" : "RECORDED";
        if ("CHECK".equals(kind)) {
            if (dao.reportEvents(id).stream().filter(e -> "CHECK".equals(e.kind())).count() >= 50) {
                throw conflict("每课堂最多50轮理解检查");
            }
            if (note.isEmpty()) { throw invalid("请填写本轮检查的知识点或问题"); }
            dao.reportEvents(id).stream().filter(e -> "CHECK".equals(e.kind()) && "OPEN".equals(e.state()))
                    .forEach(e -> dao.eventState(e.id(), "CLOSED"));
        }
        var item = new Teaching.Event(UUID.randomUUID().toString(), id, user, kind, code, note, parent, state, Instant.now());
        try {
            dao.addEvent(item, key);
        } catch (DataIntegrityViolationException race) {
            // Another transaction committed the same request key between the pre-check and the insert.
            var winner = dao.duplicate(id, user, key).orElseThrow(() -> race);
            if (!winner.kind().equals(kind) || !winner.code().equals(code) || !winner.note().equals(note)
                    || !Objects.equals(winner.parentId(), parent)) { throw conflict("相同请求标识不能用于不同内容"); }
            return winner;
        }
        if ("RESPONSE".equals(kind) && parent != null) {
            var target = dao.event(parent).orElseThrow();
            if ("REQUEST".equals(target.kind()) && !"WITHDRAWN".equals(target.state())) {
                dao.eventState(parent, "RESPONDED");
            }
        }
        return item;
    }
    private void validateParent(long id, String kind, String parent) {
        if ("ANSWER".equals(kind) && parent == null) { throw invalid("回复必须关联一轮检查"); }
        if (parent == null) { return; }
        var target = dao.event(parent).orElseThrow(() -> invalid("关联记录不存在"));
        if (target.lessonId() != id) { throw denied(); }
        if ("ANSWER".equals(kind)) {
            if (!"CHECK".equals(target.kind()) || !"OPEN".equals(target.state())) { throw conflict("本轮检查已关闭"); }
        } else if ("RESPONSE".equals(kind)) {
            if (!Set.of("REQUEST", "FEELING").contains(target.kind())) { throw invalid("请选择学生反馈或请求进行回应"); }
        } else { throw invalid("此类反馈不接受关联记录"); }
    }
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void eventState(long id, String user, String eventId, String next) {
        var current = lesson(id, user, false, true);
        if ("ARCHIVED".equals(current.state())) { throw conflict("归档课堂只读"); }
        var event = dao.event(eventId).orElseThrow(() -> invalid("记录不存在"));
        if (event.lessonId() != id || !event.author().equals(user)) { throw denied(); }
        if (!("REQUEST".equals(event.kind()) && "WITHDRAWN".equals(next))
                && !("CHECK".equals(event.kind()) && "CLOSED".equals(next))) { throw invalid("不支持该状态变更"); }
        if (Objects.equals(next, event.state())) { return; }
        if ("CHECK".equals(event.kind()) && "CLOSED".equals(next)) {
            dao.eventState(eventId, next);
            return;
        }
        if (!"PENDING".equals(event.state())) { throw conflict("仅未回应的请求可以撤回"); }
        dao.eventState(eventId, next);
    }
    public record Snapshot(Teaching.Lesson lesson, boolean owner, List<Teaching.Event> events,
                           List<Teaching.Event> openChecks, List<Teaching.Event> pendingRequests,
                           long pendingTotal, int page, boolean hasNext, Map<String, Teaching.Event> responses,
                           Map<String, String> displayNames, List<Teaching.Count> requestCounts,
                           List<String> repliedChecks) { }
    public Snapshot snapshot(long id, String user, int page) {
        return snapshot(id, user, page, EventView.ALL);
    }
    public Snapshot snapshot(long id, String user, int page, EventView view) {
        if (page < 0 || page > 400) { throw invalid("页码应为0–400"); }
        if (view == null) { throw invalid("请选择有效的记录视图"); }
        var item = lesson(id, user, false, false);
        boolean owner = dao.group(item.groupId(), false).orElseThrow().owner().equals(user);
        if (!owner && (view == EventView.REQUESTS || view == EventView.SENT)) { throw denied(); }
        var events = dao.events(id, user, owner, page, view);
        var responses = dao.latestResponses(events.stream().limit(50).filter(e -> "REQUEST".equals(e.kind()))
                .map(Teaching.Event::id).toList());
        var names = new java.util.HashMap<String, String>();
        var authors = new java.util.HashSet<String>();
        events.forEach(e -> authors.add(e.author()));
        responses.values().forEach(e -> authors.add(e.author()));
        accounts.findAllById(authors).forEach(a -> names.put(a.getUsername(), a.getRealName()));
        names.put("_erased_", "已注销用户");
        return new Snapshot(item, owner, events.stream().limit(50).toList(),
                dao.openChecks(id),
                owner ? dao.pendingRequests(id, 3) : List.of(), owner ? dao.pendingRequestCount(id) : 0,
                page, events.size() > 50, responses, names, dao.requestCounts(id, user, owner),
                owner ? List.of() : dao.repliedChecks(id, user));
    }
    public record CheckResult(Teaching.Event check, List<Teaching.Count> answers, long participants) { }
    public record Report(Teaching.Lesson lesson, int members, List<Teaching.Count> feelings,
                         List<Teaching.Count> requests, List<CheckResult> checks, List<Teaching.Minute> trend,
                         List<Teaching.Event> actions, String semantics) { }
    public Report report(long id, String user) {
        var item = lesson(id, user, true, false);
        var events = dao.reportEvents(id);
        var checks = events.stream().filter(e -> "CHECK".equals(e.kind()))
                .map(e -> {
                    var replies = dao.answers(e.id());
                    return new CheckResult(e, replies, replies.stream().mapToLong(Teaching.Count::count).sum());
                }).toList();
        var totals = new java.util.TreeMap<String, Long>();
        for (var event : events) {
            if ("FEELING".equals(event.kind())) {
                String key = event.createdAt().truncatedTo(java.time.temporal.ChronoUnit.MINUTES) + "|" + event.code();
                totals.merge(key, 1L, Long::sum);
            }
        }
        dao.erasedTrend(id).forEach(point -> totals.merge(point.minute() + "|" + point.code(), point.count(), Long::sum));
        var trend = totals.entrySet().stream().map(e -> new Teaching.Minute(e.getKey().split("\\|")[0],
                e.getKey().split("\\|")[1], e.getValue())).toList();
        return new Report(item, dao.group(item.groupId(), false).orElseThrow().members(), dao.feelings(id), dao.requests(id), checks,
                trend, events.stream().filter(e -> "RESPONSE".equals(e.kind())).toList(),
                "当前感受按最近5分钟每人最后一次表达统计。理解程度按已回复人数计算，每名学生每轮可回复一次。");
    }
}
