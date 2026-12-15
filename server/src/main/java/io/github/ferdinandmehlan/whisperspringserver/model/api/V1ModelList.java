package io.github.ferdinandmehlan.whisperspringserver.model.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * Response object for the OpenAI-compatible {@code GET /v1/models}.
 *
 * @param object always {@code list}
 * @param data the models in the server's catalog
 */
public record V1ModelList(
        @Schema(description = "Always 'list'", example = "list")
        String object,

        List<V1Model> data) {

    private static final String LIST = "list";

    public static V1ModelList of(List<V1Model> models) {
        return new V1ModelList(LIST, models);
    }
}
