package io.github.ferdinandmehlan.whisperspringserver.transcription;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.github.ferdinandmehlan.whisperspringserver.BaseIntegrationTest;
import io.github.ferdinandmehlan.whisperspringserver.transcription.api.TranscriptionResponse;
import io.github.ferdinandmehlan.whisperspringtestcommon.EnabledIfFfmpeg;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

public class TranscriptionControllerTest extends BaseIntegrationTest {

    private static final Path SAMPLE = Path.of("src/test/resources/audio/sample.wav");
    private static final String MODEL = "ggml-tiny";
    private static final String UNKNOWN_MODEL = "a-model-that-does-not-exist";

    @Test
    public void testTranscriptionMinimal() {
        ResponseEntity<TranscriptionResponse> response = transcribe(multipart(SAMPLE, MODEL, false));

        assertWithFileIncludingHttpStatus(response);
        assertHeadersWithFile(response);
    }

    @Test
    public void testTranscriptionStreaming() {
        ResponseEntity<String> response = transcribeStreaming(multipart(SAMPLE, MODEL, true));

        assertWithFileIncludingHttpStatus(response);
    }

    @Test
    public void testTranscriptionStreamingReportsProgress() throws JsonProcessingException {
        ResponseEntity<String> response = transcribeStreaming(multipart(SAMPLE, MODEL, true));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);

        List<String> eventNames = new ArrayList<>();
        List<Integer> progressValues = new ArrayList<>();
        Long durationMs = null;
        String currentEvent = null;
        for (String line : response.getBody().lines().toList()) {
            if (line.startsWith("event:")) {
                currentEvent = line.substring("event:".length()).trim();
                eventNames.add(currentEvent);
            } else if (line.startsWith("data:") && currentEvent != null) {
                var data =
                        objectMapper().readTree(line.substring("data:".length()).trim());
                if ("started".equals(currentEvent)) {
                    durationMs = data.get("durationMs").asLong();
                } else if ("progress".equals(currentEvent)) {
                    progressValues.add(data.get("progress").asInt());
                }
            }
        }

        assertThat(eventNames).contains("started", "progress", "segment");
        assertThat(durationMs).isBetween(27_000L, 28_500L);
        assertThat(progressValues).isNotEmpty().isSorted().allMatch(value -> value >= 0 && value <= 100);
    }

    @Test
    public void testTranscriptionWithoutAModel() {
        ResponseEntity<String> response = post("transcription", multipart(SAMPLE, null, false), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotBlank();
        assertWithFileIncludingHttpStatus(response);
    }

    @Test
    public void testTranscriptionWithAnUnknownModel() {
        ResponseEntity<String> response = post("transcription", multipart(SAMPLE, UNKNOWN_MODEL, false), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody())
                .contains("\"message\":\"The model `a-model-that-does-not-exist` does not exist\"")
                .contains("\"type\":\"invalid_request_error\"")
                .contains("\"param\":\"model\"")
                .contains("\"code\":\"model_not_found\"");
        assertWithFileIncludingHttpStatus(response);
    }

    @Test
    public void testTranscriptionStreamingWithAnUnknownModel() {
        ResponseEntity<String> response = post("transcription", multipart(SAMPLE, UNKNOWN_MODEL, true), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).contains("\"code\":\"model_not_found\"");
        assertWithFileIncludingHttpStatus(response);
    }

    @Test
    @EnabledIfFfmpeg
    public void testTranscriptionOfM4a() {
        ResponseEntity<TranscriptionResponse> response =
                transcribe(multipart(Path.of("src/test/resources/audio/sample.m4a"), MODEL, false));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertWithFileIncludingHttpStatus(response);
        assertHeadersWithFile(response);
    }

    @Test
    @EnabledIfFfmpeg
    public void testTranscriptionOfUndecodableFile(@TempDir Path tempDir) throws IOException {
        Path garbage = tempDir.resolve("not-audio.wav");
        Files.writeString(garbage, "this is definitely not an audio file");

        ResponseEntity<String> response = post("transcription", multipart(garbage, MODEL, false), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(response.getBody()).contains("Unsupported audio format").doesNotContain(tempDir.toString());
        assertWithFileIncludingHttpStatus(response);
    }

    @Test
    @EnabledIfFfmpeg
    public void testTranscriptionStreamingOfUndecodableFile(@TempDir Path tempDir) throws IOException {
        Path garbage = tempDir.resolve("not-audio.wav");
        Files.writeString(garbage, "this is definitely not an audio file");

        ResponseEntity<String> response = post("transcription", multipart(garbage, MODEL, true), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(response.getHeaders().getContentType()).isNotEqualTo(MediaType.TEXT_EVENT_STREAM);
        assertWithFileIncludingHttpStatus(response);
    }

    private ResponseEntity<TranscriptionResponse> transcribe(MultiValueMap<String, Object> request) {
        return post("transcription", request, TranscriptionResponse.class);
    }

    private ResponseEntity<String> transcribeStreaming(MultiValueMap<String, Object> request) {
        return post("transcription", request, String.class);
    }

    private <T> ResponseEntity<T> post(String path, MultiValueMap<String, Object> body, Class<T> responseType) {
        return toResponseEntity(restTestClient
                .post()
                .uri("/api/" + path)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .exchange()
                .returnResult(responseType));
    }

    /**
     * Builds a transcription request body for the given model, or without a model at all when it
     * is {@code null}.
     */
    private static MultiValueMap<String, Object> multipart(Path audioPath, String model, boolean stream) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new FileSystemResource(audioPath));
        if (model != null) {
            body.add("model", model);
        }
        if (stream) {
            body.add("stream", "true");
        }
        return body;
    }
}
