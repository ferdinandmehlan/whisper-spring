package io.github.ferdinandmehlan.whisperspringserver.model.api;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A model as it appears in OpenAI-compatible API responses.
 *
 * @param id the model identifier, the file name without its extension
 * @param object always {@code model}
 * @param created the epoch second the model file was last modified, null if it cannot be read
 * @param ownedBy who the model belongs to
 */
public record V1Model(
        String id,
        String object,
        Long created,
        @JsonProperty("owned_by") String ownedBy) {

    /** The {@code object} of a listed model, as defined by the OpenAI API. */
    public static final String OBJECT = "model";
}
