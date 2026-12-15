package io.github.ferdinandmehlan.whisperspringserver.transcription.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Server-sent event that a transcription started, i.e. its model is acquired and segments are
 * about to arrive.
 *
 * @param model the model the transcription runs with
 */
public record TranscriptionStartedEvent(
        @Schema(description = "The model the transcription runs with", example = "ggml-tiny")
        String model) {

    /**
     * The event payload once the request holds its model.
     *
     * @param model the model the transcription runs with
     * @return the started event
     */
    public static TranscriptionStartedEvent started(String model) {
        return new TranscriptionStartedEvent(model);
    }
}
