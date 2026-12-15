package io.github.ferdinandmehlan.whisperspring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ferdinandmehlan.whisperspring._native.WhisperNative;
import java.io.IOException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;

public class WhisperTranscriptionModelTest extends BaseIntegrationTest {

    private final WaveService waveService = new WaveService();

    @Autowired(required = false)
    private WhisperTranscriptionModel autoConfiguredModel;

    private WhisperNative whisperNative;

    @BeforeEach
    void loadModel() throws IOException {
        whisperNative = newWhisperNative();
    }

    @AfterEach
    void closeModel() {
        whisperNative.close();
    }

    @Test
    public void testTranscribe() throws IOException {
        FileSystemResource audioFile = new FileSystemResource("src/test/resources/audio/sample.wav");
        assertThat(audioFile.exists()).isTrue();

        WhisperTranscriptionModel model = new WhisperTranscriptionModel(waveService, whisperNative);
        String result = model.transcribe(audioFile);
        assertWithFile(result);
    }

    @Test
    public void testWhisperNativeIsWired() {
        WhisperTranscriptionModel model = new WhisperTranscriptionModel(waveService, whisperNative);
        assertThat(model.getWhisperNative()).isSameAs(whisperNative);
    }

    @Test
    public void testLoadModelNonExistentFile() {
        assertThatThrownBy(() -> new WhisperNative(
                        "src/test/resources/test-models/nonexistent.bin", whisperProperties.getNativeLibraryPath()))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Failed to initialize WhisperNative");
    }

    @Test
    public void testNoAutoConfiguredBeanExistsAnymore() {
        // The fixed-context bean is gone with lazy model management; models come from leases now.
        assertThat(autoConfiguredModel).isNull();
    }
}
