package io.github.ferdinandmehlan.whisperspringserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for downloading whisper models into the model directory.
 */
@ConfigurationProperties(prefix = "whisper.model-download")
public class ModelDownloadProperties {

    /** The default location of the whisper.cpp ggml models. */
    public static final String DEFAULT_BASE_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main";

    /**
     * Base URL the known models are resolved against, e.g.
     * {@code https://huggingface.co/ggerganov/whisper.cpp/resolve/main}, from which
     * {@code ggml-base.en} is fetched as {@code .../ggml-base.en.bin}. Tests point this at a local
     * fixture server.
     */
    private String baseUrl = DEFAULT_BASE_URL;

    /**
     * Returns the base URL for model downloads.
     *
     * @return the base URL
     */
    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }
}
