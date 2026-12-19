package io.github.ferdinandmehlan.whisperspringserver.config;

import io.github.ferdinandmehlan.whisperspring.WaveService;
import io.github.ferdinandmehlan.whisperspring._native.loader.NativeLibrary;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspringserver.live.LiveTranscriptionWebSocketHandler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * Configuration class for WebSocket support.
 * Registers the live transcription WebSocket handler at the configured endpoint. The handler
 * resolves the manager per connection, so this configuration - and with it the whole context -
 * also starts when no model location is configured; such connections are then closed like ones
 * that name an unknown model.
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final ObjectProvider<ActiveModelManager> models;
    private final WaveService waveService;
    private final ObjectProvider<NativeLibrary> nativeLibrary;

    /**
     * Creates a new WebSocketConfig with required dependencies.
     *
     * @param models        the manager that owns the models, absent when the server runs without a
     *                      model location
     * @param waveService   the service that decodes audio to samples
     * @param nativeLibrary the shared native library for per-session VAD contexts, absent when the
     *                      server runs without one
     */
    public WebSocketConfig(
            ObjectProvider<ActiveModelManager> models,
            WaveService waveService,
            ObjectProvider<NativeLibrary> nativeLibrary) {
        this.models = models;
        this.waveService = waveService;
        this.nativeLibrary = nativeLibrary;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(
                new LiveTranscriptionWebSocketHandler(models, waveService, nativeLibrary),
                LiveTranscriptionWebSocketHandler.LIVE_TRANSCRIPTION_URL);
    }
}
