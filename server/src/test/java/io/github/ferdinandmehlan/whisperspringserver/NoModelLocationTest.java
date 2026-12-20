package io.github.ferdinandmehlan.whisperspringserver;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

/**
 * The server also starts when no model location is configured: both model lists report an empty
 * catalog, and every request that names a model fails exactly the way an unknown model id does -
 * the same 404 error shape for HTTP, the same close for a live socket. Failing like this beats
 * refusing to start, because clients of the OpenAI-compatible API already handle unknown models.
 *
 * <p>The cleared {@code whisper.model-dir} overrides the one the test profile sets, and blank
 * locations count as unset, so the manager bean is missing altogether from this context. The
 * tolerant wiring everywhere is what lets it start at all.
 */
@TestPropertySource(properties = "whisper.model-dir=")
public class NoModelLocationTest extends BaseIntegrationTest {

    private static final Path SAMPLE = Path.of("src/test/resources/audio/sample.wav");
    private static final String MODEL = "ggml-tiny";

    @Autowired(required = false)
    private ActiveModelManager models;

    @Test
    public void testTheModelListsAreEmpty() throws Exception {
        assertThat(models).as("the manager bean is missing altogether").isNull();

        ResponseEntity<String> api = get("/api/models");
        assertThat(api.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = objectMapper().readTree(api.getBody());
        assertThat(body.path("active").isNull()).isTrue();
        assertThat(body.path("inUse").asBoolean()).isFalse();
        assertThat(body.path("holder").isNull()).isTrue();
        assertThat(body.path("models").size()).as("the api catalog is empty").isZero();

        ResponseEntity<String> v1 = get("/v1/models");
        assertThat(v1.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode data = objectMapper().readTree(v1.getBody()).get("data");
        assertThat(data.isArray()).isTrue();
        assertThat(data.size()).as("the v1 catalog is empty").isZero();
    }

    @Test
    public void testAV1RequestForOneModelFailsLikeAnUnknownModel() {
        ResponseEntity<String> response = get("/v1/models/" + MODEL);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody())
                .contains("\"message\":\"The model `ggml-tiny` does not exist\"")
                .contains("\"code\":\"model_not_found\"");
    }

    @Test
    public void testATranscriptionFailsLikeAnUnknownModel() {
        ResponseEntity<String> response = transcribe(false);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody())
                .contains("\"message\":\"The model `ggml-tiny` does not exist\"")
                .contains("\"type\":\"invalid_request_error\"")
                .contains("\"param\":\"model\"")
                .contains("\"code\":\"model_not_found\"");
    }

    @Test
    public void testAStreamedTranscriptionFailsLikeAnUnknownModel() {
        ResponseEntity<String> response = transcribe(true);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).contains("\"code\":\"model_not_found\"");
    }

    @Test
    public void testALiveSessionIsClosedLikeForAnUnknownModel() throws Exception {
        CloseStatus status = connectForClose("?model=" + MODEL);

        assertThat(status).as("the server closes the session").isNotNull();
        assertThat(status.getCode()).isEqualTo(CloseStatus.POLICY_VIOLATION.getCode());
        assertThat(status.getReason()).contains("The model `ggml-tiny` does not exist");
    }

    private ResponseEntity<String> transcribe(boolean stream) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new FileSystemResource(SAMPLE));
        body.add("model", MODEL);
        if (stream) {
            body.add("stream", "true");
        }
        return toResponseEntity(restTestClient
                .post()
                .uri("/api/transcription")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .exchange()
                .returnResult(String.class));
    }

    private ResponseEntity<String> get(String path) {
        return toResponseEntity(restTestClient.get().uri(path).exchange().returnResult(String.class));
    }

    /**
     * Connects to the live endpoint, and waits for the close the server owes every connection
     * when it has no models to offer.
     *
     * @param query a query string naming the model
     * @return the close status, or {@code null} when the session stayed open
     */
    private CloseStatus connectForClose(String query) throws Exception {
        BlockingQueue<CloseStatus> closes = new ArrayBlockingQueue<>(1);
        WebSocketHandler clientHandler = new AbstractWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession session, TextMessage message) {
                // the session is closed right away, but a control frame still must not fail it
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                closes.add(status);
            }
        };
        WebSocketSession session = new StandardWebSocketClient()
                .execute(clientHandler, "ws://localhost:%d/api/live%s".formatted(port, query))
                .get(5, TimeUnit.SECONDS);
        try {
            return closes.poll(5, TimeUnit.SECONDS);
        } finally {
            session.close();
        }
    }
}
