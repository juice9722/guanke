package edu.ustc.classroom.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ApiDocumentationConfig {
    @Bean
    OpenAPI classroomApi() {
        return new OpenAPI().info(new Info().title("Classroom business API").version("0.2.0"))
                .components(new Components()
                        .addSecuritySchemes("bearer", new SecurityScheme().type(SecurityScheme.Type.HTTP)
                                .scheme("bearer"))
                        .addSecuritySchemes("basic", new SecurityScheme().type(SecurityScheme.Type.HTTP)
                                .scheme("basic"))
                        .addSecuritySchemes("session", new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE).name("JSESSIONID")));
    }
    @Bean
    OpenApiCustomizer authenticationAndResponseContracts() {
        return api -> api.getPaths().forEach((path, item) -> {
            boolean publicEntry = path.equals("/api/auth/login") || path.equals("/api/auth/register")
                    || path.equals("/api/auth/register-teacher")
                    || path.equals("/api/auth/validate-teacher-invitation");
            item.readOperations().forEach(operation -> {
                if (publicEntry) {
                    operation.setSecurity(List.of());
                } else if (path.startsWith("/ui/")) {
                    operation.setSecurity(List.of(new SecurityRequirement().addList("session")));
                    operation.setDescription("Browser session required; writes also require X-CSRF-TOKEN.");
                } else {
                    operation.setSecurity(List.of(new SecurityRequirement().addList("bearer"),
                            new SecurityRequirement().addList("basic")));
                }
            });
            if (item.getPost() != null) {
                if (path.equals("/api/teaching/lessons/{id}/events") || path.equals("/ui/teaching/lessons/{id}/events")) {
                    describeTeachingSubmission(item.getPost());
                }
                String success = path.endsWith("/tasks") ? "202"
                        : path.equals("/api/auth/register") || path.equals("/api/auth/register-teacher")
                        ? "201" : "200";
                if (!success.equals("200")) {
                    var responses = item.getPost().getResponses();
                    var response = responses.remove("200");
                    if (response != null) {
                        response.setDescription(success.equals("201") ? "Registered" : "Accepted asynchronous task");
                        responses.addApiResponse(success, response);
                    }
                }
            }
        });
    }
    private void describeTeachingSubmission(io.swagger.v3.oas.models.Operation operation) {
        String prior = operation.getDescription();
        String contract = "A new RESPONSE requires a matching PENDING REQUEST in a LIVE or ENDED lesson. "
                + "RESPONDED (including LATER) and WITHDRAWN requests cannot receive another response. "
                + "An identical requestKey and content return the original event before state checks; "
                + "reusing the key for different content returns 409. Historical responses remain readable.";
        if (prior == null || !prior.contains(contract)) {
            operation.setDescription((prior == null ? "" : prior + " ") + contract);
        }
        operation.getResponses().addApiResponse("409", new io.swagger.v3.oas.models.responses.ApiResponse()
                .description("Request already responded/withdrawn, lesson disallows new events, or requestKey content conflict."));
    }
}
