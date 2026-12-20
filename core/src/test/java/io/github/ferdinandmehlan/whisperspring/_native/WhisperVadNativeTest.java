package io.github.ferdinandmehlan.whisperspring._native;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ferdinandmehlan.whisperspring.BaseIntegrationTest;
import io.github.ferdinandmehlan.whisperspring.WaveService;
import io.github.ferdinandmehlan.whisperspring.live.VadSegment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;

/**
 * Integration test for the standalone Silero VAD FFM layer, run against the downloaded
 * {@code ggml-silero-v5.1.2.bin} fixture. Skips when the model or native library is unavailable.
 */
public class WhisperVadNativeTest extends BaseIntegrationTest {

    private static final String VAD_MODEL_FILE = "ggml-silero-v5.1.2.bin";
    private static final int SAMPLE_RATE = 16000;

    private String vadModelFile() {
        if (whisperProperties.getModelDir() != null) {
            return Path.of(whisperProperties.getModelDir(), VAD_MODEL_FILE).toString();
        }
        return null;
    }

    private WhisperVadNative newVad() throws IOException {
        String modelFile = vadModelFile();
        Assumptions.assumeTrue(
                modelFile != null && Files.exists(Path.of(modelFile)), "VAD model fixture not available");
        return new WhisperVadNative(modelFile, whisperProperties.getNativeLibraryPath());
    }

    private float[] sampleAudio() throws IOException {
        WaveService waveService = new WaveService();
        return waveService.toWaveSamples(new FileSystemResource("src/test/resources/audio/sample.wav"));
    }

    @Test
    public void testInitLoadsModel() throws IOException {
        WhisperVadNative vad = newVad();
        assertThat(vad).isNotNull();
        vad.close();
    }

    @Test
    public void testSegmentSampleAudio() throws IOException {
        float[] audioData = sampleAudio();
        try (WhisperVadNative vad = newVad()) {
            List<VadSegment> segments = vad.segment(audioData);
            // sample.wav contains speech, so we expect at least one speech region.
            assertThat(segments).isNotEmpty();
            int totalMs = audioData.length * 1000 / SAMPLE_RATE;
            for (VadSegment segment : segments) {
                assertThat(segment.t0Ms()).isGreaterThanOrEqualTo(0);
                assertThat(segment.t1Ms()).isGreaterThan(segment.t0Ms());
                assertThat(segment.t1Ms()).isLessThanOrEqualTo(totalMs);
            }
            // Segments are in time order and do not overlap.
            for (int i = 1; i < segments.size(); i++) {
                assertThat(segments.get(i).t0Ms())
                        .isGreaterThanOrEqualTo(segments.get(i - 1).t1Ms());
            }
        }
    }

    @Test
    public void testSegmentSilenceIsEmpty() throws IOException {
        // All-zero audio is pure silence: no speech regions should be reported.
        float[] silence = new float[SAMPLE_RATE * 2];
        try (WhisperVadNative vad = newVad()) {
            List<VadSegment> segments = vad.segment(silence);
            assertThat(segments).isEmpty();
        }
    }

    @Test
    public void testDetectSpeechReturnsProbs() throws IOException {
        float[] audioData = sampleAudio();
        try (WhisperVadNative vad = newVad()) {
            // One Silero frame is 512 samples at 16 kHz.
            float[] frame = Arrays.copyOfRange(audioData, 0, Math.min(512, audioData.length));
            float[] probs = vad.detectSpeech(frame);
            assertThat(probs).isNotEmpty();
            for (float p : probs) {
                assertThat(p).isBetween(0.0f, 1.0f);
            }
        }
    }

    @Test
    public void testResetStateDoesNotThrow() throws IOException {
        try (WhisperVadNative vad = newVad()) {
            vad.resetState();
            vad.resetState();
        }
    }
}
