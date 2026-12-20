package io.github.ferdinandmehlan.whisperspringserver.live;

import io.github.ferdinandmehlan.whisperspring.WaveService;
import io.github.ferdinandmehlan.whisperspring._native.loader.NativeLibrary;
import io.github.ferdinandmehlan.whisperspring.live.LiveOptions;
import io.github.ferdinandmehlan.whisperspring.live.LiveTranscript;
import io.github.ferdinandmehlan.whisperspring.live.LiveTranscriptListener;
import io.github.ferdinandmehlan.whisperspring.live.LiveTranscriptionEngine;
import io.github.ferdinandmehlan.whisperspring.live.LiveTranscriptionEngineFactory;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.BinaryWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * WebSocket handler for live audio transcription.
 *
 * <p>A session names its model with the {@code model} query parameter, and it is required: a
 * connection without one, with a model that is not in the catalog, or made while the server runs
 * without a model location at all is closed during the handshake instead of recording live audio
 * that could never be transcribed. The remaining query parameters tune the session through
 * {@link LiveOptions}: language, VAD on or off, sensitivity, silence and timing.
 *
 * <p>The engine picks Voice Activity Detection when a Silero model is available, otherwise the
 * sliding window fallback, and reports which in the {@code started} message. While the session
 * queues up behind the current user of the model it receives a {@code waiting} message; partial
 * lines are replaced by the next one, committed lines are final. The wire protocol speaks JSON
 * envelopes with a {@code type} field: {@code waiting}, {@code started}, {@code partial},
 * {@code committed} and {@code error}.
 *
 * <p>Audio flows while the connection is open. To end the session cleanly the client sends
 * {@code {"type":"stop"}}, after which the engine commits the still-open utterance in a final
 * sweep and the server closes the connection once the last line has been delivered. A client
 * that simply drops the connection loses that final line - the sweep result has no transport
 * left to reach it.
 */
public class LiveTranscriptionWebSocketHandler extends BinaryWebSocketHandler {

    public static final String LIVE_TRANSCRIPTION_URL = "/api/live";

    /** Close status for a connection that does not name a model. */
    static final CloseStatus MODEL_REQUIRED = new CloseStatus(
            CloseStatus.POLICY_VIOLATION.getCode(),
            "The model parameter is required, for example /api/live?model=ggml-tiny");

    /** A WebSocket close reason cannot be longer than this many bytes. */
    private static final int CLOSE_REASON_MAX_LENGTH = 123;

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Logger log = LoggerFactory.getLogger(LiveTranscriptionWebSocketHandler.class);

    private final ObjectProvider<ActiveModelManager> models;
    private final WaveService waveService;
    private final LiveTranscriptionEngineFactory engineFactory;
    private final ConcurrentHashMap<String, LiveTranscriptionEngine> activeEngines = new ConcurrentHashMap<>();

    /**
     * Creates a new LiveTranscriptionWebSocketHandler.
     *
     * @param models        the manager that owns the models, absent when the server runs without a
     *                      model location, in which case every connection is closed like one that
     *                      names an unknown model
     * @param waveService   the service that decodes audio to samples
     * @param nativeLibrary the shared native library for per-session VAD contexts, absent when the
     *                      server runs without one, in which case only the sliding engine is used
     */
    public LiveTranscriptionWebSocketHandler(
            ObjectProvider<ActiveModelManager> models,
            WaveService waveService,
            ObjectProvider<NativeLibrary> nativeLibrary) {
        this.models = models;
        this.waveService = waveService;
        this.engineFactory = new LiveTranscriptionEngineFactory(nativeLibrary.getIfAvailable());
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession webSocketSession) throws Exception {
        String modelId = requestedModel(webSocketSession);
        if (modelId == null) {
            close(webSocketSession, MODEL_REQUIRED);
            log.warn("Rejected live session {}: model parameter is missing", webSocketSession.getId());
            return;
        }
        ActiveModelManager manager;
        try {
            manager = manager(modelId);
            manager.requireModel(modelId);
        } catch (ModelNotFoundException e) {
            close(webSocketSession, CloseStatus.POLICY_VIOLATION.getCode(), e.getMessage());
            log.warn("Rejected live session {}: {}", webSocketSession.getId(), e.getMessage());
            return;
        }

        LiveOptions options = liveOptions(webSocketSession);
        LiveListener listener = new LiveListener(webSocketSession, this::removeEngine);
        LiveTranscriptionEngine engine =
                engineFactory.create(webSocketSession.getId(), manager, modelId, waveService, options, listener);
        activeEngines.put(webSocketSession.getId(), engine);
        log.info(
                "Live transcription session started: {} with model {} ({})",
                webSocketSession.getId(),
                modelId,
                engine.engineType());
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession webSocketSession, BinaryMessage message) {
        LiveTranscriptionEngine engine = activeEngines.get(webSocketSession.getId());
        if (engine == null) {
            return;
        }
        // The payload's backing array may be larger than the message itself, so copy exactly the
        // bytes this frame carries.
        ByteBuffer payload = message.getPayload();
        byte[] pcm = new byte[payload.remaining()];
        payload.duplicate().get(pcm);
        engine.appendAudio(pcm);
    }

