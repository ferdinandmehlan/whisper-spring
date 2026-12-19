package io.github.ferdinandmehlan.whisperspringserver.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspring.model.ModelDirectoryScanner;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import io.github.ferdinandmehlan.whisperspringserver.config.ModelDownloadProperties;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Unit tests for {@link ModelDownloadService} with an injected fetcher, so no network is involved
 * and the async transfer is driven by the test.
 */
class ModelDownloadServiceTest {

    private static final String MODEL = "ggml-tiny";
    private static final byte[] PAYLOAD = "model-bytes".getBytes();

    @TempDir
    Path modelDirectory;

    private ActiveModelManager manager;
    private ModelDownloadService service;

    @BeforeEach
    void createManager() {
        manager = new ActiveModelManager(new ModelDirectoryScanner(modelDirectory), model -> {
            throw new IOException("loading is not part of these tests");
        });
    }

    @AfterEach
    void shutdown() {
        if (service != null) {
            service.shutdown();
        }
    }

    private ModelDownloadService service(ModelDownloadService.ModelFetcher fetcher) {
        return service(fetcher, manager);
    }

    private ModelDownloadService service(ModelDownloadService.ModelFetcher fetcher, ActiveModelManager manager) {
        @SuppressWarnings("unchecked")
        ObjectProvider<ActiveModelManager> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(manager);
        ModelDownloadProperties properties = new ModelDownloadProperties();
        properties.setBaseUrl("http://fixtures");
        return new ModelDownloadService(provider, properties, fetcher);
    }

    private ModelDownloadService.ModelFetcher payloadFetcher() {
        return source -> new ModelDownloadService.Transfer(new ByteArrayInputStream(PAYLOAD), PAYLOAD.length);
    }

