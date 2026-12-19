package io.github.ferdinandmehlan.whisperspringserver.model;

import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import io.github.ferdinandmehlan.whisperspringserver.config.ModelDownloadProperties;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Downloads known ggml models into the model directory, one at a time.
 *
 * <p>A model is fetched from the configured base URL with the model id appended, unless its
 * catalog entry carries an explicit URL - the Silero VAD helper does, because its file lives in a
 * different repository.
 *
 * <p>A download first lands in a {@code .part} file, which the model scanner ignores, and is
 * atomically renamed to the final name only when complete - a partial file therefore never
 * shows up in the catalog and is never served as a model. While in flight the transfer reports
 * how many bytes are on disk; a cancel closes the stream, removes the partial file, and leaves
 * the catalog untouched. A failed attempt keeps its error around for reporting until the next
 * attempt or a successful download clears it.
 */
@Service
public class ModelDownloadService {

    private static final Logger log = LoggerFactory.getLogger(ModelDownloadService.class);
    private static final int BUFFER_SIZE = 64 * 1024;
    /** Margin on top of the model size for the free-space check, in percent. */
    private static final int SPACE_MARGIN_PERCENT = 5;

    /**
     * Opens a model for streaming.
     *
     * @param source where the model file lives
     * @return the opened stream plus the expected file size in bytes, or -1 when unknown
     */
    @FunctionalInterface
    interface ModelFetcher {

        /**
         * Opens the model at the given location.
         *
         * @param source the location of the model file
         * @return the transfer to stream from
         * @throws IOException when the model cannot be opened
         */
        Transfer open(URI source) throws IOException;
    }

    /**
     * An opened model transfer.
     *
     * @param body the stream to read the model from
     * @param totalBytes the expected file size in bytes, or -1 when the source did not report one
     */
    record Transfer(InputStream body, long totalBytes) implements AutoCloseable {

        /** Closes the underlying stream. */
        @Override
        public void close() throws IOException {
            body.close();
        }
    }

    /**
     * The state of the download in flight, for reporting.
     *
     * @param id the model being downloaded
     * @param bytesDone bytes on disk so far
     * @param bytesTotal the expected size in bytes, or {@code null} when unknown
     */
    public record InFlight(String id, long bytesDone, Long bytesTotal) {}

    private final ObjectProvider<ActiveModelManager> models;
    private final ModelDownloadProperties properties;
    private final ModelFetcher fetcher;
    private final ExecutorService executor;

    private final Object stateLock = new Object();
    private String downloadingId;
    private long bytesDone;
    private long bytesTotal;
    private Transfer transfer;
    private boolean cancelRequested;
    private String failedId;
    private String failureMessage;

    /**
     * Creates the service with a production fetcher backed by the JDK HTTP client.
     *
     * @param models the manager that owns the model directory, absent when none is configured
     * @param properties the download configuration
     */
    @Autowired
    public ModelDownloadService(ObjectProvider<ActiveModelManager> models, ModelDownloadProperties properties) {
        this(models, properties, httpFetcher());
    }

