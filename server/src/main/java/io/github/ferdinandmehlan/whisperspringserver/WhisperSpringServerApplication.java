package io.github.ferdinandmehlan.whisperspringserver;

import io.github.ferdinandmehlan.whisperspringserver.config.ModelDownloadProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Main Spring Boot application class for the Whisper Spring server.
 * Initializes the application and ensures native Whisper libraries are loaded.
 */
@SpringBootApplication
@EnableConfigurationProperties(ModelDownloadProperties.class)
public class WhisperSpringServerApplication {

    /**
     * Main entry point for the Whisper Spring server application.
     * Loads native Whisper libraries before Spring context initialization.
     *
     * @param args command line arguments
     */
    public static void main(String[] args) {
        SpringApplication.run(WhisperSpringServerApplication.class, args);
    }
}
