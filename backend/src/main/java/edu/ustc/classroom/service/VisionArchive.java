package edu.ustc.classroom.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** Closure retains numeric classroom totals, never face features or temporary person trajectories. */
@Component
public class VisionArchive {
    private final ObjectMapper mapper;
    public VisionArchive(ObjectMapper mapper) { this.mapper = mapper; }
    public String anonymize(String raw) {
        if (raw == null) { return null; }
        var output = mapper.createObjectNode();
        output.put("privacy_state", "ANONYMIZED");
        output.putArray("observations");
        var summary = output.putObject("summary");
        if (raw.length() > 8 * 1024 * 1024) { return output.toString(); }
        try {
            var input = mapper.readTree(raw);
            if (input == null) { return output.toString(); }
            for (String field : java.util.List.of("visible_observations", "valid_observations", "head_up_rate", "coverage")) {
                var value = input.path("summary").path(field);
                if (value.isNumber() || value.isNull()) { summary.set(field, value); }
            }
            if ("basic-expressions-1.0".equals(input.path("schema_version").asText())) {
                var basic = new BasicExpressionResult(mapper).validate(input);
                var totals = output.putObject("basic_expression_totals");
                totals.put("detected", basic.detected()).put("classified", basic.classified());
                var counts = totals.putObject("counts");
                basic.counts().forEach(count -> counts.put(count.code(), count.count()));
            }
            if (input.path("synthetic_test_fixture").asBoolean(false)) { output.put("synthetic_test_fixture", true); }
        } catch (JsonProcessingException | IllegalStateException invalid) {
            // Unreadable old results are removed, rather than retaining an unchecked personal payload.
            return output.toString();
        }
        return output.toString();
    }
}
