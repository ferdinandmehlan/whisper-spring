package io.github.ferdinandmehlan.whisperspringserver.transcription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import io.github.ferdinandmehlan.whisperspring.model.ActiveModel;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspringserver.BaseIntegrationTest;
import io.github.ferdinandmehlan.whisperspringserver.model.api.ModelListResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;

/**
 * The single model slot, seen from the outside: requests queue up while the model is used
 * elsewhere, streaming requests are told that they wait, and asking for a second model replaces
 * the one resident.
 *
 * <p>The class runs against its own model directory with two identical copies of the tiny model
 * under different ids, so that switching between models does not touch the directory other test
 * classes expect to contain exactly one model.
 */
@TestPropertySource(properties = "whisper.model-dir=build/test-models")
public class TranscriptionQueueingTest extends BaseIntegrationTest {

    private static final Path SAMPLE = Path.of("src/test/resources/audio/sample.wav");
    private static final String MODEL = "ggml-tiny";
    private static final String OTHER_MODEL = "ggml-tiny-copy";
    private static final String QUEUE_WAIT_HEADER = "X-Queue-Wait-Millis";

    private static final Duration TIMEOUT = Duration.ofSeconds(90);

    @Autowired
    private ActiveModelManager models;

    @BeforeAll
    static void provideModels() throws IOException {
        Path tiny = Path.of("../build/models/ggml-tiny.bin");
        Path directory = Path.of("build/test-models");
        Files.createDirectories(directory);
        Files.copy(tiny, directory.resolve(MODEL + ".bin"), StandardCopyOption.REPLACE_EXISTING);
        Files.copy(tiny, directory.resolve(OTHER_MODEL + ".bin"), StandardCopyOption.REPLACE_EXISTING);
    }

    @Test
    public void testAStreamingRequestWaitsForAModelThatIsInUse() throws Exception {
        List<String> events = new CopyOnWriteArrayList<>();
        AtomicBoolean completed = new AtomicBoolean();

        try (ActiveModel held = models.acquire(MODEL, "transcription", null)) {
            streaming(SAMPLE, MODEL)
                    .doOnComplete(() -> completed.set(true))
                    .doOnError(error -> completed.set(true))
                    .subscribe(event -> events.add(describe(event)));

            awaitTrue(() -> !events.isEmpty(), TIMEOUT, "The queued request never reported that it waits");
            assertThat(events.getFirst())
                    .as("the queued request introduces itself with a waiting event")
                    .startsWith("waiting:")
                    .contains(MODEL);

            // While the model is held the request stays queued: no started, no segments
            Thread.sleep(300);
            assertThat(events).hasSize(1);
        }

        awaitTrue(completed::get, TIMEOUT, "The queued transcription never finished");
        assertThat(events).hasSizeGreaterThanOrEqualTo(2);
        assertThat(events.get(0)).startsWith("waiting:").contains(MODEL);
        assertThat(events.get(1))
                .as("the transcription announces itself with a started event")
                .startsWith("started:")
                .contains(MODEL);
        assertThat(events.stream().skip(2))
                .allSatisfy(event -> assertThat(event.startsWith("segment:") || event.startsWith("progress:"))
                        .as("only segment and progress frames follow the started event")
                        .isTrue());
    }

    @Test
    public void testABlockingRequestWaitsAndReportsHowLong() throws Exception {
        CompletableFuture<ResponseEntity<String>> queued;

        try (ActiveModel held = models.acquire(MODEL, "transcription", null)) {
            queued = new CompletableFuture<>();
            Thread.ofVirtual().name("queued-transcription").start(() -> queued.complete(blocking(SAMPLE, MODEL)));

            Thread.sleep(500);

            assertThat(queued).as("the model in use keeps the request waiting").isNotDone();
        }

        ResponseEntity<String> response = queued.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("\"text\"");
        assertThat(response.getHeaders().getFirst(QUEUE_WAIT_HEADER))
                .as("the response tells how long the request waited")
                .isNotNull();
        long waited = Long.parseLong(response.getHeaders().getFirst(QUEUE_WAIT_HEADER));
        assertThat(waited).isGreaterThanOrEqualTo(250);
    }

    @Test
    public void testAskingForAnotherModelReplacesTheOneResident() {
        ResponseEntity<String> first = blocking(SAMPLE, MODEL);
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        assertThat(models.activeId()).isIn(MODEL, OTHER_MODEL);

        // The second model is a copy of the first, so the result must not change
        ResponseEntity<String> second = blocking(SAMPLE, OTHER_MODEL);
        assertThat(second.getStatusCode().value()).isEqualTo(200);
        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(models.activeId()).isEqualTo(OTHER_MODEL);

        ResponseEntity<ModelListResponse> listed = toResponseEntity(
                restTestClient.get().uri("/api/models").exchange().returnResult(ModelListResponse.class));
        assertThat(listed.getBody()).isNotNull();
        assertThat(listed.getBody().active()).isEqualTo(OTHER_MODEL);
        assertThat(listed.getBody().inUse()).isFalse();
    }

    private Flux<ServerSentEvent<String>> streaming(Path audio, String model) {
        WebClient client = WebClient.builder()
                .baseUrl("http://localhost:%d".formatted(port))
                .build();
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new FileSystemResource(audio));
        body.add("model", model);
        body.add("stream", "true");
        return client.post()
                .uri("/api/transcription")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(body)
                .retrieve()
                .bodyToFlux(new ParameterizedTypeReference<ServerSentEvent<String>>() {});
    }

    private ResponseEntity<String> blocking(Path audio, String model) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new FileSystemResource(audio));
        body.add("model", model);
        return toResponseEntity(restTestClient
                .post()
                .uri("/api/transcription")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .exchange()
                .returnResult(String.class));
    }

    private static String describe(ServerSentEvent<String> event) {
        String data = event.data() == null ? "" : event.data().replace('\n', ' ');
        return event.event() + ": " + data;
    }

    private static void awaitTrue(BooleanSupplier condition, Duration timeout, String message)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail(message);
            }
            Thread.sleep(50);
        }
    }
}
