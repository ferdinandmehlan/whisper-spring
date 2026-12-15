package io.github.ferdinandmehlan.whisperspring;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "whisper")
public class WhisperProperties {

    private String modelDir;
    private String modelPath;
    private String nativeLibraryPath;

    /**
     * Directory that is scanned for model files, for example {@code *.bin} and {@code *.gguf}.
     *
     * @return the configured model directory, or {@code null} when only the legacy
     *     {@link #getModelPath() model path} is set
     */
    public String getModelDir() {
        return modelDir;
    }

    public void setModelDir(String modelDir) {
        this.modelDir = modelDir;
    }

    public String getModelPath() {
        return modelPath;
    }

    public void setModelPath(String modelPath) {
        this.modelPath = modelPath;
    }

    public String getNativeLibraryPath() {
        return nativeLibraryPath;
    }

    public void setNativeLibraryPath(String nativeLibraryPath) {
        this.nativeLibraryPath = nativeLibraryPath;
    }
}
