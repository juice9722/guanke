package edu.ustc.classroom.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import java.net.http.HttpClient;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import org.springframework.web.client.RestClientResponseException;

@Component
public class AiClient implements AiInferenceClient {
    private final RestClient client;
    private final VisionResultValidator results;
    public AiClient(@Value("${app.ai-url}") String url, @Value("${app.ai-token}") String token,
                    @Value("${app.ai-timeout-seconds}") int timeout, VisionResultValidator results) {
        this.results = results;
        var transport = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var factory = new JdkClientHttpRequestFactory(transport);
        factory.setReadTimeout(Duration.ofSeconds(timeout));
        client = RestClient.builder().baseUrl(url).requestFactory(factory)
                .defaultHeader("X-AI-Token", token).build();
    }
    @Override
    public String analyze(String path) {
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("file", new FileSystemResource(path));
        return client.post().uri("/v1/analyze").body(body).exchange((request, response) -> {
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new RestClientResponseException("AI inference failed", response.getStatusCode(),
                        response.getStatusText(), response.getHeaders(), new byte[0], StandardCharsets.UTF_8);
            }
            byte[] bytes = response.getBody().readNBytes(VisionResultValidator.MAX_BYTES + 1);
            if (bytes.length > VisionResultValidator.MAX_BYTES) { throw new IllegalStateException("Vision result exceeds size limit"); }
            return results.parse(new String(bytes, StandardCharsets.UTF_8)).toString();
        });
    }
}
