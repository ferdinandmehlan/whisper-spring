package io.github.ferdinandmehlan.whisperspring.live;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ferdinandmehlan.whisperspring.BaseIntegrationTest;
import io.github.ferdinandmehlan.whisperspring.WaveService;
import io.github.ferdinandmehlan.whisperspring._native.WhisperVadNative;
import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperVadConfig;
import io.github.ferdinandmehlan.whisperspring._native.loader.NativeLibrary;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Integration test for the VAD driven live engine, run against the tiny Whisper model and the
 * Silero VAD on the sample audio.
 *
 * <p>The sample carries a deep two second silence in its middle (roughly 14.8 s to 16.8 s); the
 * shorter pauses elsewhere are all below the 500 ms silence threshold, so the session transcribes
 * one utterance before the silence and one after it. The test checks that committed lines arrive
 * with real content, that the silence itself costs no Whisper inference, and that the speech
 * after the silence is picked up where the previous utterance left off.
 */
class VadLiveTranscriptionEngineTest extends BaseIntegrationTest {

    private static final String MODEL = "ggml-tiny";

    private static final String VAD_MODEL_FILE = "ggml-silero-v5.1.2.bin";

    /** The deep silence in the middle of the sample, in session-absolute milliseconds. */
    private static final long GAP_START_MS = 14_800;

    private static final long GAP_END_MS = 16_800;

    /** The sample's deep silence runs this long, in milliseconds. */
    private static final long GAP_LENGTH_MS = GAP_END_MS - GAP_START_MS;

    /** One feed chunk, 128 ms of 16 kHz mono 16-bit audio. */
    private static final int CHUNK_BYTES = 4096;

    /** Bytes of one sample per second, 16 kHz mono 16-bit. */
    private static final int BYTES_PER_SECOND = 32_000;

    @Autowired
    private ActiveModelManager models;

    @Autowired
    private WaveService waveService;

    @Autowired
    private NativeLibrary nativeLibrary;

    @Test
    void transcribesTheSampleWithoutInferenceDuringTheSilence() throws Exception {
        String vadModelFile = vadModelFile();
        Assumptions.assumeTrue(
                vadModelFile != null && Files.exists(Path.of(vadModelFile)), "VAD model fixture not available");

        byte[] pcm = readPcm(Path.of("src/test/resources/audio/sample.wav"));

        WhisperVadConfig config = new WhisperVadConfig();
        config.threshold = LiveOptions.DEFAULT_SENSITIVITY;
        config.minSilenceDurationMs = LiveOptions.DEFAULT_MIN_SILENCE_MS;
        config.maxSpeechDurationS = LiveOptions.DEFAULT_MAX_UTTERANCE_MS / 1000f;
        WhisperVadNative vad = new WhisperVadNative(vadModelFile, config, nativeLibrary);

        LiveOptions options = new LiveOptions(
                LiveOptions.DEFAULT_LANGUAGE,
                true,
                LiveOptions.DEFAULT_SENSITIVITY,
                LiveOptions.DEFAULT_MIN_SILENCE_MS,
                LiveOptions.DEFAULT_MAX_UTTERANCE_MS,
                3000);
        RecordingListener listener = new RecordingListener();

        try (VadLiveTranscriptionEngine engine =
                new VadLiveTranscriptionEngine("test", models, MODEL, waveService, options, vad, listener)) {
            assertThat(engine.engineType()).isEqualTo("vad");
            assertThat(listener.awaitStarted(30, TimeUnit.SECONDS)).isTrue();
            feed(engine, listener, pcm);
            engine.close();
            listener.awaitStableCommitted(3000, 90_000);
        }
        assertThat(listener.awaitCompleted(30, TimeUnit.SECONDS))
                .as("the engine reports completion once the final sweep is done")
                .isTrue();

        assertThat(listener.failures).as("the engine did not fail").isEmpty();

        // something was transcribed at all, with real content
        assertThat(listener.committed).as("at least one committed line arrived").isNotEmpty();
        String allText = listener.committed.stream()
                .map(event -> event.transcript().text())
                .collect(Collectors.joining(" "));
        assertThat(allText.toLowerCase()).contains("whisper");
        // the partial line path was exercised as well
        assertThat(listener.partials).as("at least one partial line arrived").isNotEmpty();

        // no final decodes across the silence: the utterance before it is closed inside the gap
        for (Event event : listener.committed) {
            Long t0 = event.transcript().t0Ms();
            Long t1 = event.transcript().t1Ms();
            assertThat(t0).as("the committed line carries a start time").isNotNull();
            assertThat(t1).as("the committed line carries an end time").isNotNull();
            boolean startsBeforeTheGap = t0 < GAP_START_MS + 200;
            boolean endsInsideTheGap = t1 > GAP_START_MS + GAP_LENGTH_MS / 2;
            assertThat(startsBeforeTheGap && endsInsideTheGap)
                    .as(
                            "no final decodes across the silence at %d ms to %d ms (this one spans %d to %d)",
                            GAP_START_MS, GAP_END_MS, t0, t1)
                    .isFalse();
        }

        // The pre-silence utterance must not be re-decoded after it commits: checked by emission
        // order (seq), not feed position, since the feed outruns the consumer on slow machines.
        // The closing commit is the one whose t1 sits at the gap, not merely any commit before it.
        Long closingCommitSeq = null;
        for (Event event : listener.committed) {
            Long t0 = event.transcript().t0Ms();
            Long t1 = event.transcript().t1Ms();
            if (t0 != null && t0 < GAP_START_MS + 200 && t1 != null && t1 > GAP_START_MS - 1000) {
                closingCommitSeq = event.seq();
                break;
            }
        }
        assertThat(closingCommitSeq)
                .as("the utterance before the silence gets committed")
                .isNotNull();
        for (Event event : listener.partials) {
            Long t0 = event.transcript().t0Ms();
            assertThat(t0 == null || t0 >= GAP_START_MS + 200 || event.seq() < closingCommitSeq)
                    .as(
                            "the utterance before the silence is not re-decoded after it committed (this partial started at %d ms, fed at %d ms, seq %d of %d)",
                            t0, event.audioTimeMs(), event.seq(), closingCommitSeq)
                    .isTrue();
        }

        // the speech after the silence is picked up and committed
        assertThat(listener.committed.stream()
                        .anyMatch(event -> event.transcript().t0Ms() != null
                                && event.transcript().t0Ms() > GAP_END_MS - 200))
                .as("an utterance starts after the silence and gets committed")
                .isTrue();
    }

