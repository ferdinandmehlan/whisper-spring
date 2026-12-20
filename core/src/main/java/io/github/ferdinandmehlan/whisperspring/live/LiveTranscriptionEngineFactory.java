package io.github.ferdinandmehlan.whisperspring.live;

import io.github.ferdinandmehlan.whisperspring.WaveService;
import io.github.ferdinandmehlan.whisperspring._native.WhisperVadNative;
import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperVadConfig;
import io.github.ferdinandmehlan.whisperspring._native.loader.NativeLibrary;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates the right {@link LiveTranscriptionEngine} for a live session.
 *
 * <p>When the session wants VAD ({@link LiveOptions#vadEnabled()}), the factory looks for a
 * Silero model - the first {@code ggml-silero-*.bin} in the model directory - and the shared
 * native library, and builds the VAD driven engine around a per-session
 * {@link WhisperVadNative}. Anything missing or broken - no Silero model, no library, a model
 * that fails to load - falls back to the sliding window engine, because a live session should
 * degrade to slower-but-working rather than fail to connect.
 */
public class LiveTranscriptionEngineFactory {

    private static final Logger log = LoggerFactory.getLogger(LiveTranscriptionEngineFactory.class);

    /** The name prefix the Silero VAD models carry, e.g. {@code ggml-silero-v5.1.2.bin}. */
    private static final String VAD_MODEL_PREFIX = "ggml-silero-";

    private final NativeLibrary nativeLibrary;

    /**
     * Creates a factory around the shared native library.
     *
     * @param nativeLibrary the shared native library, or {@code null} when the server runs
     *     without one; only the sliding engine can be built then
     */
    public LiveTranscriptionEngineFactory(NativeLibrary nativeLibrary) {
        this.nativeLibrary = nativeLibrary;
    }

    /**
     * Creates the engine for one session, VAD driven when possible and sliding otherwise.
     *
     * @param sessionId   the unique session identifier
     * @param models      the manager that owns the models, also the source of the model directory
     * @param modelId     the model to transcribe with, from the catalog
     * @param waveService the wave service for PCM-to-float conversion
     * @param options     the session options
     * @param listener    receives the engine's transcript events
     * @return a started engine, already consuming its own audio
     */
    public LiveTranscriptionEngine create(
            String sessionId,
            ActiveModelManager models,
            String modelId,
            WaveService waveService,
            LiveOptions options,
            LiveTranscriptListener listener) {
        if (options.vadEnabled()) {
            Optional<Path> vadModel = findVadModel(models.modelDirectory());
            if (nativeLibrary == null) {
                log.warn(
                        "session {}: VAD requested but no native library is available, using the sliding window engine",
                        sessionId);
            } else if (vadModel.isEmpty()) {
                log.warn(
                        "session {}: VAD requested but no {}*.bin model in {}, using the sliding window engine",
                        sessionId,
                        VAD_MODEL_PREFIX,
                        models.modelDirectory());
            } else {
                try {
                    LiveVad vad = new WhisperVadNative(vadModel.get().toString(), vadConfig(options), nativeLibrary);
                    log.info(
                            "session {}: using the VAD engine with {}",
                            sessionId,
                            vadModel.get().getFileName());
                    return new VadLiveTranscriptionEngine(
                            sessionId, models, modelId, waveService, options, vad, listener);
                } catch (IOException | UncheckedIOException e) {
                    log.warn(
                            "session {}: failed to initialize the VAD model {}, using the sliding window engine",
                            sessionId,
                            vadModel.get(),
                            e);
                }
            }
        }
        log.info("session {}: using the sliding window engine", sessionId);
        return new SlidingLiveTranscriptionEngine(sessionId, models, modelId, waveService, options, listener);
    }

    /**
     * Finds the first Silero VAD model in the given directory, sorted by file name for a stable
     * pick when several versions are present.
     *
     * @param directory the model directory to scan
     * @return the VAD model file, or empty when none is present
     */
    static Optional<Path> findVadModel(Path directory) {
        if (!Files.isDirectory(directory)) {
            return Optional.empty();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .filter(file -> isVadModel(file.getFileName().toString()))
                    .sorted()
                    .findFirst();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static boolean isVadModel(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        return name.startsWith(VAD_MODEL_PREFIX) && name.endsWith(".bin");
    }

    /**
     * Maps the session options onto the native VAD segmentation parameters.
     *
     * @param options the session options
     * @return the VAD configuration
     */
    private static WhisperVadConfig vadConfig(LiveOptions options) {
        WhisperVadConfig config = new WhisperVadConfig();
        config.threshold = options.sensitivity();
        config.minSilenceDurationMs = options.minSilenceMs();
        config.maxSpeechDurationS = options.maxUtteranceMs() / 1000f;
        return config;
    }
}
