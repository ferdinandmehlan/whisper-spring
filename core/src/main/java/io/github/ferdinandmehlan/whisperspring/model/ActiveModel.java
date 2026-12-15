package io.github.ferdinandmehlan.whisperspring.model;

import io.github.ferdinandmehlan.whisperspring._native.WhisperNative;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A lease on the active model, issued by the {@link ActiveModelManager} for one unit of work.
 *
 * <p>Holding the lease means holding the manager's single usage slot: no other transcription or
 * live session can use any model while the lease exists. Callers keep the model for exactly as
 * long as they need it - one inference for a transcription request, the whole session for live
 * audio - and then {@link #close() close} it, which lets the next queued caller through. Closing
 * twice is a no-op.
 */
public final class ActiveModel implements AutoCloseable {

    private final String id;
    private final WhisperNative context;
    private final long queueWaitMillis;
    private final ActiveModelManager manager;
    private final AtomicBoolean released = new AtomicBoolean();

    ActiveModel(String id, WhisperNative context, long queueWaitMillis, ActiveModelManager manager) {
        this.id = Objects.requireNonNull(id, "id");
        this.context = Objects.requireNonNull(context, "context");
        this.queueWaitMillis = queueWaitMillis;
        this.manager = Objects.requireNonNull(manager, "manager");
    }

    /**
     * Returns the identifier of the model this lease is for.
     *
     * @return the model id
     */
    public String id() {
        return id;
    }

    /**
     * Returns the loaded native context of the model. It stays valid until the manager swaps in a
     * different model, which cannot happen while this lease exists.
     *
     * @return the native context of the active model
     */
    public WhisperNative context() {
        return context;
    }

    /**
     * Returns how long this caller waited in the queue for the model.
     *
     * @return the wait in milliseconds, {@code 0} when the request went straight through
     */
    public long queueWaitMillis() {
        return queueWaitMillis;
    }

    /**
     * Releases the usage slot. The loaded model stays active for the next caller that wants it;
     * only the right to use it is given up.
     */
    @Override
    public void close() {
        if (released.compareAndSet(false, true)) {
            manager.release(this);
        }
    }
}
