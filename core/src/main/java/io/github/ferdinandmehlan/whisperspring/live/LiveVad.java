package io.github.ferdinandmehlan.whisperspring.live;

import java.util.List;

/**
 * Voice Activity Detection for live transcription.
 *
 * <p>One instance per live session, backed by a dedicated Silero ggml model context that runs the
 * VAD graph independently of any Whisper model. The native implementation keeps the Silero LSTM
 * state warm across {@link #detectSpeech} calls so that frame-by-frame speech detection stays
 * accurate while streaming; {@link #segment} re-derives utterance boundaries over a whole buffer
 * on each call.
 */
public interface LiveVad extends AutoCloseable {

    /**
     * Runs the given audio frame through the VAD without resetting the internal LSTM state,
     * keeping it warm for streaming.
     *
     * @param frame audio samples in the range {@code [-1, 1]}
     * @return per-frame speech probabilities (typically one per ~32 ms frame)
     */
    float[] detectSpeech(float[] frame);

    /**
     * Segments the given samples into speech regions using the native VAD segmentation.
     *
     * @param samples audio samples in the range {@code [-1, 1]}
     * @return the speech regions, in time order; empty when no speech is detected
     */
    List<VadSegment> segment(float[] samples);

    /**
     * Resets the internal LSTM state. Call at session start and after long silences.
     */
    void resetState();
}
