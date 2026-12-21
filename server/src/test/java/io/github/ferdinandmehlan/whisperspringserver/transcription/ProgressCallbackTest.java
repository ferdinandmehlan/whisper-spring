package io.github.ferdinandmehlan.whisperspringserver.transcription;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ferdinandmehlan.whisperspringserver.transcription.api.TranscriptionProgressEvent;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Sinks;

public class ProgressCallbackTest {

    @Test
    public void testForwardsEachChangeAndDropsRepeats() {
        List<ServerSentEvent<Object>> events = new ArrayList<>();
        Sinks.Many<ServerSentEvent<Object>> sink = Sinks.many().unicast().onBackpressureBuffer();
        sink.asFlux().subscribe(events::add);

        ProgressCallback callback = new ProgressCallback(sink);
        callback.handle(0);
        callback.handle(0);
        callback.handle(35);
        callback.handle(35);
        callback.handle(100);

        assertThat(events).hasSize(3);
        assertThat(events).allMatch(event -> "progress".equals(event.event()));
        assertThat(progressOf(events)).containsExactly(0, 35, 100);
    }

    @Test
    public void testClampsProgressAboveOneHundred() {
        List<ServerSentEvent<Object>> events = new ArrayList<>();
        Sinks.Many<ServerSentEvent<Object>> sink = Sinks.many().unicast().onBackpressureBuffer();
        sink.asFlux().subscribe(events::add);

        ProgressCallback callback = new ProgressCallback(sink);
        callback.callback(MemorySegment.NULL, MemorySegment.NULL, 150, MemorySegment.NULL);

        assertThat(progressOf(events)).containsExactly(100);
    }

    private static List<Integer> progressOf(List<ServerSentEvent<Object>> events) {
        return events.stream()
                .map(ServerSentEvent::data)
                .map(data -> (TranscriptionProgressEvent) data)
                .map(TranscriptionProgressEvent::progress)
                .toList();
    }
}
