package io.github.ferdinandmehlan.whisperspringserver.transcription;

import io.github.ferdinandmehlan.whisperspring.WaveService;
import io.github.ferdinandmehlan.whisperspring._native.WhisperNative;
import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperTranscription;
import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperTranscriptionOptions;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModel;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import io.github.ferdinandmehlan.whisperspringserver.transcription.api.TranscriptionStartedEvent;
import io.github.ferdinandmehlan.whisperspringserver.transcription.api.TranscriptionWaitingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.Resource;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/**
 * Service for handling audio transcription requests.
 *
 * <p>Every request names the model it wants; the {@link ActiveModelManager} loads it lazily and
 * hands out an exclusive lease on it. While a lease is held - one inference for a transcription,
 * a whole session for live audio - other callers queue up fairly and are never turned away. What
 * holds the lock is therefore not this service anymore: the single lease is the serialization,
 * and the live endpoint goes through it just like HTTP requests do, closing the old gap where
 * live audio could race a transcription on the Whisper context.
 *
 * <p>Decoding an upload happens before the model is acquired, so a slow decoder does not keep
 * other callers queued longer than necessary.
 */
@Service
public class TranscriptionService {

    private static final Logger log = LoggerFactory.getLogger(TranscriptionService.class);

    private static final String HOLDER = "transcription";

    private final ObjectProvider<ActiveModelManager> models;
    private final WaveService waveService;

    /**
     * Creates a new TranscriptionService with required dependencies.
     *
     * @param models      the manager that owns the models and queues callers for them, absent
     *                    when the server runs without a model location, in which case every
     *                    request fails as though its model did not exist
     * @param waveService the service that decodes uploaded audio to samples
     */
    public TranscriptionService(ObjectProvider<ActiveModelManager> models, WaveService waveService) {
        this.models = models;
        this.waveService = waveService;
    }

    /**
     * A completed transcription together with how long its request queued for the model.
     *
     * @param queueWaitMillis the time spent waiting for the model, {@code 0} when the request
     *     went straight through
     * @param transcription the finished transcription
     */
    public record QueuedTranscription(long queueWaitMillis, WhisperTranscription transcription) {}

    /**
     * Transcribes an audio file with the requested model, waiting for the model while it is in
     * use.
     *
     * @param modelId   the model to transcribe with, from the catalog
     * @param audioFile the audio file resource to transcribe
     * @param config    the whisper transcription configuration
     * @return the transcription, and how long the request waited for the model
     * @throws io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException when no model
     *     with that id exists
     * @throws io.github.ferdinandmehlan.whisperspring.model.ModelLoadException when the model
     *     file exists but cannot be loaded
     */
    public QueuedTranscription transcribe(String modelId, Resource audioFile, WhisperTranscriptionOptions config) {
        float[] samples = waveService.toWaveSamples(audioFile);
        ActiveModelManager manager = manager(modelId);
        try (ActiveModel lease = manager.acquire(modelId, HOLDER, null)) {
            log.info("Transcribing audio samples with model {}", modelId);
            return new QueuedTranscription(lease.queueWaitMillis(), transcribe(lease.context(), samples, config));
        } catch (InterruptedException e) {
            restoreInterrupted(e);
            throw new IllegalStateException("Interrupted while waiting for model " + modelId, e);
        }
    }

    /**
     * Streams the segments of a transcription as server sent events.
     *
     * <p>The stream opens with a {@code waiting} event when the model is currently in use,
     * followed by a {@code started} event once the request holds the model, then {@code progress}
     * events as the audio is processed, and one {@code segment} event per transcribed segment.
     *
     * @param modelId   the model to transcribe with, from the catalog
     * @param audioFile the audio file resource to transcribe
     * @param config    the whisper transcription configuration, completed for streaming
     * @return a flux of server sent events
     */
    public Flux<ServerSentEvent<Object>> stream(
            String modelId, Resource audioFile, WhisperTranscriptionOptions config) {
        ActiveModelManager manager = manager(modelId);
        manager.requireModel(modelId);
        float[] samples = waveService.toWaveSamples(audioFile);

        Sinks.Many<ServerSentEvent<Object>> sink = Sinks.many().unicast().onBackpressureBuffer();
        Thread.ofVirtual().name("transcription-stream").start(() -> {
            try (ActiveModel lease = acquire(manager, modelId, () -> emitWaiting(sink, modelId))) {
                log.info("Streaming transcription of audio samples with model {}", modelId);
                sink.tryEmitNext(
                        sse("started", TranscriptionStartedEvent.started(modelId, durationMs(samples, config))));
                NewSegmentCallback callback = new NewSegmentCallback(lease.context(), sink);
                config.newSegmentCallback = callback;
                config.progressCallback = new ProgressCallback(sink);
                config.tokenTimestamps = true;
                WhisperTranscription transcription = transcribe(lease.context(), samples, config);
                if (callback.failure() != null) {
                    sink.tryEmitError(callback.failure());
                } else {
                    sink.tryEmitComplete();
                }
            } catch (InterruptedException e) {
                restoreInterrupted(e);
                sink.tryEmitError(e);
            } catch (Exception e) {
                log.error("Streaming transcription with model {} failed", modelId, e);
                sink.tryEmitError(e);
            }
        });

        return sink.asFlux().onTerminateDetach();
    }

    private WhisperTranscription transcribe(WhisperNative model, float[] samples, WhisperTranscriptionOptions config) {
        log.debug("Transcribing samples");
        WhisperTranscription transcription = model.transcribe(samples, config);
        log.debug("Finished transcribing samples");
        return transcription;
    }

    /** Resolves the manager or fails like an unknown model id when the server runs without a model location. */
    private ActiveModelManager manager(String modelId) {
        ActiveModelManager manager = models.getIfAvailable();
        if (manager == null) {
            throw new ModelNotFoundException(modelId);
        }
        return manager;
    }

    private ActiveModel acquire(ActiveModelManager manager, String modelId, Runnable onWaiting)
            throws InterruptedException {
        return manager.acquire(modelId, HOLDER, onWaiting);
    }

    private static void emitWaiting(Sinks.Many<ServerSentEvent<Object>> sink, String modelId) {
        log.info("Model {} is in use, transcription request queued", modelId);
        sink.tryEmitNext(sse("waiting", TranscriptionWaitingEvent.waitingFor(modelId)));
    }

    /**
     * The length of the audio the configuration will process, in milliseconds.
     *
     * <p>Mirrors the seek range Whisper itself derives from {@code offsetMs} and {@code
     * durationMs}, so a progress percentage lines up with the time shown in the label.
     */
    private static long durationMs(float[] samples, WhisperTranscriptionOptions config) {
        // Samples are mono at 16 kHz, so sixteen samples make one millisecond.
        long totalMs = samples.length / 16;
        long offsetMs = Math.max(0, config.offsetMs);
        long availableMs = Math.max(0, totalMs - offsetMs);
        return config.durationMs > 0 ? Math.min(config.durationMs, availableMs) : availableMs;
    }

    private static <T> ServerSentEvent<Object> sse(String event, T payload) {
        return ServerSentEvent.builder().event(event).data(payload).build();
    }

    private static void restoreInterrupted(InterruptedException e) {
        Thread.currentThread().interrupt();
    }
}
