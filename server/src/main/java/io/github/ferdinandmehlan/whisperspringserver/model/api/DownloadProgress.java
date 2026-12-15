package io.github.ferdinandmehlan.whisperspringserver.model.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The transfer state of a model download in flight.
 *
 * @param bytesDone bytes written to disk so far
 * @param bytesTotal the expected file size in bytes, or {@code null} when the server did not
 *     report one
 */
public record DownloadProgress(
        @Schema(description = "Bytes written to disk so far", example = "10485760")
        Long bytesDone,

        @Schema(description = "Expected file size in bytes, null when unknown", example = "142794145")
        Long bytesTotal) {}
