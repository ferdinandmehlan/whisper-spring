package io.github.ferdinandmehlan.whisperspringserver.transcription;

import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperTranscriptionOptions;
import io.github.ferdinandmehlan.whisperspringserver.transcription.api.TranscriptionRequest;
import io.github.ferdinandmehlan.whisperspringserver.transcription.api.TranscriptionResponse;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * REST controller for handling audio transcription requests.
 * Provides endpoints for transcribing audio files using Whisper models.
 */
@RestController
@RequestMapping("/api/transcription")
public class TranscriptionController {

    private static final Logger log = LoggerFactory.getLogger(TranscriptionController.class);

    /** Header carrying how long a transcription waited for its model, {@code 0} when it did not. */
    static final String QUEUE_WAIT_HEADER = "X-Queue-Wait-Millis";

    private final TranscriptionService transcriptionService;
    private final TranscriptionMapper transcriptionMapper;

    /**
     * Creates a new TranscriptionController with required dependencies.
     *
     * @param transcriptionService the service for performing transcription
     * @param transcriptionMapper the mapper for converting between request/response objects
     */
    public TranscriptionController(TranscriptionService transcriptionService, TranscriptionMapper transcriptionMapper) {
        this.transcriptionService = transcriptionService;
        this.transcriptionMapper = transcriptionMapper;
    }

    /**
     * Handles audio transcription requests.
     * Accepts multipart form data with an audio file, the model to use and transcription
     * parameters, returns transcription results in the requested format.
     *
     * @param request the transcription request containing audio file and parameters
     * @return TranscriptionResponse with transcription results
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<TranscriptionResponse> transcription(@Valid @ModelAttribute TranscriptionRequest request) {
        log.info(
                "Received transcription request for file {} with model {}",
                request.file().getOriginalFilename(),
                request.model());

        WhisperTranscriptionOptions config = transcriptionMapper.toWhisperParams(request);
        TranscriptionService.QueuedTranscription result =
                transcriptionService.transcribe(request.model(), request.file().getResource(), config);
        return ResponseEntity.ok()
                .header(QUEUE_WAIT_HEADER, Long.toString(result.queueWaitMillis()))
                .body(transcriptionMapper.toJson(result.transcription()));
    }

    /**
     * Handles audio transcription requests.
     * Accepts multipart form data with an audio file, the model to use and transcription
     * parameters, returns a stream of partial transcription results. The stream contains a
     * {@code waiting} event while the model is in use, a {@code started} event once the model is
     * acquired (carrying the audio length it will process), {@code progress} events reporting
     * the percentage of audio processed so far, and one {@code segment} event per transcribed
     * segment.
     *
     * @param request the transcription request containing audio file and parameters
     * @return Flux<ServerSentEvent<TranscriptionEvent>> with partial transcription results
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, params = "stream=true")
    public Flux<ServerSentEvent<Object>> transcriptionStream(@Valid @ModelAttribute TranscriptionRequest request) {
        log.info(
                "Received transcription streaming request for file {} with model {}",
                request.file().getOriginalFilename(),
                request.model());

        WhisperTranscriptionOptions config = transcriptionMapper.toWhisperParams(request);
        return transcriptionService.stream(request.model(), request.file().getResource(), config);
    }
}
