package io.github.ferdinandmehlan.whisperspring.live;

import java.util.Map;

/**
 * The options of one live transcription session, derived from the WebSocket URL's query
 * parameters with server-side defaults.
 *
 * <p>Live tuning travels as ordinary query parameters on the {@code /api/live} URL, extending
 * the existing {@code ?model=} convention:
 *
 * <pre>
 * /api/live?model=ggml-base&amp;language=de&amp;vad=true&amp;sensitivity=0.5&amp;minSilenceMs=600
 * /api/live?model=ggml-base&amp;maxUtteranceMs=20000&amp;partialIntervalMs=1500
 * </pre>
 *
 * Missing or unparseable values fall back to the defaults, so a URL that only names the model
 * gets a fully working session. There are deliberately no Spring properties for any of this:
 * the options are per-session, client-driven.
 *
 * @param language            the transcription language, or {@code auto} to detect it per
 *                            utterance
 * @param vadEnabled          whether to use the VAD-driven engine when a Silero VAD model is
 *                            available; {@code false} forces the sliding-window fallback
 * @param sensitivity         the VAD speech threshold in {@code [0, 1]}; higher is stricter
 * @param minSilenceMs        the silence that has to elapse before an utterance is final
 * @param maxUtteranceMs      the maximum length of one utterance before it is forced to a final
 * @param partialIntervalMs   how often the open utterance is re-decoded into a partial
 */
public record LiveOptions(
        String language,
        boolean vadEnabled,
        float sensitivity,
        int minSilenceMs,
        int maxUtteranceMs,
        int partialIntervalMs) {

    /** The language used when the client does not name one. */
    public static final String DEFAULT_LANGUAGE = "auto";

    /** The VAD speech threshold used when the client does not name one. */
    public static final float DEFAULT_SENSITIVITY = 0.5f;

    /** The pause before a final used when the client does not name one. */
    public static final int DEFAULT_MIN_SILENCE_MS = 500;

    /** The maximum utterance length used when the client does not name one. */
    public static final int DEFAULT_MAX_UTTERANCE_MS = 15_000;

    /** The partial refresh interval used when the client does not name one. */
    public static final int DEFAULT_PARTIAL_INTERVAL_MS = 1_000;

    /** The smallest silence the VAD is willing to treat as an utterance boundary. */
    static final int MIN_MIN_SILENCE_MS = 100;

    /** The smallest utterance length the engine is willing to enforce. */
    static final int MIN_MAX_UTTERANCE_MS = 2_000;

    /** The smallest partial interval the engine is willing to honour. */
    static final int MIN_PARTIAL_INTERVAL_MS = 200;

    /**
     * Creates the session options from explicit values, clamping them into the range the engine
     * can work with.
     */
    public LiveOptions {
        if (language == null || language.isBlank()) {
            language = DEFAULT_LANGUAGE;
        }
        sensitivity = Math.max(0f, Math.min(1f, sensitivity));
        minSilenceMs = Math.max(MIN_MIN_SILENCE_MS, minSilenceMs);
        maxUtteranceMs = Math.max(MIN_MAX_UTTERANCE_MS, maxUtteranceMs);
        partialIntervalMs = Math.max(MIN_PARTIAL_INTERVAL_MS, partialIntervalMs);
    }

    /**
     * Returns the options all parameters default to: automatic language, VAD on, sensitivity
     * {@code 0.5}, a {@code 500 ms} pause before finals, {@code 15 s} maximum utterances and a
     * {@code 1 s} partial refresh.
     */
    public static LiveOptions defaults() {
        return new LiveOptions(
                DEFAULT_LANGUAGE,
                true,
                DEFAULT_SENSITIVITY,
                DEFAULT_MIN_SILENCE_MS,
                DEFAULT_MAX_UTTERANCE_MS,
                DEFAULT_PARTIAL_INTERVAL_MS);
    }

    /**
     * Binds the session options from the query parameters of the WebSocket URL. Recognized
     * parameters are {@code language}, {@code vad}, {@code sensitivity}, {@code minSilenceMs},
     * {@code maxUtteranceMs} and {@code partialIntervalMs}; everything else is ignored, and
     * missing or unparseable values fall back to the defaults.
     *
     * @param params the query parameters of the connection URL, may be {@code null}
     * @return the bound options
     */
    public static LiveOptions fromQueryParams(Map<String, String> params) {
        Map<String, String> source = params == null ? Map.of() : params;
        return new LiveOptions(
                firstNonBlank(source.get("language"), DEFAULT_LANGUAGE),
                parseBoolean(source.get("vad"), true),
                parseFloat(source.get("sensitivity"), DEFAULT_SENSITIVITY),
                parseInt(source.get("minSilenceMs"), DEFAULT_MIN_SILENCE_MS),
                parseInt(source.get("maxUtteranceMs"), DEFAULT_MAX_UTTERANCE_MS),
                parseInt(source.get("partialIntervalMs"), DEFAULT_PARTIAL_INTERVAL_MS));
    }

    private static String firstNonBlank(String value, String fallback) {
        return value != null && !value.isBlank() ? value.trim() : fallback;
    }

    private static boolean parseBoolean(String raw, boolean fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return switch (raw.trim().toLowerCase()) {
            case "1", "true", "on", "yes" -> true;
            case "0", "false", "off", "no" -> false;
            default -> fallback;
        };
    }

    private static float parseFloat(String raw, float fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Float.parseFloat(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int parseInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
