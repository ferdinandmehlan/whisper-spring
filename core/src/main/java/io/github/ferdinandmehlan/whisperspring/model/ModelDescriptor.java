package io.github.ferdinandmehlan.whisperspring.model;

import java.nio.file.Path;

/**
 * A model file discovered in the configured model directory.
 *
 * <p>The {@code id} is what clients address the model by. It is the file name with its extension
 * removed, verbatim: no naming scheme is assumed, so {@code ggml-tiny.bin} is the model
 * {@code ggml-tiny} and {@code my-own-model.gguf} is the model {@code my-own-model}.
 *
 * @param id the model identifier, the file name without its extension
 * @param path the model file inside the model directory
 * @param sizeBytes the file size in bytes, or {@code null} if it cannot be read
 */
public record ModelDescriptor(String id, Path path, Long sizeBytes) {

    @Override
    public String toString() {
        return "%s (%s)".formatted(id, path);
    }
}