    @Override
    public void handleTextMessage(WebSocketSession webSocketSession, TextMessage message) {
        JsonNode node;
        try {
            node = JSON.readTree(message.getPayload());
        } catch (RuntimeException e) {
            return; // The wire protocol is JSON; anything unparseable is ignored.
        }
        if (node == null || !"stop".equals(node.path("type").asString())) {
            return;
        }
        // The engine stops, sweeps the tail and reports completion; the listener closes the
        // connection afterwards. removeEngine is idempotent - a later close of the same
        // session is a no-op.
        removeEngine(webSocketSession.getId());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession webSocketSession, CloseStatus status) {
        removeEngine(webSocketSession.getId());
        log.info("Live transcription session closed: {}. Close status: {}", webSocketSession.getId(), status);
    }

    @Override
    public void handleTransportError(WebSocketSession webSocketSession, Throwable exception) {
        log.error("Transport error on session {}", webSocketSession.getId(), exception);
    }

    private void removeEngine(String sessionId) {
        LiveTranscriptionEngine engine = activeEngines.remove(sessionId);
        if (engine != null) {
            try {
                engine.close();
            } catch (Exception e) {
                log.warn("Failed to close the live engine for session {}", sessionId, e);
            }
        }
    }

    /**
     * Resolves the manager or fails like an unknown model id when the server runs without a model
     * location.
     */
    private ActiveModelManager manager(String modelId) {
        ActiveModelManager manager = models.getIfAvailable();
        if (manager == null) {
            throw new ModelNotFoundException(modelId);
        }
        return manager;
    }

    /**
     * Reads the model id from the {@code model} query parameter of the handshake URI.
     *
     * @return the trimmed model id, or {@code null} when the parameter is missing or blank
     */
    private static String requestedModel(WebSocketSession session) {
        Map<String, String> params = queryParams(session);
        String raw = params.get("model");
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isBlank() ? null : trimmed;
    }

    /**
     * Binds the session options from the query parameters of the handshake URI.
     */
    private static LiveOptions liveOptions(WebSocketSession session) {
        return LiveOptions.fromQueryParams(queryParams(session));
    }

    /**
     * The query parameters of the handshake URI as a single-value map, empty when the URI is not
     * known.
     */
    private static Map<String, String> queryParams(WebSocketSession session) {
        if (session.getUri() == null) {
            return Map.of();
        }
        MultiValueMap<String, String> raw =
                UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams();
        Map<String, String> params = new HashMap<>();
        raw.forEach((key, values) -> {
            if (values != null && !values.isEmpty()) {
                params.put(key, values.get(0));
            }
        });
        return params;
    }

    private static void close(WebSocketSession session, CloseStatus status) throws Exception {
        session.close(new CloseStatus(status.getCode(), trim(status.getReason())));
    }

    private static void close(WebSocketSession session, int code, String reason) throws Exception {
        session.close(new CloseStatus(code, trim(reason)));
    }

