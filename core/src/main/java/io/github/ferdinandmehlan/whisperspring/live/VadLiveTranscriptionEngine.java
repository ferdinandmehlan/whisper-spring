package io.github.ferdinandmehlan.whisperspring.live;

import io.github.ferdinandmehlan.whisperspring.WaveService;
import io.github.ferdinandmehlan.whisperspring._native.WhisperNative;
import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperTranscriptionOptions;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModel;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspring.model.ModelLoadException;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Voice Activity Detection driven live transcription engine.
 *
 * <p>Audio arrives in raw chunks and lands in an {@link AudioRingBuffer}; a virtual consumer
 * thread drains whatever is available, runs it through the per-session {@link LiveVad}, and keeps
 * a rolling buffer of the recent audio. On every cycle the rolling buffer is re-segmented with
 * the native VAD: the last region that still touches the end of the buffer is the <em>open</em>
 * utterance, everything before it is closed and gets a final transcription.
 *
 * <p>The open utterance is re-decoded into a partial about every {@link LiveOptions#partialIntervalMs()};
 * when the model would have to queue for more than a moment the partial is simply skipped,
 * because the next partial covers the same audio. Finals, however, always wait for the model:
 * one {@link ActiveModel lease per inference}, never per session. After a final is committed the
 * buffer is trimmed up to its end - the recent context travels on as prompt tokens - so the
 * rolling buffer stays small and committed audio is never re-sent to the model.
 *
 * <p>While no utterance is open the engine runs no Whisper inference at all: pure silence costs
 * one cheap VAD pass and nothing else.
 */
public class VadLiveTranscriptionEngine implements LiveTranscriptionEngine {

    private static final Logger log = LoggerFactory.getLogger(VadLiveTranscriptionEngine.class);

    private static final int SAMPLE_RATE = 16000;
    private static final int BYTES_PER_SAMPLE = 2;
    private static final int CHANNELS = 1;

    /** One Silero VAD frame at 16 kHz, roughly 32 ms of audio. */
    private static final int VAD_FRAME_SAMPLES = 512;

    /** How long the consumer waits for more audio before checking the open utterance. */
    private static final int POLL_TIMEOUT_MS = 100;

    /** A partial gives up the model after this wait instead of queuing behind it. */
    private static final int PARTIAL_SKIP_TIMEOUT_MS = 2000;

    /** The first partial of an utterance waits for at least this much speech. */
    private static final int PARTIAL_MIN_SPEECH_MS = 300;

    /** Prompt tokens carried from the previous final into the next decode window. */
    private static final int MAX_PROMPT_TOKENS = 224;

    /** How long the final sweep waits for the model when the session is already closed. */
    private static final int SWEEP_WAIT_MS = 5000;

    /** The rolling buffer never holds more audio than this, in milliseconds. */
    private static final int DEFAULT_ROLLING_CAP_MS = 30_000;

    private final String sessionId;
    private final ActiveModelManager models;
    private final String modelId;
    private final WaveService waveService;
    private final LiveOptions options;
    private final LiveVad vad;
    private final LiveTranscriptListener listener;
    private final AudioRingBuffer ringBuffer;

    private final float[] rolling;
    private final int rollingCapSamples;
    private int rollingSize;
    private long baseOffsetSamples;

    private float[] frameRemainder = new float[0];
    private VadSegment active;
    /** Anchored to {@link System#nanoTime()} at construction; its origin is arbitrary, so a
     * default of 0 would make the first partial-interval check meaningless. */
    private long lastPartialAtNanos = System.nanoTime();

    private int[] promptTokens;
    private boolean sweeping;

    private final AtomicBoolean closed = new AtomicBoolean();

    /**
     * Creates a new VAD driven engine and immediately starts its consumer thread.
     *
     * @param sessionId   the unique session identifier, used for logging and thread names
     * @param models      the manager that owns the models and queues callers for them
     * @param modelId     the model to transcribe with, from the catalog
     * @param waveService the wave service for PCM-to-float conversion
     * @param options     the session options, language and VAD thresholds included
     * @param vad         the per-session VAD; closed together with this engine
     * @param listener    receives partial, committed, waiting and failure events
     */
    public VadLiveTranscriptionEngine(
            String sessionId,
            ActiveModelManager models,
            String modelId,
            WaveService waveService,
            LiveOptions options,
            LiveVad vad,
            LiveTranscriptListener listener) {
        this.sessionId = sessionId;
        this.models = models;
        this.modelId = modelId;
        this.waveService = waveService;
        this.options = options;
        this.vad = vad;
        this.listener = listener;
        this.rollingCapSamples = Math.max(DEFAULT_ROLLING_CAP_MS, options.maxUtteranceMs() + 5000) * SAMPLE_RATE / 1000;
        // The input queue holds the same span as the rolling buffer: whatever the rolling buffer
        // may keep for a long utterance, the queue can buffer before the consumer drains it, so
        // the two caps never disagree and enqueue drops stay a backpressure signal only.
        this.ringBuffer =
                new AudioRingBuffer(rollingCapSamples * BYTES_PER_SAMPLE, SAMPLE_RATE, CHANNELS, BYTES_PER_SAMPLE);
        this.rolling = new float[rollingCapSamples];
        Thread.ofVirtual().name("live-vad-" + sessionId).start(this::run);
    }

    @Override
    public String engineType() {
        return "vad";
    }

    @Override
    public void appendAudio(byte[] pcm16LeMono16k) {
        if (closed.get() || pcm16LeMono16k == null || pcm16LeMono16k.length == 0) {
            return;
        }
        ringBuffer.enqueue(pcm16LeMono16k);
    }

    /**
     * Stops the engine: the consumer drains what is left, commits the still-open tail utterance
     * and releases every native resource. Safe to call more than once.
     *
     * <p>Only the flag is set; the consumer is not interrupted. Interrupting would wake the drain
     * only marginally earlier (it polls every {@link #POLL_TIMEOUT_MS}) but could deliver the
     * interrupt while the consumer is already in the final sweep, aborting one of its blocking
     * sends and making the server close the connection abnormally instead of cleanly.
     */
    @Override
    public void close() {
        closed.set(true);
    }

    /**
     * The consumer loop: drain whatever audio is available, feed the VAD, reconcile the open
     * utterance and - once the session is closed - sweep the tail before releasing the VAD.
     */
    private void run() {
        listener.started(engineType());
        log.debug("session {}: VAD consumer loop started", sessionId);
        try {
            while (!closed.get()) {
                byte[] chunk = ringBuffer.drainAvailable(POLL_TIMEOUT_MS);
                if (chunk.length == 0) {
                    continue;
                }
                process(chunk);
            }
            // Clear any pending interrupt so the sweep may still block on the model.
            Thread.interrupted();
            finalSweep();
        } catch (ModelNotFoundException | ModelLoadException e) {
            log.error("session {}: cannot use model {}", sessionId, modelId, e);
            listener.failed(e);
        } catch (RuntimeException e) {
            log.error("session {}: VAD consumer loop failed", sessionId, e);
            listener.failed(e);
        } finally {
            listener.completed();
            closeVad();
            log.debug("session {}: VAD consumer loop ended", sessionId);
        }
    }

    /**
     * One audio chunk: into the rolling buffer, through the VAD frame by frame, and - when
     * something may have changed - a re-segmentation that reconciles the open utterance.
     */
    private void process(byte[] chunk) {
        float[] samples = waveService.bytesToWaveSamples(chunk);
        appendToRolling(samples);
        boolean speechArrived = runDetection(samples);
        if (active != null || speechArrived) {
            reconcile(true);
        }
    }

    /**
     * Runs the new samples through the VAD frame by frame as a cheap speech trigger: it decides
     * only whether a re-segmentation pass is worth running, not where the utterances are. The
     * {@link #reconcile} pass re-runs detection over the whole rolling buffer with a fresh LSTM
     * state (the native segment call resets it), so nothing here needs to survive into the next
     * chunk. A partial frame carries over to the next chunk.
     *
     * @param samples the new audio
     * @return whether any frame carried a speech probability at or above the threshold
     */
    private boolean runDetection(float[] samples) {
        float[] pending = new float[frameRemainder.length + samples.length];
        System.arraycopy(frameRemainder, 0, pending, 0, frameRemainder.length);
        System.arraycopy(samples, 0, pending, frameRemainder.length, samples.length);

        boolean speech = false;
        int frames = pending.length / VAD_FRAME_SAMPLES;
        for (int i = 0; i < frames; i++) {
            float[] frame = Arrays.copyOfRange(pending, i * VAD_FRAME_SAMPLES, (i + 1) * VAD_FRAME_SAMPLES);
            float[] probs = vad.detectSpeech(frame);
            for (float prob : probs) {
                if (prob >= options.sensitivity()) {
                    speech = true;
                }
            }
        }
        frameRemainder = Arrays.copyOfRange(pending, frames * VAD_FRAME_SAMPLES, pending.length);
        return speech;
    }

    /**
     * Re-segments the rolling buffer and keeps the utterance state in sync.
     *
     * @param allowPartial whether the open utterance may be re-decoded into a partial right now
     */
    private void reconcile(boolean allowPartial) {
        List<VadSegment> segments = vad.segment(Arrays.copyOf(rolling, rollingSize));
        int totalMs = msOf(rollingSize);
        VadSegment last = segments.isEmpty() ? null : segments.get(segments.size() - 1);
        boolean lastIsOpen = last != null && last.t1Ms() >= totalMs - 1;

        if (active != null) {
            VadSegment same = findSegment(segments, active.t0Ms());
            boolean stillOpen = lastIsOpen && same != null && same.t1Ms() >= totalMs - 1;
            if (same != null && !stillOpen) {
                // The tracked utterance exists in the new segmentation but no longer touches the
                // buffer end: enough silence followed, it is closed at its native end.
                commitRelative(samplesOf(same.t0Ms()), samplesOf(same.t1Ms()), false);
                active = null;
                return;
            }
            if (stillOpen) {
                active = same; // adopt the re-segmented boundary
                if (totalMs - active.t0Ms() >= options.maxUtteranceMs()) {
                    // The utterance grew beyond the maximum; commit it at the buffer end and let
                    // the following speech open a fresh one in the next cycle.
                    commitRelative(samplesOf(active.t0Ms()), rollingSize, false);
                    active = null;
                    return;
                }
                if (allowPartial) {
                    maybePartial();
                }
                return;
            }
            // The tracked utterance no longer matches any segment within the tolerance. When
            // speech is still open at the buffer end, the open segment is the continuation of
            // the tracked one with a drifted boundary - take it over. Otherwise drop it rather
            // than commit audio that cannot be located.
            if (lastIsOpen) {
                active = last;
                if (allowPartial) {
                    maybePartial();
                }
            } else {
                log.warn(
                        "session {}: open utterance at {} ms no longer matches any VAD segment",
                        sessionId,
                        active.t0Ms());
                active = null;
            }
            return;
        }
        if (lastIsOpen) {
            active = last;
            if (allowPartial) {
                maybePartial();
            }
        }
    }

    /**
     * Re-decodes the open utterance into a partial, skipping the inference entirely when the
     * model would queue up behind someone else for too long.
     */
    private void maybePartial() {
        long now = System.nanoTime();
        if (now - lastPartialAtNanos < TimeUnit.MILLISECONDS.toNanos(options.partialIntervalMs())) {
            return;
        }
        if (msOf(rollingSize) - active.t0Ms() < PARTIAL_MIN_SPEECH_MS) {
            return;
        }
        lastPartialAtNanos = now;

        ActiveModel lease;
        try {
            lease = models.tryAcquire(modelId, "live", PARTIAL_SKIP_TIMEOUT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (lease == null) {
            log.debug("session {}: skipping partial, model busy for {} ms", sessionId, PARTIAL_SKIP_TIMEOUT_MS);
            return;
        }
        try {
            int from = samplesOf(active.t0Ms());
            float[] audio = Arrays.copyOfRange(rolling, from, rollingSize);
            WhisperNative.TranscriptionWithTokenIds result =
                    lease.context().transcribeWithTokenIds(audio, inferenceOptions());
            String text = result.transcription().getOutput();
            if (!text.isBlank()) {
                long t0Ms = msOf((int) (baseOffsetSamples + from));
                listener.partial(new LiveTranscript(text, t0Ms, null));
            }
        } finally {
            lease.close();
        }
    }

    /**
     * The final sweep after the session closed: whatever is still staged is processed once, and
     * a still-open utterance is committed at the end of the buffer with a bounded wait.
     */
    private void finalSweep() {
        sweeping = true;
        byte[] leftover = ringBuffer.drainAvailable(0);
        if (leftover.length > 0) {
            float[] samples = waveService.bytesToWaveSamples(leftover);
            appendToRolling(samples);
            reconcile(false);
        }
        if (active != null) {
            commitRelative(samplesOf(active.t0Ms()), rollingSize, true);
        }
    }

    /**
     * Transcribes one utterance as a final: it always waits for the model, reports the wait,
     * emits the committed line and trims the rolling buffer up to the utterance end, so the
     * committed audio is never decoded again and the context travels on as prompt tokens.
     *
     * @param relT0 start of the utterance, sample relative to the rolling buffer head
     * @param relT1 end of the utterance, sample relative to the rolling buffer head
     * @param boundedWait wait at most {@link #SWEEP_WAIT_MS} instead of indefinitely, for the sweep
     */
    private void commitRelative(int relT0, int relT1, boolean boundedWait) {
        if (relT1 <= relT0) {
            return;
        }
        float[] audio = Arrays.copyOfRange(rolling, relT0, relT1);
        int absT0 = (int) (baseOffsetSamples + relT0);
        int absT1 = (int) (baseOffsetSamples + relT1);

        ActiveModel lease;
        try {
            lease = boundedWait || sweeping
                    ? models.tryAcquire(modelId, "live", SWEEP_WAIT_MS)
                    : models.acquire(modelId, "live", listener::waitingForModel);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (lease == null) {
            log.info("session {}: giving up the tail utterance, model busy for {} ms", sessionId, SWEEP_WAIT_MS);
            return;
        }
        try {
            WhisperNative.TranscriptionWithTokenIds result =
                    lease.context().transcribeWithTokenIds(audio, inferenceOptions());
            String text = result.transcription().getOutput();
            if (!text.isBlank()) {
                long t0Ms = msOf(absT0);
                long t1Ms = msOf(absT1);
                listener.committed(new LiveTranscript(text, t0Ms, t1Ms));
                promptTokens = lastN(result.allTokenIds(), MAX_PROMPT_TOKENS);
            }
        } finally {
            lease.close();
        }
        trimUpTo(relT1);
    }

    /**
     * The streaming decode settings of one inference: one segment, no timestamps, no context
     * other than the carried prompt tokens.
     */
    private WhisperTranscriptionOptions inferenceOptions() {
        WhisperTranscriptionOptions opts = new WhisperTranscriptionOptions();
        opts.singleSegment = true;
        opts.noTimestamps = true;
        opts.noContext = true;
        opts.printProgress = false;
        opts.printTimestamps = false;
        opts.printRealtime = false;
        opts.language = options.language();
        opts.promptTokens = promptTokens;
        return opts;
    }

    /**
     * Appends samples to the rolling buffer, dropping the oldest audio beyond the cap.
     */
    private void appendToRolling(float[] samples) {
        if (samples.length >= rollingCapSamples) {
            int offset = samples.length - rollingCapSamples;
            baseOffsetSamples += offset;
            System.arraycopy(samples, offset, rolling, 0, rollingCapSamples);
            rollingSize = rollingCapSamples;
            return;
        }
        int drop = rollingSize + samples.length - rollingCapSamples;
        if (drop > 0) {
            trimUpTo(drop);
        }
        System.arraycopy(samples, 0, rolling, rollingSize, samples.length);
        rollingSize += samples.length;
    }

    /**
     * Discards everything up to the given position of the rolling buffer; the session-absolute
     * origin moves with it.
     */
    private void trimUpTo(int relSample) {
        int drop = Math.min(Math.max(0, relSample), rollingSize);
        if (drop == 0) {
            return;
        }
        if (drop < rollingSize) {
            System.arraycopy(rolling, drop, rolling, 0, rollingSize - drop);
        }
        baseOffsetSamples += drop;
        rollingSize -= drop;
    }

    /**
     * The native boundaries can drift a few frames when the rolling buffer's head advances, so a
     * re-segmented utterance still counts as the tracked one within this distance.
     */
    private static final int SEGMENT_MATCH_TOLERANCE_MS = 1000;

    /**
     * Finds the segment whose start comes closest to the given one, within the tolerance.
     */
    private static VadSegment findSegment(List<VadSegment> segments, int t0Ms) {
        VadSegment best = null;
        int bestDistance = SEGMENT_MATCH_TOLERANCE_MS + 1;
        for (VadSegment segment : segments) {
            int distance = Math.abs(segment.t0Ms() - t0Ms);
            if (distance < bestDistance) {
                best = segment;
                bestDistance = distance;
            }
        }
        return best;
    }

    /**
     * Converts a sample position to milliseconds, mirroring the native centisecond rounding the
     * VAD segments use.
     */
    private static int msOf(int samples) {
        return (int) ((long) samples * 1000L / SAMPLE_RATE);
    }

    /**
     * Converts a millisecond offset to a sample position in the 16 kHz audio.
     */
    private static int samplesOf(int ms) {
        return ms * SAMPLE_RATE / 1000;
    }

    /**
     * Keeps at most {@code n} tokens, the most recent ones.
     */
    private static int[] lastN(int[] tokens, int n) {
        if (tokens.length <= n) {
            return tokens;
        }
        return Arrays.copyOfRange(tokens, tokens.length - n, tokens.length);
    }

    private void closeVad() {
        try {
            vad.close();
        } catch (Exception e) {
            log.warn("session {}: failed to close the VAD context", sessionId, e);
        }
    }
}
