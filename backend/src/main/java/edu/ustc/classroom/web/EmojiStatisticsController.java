package edu.ustc.classroom.web;

import edu.ustc.classroom.domain.CombinedStatistics.Scope;
import edu.ustc.classroom.service.EmojiStatisticsService;
import java.security.Principal;
import java.time.LocalDate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/api/teaching/statistics", "/ui/teaching/statistics"})
public class EmojiStatisticsController {
    private final EmojiStatisticsService service;
    public EmojiStatisticsController(EmojiStatisticsService service) { this.service = service; }
    @GetMapping
    EmojiStatisticsService.Statistics statistics(Principal user, @RequestParam LocalDate from, @RequestParam LocalDate to,
            Scope scope,
            @RequestParam(defaultValue = "FEELING") String kind, @RequestParam(defaultValue = "0") int page) {
        return service.statistics(user.getName(), from, to, scope, kind, page);
    }
    @GetMapping(value = "/export", produces = "text/csv;charset=UTF-8")
    ResponseEntity<String> export(Principal user, @RequestParam LocalDate from, @RequestParam LocalDate to,
            Scope scope,
            @RequestParam(defaultValue = "FEELING") String kind) {
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=emoji-records.csv")
                .body(service.export(user.getName(), from, to, scope, kind));
    }
}
