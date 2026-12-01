package edu.ustc.classroom.service;

import edu.ustc.classroom.dao.CombinedStatisticsDao;
import edu.ustc.classroom.dao.TeachingDao;
import edu.ustc.classroom.domain.CombinedStatistics;
import edu.ustc.classroom.domain.CombinedStatistics.Course;
import edu.ustc.classroom.domain.CombinedStatistics.Scope;
import edu.ustc.classroom.domain.UserAccount;
import edu.ustc.classroom.repository.AccountRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class CombinedStatisticsService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final CombinedStatisticsDao dao;
    private final TeachingDao teaching;
    private final AccountRepository accounts;
    public CombinedStatisticsService(CombinedStatisticsDao dao, TeachingDao teaching, AccountRepository accounts) {
        this.dao = dao;
        this.teaching = teaching;
        this.accounts = accounts;
    }
    private BusinessException error(HttpStatus status, String message) { return new BusinessException(status, message); }
    private UserAccount actor(String user) {
        return accounts.findById(user).filter(a -> a.isEnabled() && Set.of("TEACHER", "ADMIN").contains(a.getRole()))
                .orElseThrow(() -> error(HttpStatus.FORBIDDEN, "仅教师或管理员可使用组合统计"));
    }
    private String owner(UserAccount account) { return "ADMIN".equals(account.getRole()) ? null : account.getUsername(); }
    private void owns(UserAccount account, String resourceOwner) {
        if (!"ADMIN".equals(account.getRole()) && !Objects.equals(resourceOwner, account.getUsername())) {
            throw error(HttpStatus.FORBIDDEN, "无权查看其他教师的数据");
        }
    }
    public List<Course> courses(String user) {
        var rows = dao.courses(owner(actor(user)));
        if (rows.size() > 1000) { throw error(HttpStatus.BAD_REQUEST, "课程超过查询上限，请缩小管理范围"); }
        return rows;
    }
    public List<CombinedStatistics.GroupChoice> groups(String user) {
        var rows = dao.groupChoices(owner(actor(user)));
        if (rows.size() > 500) { throw error(HttpStatus.BAD_REQUEST, "班级超过查询上限"); }
        return rows;
    }
    public List<CombinedStatistics.LessonChoice> lessons(String user) {
        var rows = dao.lessonChoices(owner(actor(user)));
        if (rows.size() > 2000) { throw error(HttpStatus.BAD_REQUEST, "课堂超过查询上限"); }
        return rows;
    }
    private void dates(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > 30) {
            throw error(HttpStatus.BAD_REQUEST, "请选择1–31天的日期范围");
        }
    }
    public CombinedStatistics.Statistics statistics(String user, LocalDate from, LocalDate to, String course, String group, String kind) {
        return statistics(user, from, to, new Scope(course, group, null, null), kind);
    }
    public CombinedStatistics.Statistics statistics(String user, LocalDate from, LocalDate to, Scope scope, String kind) {
        dates(from, to);
        var account = actor(user);
        if (!Set.of("FEELING", "REQUEST", "RESPONSE", "ANSWER", "CHECK").contains(kind == null ? "" : kind)) {
            throw error(HttpStatus.BAD_REQUEST, "事件类型无效");
        }
        String selectedOwner = validateScope(account, scope);
        var rows = dao.statistics(from.atStartOfDay(ZONE).toInstant(), to.plusDays(1).atStartOfDay(ZONE).toInstant(),
                selectedOwner, scope.courseId(), scope.groupId(), scope.lessonId(), kind);
        if (rows.size() > 100000) { throw error(HttpStatus.BAD_REQUEST, "统计超过十万条，请缩小范围"); }
        record Key(LocalDate day, String code) implements Comparable<Key> {
            @Override public int compareTo(Key other) {
                int date = day.compareTo(other.day());
                return date == 0 ? code.compareTo(other.code()) : date;
            }
        }
        var buckets = new java.util.TreeMap<Key, long[]>();
        var participants = new java.util.HashSet<String>();
        for (var row : rows) {
            var bucket = buckets.computeIfAbsent(new Key(row.at().atZone(ZONE).toLocalDate(), row.code()), k -> new long[2]);
            bucket[0] += row.count();
            if (row.anonymous()) { bucket[1] += row.count(); }
            else if (!"_erased_".equals(row.author())) { participants.add(row.author()); }
        }
        return new CombinedStatistics.Statistics(from, to, scope.courseId(), scope.groupId(), kind, rows.stream().mapToLong(CombinedStatisticsDao.StatisticRow::count).sum(),
                participants.size(), rows.stream().filter(CombinedStatisticsDao.StatisticRow::anonymous).mapToLong(CombinedStatisticsDao.StatisticRow::count).sum(),
                buckets.entrySet().stream().map(e -> new CombinedStatistics.Bucket(e.getKey().day(), e.getKey().code(), e.getValue()[0], e.getValue()[1])).toList());
    }
    String validateScope(UserAccount account, Scope scope) {
        if (scope.teacher() != null) { owns(account, scope.teacher()); }
        if (scope.courseId() != null) {
            owns(account, dao.course(scope.courseId()).orElseThrow(() -> error(HttpStatus.NOT_FOUND, "课程不存在")).owner());
        }
        if (scope.groupId() != null) { validateGroup(account, scope.groupId()); }
        if (scope.lessonId() != null) {
            var lesson = teaching.lesson(scope.lessonId(), false)
                    .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "课堂不存在"));
            validateGroup(account, lesson.groupId());
        }
        return scope.teacher() == null ? owner(account) : scope.teacher();
    }
    private void validateGroup(UserAccount account, String group) {
        owns(account, teaching.group(group, false).orElseThrow(() -> error(HttpStatus.NOT_FOUND, "班级不存在")).owner());
    }
    public String export(String user, LocalDate from, LocalDate to, String course, String group, String kind) {
        return export(user, from, to, new Scope(course, group, null, null), kind);
    }
    public String export(String user, LocalDate from, LocalDate to, Scope scope, String kind) {
        var result = statistics(user, from, to, scope, kind);
        var csv = new StringBuilder("\uFEFFdate,kind,code,count,anonymous_count\r\n");
        result.buckets().forEach(b -> csv.append(b.date()).append(',').append(CsvCells.cell(kind)).append(',').append(CsvCells.cell(b.code()))
                .append(',').append(b.count()).append(',').append(b.anonymousCount()).append("\r\n"));
        return csv.toString();
    }
}
