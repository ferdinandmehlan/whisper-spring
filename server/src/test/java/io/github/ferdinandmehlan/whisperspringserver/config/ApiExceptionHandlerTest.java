package io.github.ferdinandmehlan.whisperspringserver.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ferdinandmehlan.whisperspring.audio.AudioDecodingException;
import io.github.ferdinandmehlan.whisperspring.audio.AudioDecodingException.Reason;
import io.github.ferdinandmehlan.whisperspring.model.ModelDescriptor;
import io.github.ferdinandmehlan.whisperspring.model.ModelLoadException;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void mapsUnsupportedFormatToUnsupportedMediaType() {
        assertStatus(Reason.UNSUPPORTED_FORMAT, HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void mapsUnavailableDecoderToServiceUnavailable() {
        assertStatus(Reason.DECODER_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void mapsExceededLimitToUnprocessableEntity() {
        assertStatus(Reason.LIMIT_EXCEEDED, HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    void mapsTimeoutToGatewayTimeout() {
        assertStatus(Reason.TIMEOUT, HttpStatus.GATEWAY_TIMEOUT);
    }

    @Test
    void mapsUnexpectedFailureToUnprocessableEntity() {
        assertStatus(Reason.FAILED, HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    void mapsAnUnknownModelToNotFoundWithTheOpenAiShape() {
        ResponseEntity<ApiExceptionHandler.OpenAiErrorEnvelope> response =
                handler.handleModelNotFound(new ModelNotFoundException("no-such-model"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        ApiExceptionHandler.OpenAiError error = response.getBody().error();
        assertThat(error.message()).isEqualTo("The model `no-such-model` does not exist");
        assertThat(error.type()).isEqualTo("invalid_request_error");
        assertThat(error.param()).isEqualTo("model");
        assertThat(error.code()).isEqualTo("model_not_found");
    }

    @Test
    void mapsALoadFailureToServiceUnavailable() {
        ModelLoadException exception = new ModelLoadException(
                new ModelDescriptor("broken", Path.of("/nowhere/broken.bin"), 5L), new IOException("corrupt file"));

        ResponseEntity<ProblemDetail> response = handler.handleModelLoad(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
        assertThat(response.getBody().getDetail()).isEqualTo("Failed to load model broken from /nowhere/broken.bin");
    }

    @Test
    void mapsIllegalArgumentToBadRequest() {
        ResponseEntity<ProblemDetail> response =
                handler.handleIllegalArgumentException(new IllegalArgumentException("Audio file does not exist"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getDetail()).isEqualTo("Audio file does not exist");
        assertThat(response.getBody().getTitle()).isEqualTo("Bad Request");
    }

    @Test
    void doesNotLeakTheCauseInTheBody() {
        ResponseEntity<ProblemDetail> response = handler.handleAudioDecodingException(new AudioDecodingException(
                Reason.FAILED, "Failed to read the uploaded audio file.", new IllegalStateException("/tmp/secret")));

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getDetail()).doesNotContain("/tmp/secret");
    }

    private void assertStatus(Reason reason, HttpStatus expected) {
        ResponseEntity<ProblemDetail> response =
                handler.handleAudioDecodingException(new AudioDecodingException(reason, "message"));

        assertThat(response.getStatusCode()).isEqualTo(expected);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(expected.value());
        assertThat(response.getBody().getDetail()).isEqualTo("message");
    }
}
