package io.github.ferdinandmehlan.whisperspring.live;

/**
 * A single utterance region found by Voice Activity Detection.
 *
 * <p>Times are in milliseconds and are relative to the start of the sample buffer the VAD ran
 * over, not to wall-clock time. The live engine translates them into session-absolute times.
 *
 * @param t0Ms start of the speech region in milliseconds
 * @param t1Ms end of the speech region in milliseconds
 */
public record VadSegment(int t0Ms, int t1Ms) {}
