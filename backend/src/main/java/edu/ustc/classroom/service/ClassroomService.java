package edu.ustc.classroom.service;

import edu.ustc.classroom.domain.Classroom;
import edu.ustc.classroom.domain.Feedback;
import edu.ustc.classroom.repository.ClassroomRepository;
import edu.ustc.classroom.dao.EmojiDao;
import edu.ustc.classroom.repository.AccountRepository;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClassroomService {
    private static final Set<String> EMOJIS = Set.of("ENGAGED", "CONFUSED", "BORED", "NEED_HELP");
    private final ClassroomRepository classrooms;
    private final EmojiDao feedback;
    private final AccountRepository accounts;
    private final edu.ustc.classroom.dao.LegacyClassroomDao legacy;
    public record History(List<Feedback> items, int page, boolean hasNext) { }
    public ClassroomService(ClassroomRepository classrooms, EmojiDao feedback, AccountRepository accounts,
                            edu.ustc.classroom.dao.LegacyClassroomDao legacy) {
        this.classrooms = classrooms;
        this.feedback = feedback;
        this.accounts = accounts;
        this.legacy = legacy;
    }
    public List<Classroom> list() {
        return classrooms.findAll();
    }
    public Classroom require(Long id) {
        return classrooms.findById(id).orElseThrow(
                () -> new BusinessException(HttpStatus.NOT_FOUND, "课堂不存在"));
    }
    @Transactional
    public void lock(Long id) {
        classrooms.lockById(id).orElseThrow(
                () -> new BusinessException(HttpStatus.NOT_FOUND, "课堂不存在"));
    }
    @Transactional
    public Classroom create(String name, int expectedStudents) {
        return createOwned(name, expectedStudents, "teacher");
    }
    @Transactional
    public Classroom createForTeacher(String user, String name, int expectedStudents) {
        accounts.lockByUsername(user).filter(account -> account.isEnabled() && "TEACHER".equals(account.getRole()))
                .orElseThrow(() -> new BusinessException(HttpStatus.FORBIDDEN, "仅在用教师账号可创建课堂"));
        return createOwned(name, expectedStudents, user);
    }
    public boolean ownsLegacy(Long id, String user) {
        require(id);
        return legacy.owner(id).filter(user::equals).isPresent();
    }
    private Classroom createOwned(String name, int expectedStudents, String owner) {
        if (name == null || name.isBlank() || name.length() > 100
                || expectedStudents < 1 || expectedStudents > 120) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "名称为1–100字，人数为1–120");
        }
        var room = new Classroom();
        room.setName(name.strip());
        room.setExpectedStudents(expectedStudents);
        room.setCreatedAt(Instant.now());
        room = classrooms.saveAndFlush(room);
        legacy.register(room.getId(), owner);
        return room;
    }
    @Transactional
    public Feedback submit(Long classroomId, String username, String emoji) {
        require(classroomId);
        if (emoji == null || !EMOJIS.contains(emoji)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "不支持的反馈类型");
        }
        Instant now = Instant.now();
        // Legacy classrooms have no lesson state gate, so per-author frequency is the only abuse bound here.
        if (feedback.countRecent(classroomId, username, now.minusSeconds(60)) >= 30) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "反馈发送过于频繁，请一分钟后再试");
        }
        var item = new Feedback();
        item.setClassroomId(classroomId);
        item.setUsername(username);
        item.setEmoji(emoji);
        item.setAuthorRole(accounts.findById(username).map(account -> account.getRole()).orElse("UNKNOWN"));
        item.setCreatedAt(now);
        return feedback.add(item);
    }
    public List<Feedback> feedback(Long id) {
        require(id);
        return feedback.findByClassroom(id);
    }
    public History history(String username, int page, int size) {
        if (page < 0 || page > 10000 || size < 1 || size > 50) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "页码为0–10000，每页1–50条");
        }
        var items = feedback.findByUser(username, PageRequest.of(page, size,
                Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        return new History(items.getContent(), page, items.hasNext());
    }
}
