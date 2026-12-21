package io.github.ferdinandmehlan.whisperspringserver.transcription;

import io.github.ferdinandmehlan.whisperspring._native.callback.DefaultWhisperProgressCallback;
import io.github.ferdinandmehlan.whisperspringserver.transcription.api.TranscriptionProgressEvent;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Sinks;

/**
 * Callback handler that forwards Whisper's decode progress to SSE clients.
 *
 * <p>Whisper reports the share of the audio it has processed as an integer percentage. The
 * callback forwards every change of that value and drops repeats, so clients see a monotonic
 * rise towards completion without a flood of identical frames.
 */
public class ProgressCallback extends DefaultWhisperProgressCallback {

    private static final Logger log = LoggerFactory.getLogger(ProgressCallback.class);

    private final Sinks.Many<ServerSentEvent<Object>> sink;

    /** The last percentage forwarded, so repeats are dropped; starts below every real value. */
    private final AtomicInteger lastProgress = new AtomicInteger(-1);

    /**
     * Creates a new callback for streaming progress to SSE clients.
     *
     * @param sink the SSE sink for emitting events
     */
    public ProgressCallback(Sinks.Many<ServerSentEvent<Object>> sink) {
        this.sink = sink;
    }

    @Override
    public void handle(int progress) {
        if (lastProgress.getAndSet(progress) == progress) {
            return;
        }

        log.debug("Transcription progress at {}%", progress);
        sink.tryEmitNext(ServerSentEvent.<Object>builder()
                .event("progress")
                .data(TranscriptionProgressEvent.of(progress))
                .build());
    }
}
