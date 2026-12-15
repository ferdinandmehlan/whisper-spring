package io.github.ferdinandmehlan.whisperspringserver.model.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Describes a known model that the server can download, and its state on this server.
 *
 * @param id the model id, the file name without the {@code .bin} extension
 * @param sizeBytes the size of the published model file in bytes
 * @param installed whether a file for the model is in the model directory
 * @param download the transfer state while a download is in flight, {@code null} otherwise
 * @param error what the last attempt failed with, {@code null} while none has failed or a newer
 *     state replaced it
 */
public record AvailableModel(
        @Schema(description = "Model id, the file name without the .bin extension", example = "ggml-base.en")
        String id,

        @Schema(description = "Size of the published model file in bytes", example = "142794145")
        Long sizeBytes,

        @Schema(description = "Whether a file for the model is in the model directory", example = "false")
        Boolean installed,

        @Schema(description = "Transfer state while a download is in flight, null otherwise")
        DownloadProgress download,

        @Schema(description = "What the last download attempt failed with, null otherwise")
        String error) {}
