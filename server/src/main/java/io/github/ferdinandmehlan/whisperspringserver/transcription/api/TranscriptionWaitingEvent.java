package io.github.ferdinandmehlan.whisperspringserver.transcription.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Server-sent event that a transcription waits for the model.
 *
 * <p>Emitted when the requested model is currently in use; the request then proceeds as soon as
 * the model is free, without ever being rejected.
 *
 * @param reason why the request waits, always {@code model-in-use}
 * @param model the model the request waits for
 */
public record TranscriptionWaitingEvent(
        @Schema(description = "Why the request waits", example = "model-in-use")
        String reason,

        @Schema(description = "The model the request waits for", example = "ggml-tiny")
        String model) {

    /**
     * The event payload of a request queued behind the current user of the model.
     *
     * @param model the model the request waits for
     * @return the waiting event
     */
    public static TranscriptionWaitingEvent waitingFor(String model) {
        return new TranscriptionWaitingEvent("model-in-use", model);
    }
}
