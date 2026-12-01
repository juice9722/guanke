package edu.ustc.classroom.service;

import edu.ustc.classroom.dao.TeachingDao;
import edu.ustc.classroom.domain.CombinedStatistics.Scope;
import edu.ustc.classroom.domain.Teaching;
import edu.ustc.classroom.repository.AccountRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class EmojiStatisticsService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final TeachingDao dao;
    private final AccountRepository accounts;
    private final edu.ustc.classroom.dao.ErasedCounts erased;
    private final CombinedStatisticsService combined;
    public EmojiStatisticsService(TeachingDao dao, AccountRepository accounts, edu.ustc.classroom.dao.ErasedCounts erased,
                                  CombinedStatisticsService combined) {
        this.dao = dao;
        this.accounts = accounts;
        this.erased = erased;
        this.combined = combined;
    }
    public record Hour(int hour, String code, long count) { }
    public record Statistics(LocalDate from, LocalDate to, String kind, long total, long participants,
                             List<Teaching.Count> distribution, List<Hour> hourly, List<Teaching.Event> records,
                             int page, long recordTotal, long anonymousTotal) { }
    private String owner(String user, LocalDate from, LocalDate to, Scope scope, String kind) {
        if (from == null || to == null || to.isBefore(from) || java.time.temporal.ChronoUnit.DAYS.between(from, to) > 30
                || !Set.of("FEELING", "REQUEST", "RESPONSE", "ANSWER", "CHECK").contains(kind == null ? "" : kind)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "请选择1–31天的日期范围和有效事件类型");
        }
        var account = accounts.findById(user).orElseThrow(() -> new BusinessException(HttpStatus.FORBIDDEN, "账号不存在"));
        if (!account.isEnabled() || !Set.of("TEACHER", "ADMIN").contains(account.getRole())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "无统计权限");
        }
        return combined.validateScope(account, scope);
    }
    private List<Teaching.Event> records(String owner, LocalDate from, LocalDate to, Scope scope, String kind) {
        var rows = dao.statistics(from.atStartOfDay(ZONE).toInstant(), to.plusDays(1).atStartOfDay(ZONE).toInstant(),
                owner, scope.courseId(), scope.groupId(), scope.lessonId(), kind);
        if (rows.size() > 100000) { throw new BusinessException(HttpStatus.BAD_REQUEST, "范围超过十万条记录，请缩小日期范围"); }
        return rows;
    }
    public Statistics statistics(String user, LocalDate from, LocalDate to, String kind, int page) {
        return statistics(user, from, to, new Scope(null, null, null, null), kind, page);
    }
    public Statistics statistics(String user, LocalDate from, LocalDate to, Scope scope, String kind, int page) {
        if (page < 0 || page > 2000) { throw new BusinessException(HttpStatus.BAD_REQUEST, "页码范围0–2000"); }
        String selectedOwner = owner(user, from, to, scope, kind);
        var rows = records(selectedOwner, from, to, scope, kind);
        var counts = new java.util.TreeMap<String, Long>();
        var hours = new java.util.TreeMap<String, long[]>();
        for (var row : rows) {
            counts.merge(row.code(), 1L, Long::sum);
            var time = row.createdAt().atZone(ZONE);
            if (time.toLocalDate().equals(from)) { hours.computeIfAbsent(row.code(), k -> new long[24])[time.getHour()]++; }
        }
        var removed = erased.statistics(from.atStartOfDay(ZONE).toInstant(), to.plusDays(1).atStartOfDay(ZONE).toInstant(),
                selectedOwner, scope.courseId(), scope.groupId(), scope.lessonId(), kind);
        if (removed.size() > 100000) { throw new BusinessException(HttpStatus.BAD_REQUEST, "匿名汇总范围过大，请缩小日期范围"); }
        for (var bucket : removed) {
            counts.merge(bucket.code(), bucket.total(), Long::sum);
            var time = bucket.at().atZone(ZONE);
            if (time.toLocalDate().equals(from)) { hours.computeIfAbsent(bucket.code(), k -> new long[24])[time.getHour()] += bucket.total(); }
        }
        long anonymous = removed.stream().mapToLong(edu.ustc.classroom.dao.ErasedCounts.Bucket::total).sum();
        var histogram = new java.util.ArrayList<Hour>();
        hours.forEach((code, values) -> { for (int hour = 0; hour < 24; hour++) { histogram.add(new Hour(hour, code, values[hour])); } });
        return new Statistics(from, to, kind, rows.size() + anonymous,
                rows.stream().map(Teaching.Event::author).filter(author -> !"_erased_".equals(author)).distinct().count(),
                counts.entrySet().stream().map(e -> new Teaching.Count(e.getKey(), e.getValue())).toList(), histogram,
                rows.stream().skip((long) page * 50).limit(50).toList(), page, rows.size(), anonymous);
    }
    public String export(String user, LocalDate from, LocalDate to, String kind) {
        return export(user, from, to, new Scope(null, null, null, null), kind);
    }
    public String export(String user, LocalDate from, LocalDate to, Scope scope, String kind) {
        var rows = records(owner(user, from, to, scope, kind), from, to, scope, kind);
        var csv = new StringBuilder("\uFEFFid,lesson_id,author,kind,code,note,parent_id,state,time\r\n");
        for (var row : rows) {
            csv.append(cell(row.id())).append(',').append(row.lessonId()).append(',').append(cell(row.author())).append(',')
                    .append(cell(row.kind())).append(',').append(cell(row.code())).append(',').append(cell(row.note())).append(',')
                    .append(cell(row.parentId())).append(',').append(cell(row.state())).append(',').append(row.createdAt()).append("\r\n");
        }
        return csv.toString();
    }
    private String cell(String value) { return CsvCells.cell(value); }
}
