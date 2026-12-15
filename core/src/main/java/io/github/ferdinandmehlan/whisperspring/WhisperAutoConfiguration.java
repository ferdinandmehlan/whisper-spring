package io.github.ferdinandmehlan.whisperspring;

import io.github.ferdinandmehlan.whisperspring._native.loader.NativeLibrary;
import io.github.ferdinandmehlan.whisperspring.audio.AudioDecoder;
import io.github.ferdinandmehlan.whisperspring.audio.FfmpegAudioDecoder;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspring.model.ModelDirectoryScanner;
import java.nio.file.Path;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;

/**
 * Autoconfiguration class for Whisper Spring integration.
 * Provides default beans for WaveService and the model management if they are not already
 * defined in the application context.
 * When {@code whisper.native-library-path} plus a model location - {@code whisper.model-dir},
 * or the legacy {@code whisper.model-path} whose directory is then used - are configured, an
 * {@link ActiveModelManager} bean is created. A blank location counts as none, so a deployment
 * that clears the setting still starts, just without the manager. Nothing is loaded at startup: the manager scans
 * the model directory on demand and loads a model with the first request that asks for it.
 * There is no auto-configured {@code WhisperNative} or {@code WhisperTranscriptionModel} bean
 * anymore, because both would pin one model at startup; consumers of the library build one
 * from the lease the manager hands out instead.
 * An {@link AudioDecoder} bean backed by ffmpeg is provided and used as fallback for audio the JDK
 * cannot read; declare your own {@link AudioDecoder} bean to replace it.
 */
@Configuration
@EnableConfigurationProperties(WhisperProperties.class)
public class WhisperAutoConfiguration {

    /**
     * Provides an ffmpeg backed audio decoder if none is defined. The decoder only starts a process
     * once audio actually needs to be decoded, so creating the bean never spawns anything by itself.
     *
     * @return a new {@link FfmpegAudioDecoder} instance
     */
    @Bean
    @ConditionalOnMissingBean
    public AudioDecoder audioDecoder() {
        return new FfmpegAudioDecoder();
    }

    /**
     * Provides a default WaveService bean if none is defined.
     *
     * @param audioDecoder an optional audio decoder bean
     * @return a new WaveService instance
     */
    @Bean
    @ConditionalOnMissingBean
    public WaveService waveService(Optional<AudioDecoder> audioDecoder) {
        return new WaveService(audioDecoder.orElse(null));
    }

    /**
     * Loads the whisper native library from {@code whisper.native-library-path}.
     *
     * @param properties the whisper configuration properties
     * @return the loaded native library
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "whisper", name = "native-library-path")
    @ConditionalOnMissingBean
    public NativeLibrary whisperNativeLibrary(WhisperProperties properties) {
        return NativeLibrary.load(properties.getNativeLibraryPath());
    }

    /**
     * Creates the {@link ActiveModelManager} when the native library and a model location are
     * configured. The model directory is {@code whisper.model-dir} when set, otherwise the
     * directory the legacy {@code whisper.model-path} points into. The manager loads lazily and
     * swaps models on demand; creating the bean costs one directory check at most.
     *
     * @param properties the whisper configuration properties
     * @param nativeLibrary the loaded native library
     * @return the manager for the active model
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "whisper", name = "native-library-path")
    @Conditional(WhisperAutoConfiguration.ModelLocationConfigured.class)
    @ConditionalOnMissingBean
    public ActiveModelManager activeModelManager(WhisperProperties properties, NativeLibrary nativeLibrary) {
        Path directory = StringUtils.hasText(properties.getModelDir())
                ? Path.of(properties.getModelDir())
                : Path.of(properties.getModelPath()).toAbsolutePath().getParent();
        return new ActiveModelManager(nativeLibrary, new ModelDirectoryScanner(directory));
    }

    /**
     * Matches when either {@code whisper.model-dir} or the legacy {@code whisper.model-path} is
     * configured, with a blank value counting as not configured. The two acceptable properties
     * cannot be expressed with {@link ConditionalOnProperty}, which requires all the properties it
     * names.
     */
    static final class ModelLocationConfigured implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            WhisperProperties properties = Binder.get(context.getEnvironment())
                    .bind("whisper", Bindable.of(WhisperProperties.class))
                    .orElseGet(WhisperProperties::new);
            return StringUtils.hasText(properties.getModelDir()) || StringUtils.hasText(properties.getModelPath());
        }
    }
}
