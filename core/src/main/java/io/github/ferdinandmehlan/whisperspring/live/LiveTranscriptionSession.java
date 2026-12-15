package io.github.ferdinandmehlan.whisperspring.live;

import io.github.ferdinandmehlan.whisperspring.WaveService;
import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperTranscription;
import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperTranscriptionOptions;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModel;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspring.model.ModelLoadException;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import java.io.InterruptedIOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Manages a single live transcription session.
 * Receives raw PCM audio data, buffers it in an {@link AudioRingBuffer}, and acquires the model
 * through the {@link ActiveModelManager}. The session holds the model's single usage slot for its
 * whole lifetime: concurrent transcriptions and other live sessions queue up behind it instead
 * of racing it. Audio that arrives while the session itself still queues up for the model is
 * buffered, so nothing is lost waiting for a turn.
 */
public class LiveTranscriptionSession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(LiveTranscriptionSession.class);

    private static final int CHANNELS = 1;
    private static final int SAMPLE_RATE = 16000;
    private static final int BYTES_PER_SAMPLE = 2;
    private static final int CHUNK_SECONDS = 5;
    private static final int CHUNK_BYTES = CHUNK_SECONDS * SAMPLE_RATE * BYTES_PER_SAMPLE;
    private static final int BUFFER_SIZE = CHUNK_BYTES * 10;

    private final String sessionId;
    private final ActiveModelManager models;
    private final String modelId;
    private final WaveService waveService;
    private final WhisperTranscriptionOptions options;
    private final LiveTranscriptionListener listener;
    private final Thread consumeThread;
    private final AudioRingBuffer ringBuffer =
            new AudioRingBuffer(BUFFER_SIZE, SAMPLE_RATE, CHANNELS, BYTES_PER_SAMPLE);

    private volatile boolean closed;

    /**
     * Creates a new live transcription session and immediately starts a virtual consumer thread
     * that acquires the model and then transcribes buffered audio chunks.
     *
     * @param sessionId      the unique session identifier
     * @param models         the manager that owns the models and queues callers for them
     * @param modelId        the model to transcribe with, from the catalog
     * @param waveService    the wave service for PCM-to-float conversion
     * @param options        the transcription options
     * @param listener       receives waiting, start, transcription and failure events
     */
    public LiveTranscriptionSession(
            String sessionId,
            ActiveModelManager models,
            String modelId,
            WaveService waveService,
            WhisperTranscriptionOptions options,
            LiveTranscriptionListener listener) {
        this.sessionId = sessionId;
        this.models = models;
        this.modelId = modelId;
        this.waveService = waveService;
        this.options = options;
        this.listener = listener;
        this.consumeThread = Thread.ofVirtual().name("consume-" + sessionId).start(this::consumeAudio);
    }

    /**
     * Appends raw PCM audio data to the ring buffer for transcription.
     * No-op after the session has been closed.
     *
     * @param pcmData the raw PCM 16-bit little-endian audio data
     */
    public void appendAudio(byte[] pcmData) {
        if (!closed) {
            ringBuffer.enqueue(pcmData);
        }
    }

    /**
     * The consumer both queues up for the model and transcribes audio on this thread, as both
     * block: waiting for the model's usage slot can take arbitrarily long, and the buffer waits
     * for five seconds of audio per chunk.
     */
    private void consumeAudio() {
        log.debug("session {}: consumer loop started", sessionId);
        try (ActiveModel lease = models.acquire(modelId, "live", listener::waitingForModel)) {
            if (closed) {
                // The session was closed while it queued for the model, no one wants a result.
                return;
            }
            listener.started();
            while (!closed) {
                byte[] window = ringBuffer.dequeue(CHUNK_BYTES);
                float[] samples = waveService.bytesToWaveSamples(window);
                WhisperTranscription transcription = lease.context().transcribe(samples, options);
                listener.transcribed(transcription);
            }
        } catch (InterruptedException e) {
            log.info("session {}: stopped while waiting for the model", sessionId);
        } catch (InterruptedIOException e) {
            log.info("session {}: transcription loop safely interrupted for shutdown", sessionId);
        } catch (ModelNotFoundException | ModelLoadException e) {
            log.error("session {}: cannot use model {}", sessionId, modelId, e);
            listener.failed(e);
        } catch (Exception e) {
            log.error("session {}: consumer loop failed", sessionId, e);
            listener.failed(e);
        }
        log.debug("session {}: consumer loop ended", sessionId);
    }

    /**
     * Closes the session, interrupting the consumer thread and thereby releasing the model it
     * holds. Safe to call more than once.
     */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        log.debug("session {}: closing session", sessionId);
        consumeThread.interrupt();
    }
}
