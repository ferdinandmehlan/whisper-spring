package io.github.ferdinandmehlan.whisperspring.live;

/**
 * A live transcription engine for one client connection.
 *
 * <p>The engine replaces the deprecated fixed-chunk session: it consumes incoming PCM audio, runs
 * speech detection, and emits partial and committed transcript lines through a
 * {@link LiveTranscriptListener}. Implementations own their worker thread and all native
 * resources; {@link #close()} stops processing and releases them. Audio sent after close is
 * ignored.
 */
public interface LiveTranscriptionEngine extends AutoCloseable {

    /**
     * Names the active engine, reported to the client in the {@code started} message so it can
     * surface it.
     *
     * @return {@code "vad"} when driven by Voice Activity Detection, {@code "sliding"} for the
     *     sliding-window fallback
     */
    String engineType();

    /**
     * Appends raw PCM audio to the engine's input.
     *
     * @param pcm16LeMono16k raw 16-bit little-endian mono audio at 16 kHz
     */
    void appendAudio(byte[] pcm16LeMono16k);
}
