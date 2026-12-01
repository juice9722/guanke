package edu.ustc.classroom.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.ustc.classroom.domain.AnalysisTask;
import edu.ustc.classroom.domain.Classroom;
import edu.ustc.classroom.domain.Feedback;
import edu.ustc.classroom.service.ClassroomService;
import edu.ustc.classroom.service.MediaStore;
import edu.ustc.classroom.service.TaskService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping({"/api", "/ui"})
public class ApiController {
    private final edu.ustc.classroom.service.AccountService accounts;
    private final ClassroomService classrooms;
    private final TaskService tasks;
    private final MediaStore media;
    private final ObjectMapper mapper;
    private final edu.ustc.classroom.service.TeachingService teaching;
    public record NewClassroom(String name, int expectedStudents) { }
    public record NewFeedback(String emoji) { }
    public record TaskView(String id, Long classroomId, String status, int attempts,
                           Instant createdAt, String errorCode, JsonNode result,
                           String mediaSha256) { }
    public ApiController(ClassroomService classrooms, TaskService tasks,
                         MediaStore media, ObjectMapper mapper, edu.ustc.classroom.service.TeachingService teaching,
                         edu.ustc.classroom.service.AccountService accounts) {
        this.accounts = accounts;
        this.classrooms = classrooms;
        this.tasks = tasks;
        this.media = media;
        this.mapper = mapper;
        this.teaching = teaching;
    }
    @GetMapping("/me")
    Map<String, Object> me(org.springframework.security.core.Authentication principal) {
        String role = principal.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority())) ? "ADMIN"
                : principal.getAuthorities().stream().anyMatch(a -> "ROLE_TEACHER".equals(a.getAuthority())) ? "TEACHER" : "STUDENT";
        boolean renewal = principal.getPrincipal() instanceof edu.ustc.classroom.service.AccountPrincipal account
                && account.passwordChangeRequired();
        return Map.of("username", principal.getName(), "role", role, "realName", accounts.displayName(principal.getName()),
                "passwordChangeRequired", renewal);
    }
    @GetMapping("/me/feedback")
    ClassroomService.History history(Principal principal, @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "20") int size) {
        return classrooms.history(principal.getName(), page, size);
    }
    @GetMapping("/classrooms")
    List<Classroom> list(Principal principal) {
        return classrooms.list().stream().filter(room -> {
            try {
                teaching.authorizeAnalysis(room.getId(), principal.getName());
                return true;
            }
            catch (edu.ustc.classroom.service.BusinessException denied) { return false; }
        }).toList();
    }
    @PostMapping("/classrooms")
    @PreAuthorize("hasRole('TEACHER')")
    Classroom create(@RequestBody NewClassroom request, Principal principal) {
        return classrooms.createForTeacher(principal.getName(), request.name(), request.expectedStudents());
    }
    @PostMapping("/classrooms/{id}/feedback")
    Feedback feedback(@PathVariable Long id, @RequestBody NewFeedback request, Principal principal) {
        if (teaching.managed(id)) {
            throw new edu.ustc.classroom.service.BusinessException(org.springframework.http.HttpStatus.CONFLICT,
                    "本课堂请使用 Emoji 互动入口，避免绕过成员与课堂状态校验");
        }
        return classrooms.submit(id, principal.getName(), request.emoji());
    }
    @GetMapping("/classrooms/{id}/feedback")
    @PreAuthorize("hasRole('TEACHER')")
    List<Feedback> feedbackList(@PathVariable Long id, Principal principal) {
        teaching.authorizeAnalysis(id, principal.getName());
        return classrooms.feedback(id);
    }
    @PostMapping(value = "/classrooms/{id}/tasks", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('TEACHER')")
    ResponseEntity<TaskView> upload(@PathVariable Long id,
                                    @RequestHeader("Idempotency-Key") String key,
                                    @RequestParam("file") MultipartFile file, Principal principal) throws IOException {
        teaching.authorizeAnalysis(id, principal.getName());
        classrooms.require(id);
        var stored = media.save(file);
        boolean retained = false;
        try {
            AnalysisTask task;
            try {
                task = tasks.create(id, key, stored);
            } catch (DataIntegrityViolationException conflict) {
                task = tasks.findDuplicate(id, key, stored.hash());
            }
            retained = task.getMediaPath().equals(stored.path());
            return ResponseEntity.accepted().body(view(task, true));
        } finally {
            if (!retained) {
                media.delete(stored.path());
            }
        }
    }
    @GetMapping("/classrooms/{id}/tasks")
    List<TaskView> taskList(@PathVariable Long id, Principal principal, HttpServletRequest request) {
        teaching.authorizeAnalysis(id, principal.getName());
        boolean includeTracks = !request.getRequestURI().startsWith(request.getContextPath() + "/ui/");
        return tasks.list(id).stream().map(task -> compactView(task, includeTracks)).toList();
    }
    @GetMapping("/tasks/{id}")
    TaskView task(@PathVariable String id, Principal principal) {
        var task = tasks.require(id);
        teaching.authorizeAnalysis(task.getClassroomId(), principal.getName());
        return view(task, true);
    }
    @PostMapping("/tasks/{id}/retry")
    TaskView retry(@PathVariable String id, Principal principal) {
        teaching.authorizeAnalysis(tasks.require(id).getClassroomId(), principal.getName());
        tasks.retry(id);
        return view(tasks.require(id));
    }
    @GetMapping(value = "/classrooms/{id}/export", produces = "text/csv;charset=UTF-8")
    ResponseEntity<String> export(@PathVariable Long id, Principal principal) {
        teaching.authorizeAnalysis(id, principal.getName());
        var csv = new StringBuilder("\uFEFFsource,id,time,value,status,author_role\r\n");
        for (var item : classrooms.feedback(id)) {
            csv.append("SELF_REPORT,").append(item.getId()).append(',').append(item.getCreatedAt())
                    .append(',').append(edu.ustc.classroom.service.CsvCells.cell(item.getEmoji())).append(",RECORDED,")
                    .append(edu.ustc.classroom.service.CsvCells.cell(item.getAuthorRole())).append("\r\n");
        }
        for (var task : tasks.list(id)) {
            if (task.getResultJson() != null && view(task).result().has("three_class_analysis")) {
                var counts = view(task).result().path("three_class_analysis").path("summary").path("counts");
                for (String label : edu.ustc.classroom.service.ThreeClassAnalysis.LABELS) {
                    csv.append("VISION_THREE_CLASS_").append(label.toUpperCase(java.util.Locale.ROOT)).append(',')
                            .append(task.getId()).append(',').append(task.getCreatedAt()).append(',')
                            .append(counts.path(label).asInt()).append(',')
                            .append(edu.ustc.classroom.service.CsvCells.cell(task.getStatus())).append(",\r\n");
                }
                continue;
            }
            String rate = "";
            if (task.getResultJson() != null) {
                var value = view(task).result().path("summary").path("head_up_rate");
                rate = value.isNumber() ? Double.toString(value.asDouble()) : "";
            }
            csv.append("VISION,").append(task.getId()).append(',').append(task.getCreatedAt())
                    .append(',').append(rate).append(',').append(edu.ustc.classroom.service.CsvCells.cell(task.getStatus())).append(",\r\n");
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=classroom-" + id + ".csv").body(csv.toString());
    }
    private TaskView view(AnalysisTask task) {
        return view(task, false);
    }
    private TaskView view(AnalysisTask task, boolean includeDigest) {
        try {
            return new TaskView(task.getId(), task.getClassroomId(), task.getStatus(), task.getAttempts(),
                    task.getCreatedAt(), task.getErrorCode(),
                    task.getResultJson() == null ? null : mapper.readTree(task.getResultJson()),
                    includeDigest ? task.getContentHash() : null);
        } catch (IOException exception) {
            throw new IllegalStateException("Stored inference result is invalid", exception);
        }
    }
    private TaskView compactView(AnalysisTask task, boolean includeTracks) {
        var item = view(task);
        if (item.result() == null) {
            return item;
        }
        var result = mapper.createObjectNode();
        result.set("summary", item.result().path("summary"));
        result.set("model_version", item.result().path("model_version"));
        if (item.result().has("three_class_analysis")) {
            var analysis = item.result().path("three_class_analysis");
            if (!includeTracks && analysis instanceof ObjectNode object) {
                ObjectNode summary = object.deepCopy();
                summary.remove("tracks");
                analysis = summary;
            }
            result.set("three_class_analysis", analysis);
        }
        var observations = result.putArray("observations");
        for (var observation : item.result().path("observations")) {
            if (observation.path("learning_state").isObject()) {
                var compact = observations.addObject();
                compact.set("region", observation.path("region"));
                compact.set("learning_state", observation.path("learning_state"));
            }
        }
        return new TaskView(item.id(), item.classroomId(), item.status(), item.attempts(),
                item.createdAt(), item.errorCode(), result, null);
    }
}
