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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The sliding window fallback live transcription engine, used when no Silero VAD model is
 * available or the client opts out of VAD.
 *
 * <p>Without speech detection there are no utterance boundaries, so the engine decodes a fixed
 * window of the recent audio - eight seconds, advanced in two second steps - and lets consecutive
 * decodes agree on what is final: each window hypothesis is inserted into a small hypothesis
 * buffer with its already-committed words dropped, and the longest word prefix shared by the last
 * two insertions is committed. Because the windows overlap, a word is only committed once a
 * second decode confirms it, which keeps the committed line stable while the open part stays a
 * partial. When the session is stopped, the final sweep decodes the current window once more and
 * commits the whole open hypothesis, so the trailing audio is never dropped. Committed audio is
 * trimmed from the rolling buffer (a half second of keep-tail stays, so the boundary words keep
 * their context), and the recent tokens travel on as prompt tokens, the same streaming recipe as
 * the whisper.cpp sliding mode.
 *
 * <p>There are no timestamps in this mode; both partial and committed lines carry
 * {@code null} times.
 */
public class SlidingLiveTranscriptionEngine implements LiveTranscriptionEngine {

    private static final Logger log = LoggerFactory.getLogger(SlidingLiveTranscriptionEngine.class);

    private static final int SAMPLE_RATE = 16000;
    private static final int BYTES_PER_SAMPLE = 2;
    private static final int CHANNELS = 1;

    /** The decode window, in milliseconds. */
    private static final int WINDOW_MS = 8000;

    /** How far the window advances between decodes, in milliseconds. */
    private static final int STEP_MS = 2000;

    /** How much audio of the committed tail is kept in the rolling buffer, in milliseconds. */
    private static final int KEEP_MS = 500;

    /** How long the consumer waits for more audio before stepping. */
    private static final int POLL_TIMEOUT_MS = 200;

    /** A step gives up the model after this wait instead of queueing behind it. */
    private static final int SKIP_TIMEOUT_MS = 2000;

    /** How long the final sweep waits for the model when the session is already closed. */
    private static final int SWEEP_WAIT_MS = 5000;

    /** Prompt tokens carried from the previous decode into the next window. */
    private static final int MAX_PROMPT_TOKENS = 224;

    private final String sessionId;
    private final ActiveModelManager models;
    private final String modelId;
    private final WaveService waveService;
    private final LiveOptions options;
    private final LiveTranscriptListener listener;
    private final AudioRingBuffer ringBuffer;

    private final int windowSamples = WINDOW_MS * SAMPLE_RATE / 1000;
    private final int stepSamples = STEP_MS * SAMPLE_RATE / 1000;
    private final int keepSamples = KEEP_MS * SAMPLE_RATE / 1000;
    private final float[] rolling;
    private int rollingSize;
    private long baseOffsetSamples;
    private long lastStepEndSample;

    private List<String> previousInsertion = null;
    private long committedEndSample;
    private int[] promptTokens;

    private final AtomicBoolean closed = new AtomicBoolean();

    /**
     * Creates a new sliding window engine and immediately starts its consumer thread.
     *
     * @param sessionId   the unique session identifier, used for logging and thread names
     * @param models      the manager that owns the models and queues callers for them
     * @param modelId     the model to transcribe with, from the catalog
     * @param waveService the wave service for PCM-to-float conversion
     * @param options     the session options
     * @param listener    receives partial, committed, waiting and failure events
     */
    public SlidingLiveTranscriptionEngine(
            String sessionId,
            ActiveModelManager models,
            String modelId,
            WaveService waveService,
            LiveOptions options,
            LiveTranscriptListener listener) {
        this.sessionId = sessionId;
        this.models = models;
        this.modelId = modelId;
        this.waveService = waveService;
        this.options = options;
        this.listener = listener;
        this.ringBuffer = new AudioRingBuffer(
                (WINDOW_MS + STEP_MS + KEEP_MS) * SAMPLE_RATE * BYTES_PER_SAMPLE / 1000,
                SAMPLE_RATE,
                CHANNELS,
                BYTES_PER_SAMPLE);
        this.rolling = new float[(WINDOW_MS + STEP_MS) * SAMPLE_RATE / 1000];
        this.committedEndSample = Long.MIN_VALUE / 2;
        Thread.ofVirtual().name("live-sliding-" + sessionId).start(this::run);
    }

    @Override
    public String engineType() {
        return "sliding";
    }

    @Override
    public void appendAudio(byte[] pcm16LeMono16k) {
        if (closed.get() || pcm16LeMono16k == null || pcm16LeMono16k.length == 0) {
            return;
        }
        ringBuffer.enqueue(pcm16LeMono16k);
    }

    /**
     * Stops the engine: the consumer steps once more with a bounded wait and releases resources.
     * Safe to call more than once.
     *
     * <p>Only the flag is set; the consumer is not interrupted. Interrupting would wake the drain
     * only marginally earlier (it polls every {@link #POLL_TIMEOUT_MS}) but could deliver the
     * interrupt while the consumer is already in the final step, aborting one of its blocking
     * sends and making the server close the connection abnormally instead of cleanly.
     */
    @Override
    public void close() {
        closed.set(true);
    }