    ModelDownloadService(
            ObjectProvider<ActiveModelManager> models, ModelDownloadProperties properties, ModelFetcher fetcher) {
        this.models = models;
        this.properties = properties;
        this.fetcher = fetcher;
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "model-download");
            thread.setDaemon(true);
            return thread;
        });
        // A restart mid-download leaves the .part file behind; it is never a model, so it goes.
        ActiveModelManager manager = models.getIfAvailable();
        if (manager != null) {
            removeStalePartFiles(manager.modelDirectory());
        }
    }

    /**
     * Starts downloading the given model.
     *
     * @param id the known model id
     * @throws ModelDownloadUnavailableException when the server runs without a model directory
     * @throws ModelNotFoundException when the id is not a known ggml model
     * @throws ModelDownloadConflictException when the model is already installed or another
     *     download is in flight
     * @throws ModelDownloadSpaceException when the disk cannot fit the model
     */
    public void start(String id) {
        ActiveModelManager manager = models.getIfAvailable();
        if (manager == null) {
            throw new ModelDownloadUnavailableException("The server runs without a model directory");
        }
        KnownGgmlModels known = KnownGgmlModels.find(id).orElseThrow(() -> new ModelNotFoundException(id));
        if (manager.findModel(id).isPresent()) {
            throw new ModelDownloadConflictException("The model `%s` is already installed".formatted(id));
        }
        Path directory;
        try {
            directory = manager.modelDirectory();
            Files.createDirectories(directory);
        } catch (IOException e) {
            throw new ModelDownloadUnavailableException("The model directory is not writable: " + e.getMessage());
        }
        ensureSpace(directory, known.sizeBytes());
        synchronized (stateLock) {
            if (downloadingId != null) {
                throw new ModelDownloadConflictException(
                        "A download is already in progress: %s".formatted(downloadingId));
            }
            downloadingId = id;
            bytesDone = 0;
            bytesTotal = -1;
            cancelRequested = false;
            if (id.equals(failedId)) {
                failedId = null;
                failureMessage = null;
            }
        }
        log.info("Downloading model {} into {}", id, directory);
        executor.submit(() -> download(manager, id));
    }

    /**
     * Cancels the download in flight, if any.
     *
     * @param id the model whose download is running
     * @throws ModelDownloadConflictException when no download of the model is in flight
     */
    public void cancel(String id) {
        Transfer toClose;
        synchronized (stateLock) {
            if (downloadingId == null || !id.equals(downloadingId)) {
                throw new ModelDownloadConflictException("No download of `%s` is in progress".formatted(id));
            }
            cancelRequested = true;
            toClose = transfer;
            transfer = null;
        }
        if (toClose != null) {
            try {
                toClose.close();
            } catch (IOException e) {
                log.debug("Closing the cancelled download stream", e);
            }
        }
        log.info("Cancelling download of {}", id);
    }

    /**
     * Reports the download in flight.
     *
     * @return the in-flight download, or empty when idle
     */
    public Optional<InFlight> inFlight() {
        synchronized (stateLock) {
            if (downloadingId == null) {
                return Optional.empty();
            }
            return Optional.of(new InFlight(downloadingId, bytesDone, bytesTotal < 0 ? null : bytesTotal));
        }
    }

    /**
     * Returns the error of the last failed attempt for the given model.
     *
     * @param id the model id
     * @return the failure message, or {@code null} when the last attempt for the model succeeded
     *     or none failed
     */
    public String lastErrorFor(String id) {
        synchronized (stateLock) {
            return id.equals(failedId) ? failureMessage : null;
        }
    }

    /** Shuts the download thread down on application close. */
    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private void download(ActiveModelManager manager, String id) {
        Path directory = manager.modelDirectory();
        Path part = directory.resolve(id + ".bin.part");
        Path destination = directory.resolve(id + ".bin");
        try (Transfer opened = fetcher.open(sourceFor(id))) {
            synchronized (stateLock) {
                transfer = opened;
                if (opened.totalBytes() > 0) {
                    bytesTotal = opened.totalBytes();
                }
            }
            try (InputStream in = opened.body();
                    OutputStream out = Files.newOutputStream(
                            part,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING,
                            StandardOpenOption.WRITE)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (cancelRequested) {
                        throw new IOException("Download cancelled");
                    }
                    out.write(buffer, 0, read);
                    addBytesDone(read);
                }
            }
            if (cancelRequested) {
                Files.deleteIfExists(part);
                log.info("Download of {} cancelled after {} bytes", id, bytesDone);
            } else if (Files.exists(destination)) {
                // The file appeared while the download ran, for example dropped in by hand; it
                // wins over the partial.
                Files.deleteIfExists(part);
                log.info("Model {} appeared while downloading, keeping the existing file", id);
            } else {
                Files.move(part, destination, StandardCopyOption.ATOMIC_MOVE);
                log.info("Model {} downloaded to {}", id, destination);
            }
            endDownload();
        } catch (IOException | RuntimeException e) {
            deleteQuietly(part);
            boolean cancelled = cancelRequested;
            if (!cancelled) {
                synchronized (stateLock) {
                    failedId = id;
                    failureMessage = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                log.warn("Download of {} failed: {}", id, e.getMessage());
            } else {
                log.info("Download of {} cancelled", id);
            }
            endDownload();
        }
    }

    /**
     * Resolves the source location of a known model: the entry's explicit URL when it has one,
     * because its file lives in a different repository, otherwise the configured base URL with
     * the model id appended.
     *
     * @param id the known model id
     * @return the location to download from
     */
    private URI sourceFor(String id) {
        KnownGgmlModels known =
                KnownGgmlModels.find(id).orElseThrow(() -> new ModelNotFoundException(id));
        return known.url() != null
                ? URI.create(known.url())
                : URI.create(properties.getBaseUrl() + "/" + id + ".bin");
    }

    private void addBytesDone(int read) {
        synchronized (stateLock) {
            bytesDone += read;
        }
    }

    private void endDownload() {
        synchronized (stateLock) {
            downloadingId = null;
            transfer = null;
            cancelRequested = false;
        }
    }

    private void ensureSpace(Path directory, long requiredBytes) {
        try {
            checkSpace(Files.getFileStore(directory), requiredBytes);
        } catch (IOException e) {
            log.warn("Cannot check disk space for {}, continuing without the check", directory, e);
        }
    }

    /**
     * Fails when the given store cannot fit the model plus margin.
     *
     * @param store the file store holding the model directory
     * @param requiredBytes the model size in bytes
     * @throws ModelDownloadSpaceException when the usable space is below the model plus margin
     */
    void checkSpace(FileStore store, long requiredBytes) {
        long requiredWithMargin = requiredBytes + requiredBytes * SPACE_MARGIN_PERCENT / 100;
        long usable;
        try {
            usable = store.getUsableSpace();
        } catch (IOException e) {
            log.warn("Cannot read the usable space, continuing without the check", e);
            return;
        }
        if (usable < requiredWithMargin) {
            throw new ModelDownloadSpaceException("Not enough disk space: need %s, %s free"
                    .formatted(humanBytes(requiredWithMargin), humanBytes(usable)));
        }
    }

    private static void removeStalePartFiles(Path directory) {
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (var files = Files.list(directory)) {
            files.filter(file -> file.getFileName().toString().endsWith(".bin.part"))
                    .forEach(ModelDownloadService::deleteQuietly);
        } catch (IOException e) {
            log.warn("Cannot clean up stale part files in {}", directory, e);
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.debug("Could not delete {}", file, e);
        }
    }

    private static String humanBytes(long bytes) {
        if (bytes < 1024L * 1024L) {
            return bytes / 1024 + " kB";
        }
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static ModelFetcher httpFetcher() {
        return source -> {
            HttpClient client = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .connectTimeout(Duration.ofSeconds(30))
                    .build();
            HttpRequest request = HttpRequest.newBuilder(source)
                    .timeout(Duration.ofMinutes(30))
                    .GET()
                    .build();
            HttpResponse<InputStream> response;
            try {
                response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Download interrupted", e);
            }
            if (response.statusCode() != 200) {
                response.body().close();
                throw new IOException("Model source answered HTTP " + response.statusCode());
            }
            long total = response.headers().firstValueAsLong("Content-Length").orElse(-1);
            return new Transfer(response.body(), total);
        };
    }
}
