package edu.ustc.classroom.web;

import edu.ustc.classroom.service.TeachingService;
import java.security.Principal;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LegacyLessonContextController {
    private final TeachingService teaching;

    public LegacyLessonContextController(TeachingService teaching) {
        this.teaching = teaching;
    }

    // Android 0.4.35 can open lessons without displaying the removed schedule fields.
    @GetMapping("/api/planning/lessons/{id}/context")
    Map<String, Object> context(Principal user, @PathVariable long id) {
        teaching.authorizeLessonContext(id, user.getName());
        return Map.of();
    }
}
