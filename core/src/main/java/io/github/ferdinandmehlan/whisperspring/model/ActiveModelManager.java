package io.github.ferdinandmehlan.whisperspring.model;

import io.github.ferdinandmehlan.whisperspring._native.WhisperNative;
import io.github.ferdinandmehlan.whisperspring._native.loader.NativeLibrary;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the one active model and hands out exclusive leases on it.
 *
 * <p>Exactly one model is resident at a time and nothing is loaded until the first request asks
 * for one: the server comes up with no model in memory and stays healthy, and the first caller
 * pays the loading cost. A request addresses a model by id from the {@link ModelDirectoryScanner
 * catalog}; when it asks for the id that is already active the context is reused, otherwise the
 * new one is loaded first and the old context closed only after that succeeded - a corrupt or
 * missing file therefore fails that single request and leaves the previous model serving.
 *
 * <p>While the active model is in use - one inference for a transcription request, a whole
 * session for live audio - it is locked. Callers queue up behind the current user in fair, FIFO
 * order and never get turned away; the optional waiting hook tells the caller that it queued and
 * is free to surface that to its client. One {@link ActiveModel} lease is the entire usage slot,
 * so a live session and a transcription can never touch the Whisper context at the same time.
 */
public class ActiveModelManager implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ActiveModelManager.class);

    @FunctionalInterface
    public interface ModelLoader {

        /**
         * Loads a native context for a model file.
         *
         * @param model the model file to load
         * @return a loaded, ready to use context
         * @throws IOException when the model file cannot be loaded
         */
        WhisperNative load(ModelDescriptor model) throws IOException;
    }

    private final ModelDirectoryScanner models;
    private final ModelLoader loader;
    private final Semaphore usageSlot = new Semaphore(1, true);

    private volatile WhisperNative context;
    private volatile String activeId;
    private volatile String holder;
    /** Set by {@link #close()}; frees a held context only once its lease comes back. */
    private volatile boolean closing;

    /**
     * Creates a manager that shares the given native library across the models it loads. The
     * library is kept open for the lifetime of this manager; the contexts it creates do not close
     * it.
     *
     * @param nativeLibrary the loaded whisper native library
     * @param models the catalog to resolve model ids against
     */
    public ActiveModelManager(NativeLibrary nativeLibrary, ModelDirectoryScanner models) {
        this(models, model -> new WhisperNative(model.path().toString(), nativeLibrary));
    }

    /**
     * Creates a manager with a custom way of loading contexts, which also keeps the loading
     * effects of the manager testable.
     *
     * @param models the catalog to resolve model ids against
     * @param loader loads a native context for a model file
     */
    public ActiveModelManager(ModelDirectoryScanner models, ModelLoader loader) {
        this.models = Objects.requireNonNull(models, "models");
        this.loader = Objects.requireNonNull(loader, "loader");
    }

    /**
     * Lists the models currently in the directory.
     *
     * @return the catalog, rescanned on each call, empty when nothing is there
     */
    public List<ModelDescriptor> listModels() {
        return models.scan();
    }

    /**
     * Finds a model by id.
     *
     * @param id the model id, the file name without its extension
     * @return the model, or empty when no such model exists
     */
    public Optional<ModelDescriptor> findModel(String id) {
        return models.find(id);
    }

    /**
     * Returns the directory the catalog is scanned from.
     *
     * @return the model directory
     */
    public Path modelDirectory() {
        return models.directory();
    }

    /**
     * Resolves a model id or fails.
     *
     * @param id the model id, the file name without its extension
     * @return the model
     * @throws ModelNotFoundException when no model with that id exists
     */
    public ModelDescriptor requireModel(String id) {
        return models.find(id).orElseThrow(() -> new ModelNotFoundException(id));
    }

    /**
     * Returns the id of the active model.
     *
     * @return the active model id, or {@code null} when none has been loaded yet
     */
    public String activeId() {
        return activeId;
    }

    /**
     * Tells whether a caller is currently holding the active model.
     *
     * @return true when the model is in use by a transcription or live session
     */
    public boolean inUse() {
        return usageSlot.availablePermits() == 0;
    }

    /**
     * Returns what kind of work is holding the model, for reporting only.
     *
     * @return the hold reason, for example {@code transcription} or {@code live}, or
     *     {@code null} when the model is free
     */
    public String holder() {
        return holder;
    }

    /**
     * Acquires the model for exclusive use, loading it first when needed.
     *
     * <p>The call blocks while another caller holds the model; the given hook runs once, right
     * before the caller queues up. When the models differ the active model is swapped under the
     * hood, which the returned lease hides completely: its context is always the model asked
     * for.
     *
     * @param modelId the model to use, from the catalog
     * @param holder a short description of the work, for reporting while it holds the model
     * @param onWaiting runs when this caller has to queue up, typically to tell its client; may
     *     be {@code null}
     * @return a lease that grants exclusive use of the model until it is closed
     * @throws InterruptedException when the caller is interrupted while queued
     * @throws ModelNotFoundException when no model with that id exists
     * @throws ModelLoadException when the model file exists but cannot be loaded
     */
    public ActiveModel acquire(String modelId, String holder, Runnable onWaiting) throws InterruptedException {
        Objects.requireNonNull(modelId, "modelId");
        ModelDescriptor model = requireModel(modelId);
        long startedAt = System.nanoTime();
        if (willQueue()) {
            notifyWaiting(onWaiting, modelId);
            usageSlot.acquire();
        } else if (!usageSlot.tryAcquire()) {
            // A concurrent caller won the race for the free slot, queue behind it.
            notifyWaiting(onWaiting, modelId);
            usageSlot.acquire();
        }
        try {
            return activation(model, holder, queueWaitMillis(startedAt));
        } catch (RuntimeException | Error failure) {
            usageSlot.release();
            throw failure;
        }
    }

    /**
     * Attempts to acquire the model for exclusive use, waiting up to the given time.
     *
     * <p>Like {@link #acquire(String, String, Runnable)}, this call loads the model first when
     * needed and queues behind the current holder in fair order - but it gives up and returns
     * {@code null} instead of waiting indefinitely. Callers that must not be blocked for
     * arbitrary times, like partial transcriptions that can simply be skipped when the model
     * stays busy, use this.
     *
     * @param modelId the model to use, from the catalog
     * @param holder a short description of the work, for reporting while it holds the model
     * @param timeoutMs how long to wait for the usage slot before giving up, {@code 0} for no
     *     wait at all
     * @return a lease that grants exclusive use of the model until it is closed, or
     *     {@code null} when the model was not available within the timeout
     * @throws ModelNotFoundException when no model with that id exists
     * @throws ModelLoadException when the model file exists but cannot be loaded
     * @throws InterruptedException when the caller is interrupted while queued
     */
    public ActiveModel tryAcquire(String modelId, String holder, long timeoutMs) throws InterruptedException {
        Objects.requireNonNull(modelId, "modelId");
        ModelDescriptor model = requireModel(modelId);
        long startedAt = System.nanoTime();
        if (!usageSlot.tryAcquire(Math.max(0, timeoutMs), TimeUnit.MILLISECONDS)) {
            return null;
        }
        try {
            return activation(model, holder, queueWaitMillis(startedAt));
        } catch (RuntimeException | Error failure) {
            usageSlot.release();
            throw failure;
        }
    }

    /**
     * Tells whether this caller would queue instead of going straight through. Both a held model
     * and an existing queue mean waiting.
     *
     * @return true when the slot is taken or other callers are waiting for it
     */
    private boolean willQueue() {
        return usageSlot.availablePermits() == 0 || usageSlot.hasQueuedThreads();
    }

    private void notifyWaiting(Runnable onWaiting, String modelId) {
        if (onWaiting != null) {
            log.info("Queueing for model {} behind {} caller(s)", modelId, Math.max(usageSlot.getQueueLength(), 1));
            onWaiting.run();
        }
    }

    /**
     * Swaps in the model when it is not the active one, and issues the lease. Runs while holding
     * the slot, so the swap itself is exclusive too.
     */
    private ActiveModel activation(ModelDescriptor model, String holder, long queueWaitMillis) {
        WhisperNative current = context;
        if (current == null || !model.id().equals(activeId)) {
            log.info("Loading model {}", model);
            WhisperNative fresh;
            try {
                fresh = loader.load(model);
            } catch (IOException e) {
                throw new ModelLoadException(model, e);
            }
            // Only after the new one loaded is the old one closed, so a corrupt new file leaves
            // the previous model serving.
            closeQuietly(current);
            context = fresh;
            activeId = model.id();
            log.info("Model {} is now active", model.id());
        } else {
            log.debug("Reusing active model {}", model.id());
        }
        this.holder = holder;
        return new ActiveModel(model.id(), context, queueWaitMillis, this);
    }

    void release(ActiveModel lease) {
        holder = null;
        usageSlot.release();
        log.info("Model {} released, next caller may proceed", lease.id());
        freeContextIfClosing();
    }

    private static long queueWaitMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    /**
     * Closes the active model, if any. Called on shutdown.
     *
     * <p>Freeing a native context while a lease is mid-inference would be a use-after-free, so
     * when the model is still held the free is deferred: the context is closed as soon as the
     * outstanding lease is released. Closing twice is a no-op.
     */
    @Override
    public void close() {
        closing = true;
        freeContextIfClosing();
    }

    /**
     * Frees the active context when closing was requested and no lease holds the slot. Takes the
     * slot to make the free exclusive against in-flight activations and releases.
     */
    private void freeContextIfClosing() {
        if (!closing) {
            return;
        }
        WhisperNative current = context;
        if (current == null) {
            return;
        }
        if (usageSlot.tryAcquire()) {
            try {
                log.info("Closing model {}", activeId);
                context = null;
                activeId = null;
                closeQuietly(current);
            } finally {
                usageSlot.release();
            }
        } else {
            log.info("Model {} still in use; its context frees when the lease is released", activeId);
        }
    }

    private static void closeQuietly(WhisperNative native_) {
        if (native_ != null) {
            try {
                native_.close();
            } catch (RuntimeException e) {
                log.warn("Failed to close model context", e);
            }
        }
    }
}
