package edu.ustc.classroom;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:compression;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.username=sa", "spring.datasource.password=", "app.teacher-password=test-teacher",
        "app.student-password=test-student", "app.ai-token=test-ai", "app.worker-enabled=false",
        "app.media-dir=./target/compression-test-media"})
@Import(CompressionHttpTest.Fixtures.class)
class CompressionHttpTest {
    @LocalServerPort
    private int port;

    @Test
    void actualChartLibraryIsSmallerOnWireAndPreservesItsContents() throws Exception {
        assertCompressed("/webjars/echarts/5.6.0/dist/echarts.min.js");
    }

    @ParameterizedTest
    @ValueSource(strings = {"css", "svg"})
    void largeAllowedAssetsAreCompressed(String type) throws Exception {
        assertCompressed("/vendor/compression-contract/" + type);
    }

    @ParameterizedTest
    @ValueSource(strings = {"html", "json", "small-svg"})
    void sensitiveFormatsAndSmallAssetsAreNotCompressed(String type) throws Exception {
        try (HttpClient client = client()) {
            var response = get(client, "/vendor/compression-contract/" + type, "gzip");
            var original = get(client, "/vendor/compression-contract/" + type, "identity");
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(original.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Encoding")).isEmpty();
            assertThat(response.body()).isEqualTo(original.body());
            if (type.equals("small-svg")) {
                assertThat(original.body().length).isLessThan(2048);
            } else {
                assertThat(original.body().length).isGreaterThan(2048);
            }
        }
    }

    private void assertCompressed(String path) throws Exception {
        try (HttpClient client = client()) {
            var response = get(client, path, "gzip");
            var original = get(client, path, "identity");
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(original.statusCode()).isEqualTo(200);
            assertThat(original.headers().firstValue("Content-Encoding")).isEmpty();
            assertThat(response.headers().firstValue("Content-Encoding")).contains("gzip");
            assertThat(response.body().length).isLessThan(original.body().length);
            try (var decoded = new GZIPInputStream(new ByteArrayInputStream(response.body()))) {
                assertThat(decoded.readAllBytes()).isEqualTo(original.body());
            }
        }
    }

    private HttpClient client() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .version(HttpClient.Version.HTTP_1_1).build();
    }

    private HttpResponse<byte[]> get(HttpClient client, String path, String encoding) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Accept-Encoding", encoding).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean
        RouterFunction<ServerResponse> compressionFixtures() {
            String filler = "x".repeat(4096);
            return RouterFunctions.route()
                    .GET("/vendor/compression-contract/css", request -> ServerResponse.ok()
                            .contentType(MediaType.valueOf("text/css")).body("/*" + filler + "*/"))
                    .GET("/vendor/compression-contract/svg", request -> ServerResponse.ok()
                            .contentType(MediaType.valueOf("image/svg+xml"))
                            .body("<svg xmlns=\"http://www.w3.org/2000/svg\"><desc>" + filler + "</desc></svg>"))
                    .GET("/vendor/compression-contract/html", request -> ServerResponse.ok()
                            .contentType(MediaType.TEXT_HTML).body("<p>" + filler + "</p>"))
                    .GET("/vendor/compression-contract/json", request -> ServerResponse.ok()
                            .contentType(MediaType.APPLICATION_JSON).body("{\"value\":\"" + filler + "\"}"))
                    .GET("/vendor/compression-contract/small-svg", request -> ServerResponse.ok()
                            .contentType(MediaType.valueOf("image/svg+xml"))
                            .body("<svg xmlns=\"http://www.w3.org/2000/svg\"/>"))
                    .build();
        }
    }
}
