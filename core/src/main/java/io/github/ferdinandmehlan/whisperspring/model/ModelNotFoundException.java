package io.github.ferdinandmehlan.whisperspring.model;

/**
 * Thrown when a request addresses a model that the model directory does not contain.
 *
 * <p>The model id is derived from the file name, so the most common cause is a download that is
 * missing or named differently than expected. The id is carried along so handlers can report it.
 */
public class ModelNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String modelId;

    /**
     * Creates the exception for an unknown model id.
     *
     * @param modelId the requested model id
     */
    public ModelNotFoundException(String modelId) {
        super("The model `%s` does not exist".formatted(modelId));
        this.modelId = modelId;
    }

    /**
     * Returns the requested model id that could not be found.
     *
     * @return the unknown model id
     */
    public String modelId() {
        return modelId;
    }
}
