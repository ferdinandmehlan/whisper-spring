package io.github.ferdinandmehlan.whisperspringserver.model;

/**
 * Thrown when downloads are not possible at all because the server runs without a model
 * directory.
 */
public class ModelDownloadUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message why downloads are unavailable, in a sentence
     */
    public ModelDownloadUnavailableException(String message) {
        super(message);
    }
}
