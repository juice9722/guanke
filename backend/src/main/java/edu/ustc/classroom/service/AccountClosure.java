package edu.ustc.classroom.service;

import edu.ustc.classroom.dao.ErasedCounts;
import edu.ustc.classroom.dao.TeachingDao;
import edu.ustc.classroom.domain.Teaching;
import edu.ustc.classroom.repository.AccountRepository;
import edu.ustc.classroom.repository.TokenRepository;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountClosure {
    private final AccountService authentication;
    private final AccountRepository accounts;
    private final TokenRepository tokens;
    private final PasswordEncoder encoder;
    private final JdbcTemplate sql;
    private final TeachingDao teaching;
    private final ErasedCounts counts;
    private final MediaStore media;
    private final VisionArchive visionArchive;
    public record Receipt(String id, String state) { }
    public AccountClosure(AccountService authentication, AccountRepository accounts, TokenRepository tokens,
                          PasswordEncoder encoder, JdbcTemplate sql, TeachingDao teaching, ErasedCounts counts,
                          MediaStore media, VisionArchive visionArchive) {
        this.authentication = authentication;
        this.accounts = accounts;
        this.tokens = tokens;
        this.encoder = encoder;
        this.sql = sql;
        this.teaching = teaching;
        this.counts = counts;
        this.media = media;
        this.visionArchive = visionArchive;
    }
    @Transactional(timeout = 15)
    public Receipt request(String user, String password, Boolean confirmed) {
        if (!Boolean.TRUE.equals(confirmed)) { throw invalid("请先确认注销账号及数据处理规则"); }
        var account = accounts.lockByUsername(user).orElseThrow(() -> invalid("账号不存在"));
        if ("ADMIN".equals(account.getRole())) { throw invalid("管理员账号请先交由系统维护人员处理"); }
        authentication.verifyCurrentPassword(user, password);
        if (account.getClosedAt() != null) { throw invalid("账号注销已受理"); }
        var groups = sql.queryForList("SELECT id FROM teaching_group WHERE owner_name=? ORDER BY id FOR UPDATE", String.class, user);
        for (String group : groups) {
            if (sql.queryForObject("SELECT COUNT(*) FROM teaching_lesson WHERE group_id=? AND state IN ('LIVE','PAUSED')", Long.class, group) > 0) {
                throw invalid("请先结束正在进行或暂停的课堂，再注销账号");
            }
            if (sql.queryForObject("SELECT COUNT(*) FROM analysis_task a JOIN teaching_lesson l ON l.classroom_id=a.classroom_id "
                    + "WHERE l.group_id=? AND a.status IN ('PENDING','RUNNING')", Long.class, group) > 0) {
                throw invalid("仍有分析任务正在处理，请待任务完成后再注销");
            }
        }
        sql.queryForList("SELECT c.id FROM classroom c JOIN legacy_classroom_owner o ON o.classroom_id=c.id "
                + "WHERE o.owner_name=? ORDER BY c.id FOR UPDATE", Long.class, user);
        if (sql.queryForObject("SELECT COUNT(*) FROM analysis_task a JOIN legacy_classroom_owner o ON o.classroom_id=a.classroom_id "
                + "WHERE o.owner_name=? AND a.status IN ('PENDING','RUNNING')", Long.class, user) > 0) {
            throw invalid("仍有分析任务正在处理，请待任务完成后再注销");
        }
        sql.update("UPDATE teaching_group SET joining_open=false WHERE owner_name=?", user);
        account.setEnabled(false);
        account.setClosedAt(Instant.now());
        account.setRealName(null);
        account.setPasswordHash(encoder.encode(UUID.randomUUID().toString()));
        account.setCredentialVersion(account.getCredentialVersion() + 1);
        tokens.deleteByUsername(user);
        String id = UUID.randomUUID().toString();
        Timestamp now = Timestamp.from(Instant.now());
        sql.update("INSERT INTO account_closure(id,username,state,created_at,updated_at) VALUES (?,?,'ERASING',?,?)", id, user, now, now);
        return new Receipt(id, "ERASING");
    }
    public Receipt status(String id) {
        if (id == null || !id.matches("[a-f0-9-]{36}")) { throw invalid("注销回执无效"); }
        return sql.query("SELECT id,state FROM account_closure WHERE id=?", (row, index) -> new Receipt(row.getString(1), row.getString(2)), id)
                .stream().findFirst().orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "注销回执不存在"));
    }
    @Transactional(timeout = 30)
    public void processNext() {
        var jobs = sql.queryForList("SELECT id,username,state FROM account_closure WHERE state IN ('ERASING','FILES') ORDER BY created_at LIMIT 1 FOR UPDATE");
        if (jobs.isEmpty()) { return; }
        var job = jobs.getFirst();
        String id = (String) job.get("id");
        if ("FILES".equals(job.get("state"))) {
            finishFiles(id);
            return;
        }
        String user = (String) job.get("username");
        var lessons = sql.queryForList("SELECT DISTINCT classroom_id FROM teaching_event WHERE author_name=? ORDER BY classroom_id LIMIT 1", Long.class, user);
        if (!lessons.isEmpty()) {
            eraseEvents(lessons.getFirst(), user);
            touch(id);
            return;
        }
        if (eraseLegacy(user)) {
            touch(id);
            return;
        }
        var tasks = sql.query("SELECT a.id,a.media_path,a.result_json FROM analysis_task a WHERE (a.media_path<>'' OR a.content_hash<>'') AND "
                + "(EXISTS (SELECT 1 FROM teaching_lesson l JOIN teaching_group g ON g.id=l.group_id WHERE l.classroom_id=a.classroom_id AND g.owner_name=?) "
                + "OR EXISTS (SELECT 1 FROM legacy_classroom_owner o WHERE o.classroom_id=a.classroom_id AND o.owner_name=?)) LIMIT 20 FOR UPDATE",
                (row, index) -> new OwnedMedia(row.getString("id"), row.getString("media_path"), row.getString("result_json")), user, user);
        for (var task : tasks) {
            if (task.path() != null && !task.path().isBlank()) {
                sql.update("INSERT INTO closure_media_cleanup(id,closure_id,media_path,state,next_attempt) VALUES (?,?,?,'PENDING',?)",
                        task.id(), id, task.path(), Timestamp.from(Instant.now()));
            }
            sql.update("UPDATE analysis_task SET media_path='',content_hash='',request_key=id,result_json=? WHERE id=?",
                    visionArchive.anonymize(task.result()), task.id());
        }
        if (!tasks.isEmpty()) {
            touch(id);
            return;
        }
        sql.update("UPDATE teaching_lesson SET state='ARCHIVED',topic='' WHERE group_id IN (SELECT id FROM teaching_group WHERE owner_name=?)", user);
        sql.update("UPDATE teaching_group SET owner_name='_erased_',joining_open=false WHERE owner_name=?", user);
        sql.update("UPDATE legacy_classroom_owner SET owner_name='_erased_' WHERE owner_name=?", user);
        sql.update("DELETE FROM teaching_member WHERE username=?", user);
        sql.update("UPDATE account_audit SET actor='_erased_' WHERE actor=?", user);
        sql.update("UPDATE account_audit SET subject='_erased_' WHERE subject=?", user);
        sql.update("INSERT INTO retired_login(username_digest) VALUES (?)", AccountService.retiredLoginDigest(user));
        tokens.deleteByUsername(user);
        accounts.deleteById(user);
        accounts.flush();
        sql.update("UPDATE account_closure SET username=NULL,state='FILES',updated_at=? WHERE id=?", Timestamp.from(Instant.now()), id);
    }
    private record OwnedMedia(String id, String path, String result) { }
    private void eraseEvents(long lesson, String user) {
        sql.queryForList("SELECT id FROM classroom WHERE id=? FOR UPDATE", lesson);
        var rows = teaching.reportEvents(lesson).stream().filter(event -> event.author().equals(user)).toList();
        counts.preserve(lesson, rows);
        var remove = rows.stream().filter(event -> !Set.of("CHECK", "RESPONSE").contains(event.kind())).map(Teaching.Event::id).toList();
        for (int start = 0; start < remove.size(); start += 250) {
            var ids = remove.subList(start, Math.min(start + 250, remove.size()));
            String parameters = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
            sql.update("UPDATE teaching_event SET parent_id=NULL WHERE parent_id IN (" + parameters + ")", ids.toArray());
            sql.update("DELETE FROM teaching_event WHERE id IN (" + parameters + ")", ids.toArray());
        }
        // These skeletons belong to other members' answer/response history; no author or free text remains.
        sql.update("UPDATE teaching_event SET author_name='_erased_',note='',request_key=id,"
                + "state=CASE WHEN kind='CHECK' THEN 'CLOSED' ELSE state END WHERE classroom_id=? AND author_name=?", lesson, user);
    }
    private boolean eraseLegacy(String user) {
        var lessons = sql.queryForList("SELECT classroom_id FROM feedback WHERE username=? ORDER BY id LIMIT 1", Long.class, user);
        if (lessons.isEmpty()) { return false; }
        long lesson = lessons.getFirst();
        sql.queryForList("SELECT id FROM classroom WHERE id=? FOR UPDATE", lesson);
        var rows = sql.query("SELECT * FROM feedback WHERE classroom_id=? AND username=? ORDER BY id LIMIT 500", (row, index) ->
                new Teaching.Event(Long.toString(row.getLong("id")), lesson, "", "LEGACY_FEELING", row.getString("emoji"), "", null,
                        row.getString("author_role"), row.getTimestamp("created_at").toInstant()), lesson, user);
        counts.preserve(lesson, rows);
        var ids = rows.stream().map(event -> Long.parseLong(event.id())).toArray();
        String parameters = String.join(",", java.util.Collections.nCopies(ids.length, "?"));
        sql.update("DELETE FROM feedback WHERE id IN (" + parameters + ")", ids);
        return true;
    }
    private void finishFiles(String id) {
        var files = sql.queryForList("SELECT id,media_path,attempts FROM closure_media_cleanup WHERE closure_id=? AND state='PENDING' "
                + "AND next_attempt<=? LIMIT 20 FOR UPDATE", id, Timestamp.from(Instant.now()));
        for (var file : files) {
            try {
                media.delete((String) file.get("media_path"));
                sql.update("DELETE FROM closure_media_cleanup WHERE id=?", file.get("id"));
            } catch (IOException | IllegalArgumentException failure) {
                int attempts = ((Number) file.get("attempts")).intValue() + 1;
                sql.update("UPDATE closure_media_cleanup SET attempts=?,state=?,next_attempt=? WHERE id=?", attempts,
                        attempts >= 12 ? "FAILED" : "PENDING", Timestamp.from(Instant.now().plusSeconds(60)), file.get("id"));
            }
        }
        if (sql.queryForObject("SELECT COUNT(*) FROM closure_media_cleanup WHERE closure_id=? AND state='FAILED'", Long.class, id) > 0) {
            sql.update("UPDATE account_closure SET state='NEEDS_ATTENTION' WHERE id=?", id);
        } else if (sql.queryForObject("SELECT COUNT(*) FROM closure_media_cleanup WHERE closure_id=?", Long.class, id) == 0) {
            sql.update("UPDATE account_closure SET state='DONE',updated_at=? WHERE id=?", Timestamp.from(Instant.now()), id);
        }
    }
    public void failedAttempt() {
        var jobs = sql.queryForList("SELECT id,attempts FROM account_closure WHERE state IN ('ERASING','FILES') ORDER BY created_at LIMIT 1");
        if (!jobs.isEmpty()) {
            var job = jobs.getFirst();
            int attempts = ((Number) job.get("attempts")).intValue() + 1;
            sql.update("UPDATE account_closure SET attempts=?,state=CASE WHEN ?>=12 THEN 'NEEDS_ATTENTION' ELSE state END WHERE id=?", attempts, attempts, job.get("id"));
        }
    }
    @Transactional(timeout = 15)
    public Receipt retry(String actor, String password, String id) {
        accounts.findById(actor).filter(account -> account.isEnabled() && "ADMIN".equals(account.getRole()))
                .orElseThrow(() -> new BusinessException(HttpStatus.FORBIDDEN, "仅管理员可重试清理"));
        authentication.verifyCurrentPassword(actor, password);
        status(id);
        var jobs = sql.queryForList("SELECT username,state FROM account_closure WHERE id=? FOR UPDATE", id);
        if (!"NEEDS_ATTENTION".equals(jobs.getFirst().get("state"))) { throw invalid("当前清理任务无需手动重试"); }
        sql.update("UPDATE closure_media_cleanup SET state='PENDING',attempts=0,next_attempt=? WHERE closure_id=?", Timestamp.from(Instant.now()), id);
        String state = jobs.getFirst().get("username") == null ? "FILES" : "ERASING";
        sql.update("UPDATE account_closure SET state=?,attempts=0,updated_at=? WHERE id=?", state, Timestamp.from(Instant.now()), id);
        sql.update("INSERT INTO account_audit(id,actor,subject,action,created_at) VALUES (?,?,?,?,?)",
                UUID.randomUUID().toString(), actor, id, "CLOSURE_RETRY", Timestamp.from(Instant.now()));
        return new Receipt(id, state);
    }
    private void touch(String id) { sql.update("UPDATE account_closure SET updated_at=? WHERE id=?", Timestamp.from(Instant.now()), id); }
    private BusinessException invalid(String message) { return new BusinessException(HttpStatus.CONFLICT, message); }
}