    /**
     * The WebSocket close reason is limited to {@link #CLOSE_REASON_MAX_LENGTH} <em>bytes</em>
     * of UTF-8, not characters; cut at a byte boundary that never splits a multi-byte character.
     */
    private static String trim(String reason) {
        if (reason == null) {
            return null;
        }
        byte[] utf8 = reason.getBytes(StandardCharsets.UTF_8);
        if (utf8.length <= CLOSE_REASON_MAX_LENGTH) {
            return reason;
        }
        int end = CLOSE_REASON_MAX_LENGTH;
        while (end > 0 && (utf8[end] & 0xC0) == 0x80) {
            end--; // inside a multi-byte sequence; back up to its lead byte boundary
        }
        return new String(utf8, 0, end, StandardCharsets.UTF_8);
    }

    /**
     * {@code {"type":"waiting"}} - the session queues behind the current user of the model.
     */
    private static String waitingMessage() {
        ObjectNode node = JSON.createObjectNode();
        node.put("type", "waiting");
        return node.toString();
    }

    /**
     * {@code {"type":"started","engine":"vad"}} - the session is live and reports its engine.
     */
    private static String startedMessage(String engine) {
        ObjectNode node = JSON.createObjectNode();
        node.put("type", "started");
        node.put("engine", engine);
        return node.toString();
    }

    /**
     * {@code {"type":"partial","text":"...","t0":123}} - the open utterance so far; the client
     * replaces its last partial with this one.
     */
    private static String partialMessage(LiveTranscript transcript) {
        ObjectNode node = JSON.createObjectNode();
        node.put("type", "partial");
        node.put("text", transcript.text());
        if (transcript.t0Ms() != null) {
            node.put("t0", transcript.t0Ms());
        }
        return node.toString();
    }

    /**
     * {@code {"type":"committed","text":"...","t0":123,"t1":456}} - a final line that is appended
     * and never changes.
     */
    private static String committedMessage(LiveTranscript transcript) {
        ObjectNode node = JSON.createObjectNode();
        node.put("type", "committed");
        node.put("text", transcript.text());
        if (transcript.t0Ms() != null) {
            node.put("t0", transcript.t0Ms());
        }
        if (transcript.t1Ms() != null) {
            node.put("t1", transcript.t1Ms());
        }
        return node.toString();
    }

    /**
     * {@code {"type":"error","message":"..."}} - the session ended with a failure.
     */
    private static String errorMessage(String message) {
        ObjectNode node = JSON.createObjectNode();
        node.put("type", "error");
        if (message != null) {
            node.put("message", message);
        }
        return node.toString();
    }

    /**
     * Callbacks of one live session, mapped to protocol v2 messages on and cleanup of the
     * WebSocket. Every callback runs on the engine's consumer thread, so sends never race each
     * other.
     */
    private static final class LiveListener implements LiveTranscriptListener {

        private final WebSocketSession session;
        private final Consumer<String> remover;

        LiveListener(WebSocketSession session, Consumer<String> remover) {
            this.session = session;
            this.remover = remover;
        }

        @Override
        public void waitingForModel() {
            send(waitingMessage());
        }

        @Override
        public void started(String engineType) {
            send(startedMessage(engineType));
        }

        @Override
        public void partial(LiveTranscript transcript) {
            send(partialMessage(transcript));
        }

        @Override
        public void committed(LiveTranscript transcript) {
            send(committedMessage(transcript));
        }

        @Override
        public void failed(Throwable cause) {
            log.error("Live transcription session {} failed", session.getId(), cause);
            send(errorMessage(cause.getMessage()));
            remover.accept(session.getId());
        }

        @Override
        public void completed() {
            if (session.isOpen()) {
                try {
                    session.close(CloseStatus.NORMAL);
                } catch (Exception e) {
                    log.warn("Failed to close completed live session {}", session.getId(), e);
                }
            }
        }

        private void send(String payload) {
            if (!session.isOpen()) {
                return;
            }
            try {
                session.sendMessage(new TextMessage(payload));
            } catch (Exception e) {
                log.error("Failed to send message for session {}", session.getId(), e);
                remover.accept(session.getId());
            }
        }
    }
}
