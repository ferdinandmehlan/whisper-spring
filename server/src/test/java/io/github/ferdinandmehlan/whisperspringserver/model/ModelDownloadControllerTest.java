package io.github.ferdinandmehlan.whisperspringserver.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

import com.sun.net.httpserver.HttpServer;
import io.github.ferdinandmehlan.whisperspringserver.BaseIntegrationTest;
import io.github.ferdinandmehlan.whisperspringserver.model.api.AvailableModel;
import io.github.ferdinandmehlan.whisperspringserver.model.api.ModelListResponse;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Exercises the download endpoints end to end: a local HTTP fixture stands in for the model host,
 * and the model directory is a throwaway directory, so no file lands in the shared catalog the
 * other integration tests read from.
 *
 * <p>The download service and the model directory are shared by every test in the class, so each
 * test installs its own model id and only makes assertions that hold regardless of the order the
 * tests run in.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class ModelDownloadControllerTest extends BaseIntegrationTest {

    private static final String INSTALLED_MODEL = "ggml-base.en";
    private static final String CONFLICT_MODEL = "ggml-small.en";
    private static final byte[] PAYLOAD = "fixture-ggml-model-bytes".getBytes(StandardCharsets.UTF_8);

    private static HttpServer fixture;
    private static Path modelDir;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        try {
            fixture = startFixture();
            modelDir = Path.of(System.getProperty("java.io.tmpdir"), "whisper-model-download-" + UUID.randomUUID());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        registry.add(
                "whisper.model-download.base-url",
                () -> "http://127.0.0.1:" + fixture.getAddress().getPort());
        registry.add("whisper.model-dir", modelDir::toString);
    }

    @AfterAll
    static void stopFixture() throws IOException {
        if (fixture != null) {
            fixture.stop(0);
        }
        deleteRecursively(modelDir);
    }

    private static HttpServer startFixture() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // Serves any ggml model the server knows, so the tests can each pick their own.
        server.createContext("/", exchange -> {
            if (exchange.getRequestURI().getPath().endsWith(".bin")) {
                exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
                exchange.sendResponseHeaders(200, PAYLOAD.length);
                exchange.getResponseBody().write(PAYLOAD);
                exchange.close();
            } else {
                exchange.sendResponseHeaders(404, -1);
            }
        });
        server.start();
        return server;
    }

    @Test
    public void testTheAvailableListReportsTheKnownCatalog() {
        ModelListResponse response = models();

        assertThat(response.available()).hasSize(KnownGgmlModels.catalog().size());
        assertThat(response.available())
                .extracting(AvailableModel::id)
                .contains("ggml-tiny", INSTALLED_MODEL, "ggml-large-v3-turbo");
        // The reported sizes are the published ones, whatever the local state is.
        response.available()
                .forEach(model -> assertThat(model.sizeBytes())
                        .isEqualTo(
                                KnownGgmlModels.find(model.id()).orElseThrow().sizeBytes()));
    }

    @Test
    public void testADownloadStartsAndInstallsTheModel() throws InterruptedException {
        restTestClient
                .post()
                .uri("/api/models/" + INSTALLED_MODEL + "/download")
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.ACCEPTED);

        awaitInstalled(INSTALLED_MODEL);

        // The file is in the throwaway directory, not the shared catalog.
        assertThat(Files.exists(modelDir.resolve(INSTALLED_MODEL + ".bin"))).isTrue();
        assertThat(response(INSTALLED_MODEL).installed()).isTrue();
        // It is now part of the catalog too.
        assertThat(models().models()).extracting(model -> model.id()).contains(INSTALLED_MODEL);
    }

    @Test
    public void testStartingAnInstalledModelIsAConflict() throws InterruptedException {
        restTestClient.post().uri("/api/models/" + CONFLICT_MODEL + "/download").exchange();
        awaitInstalled(CONFLICT_MODEL);

        ResponseEntity<String> response = toResponseEntity(restTestClient
                .post()
                .uri("/api/models/" + CONFLICT_MODEL + "/download")
                .exchange()
                .returnResult(String.class));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).contains("already installed");
    }

    @Test
    public void testAnUnknownModelIsRejectedWithNotFound() {
        ResponseEntity<String> response = toResponseEntity(restTestClient
                .post()
                .uri("/api/models/no-such-model/download")
                .exchange()
                .returnResult(String.class));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).contains("\"code\":\"model_not_found\"");
    }

    @Test
    public void testCancelWithoutAnInFlightDownloadIsAConflict() {
        ResponseEntity<String> response = toResponseEntity(restTestClient
                .post()
                .uri("/api/models/" + INSTALLED_MODEL + "/download/cancel")
                .exchange()
                .returnResult(String.class));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).contains("No download");
    }

    private ModelListResponse models() {
        return restTestClient
                .get()
                .uri("/api/models")
                .exchange()
                .returnResult(ModelListResponse.class)
                .getResponseBody();
    }

    private AvailableModel response(String id) {
        return models().available().stream()
                .filter(model -> model.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private void awaitInstalled(String id) throws InterruptedException {
        await(
                () -> {
                    AvailableModel model = response(id);
                    if (model.error() != null) {
                        throw new AssertionError("the download failed: " + model.error());
                    }
                    return Boolean.TRUE.equals(model.installed());
                },
                "the model was never installed");
    }

    private static void await(BooleanSupplier condition, String message) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail(message);
            }
            Thread.sleep(50);
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (var files = Files.walk(root)) {
            files.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    // Best effort cleanup of the throwaway directory.
                }
            });
        }
    }
}
