package io.github.ferdinandmehlan.whisperspringserver.transcription.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Server-sent event that reports how much of the audio a streaming transcription has processed.
 *
 * <p>Emitted repeatedly while the model decodes; the percentage covers the audio range being
 * decoded and rises monotonically towards completion.
 *
 * @param progress the share of the audio processed so far, 0 to 100
 */
public record TranscriptionProgressEvent(
        @Schema(description = "The share of the audio processed so far", example = "35")
        int progress) {

    /**
     * The event payload for a progress update.
     *
     * @param progress the share of the audio processed so far, 0 to 100
     * @return the progress event
     */
    public static TranscriptionProgressEvent of(int progress) {
        return new TranscriptionProgressEvent(progress);
    }
}
