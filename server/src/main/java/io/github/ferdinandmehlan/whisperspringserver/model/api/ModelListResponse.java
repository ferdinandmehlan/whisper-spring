package io.github.ferdinandmehlan.whisperspringserver.model.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * Response object listing the models the server can transcribe with.
 *
 * <p>The catalog is the content of the model directory, rescanned on every call. Exactly one
 * model is resident at a time and even that one only after a request asked for it, so
 * {@code active} is {@code null} until then.
 */
public record ModelListResponse(
        @Schema(
                description = "Identifier of the model currently resident in memory, null if no model is loaded",
                example = "ggml-tiny")
        String active,

        @Schema(description = "Whether the active model is currently held by a caller", example = "false")
        Boolean inUse,

        @Schema(description = "What kind of work holds the model, e.g. 'transcription' or 'live', null when free")
        String holder,

        @Schema(description = "Models available to the server, empty when the directory is missing or unsupported")
        List<ModelInfo> models,

        @Schema(
                description =
                        "Known ggml models the server can download, with their state on this server, in the fixed catalog order")
        List<AvailableModel> available) {}
