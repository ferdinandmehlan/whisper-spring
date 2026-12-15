package io.github.ferdinandmehlan.whisperspringserver.model;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ferdinandmehlan.whisperspringserver.BaseIntegrationTest;
import io.github.ferdinandmehlan.whisperspringserver.model.api.ModelInfo;
import io.github.ferdinandmehlan.whisperspringserver.model.api.ModelListResponse;
import io.github.ferdinandmehlan.whisperspringserver.transcription.api.TranscriptionResponse;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * The model list endpoint reports the catalog and the state of the active model. Since every other
 * integration test class also transcribes, this class runs in a context of its own so that it
 * starts, verifiably, with no model loaded.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
public class ModelControllerTest extends BaseIntegrationTest {

    private static final Path SAMPLE = Path.of("src/test/resources/audio/sample.wav");
    private static final String MODEL = "ggml-tiny";

    @Test
    public void testReportsCatalogAndActiveModelState() {
        ResponseEntity<ModelListResponse> beforeResponse = models();
        assertThat(beforeResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(beforeResponse.getBody()).isNotNull();
        ModelListResponse before = beforeResponse.getBody();

        assertThat(before.active()).isNull();
        assertThat(before.inUse()).isFalse();
        assertThat(before.holder()).isNull();
        assertThat(before.models()).extracting(ModelInfo::id).containsExactly(MODEL);

        ModelInfo model = before.models().getFirst();
        assertThat(model.id()).isEqualTo(MODEL);
        assertThat(model.sizeBytes()).isPositive();

        transcribe();

        ResponseEntity<ModelListResponse> afterResponse = models();
        assertThat(afterResponse.getBody()).isNotNull();
        ModelListResponse after = afterResponse.getBody();

        assertThat(after.active()).isEqualTo(MODEL);
        assertThat(after.inUse()).isFalse();
        assertThat(after.holder()).isNull();
        assertThat(after.models()).extracting(ModelInfo::id).containsExactly(MODEL);
    }

    private ResponseEntity<ModelListResponse> models() {
        return testRestTemplate.getForEntity("/api/models", ModelListResponse.class);
    }

    private ResponseEntity<TranscriptionResponse> transcribe() {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new FileSystemResource(SAMPLE));
        body.add("model", MODEL);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return testRestTemplate.postForEntity(
                "/api/transcription", new HttpEntity<>(body, headers), TranscriptionResponse.class);
    }
}