    private void await(BooleanSupplier condition, String message) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail(message);
            }
            Thread.sleep(10);
        }
    }

    @Test
    void testASuccessfulDownloadRenamesThePartFileToTheModel() throws Exception {
        service = service(payloadFetcher());

        service.start(MODEL);
        await(() -> Files.exists(modelDirectory.resolve(MODEL + ".bin")), "the model was never written");
        await(() -> service.inFlight().isEmpty(), "the download never finished");

        assertThat(Files.readAllBytes(modelDirectory.resolve(MODEL + ".bin"))).containsExactly(PAYLOAD);
        assertThat(modelDirectory.resolve(MODEL + ".bin.part")).doesNotExist();
        assertThat(manager.findModel(MODEL)).isPresent();
        assertThat(service.lastErrorFor(MODEL)).isNull();
    }

    @Test
    void testAStalePartFileIsRemovedOnStartup() {
        Path stale = modelDirectory.resolve(MODEL + ".bin.part");
        try {
            Files.write(stale, "leftover".getBytes());
        } catch (IOException e) {
            throw new AssertionError(e);
        }

        service = service(payloadFetcher());

        assertThat(stale).doesNotExist();
    }

    @Test
    void testAModelWithoutAnExplicitUrlDownloadsFromTheBaseUrl() throws Exception {
        var requested = new java.util.concurrent.atomic.AtomicReference<java.net.URI>();
        service = service(source -> {
            requested.set(source);
            return new ModelDownloadService.Transfer(new ByteArrayInputStream(PAYLOAD), PAYLOAD.length);
        });

        service.start(MODEL);
        await(() -> service.inFlight().isEmpty(), "the download never finished");

        assertThat(requested.get()).hasToString("http://fixtures/" + MODEL + ".bin");
    }

    @Test
    void testAModelWithAnExplicitUrlDownloadsFromThatUrl() throws Exception {
        var requested = new java.util.concurrent.atomic.AtomicReference<java.net.URI>();
        service = service(source -> {
            requested.set(source);
            return new ModelDownloadService.Transfer(new ByteArrayInputStream(PAYLOAD), PAYLOAD.length);
        });

        service.start("ggml-silero-v5.1.2");
        await(() -> service.inFlight().isEmpty(), "the download never finished");

        assertThat(requested.get())
                .hasToString(
                        "https://huggingface.co/ggml-org/silero-v5.1.2/resolve/main/ggml-silero-v5.1.2.bin");
        assertThat(Files.exists(modelDirectory.resolve("ggml-silero-v5.1.2.bin"))).isTrue();
    }

    @Test
    void testAnUnknownModelIdIsRejected() {
        service = service(payloadFetcher());

        assertThatThrownBy(() -> service.start("no-such-model")).isInstanceOf(ModelNotFoundException.class);
        assertThat(service.inFlight()).isEmpty();
        assertThat(Files.exists(modelDirectory.resolve("no-such-model.bin"))).isFalse();
    }

    @Test
    void testAnAlreadyInstalledModelIsRejected() throws IOException {
        Files.write(modelDirectory.resolve(MODEL + ".bin"), PAYLOAD);
        service = service(payloadFetcher());

        assertThatThrownBy(() -> service.start(MODEL))
                .isInstanceOf(ModelDownloadConflictException.class)
                .hasMessageContaining("already installed");
        assertThat(service.inFlight()).isEmpty();
    }

    @Test
    void testASecondDownloadIsRejectedWhileOneIsInFlight() throws Exception {
        service = service(blockingFetcher());
        service.start(MODEL);
        // The partial file appears once the transfer is registered, so the cancel can reach it.
        await(() -> Files.exists(modelDirectory.resolve(MODEL + ".bin.part")), "the first download never started");

        assertThatThrownBy(() -> service.start("ggml-base"))
                .isInstanceOf(ModelDownloadConflictException.class)
                .hasMessageContaining(MODEL);

        service.cancel(MODEL);
        await(() -> service.inFlight().isEmpty(), "the cancelled download never finished");
    }

    @Test
    void testACancelRemovesThePartialFileAndRecordsNoError() throws Exception {
        service = service(blockingFetcher());
        service.start(MODEL);
        await(
                () -> service.inFlight().isPresent() && Files.exists(modelDirectory.resolve(MODEL + ".bin.part")),
                "the partial file never appeared");

        service.cancel(MODEL);
        await(() -> service.inFlight().isEmpty(), "the cancelled download never finished");

        assertThat(modelDirectory.resolve(MODEL + ".bin.part")).doesNotExist();
        assertThat(Files.exists(modelDirectory.resolve(MODEL + ".bin"))).isFalse();
        assertThat(service.lastErrorFor(MODEL)).as("a cancel is not a failure").isNull();
    }

    @Test
    void testACancelOfAnUnknownModelIsRejected() {
        service = service(payloadFetcher());

        assertThatThrownBy(() -> service.cancel(MODEL))
                .isInstanceOf(ModelDownloadConflictException.class)
                .hasMessageContaining("No download");
    }

    @Test
    void testAFailedDownloadCleansUpAndRecordsTheError() throws Exception {
        service = service(source -> {
            throw new IOException("the fixture server went away");
        });

        service.start(MODEL);
        await(() -> service.inFlight().isEmpty(), "the failed download never finished");

        assertThat(Files.exists(modelDirectory.resolve(MODEL + ".bin"))).isFalse();
        assertThat(modelDirectory.resolve(MODEL + ".bin.part")).doesNotExist();
        assertThat(service.lastErrorFor(MODEL)).isEqualTo("the fixture server went away");
    }

    @Test
    void testADownloadWithoutAModelDirectoryIsUnavailable() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ActiveModelManager> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        ModelDownloadProperties properties = new ModelDownloadProperties();
        ModelDownloadService unavailable = new ModelDownloadService(provider, properties, payloadFetcher());

        assertThatThrownBy(() -> unavailable.start(MODEL)).isInstanceOf(ModelDownloadUnavailableException.class);
        unavailable.shutdown();
    }

    @Test
    void testTheSpaceCheckFailsBelowTheModelSizePlusMargin() throws IOException {
        service = service(payloadFetcher());

        FileStore store = mock(FileStore.class);
        when(store.getUsableSpace()).thenReturn(1000L);

        // ggml-tiny is 75 MB; 1 kB free cannot fit it.
        assertThatThrownBy(() -> service.checkSpace(store, 75_643_649L))
                .isInstanceOf(ModelDownloadSpaceException.class)
                .hasMessageContaining("Not enough disk space");
    }

    @Test
    void testTheSpaceCheckPassesWithPlentyOfRoom() throws IOException {
        service = service(payloadFetcher());

        FileStore store = mock(FileStore.class);
        when(store.getUsableSpace()).thenReturn(1L * 1024 * 1024 * 1024);

        service.checkSpace(store, 75_643_649L);
    }

    /**
     * A fetcher whose stream blocks on the first read until the test cancels and closes it. The
     * download therefore sits in flight, with an empty partial file, for as long as the test wants.
     */
    private ModelDownloadService.ModelFetcher blockingFetcher() {
        return source -> new ModelDownloadService.Transfer(new BlockingStream(), -1);
    }

    /** Blocks in {@link #read()} until {@link #close()} is called, then fails with an IOException. */
    private static final class BlockingStream extends InputStream {

        private final CountDownLatch readEntered = new CountDownLatch(1);
        private final Object gate = new Object();
        private boolean closed;
        private boolean firstRead = true;

        @Override
        public int read() throws IOException {
            synchronized (gate) {
                if (firstRead) {
                    firstRead = false;
                    readEntered.countDown();
                    while (!closed) {
                        try {
                            gate.wait();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException("interrupted while downloading", e);
                        }
                    }
                    throw new IOException("stream closed by cancel");
                }
                if (closed) {
                    throw new IOException("stream closed");
                }
                return -1;
            }
        }

        @Override
        public void close() throws IOException {
            synchronized (gate) {
                closed = true;
                gate.notifyAll();
            }
        }
    }
}