    private String vadModelFile() {
        if (whisperProperties.getModelDir() != null) {
            return Path.of(whisperProperties.getModelDir(), VAD_MODEL_FILE).toString();
        }
        return null;
    }

    private static byte[] readPcm(Path wavFile) throws IOException {
        byte[] wav = Files.readAllBytes(wavFile);
        // strip the fixed-size WAV header, the engine wants raw 16-bit PCM
        return Arrays.copyOfRange(wav, 44, wav.length);
    }

    private static void feed(LiveTranscriptionEngine engine, RecordingListener listener, byte[] pcm)
            throws InterruptedException {
        for (int offset = 0; offset < pcm.length; offset += CHUNK_BYTES) {
            int length = Math.min(CHUNK_BYTES, pcm.length - offset);
            byte[] chunk = Arrays.copyOfRange(pcm, offset, offset + length);
            engine.appendAudio(chunk);
            listener.audioTimeMs.set((offset + (long) length) * 1000L / BYTES_PER_SECOND);
            Thread.sleep(50);
        }
    }

    /**
     * One recorded engine event: the transcript, the audio position that had been fed when the
     * event was emitted (diagnostics only - the feed can run ahead of the consumer), and the
     * emission order from the shared counter (the authoritative ordering).
     */
    private record Event(LiveTranscript transcript, long audioTimeMs, long seq) {}

    /**
     * Records every engine event together with the audio position that had been fed when the
     * event was emitted. All events come from the engine's single consumer thread, so the shared
     * counter yields their true order.
     */
    private static final class RecordingListener implements LiveTranscriptListener {

        final AtomicLong audioTimeMs = new AtomicLong();
        private final AtomicLong seq = new AtomicLong();
        private final List<Event> partials = new CopyOnWriteArrayList<>();
        private final List<Event> committed = new CopyOnWriteArrayList<>();
        private final List<Throwable> failures = new CopyOnWriteArrayList<>();
        private final Object gate = new Object();
        private boolean started;
        private volatile boolean completed;

        @Override
        public void partial(LiveTranscript transcript) {
            partials.add(new Event(transcript, audioTimeMs.get(), seq.incrementAndGet()));
            signal();
        }

        @Override
        public void committed(LiveTranscript transcript) {
            committed.add(new Event(transcript, audioTimeMs.get(), seq.incrementAndGet()));
            signal();
        }

        @Override
        public void waitingForModel() {}

        @Override
        public void started(String engineType) {
            started = true;
            signal();
        }

        @Override
        public void failed(Throwable cause) {
            failures.add(cause);
            signal();
        }

        @Override
        public void completed() {
            completed = true;
            signal();
        }

        boolean awaitCompleted(long timeout, TimeUnit unit) throws InterruptedException {
            long deadline = System.nanoTime() + unit.toNanos(timeout);
            synchronized (gate) {
                while (!completed && System.nanoTime() < deadline) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) {
                        return completed;
                    }
                    gate.wait(remaining);
                }
            }
            return completed;
        }

        boolean awaitStarted(long timeout, TimeUnit unit) throws InterruptedException {
            long deadline = System.nanoTime() + unit.toNanos(timeout);
            synchronized (gate) {
                while (!started && failures.isEmpty()) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) {
                        return started;
                    }
                    gate.wait(remaining);
                }
            }
            return started;
        }

        /**
         * Waits until no new committed line has arrived for the given stable period, giving up
         * after the overall timeout.
         */
        void awaitStableCommitted(long stableMillis, long timeoutMillis) throws InterruptedException {
            long start = System.nanoTime();
            int lastSize = committed.size();
            long lastGrowth = start;
            while (true) {
                if (System.nanoTime() - start > TimeUnit.MILLISECONDS.toNanos(timeoutMillis)) {
                    return;
                }
                Thread.sleep(200);
                if (committed.size() > lastSize) {
                    lastSize = committed.size();
                    lastGrowth = System.nanoTime();
                } else if (System.nanoTime() - lastGrowth > TimeUnit.MILLISECONDS.toNanos(stableMillis)) {
                    return;
                }
            }
        }

        private void signal() {
            synchronized (gate) {
                gate.notifyAll();
            }
        }
    }
}
