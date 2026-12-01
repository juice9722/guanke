package edu.ustc.classroom.web;

import edu.ustc.classroom.domain.Teaching;
import edu.ustc.classroom.domain.Teaching.EventView;
import edu.ustc.classroom.service.TeachingService;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/api/teaching", "/ui/teaching"})
public class TeachingController {
    private final TeachingService service;
    private final edu.ustc.classroom.service.InteractionInbox inbox;
    public TeachingController(TeachingService service, edu.ustc.classroom.service.InteractionInbox inbox) {
        this.service = service;
        this.inbox = inbox;
    }
    @GetMapping("/notifications") edu.ustc.classroom.service.InteractionInbox.Inbox notifications(
            Principal user, @RequestParam(defaultValue = "-1") long after,
            @RequestParam(defaultValue = "false") boolean catchUpPending,
            @RequestParam(defaultValue = "false") boolean classroomReminders) {
        return inbox.read(user.getName(), after, catchUpPending, classroomReminders);
    }
    public record Name(String name) { }
    public record Join(String code) { }
    public record Joining(Boolean open) { }
    public record Member(String username) { }
    public record State(String state) { }
    @GetMapping("/groups") List<Teaching.Group> groups(Principal user) { return service.groups(user.getName()); }
    @PostMapping("/groups") Teaching.Group create(Principal user, @RequestBody Name input) {
        return service.createGroup(user.getName(), input.name());
    }
    @PostMapping("/join") Map<String, Boolean> join(Principal user, @RequestBody Join input) {
        service.join(user.getName(), input.code());
        return Map.of("joined", true);
    }
    @PostMapping("/groups/{id}/name") void rename(Principal user, @PathVariable String id, @RequestBody Name input) {
        service.renameGroup(id, user.getName(), input.name());
    }
    @PostMapping("/groups/{id}/joining") void joining(Principal user, @PathVariable String id, @RequestBody Joining input) {
        service.joining(id, user.getName(), input.open());
    }
    @GetMapping("/groups/{id}/members") List<Teaching.Member> members(Principal user, @PathVariable String id) {
        return service.members(id, user.getName());
    }
    @PostMapping("/groups/{id}/remove") void remove(Principal user, @PathVariable String id, @RequestBody Member input) {
        service.removeMember(id, user.getName(), input.username());
    }
    @GetMapping("/groups/{id}/lessons") List<Teaching.Lesson> lessons(Principal user, @PathVariable String id) {
        return service.lessons(id, user.getName());
    }
    @PostMapping("/groups/{id}/lessons") Teaching.Lesson createLesson(Principal user, @PathVariable String id, @RequestBody Name input) {
        return service.createLesson(id, user.getName(), input.name());
    }
    @PostMapping("/lessons/{id}/state") void state(Principal user, @PathVariable long id, @RequestBody State input) {
        service.state(id, user.getName(), input.state());
    }
    @PostMapping("/lessons/{id}/topic") void topic(Principal user, @PathVariable long id, @RequestBody Name input) {
        service.topic(id, user.getName(), input.name());
    }
    @GetMapping("/lessons/{id}") TeachingService.Snapshot snapshot(Principal user, @PathVariable long id,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "ALL") EventView view) {
        return service.snapshot(id, user.getName(), page, view);
    }
    @PostMapping("/lessons/{id}/events") Teaching.Event event(Principal user, @PathVariable long id, @RequestBody Teaching.Submission input) {
        return service.submit(id, user.getName(), input);
    }
    @PostMapping("/lessons/{id}/events/{eventId}/state") void eventState(Principal user, @PathVariable long id,
            @PathVariable String eventId, @RequestBody State input) {
        service.eventState(id, user.getName(), eventId, input.state());
    }
    @GetMapping("/lessons/{id}/report") TeachingService.Report report(Principal user, @PathVariable long id) {
        return service.report(id, user.getName());
    }
}
