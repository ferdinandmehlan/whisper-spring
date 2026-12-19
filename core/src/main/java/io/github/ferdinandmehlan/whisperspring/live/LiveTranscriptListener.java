package io.github.ferdinandmehlan.whisperspring.live;

/**
 * Receives the events of one live transcription session, mapped to WebSocket messages by the
 * server handler.
 *
 * <p>The engine emits {@link #partial} lines that replace the current partial, and
 * {@link #committed} lines that are final and appended. {@link #waitingForModel} and
 * {@link #started} report where the session stands in the queue for the model; {@link #failed}
 * ends the session.
 */
public interface LiveTranscriptListener {

    /**
     * Called with a partial transcript that is still open and will be replaced by the next
     * partial or promoted to a committed line.
     *
     * @param transcript the current partial
     */
    void partial(LiveTranscript transcript);

    /**
     * Called with a final transcript line. It is appended to the transcript and never changes.
     *
     * @param transcript the committed line
     */
    void committed(LiveTranscript transcript);

    /**
     * Called once, right before the session queues up behind the current user of the model. The
     * session has not transcribed anything yet, and audio sent in the meantime is buffered.
     */
    void waitingForModel();

    /**
     * Called once, when the session is ready to transcribe buffered audio.
     */
    void started();

    /**
     * Called when the session ends with an error. No further callbacks follow.
     *
     * @param cause why the session failed
     */
    void failed(Throwable cause);
}
