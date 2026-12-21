package io.github.ferdinandmehlan.whisperspringserver.transcription.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Server-sent event that a transcription started, i.e. its model is acquired and segments are
 * about to arrive.
 *
 * @param model the model the transcription runs with
 * @param durationMs the length of the audio the transcription processes, in milliseconds
 */
public record TranscriptionStartedEvent(
        @Schema(description = "The model the transcription runs with", example = "ggml-tiny")
        String model,

        @Schema(description = "The length of the audio the transcription processes, in milliseconds", example = "27731")
        long durationMs) {

    /**
     * The event payload once the request holds its model.
     *
     * @param model the model the transcription runs with
     * @param durationMs the length of the audio the transcription processes, in milliseconds
     * @return the started event
     */
    public static TranscriptionStartedEvent started(String model, long durationMs) {
        return new TranscriptionStartedEvent(model, durationMs);
    }
}
