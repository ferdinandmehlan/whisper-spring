package io.github.ferdinandmehlan.whisperspringserver.live;

import io.github.ferdinandmehlan.whisperspring.WaveService;
import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperTranscription;
import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperTranscriptionOptions;
import io.github.ferdinandmehlan.whisperspring.live.LiveTranscriptionListener;
import io.github.ferdinandmehlan.whisperspring.live.LiveTranscriptionSession;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.BinaryWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * WebSocket handler for live audio transcription.
 * Manages WebSocket sessions, forwarding incoming binary audio data to
 * {@link LiveTranscriptionSession} instances for processing.
 *
 * <p>A session names its model with the {@code model} query parameter, and it is required: a
 * connection without one, with a model that is not in the catalog, or made while the server runs
 * without a model location at all is closed during the handshake instead of recording live audio
 * that could never be transcribed. While the model is
 * in use elsewhere the session queues up and receives a {@code waiting} control message; once it
 * holds the model, a {@code started} control message arrives, followed by the transcribed
 * segments as plain text. Audio buffered during the wait is transcribed first, so nothing is
 * lost.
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
    private final ConcurrentHashMap<String, LiveTranscriptionSession> activeSessions = new ConcurrentHashMap<>();

    /**
     * Creates a new LiveTranscriptionWebSocketHandler.
     *
     * @param models      the manager that owns the models, absent when the server runs without a
     *                    model location, in which case every connection is closed like one that
     *                    names an unknown model
     * @param waveService the service that decodes audio to samples
     */
    public LiveTranscriptionWebSocketHandler(ObjectProvider<ActiveModelManager> models, WaveService waveService) {
        this.models = models;
        this.waveService = waveService;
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

        WhisperTranscriptionOptions options = new WhisperTranscriptionOptions();
        LiveTranscriptionSession session = new LiveTranscriptionSession(
                webSocketSession.getId(),
                manager,
                modelId,
                waveService,
                options,
                new LiveListener(webSocketSession, modelId, this::removeSession));
        activeSessions.put(webSocketSession.getId(), session);
        log.info("Live transcription session started: {} with model {}", webSocketSession.getId(), modelId);
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession webSocketSession, BinaryMessage message) {
        LiveTranscriptionSession session = activeSessions.get(webSocketSession.getId());
        if (session == null) {
            return;
        }
        session.appendAudio(message.getPayload().array());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession webSocketSession, CloseStatus status) {
        removeSession(webSocketSession.getId());
        log.info("Live transcription session closed: {}. Close status: {}", webSocketSession.getId(), status);
    }

    @Override
    public void handleTransportError(WebSocketSession webSocketSession, Throwable exception) {
        log.error("Transport error on session {}", webSocketSession.getId(), exception);
    }

    private void removeSession(String sessionId) {
        LiveTranscriptionSession session = activeSessions.remove(sessionId);
        if (session != null) {
            session.close();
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
        if (session.getUri() == null) {
            return null;
        }
        String raw = UriComponentsBuilder.fromUri(session.getUri())
                .build()
                .getQueryParams()
                .getFirst("model");
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isBlank() ? null : trimmed;
    }

    private static void close(WebSocketSession session, CloseStatus status) throws Exception {
        session.close(new CloseStatus(status.getCode(), trim(status.getReason())));
    }

    private static void close(WebSocketSession session, int code, String reason) throws Exception {
        session.close(new CloseStatus(code, trim(reason)));
    }

    private static String trim(String reason) {
        if (reason == null) {
            return null;
        }
        return reason.length() <= CLOSE_REASON_MAX_LENGTH ? reason : reason.substring(0, CLOSE_REASON_MAX_LENGTH);
    }

    private static String controlMessage(String type, String model, String message) {
        ObjectNode node = JSON.createObjectNode();
        node.put("type", type);
        node.put("model", model);
        if (message != null) {
            node.put("message", message);
        }
        return node.toString();
    }

    /**
     * Callbacks of one live session, mapped to messages on and cleanup of the WebSocket. Every
     * callback runs on the consumer thread of the session, so sends never race each other.
     */
    private static final class LiveListener implements LiveTranscriptionListener {

        private final WebSocketSession session;
        private final String modelId;
        private final Consumer<String> remover;

        LiveListener(WebSocketSession session, String modelId, Consumer<String> remover) {
            this.session = session;
            this.modelId = modelId;
            this.remover = remover;
        }

        @Override
        public void waitingForModel() {
            send(controlMessage("waiting", modelId, null));
        }

        @Override
        public void started() {
            send(controlMessage("started", modelId, null));
        }

        @Override
        public void transcribed(WhisperTranscription result) {
            String text = result.getOutput();
            if (!text.isBlank()) {
                send(text);
            }
        }

        @Override
        public void failed(Throwable cause) {
            log.error("Live transcription session {} failed", session.getId(), cause);
            send(controlMessage("error", modelId, cause.getMessage()));
            remover.accept(session.getId());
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
