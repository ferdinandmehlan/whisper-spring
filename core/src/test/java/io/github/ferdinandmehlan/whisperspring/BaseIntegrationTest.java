package io.github.ferdinandmehlan.whisperspring;

import io.github.ferdinandmehlan.whisperspring._native.WhisperNative;
import io.github.ferdinandmehlan.whisperspringtestcommon.BaseTest;
import java.io.IOException;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("test")
@SpringBootTest(classes = BaseIntegrationTest.TestApplication.class)
public abstract class BaseIntegrationTest extends BaseTest {

    private static final String TINY_MODEL_FILE = "ggml-tiny.bin";

    @Autowired
    protected WhisperProperties whisperProperties;

    /**
     * Creates a {@link WhisperNative} for the tiny model and the native library configured by the
     * test profile.
     *
     * @return a new WhisperNative instance
     * @throws IOException if the model cannot be loaded
     */
    protected WhisperNative newWhisperNative() throws IOException {
        return new WhisperNative(tinyModelFile(), whisperProperties.getNativeLibraryPath());
    }

    /**
     * Resolves the file the tests transcribe with, from the model directory when set, falling back
     * to the legacy model path.
     *
     * @return the path of the tiny model file
     */
    protected String tinyModelFile() {
        if (whisperProperties.getModelDir() != null) {
            return Path.of(whisperProperties.getModelDir(), TINY_MODEL_FILE).toString();
        }
        return whisperProperties.getModelPath();
    }

    @SpringBootApplication
    public static class TestApplication {}
}
