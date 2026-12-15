package io.github.ferdinandmehlan.whisperspringserver.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.ferdinandmehlan.whisperspringserver.BaseIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * The OpenAI-compatible view of the catalog: the response shapes and field names OpenAI clients
 * expect, checked against the raw JSON so the wire format is what is asserted, not the Java
 * mapping.
 */
public class V1ModelControllerTest extends BaseIntegrationTest {

    private static final String MODEL = "ggml-tiny";

    @Test
    public void testListsTheModelsTheOpenAIWay() throws Exception {
        ResponseEntity<String> response = get("/v1/models");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = objectMapper().readTree(response.getBody());
        assertThat(body.get("object").asText()).isEqualTo("list");

        JsonNode data = body.get("data");
        assertThat(data.isArray()).isTrue();
        JsonNode tiny = findModel(data, MODEL);
        assertThat(tiny.get("id").asText()).isEqualTo(MODEL);
        assertThat(tiny.get("object").asText()).isEqualTo("model");
        assertThat(tiny.get("created").asLong()).isPositive();
        assertThat(tiny.get("owned_by").asText()).isEqualTo("whisper-spring");
        assertThat(tiny.size()).as("an OpenAI model has exactly these fields").isEqualTo(4);
    }

    @Test
    public void testReturnsAModelById() throws Exception {
        ResponseEntity<String> response = get("/v1/models/" + MODEL);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = objectMapper().readTree(response.getBody());
        assertThat(body.get("id").asText()).isEqualTo(MODEL);
        assertThat(body.get("object").asText()).isEqualTo("model");
        assertThat(body.get("created").asLong()).isPositive();
        assertThat(body.get("owned_by").asText()).isEqualTo("whisper-spring");
        assertThat(body.size()).isEqualTo(4);
    }

    @Test
    public void testAnUnknownModelFailsWithTheOpenAiErrorShape() {
        ResponseEntity<String> response =
                testRestTemplate.exchange("/v1/models/no-such-model", HttpMethod.GET, null, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody())
                .contains("\"message\":\"The model `no-such-model` does not exist\"")
                .contains("\"type\":\"invalid_request_error\"")
                .contains("\"param\":\"model\"")
                .contains("\"code\":\"model_not_found\"");
    }

    private ResponseEntity<String> get(String path) {
        return testRestTemplate.exchange(path, HttpMethod.GET, null, String.class);
    }

    private static JsonNode findModel(JsonNode data, String id) {
        for (JsonNode model : data) {
            if (id.equals(model.get("id").asText())) {
                return model;
            }
        }
        throw new AssertionError("Model " + id + " is not in the catalog: " + data);
    }
}
