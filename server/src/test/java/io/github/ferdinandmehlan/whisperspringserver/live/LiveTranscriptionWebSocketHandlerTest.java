package io.github.ferdinandmehlan.whisperspringserver.live;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ferdinandmehlan.whisperspring.model.ActiveModel;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspringserver.BaseIntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public class LiveTranscriptionWebSocketHandlerTest extends BaseIntegrationTest {

    private static final String MODEL = "ggml-tiny";

    /** One audio chunk, small enough to fit within Tomcat's default 8 kB WebSocket buffer. */
    private static final int CHUNK_BYTES = 4096;

    /**
     * The sample's first utterance runs until about 16.4 s, where the only reliable pause of
     * the whole sample begins (silence until about 18.5 s, speech resumes at about 18.66 s).
     * The VAD confirms the close only after the default 500 ms silence, so the stream needs to
     * reach into the pause before the first final can queue. The value stops before speech
     * resumes, so no second utterance opens and no other inference happens.
     */
    private static final int BUSY_TEST_AUDIO_MS = 18_000;

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private ActiveModelManager models;

    private WebSocketSession session;

    @BeforeEach
    public void setUp() throws Exception {
        // The previous test's final sweep may still be holding the slot, so wait for it to be
        // free: a session that queues behind a straggler would emit a "waiting" notification
        // and make the recorded output nondeterministic.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (models.inUse() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(models.inUse()).as("the model slot is free").isFalse();
    }

    @AfterEach
    public void tearDown() throws Exception {
        if (session != null && session.isOpen()) {
            session.close();
        }
    }

    @Test
    public void testLiveTranscriptionWebSocket() throws Exception {
        BlockingQueue<String> messages = new ArrayBlockingQueue<>(100);
        BlockingQueue<CloseStatus> closes = new ArrayBlockingQueue<>(1);
        session = connect(messages, closes, "?model=" + MODEL);

        // Stream the sample audio the way a real client does, then ask for the final sweep:
        // the engine commits the still-open tail utterance and the server closes the
        // connection once the last line has been delivered.
        stream(samplePcmBytes());
        session.sendMessage(new TextMessage("{\"type\":\"stop\"}"));

        List<String> all = collect(messages);
        assertThat(byType(all, "started")).hasSize(1);
        assertThat(engineOf(all.get(0)))
                .as("the VAD engine is used when the Silero model is installed")
                .isEqualTo("vad");
        assertThat(byType(all, "partial"))
                .as("partials stream while an utterance is open")
                .isNotEmpty();
        assertThat(byType(all, "committed")).as("finals commit per utterance").isNotEmpty();
        assertThat(byType(all, "error")).as("the session did not fail").isEmpty();

        // The VAD boundaries and the tiny model's text vary between runs, so the committed
        // lines are checked structurally: non-blank text, valid times, no overlaps.
        List<String> committed = byType(all, "committed");
        int previousT1 = -1;
        for (String message : committed) {
            JsonNode node = JSON.readTree(message);
            assertThat(node.get("text").asString())
                    .as("committed text in %s", message)
                    .isNotBlank();
            int t0 = node.get("t0").asInt();
            int t1 = node.get("t1").asInt();
            assertThat(t0).as("t0 in %s", message).isNotNegative();
            assertThat(t1).as("t1 after t0 in %s", message).isGreaterThan(t0);
            assertThat(t0).as("commits are non-overlapping in %s", message).isGreaterThanOrEqualTo(previousT1);
            previousT1 = t1;
        }

        CloseStatus status = closes.poll(5, TimeUnit.SECONDS);
        assertThat(status)
                .as("the server closes the connection once the final sweep is done")
                .isNotNull();
        assertThat(status.getCode()).isEqualTo(CloseStatus.NORMAL.getCode());
    }

    @Test
    public void testALiveSessionWaitsForABusyModel() throws Exception {
        // Hold the model slot from the test itself. The session starts without the lease - it
        // is only needed during an inference - and reports the wait once its first final has
        // to queue up behind the holder.
        ActiveModel holder = models.acquire(MODEL, "test", () -> {});
        try {
            BlockingQueue<String> messages = new ArrayBlockingQueue<>(100);
            session = connect(messages, new ArrayBlockingQueue<>(1), "?model=" + MODEL);
            String started = poll(messages, 10);
            assertThat(typeOf(started))
                    .as("the session starts without holding the model")
                    .isEqualTo("started");

            // The sample's first utterance, so one opens and one closes. While the holder
            // keeps the slot, the partials skip their inference without a message, and the
            // final queues behind it.
            stream(Arrays.copyOf(samplePcmBytes(), BUSY_TEST_AUDIO_MS * 32_000 / 1000));

            String waiting = poll(messages, 60);
            assertThat(waiting)
                    .as("the session reports that its final queues behind the busy model")
                    .isEqualTo("{\"type\":\"waiting\"}");
            assertThat(messages.poll(1, TimeUnit.SECONDS))
                    .as("no final arrives while the model is still held")
                    .isNull();

            holder.close();

            String committed = poll(messages, 60);
            JsonNode node = JSON.readTree(committed);
            assertThat(node.get("type").asString())
                    .as("the final commits once the model is free")
                    .isEqualTo("committed");
            assertThat(node.get("text").asString()).isNotBlank();
            // The sample starts at speech, so the first utterance's t0 is 0.
            assertThat(node.get("t0").asInt()).isNotNegative();
            assertThat(node.get("t1").asInt()).isGreaterThan(node.get("t0").asInt());

            String rest = messages.poll(5, TimeUnit.SECONDS);
            assertThat(rest)
                    .as("no other inference happens while only silence is left")
                    .isNull();
        } finally {
            holder.close();
        }
    }

    @Test
    public void testALiveSessionWithVadDisabledUsesTheSlidingEngine() throws Exception {
        BlockingQueue<String> messages = new ArrayBlockingQueue<>(100);
        BlockingQueue<CloseStatus> closes = new ArrayBlockingQueue<>(1);
        session = connect(messages, closes, "?model=" + MODEL + "&vad=false");

        String started = poll(messages, 10);
        assertThat(engineOf(started))
                .as("vad=false selects the sliding window fallback")
                .isEqualTo("sliding");

        stream(samplePcmBytes());
        // A slow runner may still owe window decodes when the stream ends, so wait for the
        // engine's first transcript frame before the stop: the steps then have real audio to
        // work on and the final sweep has a hypothesis to commit.
        poll(messages, 60);
        session.sendMessage(new TextMessage("{\"type\":\"stop\"}"));

        List<String> all = collect(messages);
        all.add(0, started);
        assertThat(byType(all, "error")).as("the session did not fail").isEmpty();
        assertThat(byType(all, "committed"))
                .as("the sliding engine commits agreed text")
                .isNotEmpty();
        assertThat(byType(all, "partial"))
                .as("the sliding engine streams the window remainder")
                .isNotEmpty();

        // The sliding engine's partials depend on wall-clock timing, so no validation file.
        CloseStatus status = closes.poll(5, TimeUnit.SECONDS);
        assertThat(status)
                .as("the server closes the connection once the final step is done")
                .isNotNull();
        assertThat(status.getCode()).isEqualTo(CloseStatus.NORMAL.getCode());
    }

    @Test
    public void testALiveSessionWithoutAModelIsClosed() throws Exception {
        BlockingQueue<CloseStatus> closes = new ArrayBlockingQueue<>(1);
        WebSocketSession rejected = connect(new ArrayBlockingQueue<>(10), closes, "");

        CloseStatus status = closes.poll(5, TimeUnit.SECONDS);

        assertThat(status).as("the server closes the session").isNotNull();
        assertThat(status.getCode()).isEqualTo(CloseStatus.POLICY_VIOLATION.getCode());
        assertThat(status.getReason()).contains("model parameter is required");
        rejected.close();
    }

    @Test
    public void testALiveSessionForAnUnknownModelIsClosed() throws Exception {
        BlockingQueue<CloseStatus> closes = new ArrayBlockingQueue<>(1);
        WebSocketSession rejected = connect(new ArrayBlockingQueue<>(10), closes, "?model=no-such-model");

        CloseStatus status = closes.poll(5, TimeUnit.SECONDS);

        assertThat(status).as("the server closes the session").isNotNull();
        assertThat(status.getCode()).isEqualTo(CloseStatus.POLICY_VIOLATION.getCode());
        assertThat(status.getReason()).contains("The model `no-such-model` does not exist");
        rejected.close();
    }

    /**
     * Opens a live session and records its text messages and the way it gets closed.
     *
     * @param messages where the received text messages are collected
     * @param closes where the status is collected when the server closes the session
     * @param query a query string naming the model, or an empty string for none
     * @return the established session
     */
    private WebSocketSession connect(BlockingQueue<String> messages, BlockingQueue<CloseStatus> closes, String query)
            throws Exception {
        StandardWebSocketClient client = new StandardWebSocketClient();
        WebSocketHandler clientHandler = new AbstractWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession wsSession, TextMessage message) {
                messages.add(message.getPayload());
            }

            @Override
            public void afterConnectionClosed(WebSocketSession wsSession, CloseStatus status) {
                closes.add(status);
            }
        };
        String wsUrl = "ws://localhost:%d/api/live%s".formatted(port, query);
        return client.execute(clientHandler, wsUrl).get(5, TimeUnit.SECONDS);
    }

    /**
     * Streams raw PCM chunk by chunk with a short delay between chunks, mimicking a
     * real-time client.
     */
    private void stream(byte[] pcm) throws Exception {
        for (int offset = 0; offset < pcm.length; offset += CHUNK_BYTES) {
            int end = Math.min(offset + CHUNK_BYTES, pcm.length);
            session.sendMessage(new BinaryMessage(Arrays.copyOfRange(pcm, offset, end)));
            Thread.sleep(50);
        }
    }

    /**
     * The raw PCM of the test sample, with the 44-byte WAV header stripped.
     */
    private byte[] samplePcmBytes() throws Exception {
        byte[] wav = Files.readAllBytes(Path.of("src/test/resources/audio/sample.wav"));
        return Arrays.copyOfRange(wav, 44, wav.length);
    }

    /**
     * Collects messages until the queue stays empty for 10 seconds.
     */
    private List<String> collect(BlockingQueue<String> messages) throws InterruptedException {
        List<String> all = new ArrayList<>();
        String message = messages.poll(60, TimeUnit.SECONDS);
        while (message != null) {
            all.add(message);
            message = messages.poll(10, TimeUnit.SECONDS);
        }
        return all;
    }

    /**
     * Waits for the next message.
     */
    private String poll(BlockingQueue<String> messages, int seconds) throws InterruptedException {
        String message = messages.poll(seconds, TimeUnit.SECONDS);
        assertThat(message).as("a message arrives within %d s", seconds).isNotNull();
        return message;
    }

    /**
     * The {@code type} field of one protocol v2 envelope.
     */
    private static String typeOf(String message) {
        JsonNode type = JSON.readTree(message).get("type");
        assertThat(type).as("a JSON envelope with a type field: %s", message).isNotNull();
        return type.asString();
    }

    /**
     * The {@code engine} field of a {@code started} envelope.
     */
    private static String engineOf(String started) {
        JsonNode engine = JSON.readTree(started).get("engine");
        assertThat(engine)
                .as("a started envelope with an engine field: %s", started)
                .isNotNull();
        return engine.asString();
    }

    /**
     * All envelopes of the given type, in order of arrival.
     */
    private static List<String> byType(List<String> messages, String type) {
        return messages.stream().filter(message -> type.equals(typeOf(message))).toList();
    }
}