    /**
     * The consumer loop: drain whatever audio is available and step the window whenever a full
     * step of new audio has arrived.
     */
    private void run() {
        listener.started(engineType());
        log.debug("session {}: sliding consumer loop started", sessionId);
        try {
            while (!closed.get()) {
                byte[] chunk = ringBuffer.drainAvailable(POLL_TIMEOUT_MS);
                if (chunk.length == 0) {
                    continue;
                }
                appendToRolling(waveService.bytesToWaveSamples(chunk));
                step(false);
            }
            Thread.interrupted();
            byte[] leftover = ringBuffer.drainAvailable(0);
            if (leftover.length > 0) {
                appendToRolling(waveService.bytesToWaveSamples(leftover));
            }
            step(true);
        } catch (ModelNotFoundException | ModelLoadException e) {
            log.error("session {}: cannot use model {}", sessionId, modelId, e);
            listener.failed(e);
        } catch (RuntimeException e) {
            log.error("session {}: sliding consumer loop failed", sessionId, e);
            listener.failed(e);
        } finally {
            listener.completed();
            log.debug("session {}: sliding consumer loop ended", sessionId);
        }
    }

    /**
     * Decodes the current window when a full step of new audio has arrived, commits whatever the
     * previous hypothesis agrees with, and emits the open part as a partial.
     *
     * <p>The final sweep does not need new audio: the session is over, so it decodes the window it
     * has and commits the whole open hypothesis instead of dropping the tail.
     *
     * @param boundedWait wait at most {@link #SWEEP_WAIT_MS} for the model, for the final step
     */
    private void step(boolean boundedWait) {
        long endSample = baseOffsetSamples + rollingSize;
        if (rollingSize < windowSamples) {
            return;
        }
        if (!boundedWait && endSample - lastStepEndSample < stepSamples) {
            return;
        }
        lastStepEndSample = endSample;

        long windowStartSample = endSample - windowSamples;
        float[] audio = Arrays.copyOfRange(rolling, rollingSize - windowSamples, rollingSize);

        ActiveModel lease;
        try {
            lease = boundedWait
                    ? models.tryAcquire(modelId, "live", SWEEP_WAIT_MS)
                    : models.tryAcquire(modelId, "live", SKIP_TIMEOUT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (lease == null) {
            log.debug("session {}: skipping step, model busy for {} ms", sessionId, SKIP_TIMEOUT_MS);
            return;
        }
        String text;
        int[] tokens;
        try {
            WhisperNative.TranscriptionWithTokenIds result =
                    lease.context().transcribeWithTokenIds(audio, inferenceOptions());
            text = result.transcription().getOutput();
            tokens = result.allTokenIds();
        } finally {
            lease.close();
        }
        promptTokens = lastN(tokens, MAX_PROMPT_TOKENS);

        List<String> words = splitWords(text);
        int drop = committedWordSpan(words, windowStartSample);
        List<String> insertion = words.subList(drop, words.size()).stream().toList();

        int agreed = previousInsertion == null ? 0 : commonWordPrefix(previousInsertion, insertion);
        previousInsertion = insertion;

        if (boundedWait) {
            // The final sweep commits the whole open hypothesis: the session is ending, so the
            // tail is final whether or not a second decode confirmed it. The drop above has
            // already excluded committed words, so nothing is committed twice.
            agreed = insertion.size();
        }

        if (agreed > 0) {
            List<String> newCommitted = insertion.subList(0, agreed);
            listener.committed(new LiveTranscript(String.join(" ", newCommitted), null, null));
            committedEndSample = Math.max(committedEndSample, wordEnd(windowStartSample, drop + agreed, words.size()));
            trimUpTo((int) (committedEndSample - keepSamples - baseOffsetSamples));
        }

        List<String> open = agreed > 0 ? insertion.subList(agreed, insertion.size()) : insertion;
        if (!open.isEmpty()) {
            listener.partial(new LiveTranscript(String.join(" ", open), null, null));
        }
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
     * Estimates how many words of the window hypothesis fall inside the already-committed audio.
     * Without word timestamps the words are spread evenly over the window, which is exact enough
     * to decide where the new part starts.
     */
    private int committedWordSpan(List<String> words, long windowStartSample) {
        if (words.isEmpty() || committedEndSample < windowStartSample) {
            return 0;
        }
        long spanSamples = baseOffsetSamples + rollingSize - windowStartSample;
        long end = Math.min(committedEndSample, baseOffsetSamples + rollingSize);
        long n = words.size();
        return (int) Math.min(n, (n * (end - windowStartSample)) / spanSamples);
    }

    /**
     * The session-absolute sample position where the word at the given (zero-based) index in a
     * {@code count}-word hypothesis of the window ending now ends, assuming even word spacing.
     */
    private long wordEnd(long windowStartSample, int afterWord, int count) {
        if (count == 0) {
            return windowStartSample;
        }
        long spanSamples = baseOffsetSamples + rollingSize - windowStartSample;
        return windowStartSample + spanSamples * afterWord / count;
    }

    private static int commonWordPrefix(List<String> a, List<String> b) {
        int length = Math.min(a.size(), b.size());
        int i = 0;
        while (i < length && a.get(i).equals(b.get(i))) {
            i++;
        }
        return i;
    }

    private static List<String> splitWords(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return Arrays.stream(text.trim().split("\\s+")).collect(Collectors.toList());
    }

    /**
     * Appends samples to the rolling buffer, dropping the oldest audio beyond its size.
     */
    private void appendToRolling(float[] samples) {
        if (samples.length >= rolling.length) {
            int offset = samples.length - rolling.length;
            baseOffsetSamples += offset;
            System.arraycopy(samples, offset, rolling, 0, rolling.length);
            rollingSize = rolling.length;
            return;
        }
        int drop = rollingSize + samples.length - rolling.length;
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
     * Keeps at most {@code n} tokens, the most recent ones.
     */
    private static int[] lastN(int[] tokens, int n) {
        if (tokens.length <= n) {
            return tokens;
        }
        return Arrays.copyOfRange(tokens, tokens.length - n, tokens.length);
    }
}
