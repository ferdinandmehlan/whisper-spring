package io.github.ferdinandmehlan.whisperspringserver.live;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.stream.Collectors;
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

public class LiveTranscriptionWebSocketHandlerTest extends BaseIntegrationTest {

    private static final String MODEL = "ggml-tiny";

    @Autowired
    private ActiveModelManager models;

    private BlockingQueue<String> receivedMessages;
    private WebSocketSession session;

    @BeforeEach
    public void setUp() throws Exception {
        receivedMessages = new ArrayBlockingQueue<>(10);
        // Closing the previous test method's session releases its model lease in the background, so
        // wait for the slot to be free before connecting: a session that queues behind a straggler
        // would emit a "waiting" notification and make the recorded output nondeterministic.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (models.inUse() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(models.inUse()).as("the model slot is free").isFalse();
        session = connect(receivedMessages, new ArrayBlockingQueue<>(1), "?model=" + MODEL);
        long takenAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!models.inUse() && System.nanoTime() < takenAt) {
            Thread.sleep(50);
        }
        assertThat(models.inUse()).as("the session acquired the model").isTrue();
    }

    @AfterEach
    public void tearDown() throws Exception {
        if (session != null && session.isOpen()) {
            session.close();
        }
    }

    @Test
    public void testLiveTranscriptionWebSocket() throws Exception {
        // Load the sample audio bytes to mimic a real streaming client
        byte[] fullAudioBytes = Files.readAllBytes(Path.of("src/test/resources/audio/sample.wav"));
        // Strip the 44-byte WAV header; the handler expects raw 16-bit PCM
        byte[] pcmBytes = Arrays.copyOfRange(fullAudioBytes, 44, fullAudioBytes.length);
        // Define a realistic chunk size small enough to fit within Tomcat's default 8KB buffer
        int chunkSize = 4096;
        int offset = 0;

        // Loop through the raw PCM data and stream it chunk by chunk
        while (offset < pcmBytes.length) {
            int length = Math.min(chunkSize, pcmBytes.length - offset);
            byte[] chunk = Arrays.copyOfRange(pcmBytes, offset, offset + length);
            // Send current audio chunk
            session.sendMessage(new BinaryMessage(chunk));
            offset += length;
            // Mimic a short real-time delay between audio frame captures (e.g., 50 milliseconds)
            Thread.sleep(50);
        }

        // Assert: Wait for Whisper to process and reply back with text
        List<String> messages = new ArrayList<>();
        String msg = receivedMessages.poll(60, TimeUnit.SECONDS);
        do {
            messages.add(msg);
        } while ((msg = receivedMessages.poll(10, TimeUnit.SECONDS)) != null);
        String allResults = messages.stream().map(m -> "message: " + m).collect(Collectors.joining("\n"));
        assertWithFile(allResults);
    }

    @Test
    public void testALiveSessionWaitsForABusyModel() throws Exception {
        BlockingQueue<String> messages = new ArrayBlockingQueue<>(10);
        WebSocketSession queued = connect(messages, new ArrayBlockingQueue<>(1), "?model=" + MODEL);

        // The session from setUp() holds the model, so this session has to queue behind it.
        String waiting = messages.poll(10, TimeUnit.SECONDS);
        assertThat(waiting)
                .as("the session reports that it queues behind the busy model")
                .isNotNull();
        assertThat(waiting).isEqualTo("{\"type\":\"waiting\",\"model\":\"%s\"}".formatted(MODEL));

        session.close();

        String started = messages.poll(10, TimeUnit.SECONDS);
        assertThat(started)
                .as("the session reports once the model became available")
                .isNotNull();
        assertThat(started).isEqualTo("{\"type\":\"started\",\"model\":\"%s\"}".formatted(MODEL));

        session = queued; // tearDown() closes it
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
}
