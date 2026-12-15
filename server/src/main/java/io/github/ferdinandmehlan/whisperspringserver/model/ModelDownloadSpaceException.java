package io.github.ferdinandmehlan.whisperspringserver.model;

/**
 * Thrown when the disk holding the model directory cannot fit the model that is about to be
 * downloaded.
 */
public class ModelDownloadSpaceException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message the space situation, in a sentence
     */
    public ModelDownloadSpaceException(String message) {
        super(message);
    }
}
