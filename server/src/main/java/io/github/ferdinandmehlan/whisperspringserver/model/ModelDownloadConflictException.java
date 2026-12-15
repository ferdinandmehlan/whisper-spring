package io.github.ferdinandmehlan.whisperspringserver.model;

/**
 * Thrown when a model download cannot be started because the situation is already settled: the
 * model is installed, or another download is in flight.
 */
public class ModelDownloadConflictException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what already prevents the download, in a sentence
     */
    public ModelDownloadConflictException(String message) {
        super(message);
    }
}
