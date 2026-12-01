package edu.ustc.classroom.web;

import edu.ustc.classroom.domain.CombinedStatistics;
import edu.ustc.classroom.service.CombinedStatisticsService;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CombinedStatisticsController {
    private final CombinedStatisticsService service;
    public CombinedStatisticsController(CombinedStatisticsService service) { this.service = service; }
    @GetMapping({"/api/combined-statistics/courses", "/ui/combined-statistics/courses"})
    List<CombinedStatistics.Course> courses(Principal user) { return service.courses(user.getName()); }
    @GetMapping({"/api/combined-statistics/groups", "/ui/combined-statistics/groups"})
    List<CombinedStatistics.GroupChoice> groups(Principal user) { return service.groups(user.getName()); }
    @GetMapping({"/api/combined-statistics/lessons", "/ui/combined-statistics/lessons"})
    List<CombinedStatistics.LessonChoice> lessons(Principal user) { return service.lessons(user.getName()); }
    @GetMapping({"/api/combined-statistics", "/ui/combined-statistics"})
    CombinedStatistics.Statistics statistics(Principal user, @RequestParam LocalDate from, @RequestParam LocalDate to,
            CombinedStatistics.Scope scope,
            @RequestParam(defaultValue = "FEELING") String kind) {
        return service.statistics(user.getName(), from, to, scope, kind);
    }
    @GetMapping(value = {"/api/combined-statistics/export", "/ui/combined-statistics/export"}, produces = "text/csv;charset=UTF-8")
    String export(Principal user,
            @RequestParam LocalDate from, @RequestParam LocalDate to, CombinedStatistics.Scope scope,
            @RequestParam(defaultValue = "FEELING") String kind) {
        return service.export(user.getName(), from, to, scope, kind);
    }
}
