package io.github.ferdinandmehlan.whisperspring.live;

import io.github.ferdinandmehlan.whisperspring._native.bean.WhisperTranscription;

/**
 * Receives the events of one {@link LiveTranscriptionSession}.
 *
 * <p>The waiting and started calls report where the session stands in the queue for the model:
 * a session whose model is in use by someone else waits first and only then transcribes, and
 * callers want to tell their client about both. Transcription results arrive as they are
 * produced, one per buffered audio chunk.
 */
public interface LiveTranscriptionListener {

    /**
     * Called once, right before the session queues up behind the current user of the model. The
     * session has not transcribed anything yet, and audio sent in the meantime is buffered.
     */
    default void waitingForModel() {}

    /**
     * Called once, when the session holds the model and is about to transcribe buffered audio.
     */
    default void started() {}

    /**
     * Called with each transcription result, in audio order.
     *
     * @param result the transcription of one buffered audio chunk
     */
    void transcribed(WhisperTranscription result);

    /**
     * Called when the session ends without a transcription, for example because the model
     * disappeared from the directory or failed to load. No further callbacks follow.
     *
     * @param cause why the session failed
     */
    default void failed(Throwable cause) {}
}
