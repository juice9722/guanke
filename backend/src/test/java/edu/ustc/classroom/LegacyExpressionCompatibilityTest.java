package edu.ustc.classroom;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.ustc.classroom.dao.ExpressionTrialDao;
import edu.ustc.classroom.service.AiInferenceClient;
import edu.ustc.classroom.service.BasicExpressionResult;
import edu.ustc.classroom.service.BusinessException;
import edu.ustc.classroom.service.ClassroomService;
import edu.ustc.classroom.service.MediaRetentionService;
import edu.ustc.classroom.service.MediaStore;
import edu.ustc.classroom.service.TaskService;
import edu.ustc.classroom.service.TaskWorker;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:basic-expression;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.username=sa", "spring.datasource.password=", "app.teacher-password=test-teacher",
        "app.student-password=test-student", "app.ai-token=test-ai", "app.worker-enabled=false",
        "app.media-dir=./target/expression-media"})
@AutoConfigureMockMvc
class LegacyExpressionCompatibilityTest {
    @Autowired TaskService tasks;
    @Autowired ClassroomService classrooms;
    @Autowired MediaStore media;
    @Autowired ExpressionTrialDao trials;
    @Autowired BasicExpressionResult results;
    @Autowired MediaRetentionService retention;
    @Autowired ObjectMapper json;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate sql;
    private long lesson;
    @BeforeEach void setup() {
        sql.update("DELETE FROM analysis_task");
        lesson = classrooms.create("琛ㄦ紨娴嬭瘯鍚堟垚璇惧爞", 5).getId();
    }
    private MockMultipartFile image() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return new MockMultipartFile("file", "synthetic.png", "image/png", bytes.toByteArray());
    }
    private ObjectNode fixture() {
        var root = json.createObjectNode();
        root.put("schema_version", "basic-expressions-1.0").put("source", "AI").put("purpose", "SCRIPTED_DEMONSTRATION")
                .put("sampled_frames", 1).put("elapsed_seconds", 0.2);
        var analysis = root.putObject("expression_analysis");
        analysis.put("scope", "DETECTED_FACE_OBSERVATIONS").put("status", "EXPERIMENTAL").put("model_version", "synthetic-contract-fixture")
                .put("student_identity", false).put("score_calibrated", false);
        var observations = analysis.putArray("observations");
        var summary = analysis.putObject("summary");
        summary.put("detected_face_observations", 9).put("classified_face_observations", 8).put("coverage", 8.0 / 9);
        var counts = summary.putObject("counts");
        for (var expression : BasicExpressionResult.Expression.values()) {
            counts.put(expression.name(), 1);
            var observation = observations.addObject();
            observation.put("quality", "CLASSIFIED").put("expression", expression.name());
            var scores = observation.putObject("expression_scores");
            for (var code : BasicExpressionResult.Expression.values()) { scores.put(code.name(), code == expression ? 1 : 0); }
        }
        observations.addObject().put("quality", "UNAVAILABLE").put("unavailable_reason", "SYNTHETIC_LOW_QUALITY");
        return root;
    }
    @Test void eightBusinessMappingsAndUnknownCoverageStaySeparateFromThreeSelfReports() {
        var summary = results.validate(fixture());
        assertThat(summary.detected()).isEqualTo(9);
        assertThat(summary.classified()).isEqualTo(8);
        assertThat(summary.counts()).hasSize(8).allSatisfy(item -> {
            assertThat(item.emoji()).isNotBlank();
            assertThat(item.label()).isNotBlank();
            assertThat(item.count()).isEqualTo(1);
        });
        assertThat(summary.counts()).extracting(BasicExpressionResult.Count::code).doesNotContain("ENGAGED", "CONFUSED", "BORED");
        var empty = fixture();
        ((ObjectNode) empty.path("expression_analysis")).putArray("observations");
        var total = (ObjectNode) empty.at("/expression_analysis/summary");
        total.put("detected_face_observations", 0).put("classified_face_observations", 0).putNull("coverage");
        Arrays.stream(BasicExpressionResult.Expression.values()).forEach(e -> ((ObjectNode) total.path("counts")).put(e.name(), 0));
        assertThat(results.validate(empty).coverage()).isNull();
    }
    @Test void closureRetainsOnlyAnonymousBasicExpressionCounts() throws Exception {
        String archived = new edu.ustc.classroom.service.VisionArchive(json).anonymize(fixture().toString());
        var root = json.readTree(archived);
        assertThat(root.path("observations")).isEmpty();
        assertThat(root.at("/basic_expression_totals/counts/Neutral").asLong()).isEqualTo(1);
        assertThat(root.has("expression_analysis")).isFalse();
        assertThat(archived).doesNotContain("expression_scores", "synthetic-contract-fixture");
    }
    @Test void malformedOrFabricatedInferenceContractsFailRatherThanBecomeNeutral() {
        for (String field : java.util.List.of("schema_version", "source", "purpose")) {
            var root = fixture();
            root.put(field, "WRONG");
            assertThatThrownBy(() -> results.validate(root)).isInstanceOf(IllegalStateException.class);
        }
        var wrongFrames = fixture();
        wrongFrames.put("sampled_frames", 121);
        assertThatThrownBy(() -> results.validate(wrongFrames)).isInstanceOf(IllegalStateException.class);
        var wrongCount = fixture();
        ((ObjectNode) wrongCount.at("/expression_analysis/summary/counts")).put("Neutral", 99);
        assertThatThrownBy(() -> results.validate(wrongCount)).isInstanceOf(IllegalStateException.class);
        var wrongLabel = fixture();
        ((ObjectNode) wrongLabel.at("/expression_analysis/observations/0")).put("expression", "ENGAGED");
        assertThatThrownBy(() -> results.validate(wrongLabel)).isInstanceOf(IllegalStateException.class);
        var wrongScore = fixture();
        ((ObjectNode) wrongScore.at("/expression_analysis/observations/0/expression_scores")).put("Anger", 0.1);
        assertThatThrownBy(() -> results.validate(wrongScore)).isInstanceOf(IllegalStateException.class);
        var wrongCoverage = fixture();
        ((ObjectNode) wrongCoverage.at("/expression_analysis/summary")).put("coverage", Double.NaN);
        assertThatThrownBy(() -> results.validate(wrongCoverage)).isInstanceOf(IllegalStateException.class);
        var wrongUnknown = fixture();
        ((ObjectNode) wrongUnknown.at("/expression_analysis/observations/8")).put("expression", "Neutral");
        assertThatThrownBy(() -> results.validate(wrongUnknown)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> results.parse("not-json")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> results.validate(null)).isInstanceOf(IllegalStateException.class);
    }
    @Test void retiredPendingTaskDoesNotInvokeInferenceOrDeleteMedia() throws Exception {
        var stored = media.save(image());
        var trial = tasks.create(lesson, "legacy-expression-pending", stored);
        sql.update("INSERT INTO expression_trial VALUES (?,'SCRIPTED_DEMONSTRATION')", trial.getId());
        var inference = mock(AiInferenceClient.class);
        new TaskWorker(tasks, inference, 180).process();
        verifyNoInteractions(inference);
        assertThat(tasks.require(trial.getId()).getStatus()).isEqualTo("FAILED");
        assertThat(tasks.require(trial.getId()).getErrorCode()).isEqualTo("ANALYSIS_MODE_RETIRED");
        assertThat(Files.exists(java.nio.file.Path.of(stored.path()))).isTrue();
        assertThatThrownBy(() -> tasks.retry(trial.getId())).isInstanceOf(BusinessException.class);
        assertThat(retention.view(trial.getId()).state()).isEqualTo(edu.ustc.classroom.dao.MediaRetentionDao.State.TEMPORARY);
    }
    @Test void archivedTasksRemainStoredButCannotBecomeCurrentResults() throws Exception {
        var stored = media.save(image());
        var trial = tasks.create(lesson, "legacy-expression-stored", stored);
        sql.update("INSERT INTO expression_trial VALUES (?,'SCRIPTED_DEMONSTRATION')", trial.getId());
        sql.update("UPDATE analysis_task SET status='SUCCEEDED',result_json=? WHERE id=?", fixture().toString(), trial.getId());
        assertThat(trials.contains(trial.getId())).isTrue();
        assertThat(tasks.list(lesson)).isEmpty();
        assertThat(tasks.require(trial.getId()).getResultJson()).contains("basic-expressions-1.0");
        assertThatThrownBy(() -> tasks.create(lesson, "legacy-expression-stored", stored)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tasks.findDuplicate(lesson, "legacy-expression-stored", stored.hash())).isInstanceOf(BusinessException.class);
        sql.update("UPDATE analysis_task SET status='RUNNING' WHERE id=?", trial.getId());
        assertThatThrownBy(() -> tasks.complete(trial.getId(), VisionFixtures.empty())).isInstanceOf(BusinessException.class);
        assertThat(tasks.require(trial.getId()).getResultJson()).contains("basic-expressions-1.0");
    }
    @Test void retiredTrialPageAndApiAreNoLongerExposed() throws Exception {
        var login = mvc.perform(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin()
                .user("teacher").password("test-teacher")).andExpect(status().is3xxRedirection()).andReturn();
        var session = (org.springframework.mock.web.MockHttpSession) login.getRequest().getSession(false);
        mvc.perform(get("/expression-trials").session(session)).andExpect(status().isNotFound());
        mvc.perform(get("/api/expression-trials/lessons/" + lesson).with(httpBasic("teacher", "test-teacher"))).andExpect(status().isNotFound());
    }
}
