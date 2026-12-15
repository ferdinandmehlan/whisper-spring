package io.github.ferdinandmehlan.whisperspringserver.model.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Describes a single whisper model known to the server.
 *
 * <p>The {@code id} is what clients send back when they want to use the model. It is the model
 * file name without its extension, verbatim: a model is what its file is called, there is no
 * display name besides it.
 */
public record ModelInfo(
        @Schema(
                description = "Identifier of the model, the model file name without its extension",
                requiredMode = Schema.RequiredMode.REQUIRED,
                example = "ggml-tiny")
        String id,

        @Schema(description = "Size of the model file in bytes, null if the file cannot be read", example = "77691777")
        Long sizeBytes) {}
