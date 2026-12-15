package io.github.ferdinandmehlan.whisperspringserver.config;

import io.github.ferdinandmehlan.whisperspring.audio.AudioDecodingException;
import io.github.ferdinandmehlan.whisperspring.model.ModelLoadException;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import io.github.ferdinandmehlan.whisperspringserver.model.ModelDownloadConflictException;
import io.github.ferdinandmehlan.whisperspringserver.model.ModelDownloadSpaceException;
import io.github.ferdinandmehlan.whisperspringserver.model.ModelDownloadUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps client-side failures to meaningful HTTP responses.
 * The response body is a RFC 7807 {@link ProblemDetail} and never contains decoder output such as
 * ffmpeg's stderr, which may leak local paths.
 *
 * <p>Unknown models are the one exception: they answer with the error shape of the OpenAI API,
 * so OpenAI-compatible clients get the {@code model_not_found} code they expect.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /**
     * The error payload of the OpenAI API.
     *
     * @param message what went wrong, in a sentence
     * @param type the OpenAI error type, {@code invalid_request_error} for a bad model id
     * @param param the offending request parameter, {@code model} for model errors
     * @param code the OpenAI error code, {@code model_not_found} for an unknown model id
     */
    public record OpenAiError(String message, String type, String param, String code) {}

    /**
     * The body an OpenAI API error is sent in.
     *
     * @param error the error details
     */
    public record OpenAiErrorEnvelope(OpenAiError error) {}

    /**
     * Maps an audio decoding failure to a status code derived from its reason.
     *
     * @param exception the decoding failure
     * @return a problem detail response
     */
    @ExceptionHandler(AudioDecodingException.class)
    public ResponseEntity<ProblemDetail> handleAudioDecodingException(AudioDecodingException exception) {
        HttpStatus status = switch (exception.getReason()) {
            case UNSUPPORTED_FORMAT -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            case DECODER_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case LIMIT_EXCEEDED -> HttpStatus.UNPROCESSABLE_CONTENT;
            case TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
            case FAILED -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
        log.warn("Audio decoding failed ({}): {}", exception.getReason(), exception.getMessage());
        log.debug("Audio decoding failure", exception);
        return problem(status, exception.getMessage());
    }

    /**
     * Maps an unknown model to {@code 404} with the OpenAI error code {@code model_not_found},
     * the shape every request addressing a model can produce.
     *
     * @param exception the unknown model
     * @return an OpenAI shaped error
     */
    @ExceptionHandler(ModelNotFoundException.class)
    public ResponseEntity<OpenAiErrorEnvelope> handleModelNotFound(ModelNotFoundException exception) {
        log.warn("Model not found: {}", exception.getMessage());
        OpenAiError error =
                new OpenAiError(exception.getMessage(), "invalid_request_error", "model", "model_not_found");
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new OpenAiErrorEnvelope(error));
    }

    /**
     * Maps a model that exists but cannot be loaded to {@code 503}, keeping the failure of one
     * corrupt file to the request that caused it.
     *
     * @param exception the load failure
     * @return a problem detail response
     */
    @ExceptionHandler(ModelLoadException.class)
    public ResponseEntity<ProblemDetail> handleModelLoad(ModelLoadException exception) {
        log.error("A model failed to load", exception);
        return problem(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
    }

    /**
     * Maps a download conflict - the model is already installed, or another download is in flight
     * - to {@code 409 Conflict}.
     *
     * @param exception the conflict
     * @return a problem detail response
     */
    @ExceptionHandler(ModelDownloadConflictException.class)
    public ResponseEntity<ProblemDetail> handleDownloadConflict(ModelDownloadConflictException exception) {
        log.warn("Model download conflict: {}", exception.getMessage());
        return problem(HttpStatus.CONFLICT, exception.getMessage());
    }

    /**
     * Maps a disk that cannot fit the model to {@code 507 Insufficient Storage}.
     *
     * @param exception the space failure
     * @return a problem detail response
     */
    @ExceptionHandler(ModelDownloadSpaceException.class)
    public ResponseEntity<ProblemDetail> handleDownloadSpace(ModelDownloadSpaceException exception) {
        log.warn("Not enough disk space for a model download: {}", exception.getMessage());
        return problem(HttpStatus.INSUFFICIENT_STORAGE, exception.getMessage());
    }

    /**
     * Maps a server that runs without a writable model directory to {@code 503 Service
     * Unavailable}.
     *
     * @param exception the unavailability
     * @return a problem detail response
     */
    @ExceptionHandler(ModelDownloadUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleDownloadUnavailable(ModelDownloadUnavailableException exception) {
        log.warn("Model download unavailable: {}", exception.getMessage());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
    }

    /**
     * Maps invalid request parameters to {@code 400 Bad Request}.
     *
     * @param exception the invalid argument exception
     * @return a problem detail response
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> handleIllegalArgumentException(IllegalArgumentException exception) {
        log.warn("Invalid request", exception);
        return problem(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String detail) {
        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(status, detail);
        problemDetail.setTitle(status.getReasonPhrase());
        return ResponseEntity.status(status).body(problemDetail);
    }
}
