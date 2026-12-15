package io.github.ferdinandmehlan.whisperspring.model;

/**
 * Thrown when a model file exists but cannot be loaded into a Whisper context, for example
 * because the file is corrupt or was truncated.
 *
 * <p>The manager keeps the previously active model untouched when this happens, so the failure
 * only costs the request that caused it.
 */
public class ModelLoadException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception for a model that failed to load.
     *
     * @param model the model that failed to load
     * @param cause the underlying failure
     */
    public ModelLoadException(ModelDescriptor model, Throwable cause) {
        super("Failed to load model %s from %s".formatted(model.id(), model.path()), cause);
    }
}
