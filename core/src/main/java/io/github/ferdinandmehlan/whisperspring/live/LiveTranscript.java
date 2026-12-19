package io.github.ferdinandmehlan.whisperspring.live;

/**
 * A single piece of live transcript, either a partial (still open) or a committed (final) line.
 *
 * <p>The engine emits partials that are later replaced, and committed lines that are appended and
 * never change again. Timestamps, when present, are in milliseconds from session start.
 *
 * @param text  the transcribed text
 * @param t0Ms  start in milliseconds from session start, or {@code null} when unknown
 * @param t1Ms  end in milliseconds from session start, or {@code null} when unknown
 */
public record LiveTranscript(String text, Long t0Ms, Long t1Ms) {}
