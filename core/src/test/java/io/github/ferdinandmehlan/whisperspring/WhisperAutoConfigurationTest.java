package io.github.ferdinandmehlan.whisperspring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ferdinandmehlan.whisperspring._native.WhisperNative;
import io.github.ferdinandmehlan.whisperspring._native.loader.NativeLibrary;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModel;
import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspring.model.ModelDescriptor;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import java.util.List;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.FileSystemResource;

class WhisperAutoConfigurationTest {

    @Nested
    @TestMethodOrder(MethodOrderer.OrderAnnotation.class)
    class WithModel extends BaseIntegrationTest {

        @Autowired
        private ActiveModelManager manager;

        @Autowired
        private NativeLibrary nativeLibrary;

        @Autowired
        private WaveService waveService;

        @Autowired(required = false)
        private WhisperNative whisperNative;

        @Autowired(required = false)
        private WhisperTranscriptionModel whisperTranscriptionModel;

        @Value("${whisper.model-dir}")
        private String modelDir;

        @Test
        void testAutoConfiguredManagerBeanExists() {
            assertThat(manager).isNotNull();
            List<ModelDescriptor> catalog = manager.listModels();
            assertThat(catalog).extracting(ModelDescriptor::id).contains("ggml-tiny");
        }

        @Test
        void testNativeLibraryBeanExists() {
            assertThat(nativeLibrary).isNotNull();
            assertThat(nativeLibrary.path()).isRegularFile();
            assertThat(nativeLibrary.version()).isNotBlank();
        }

        @Test
        void testModelDirIsConfigured() {
            assertThat(modelDir).isEqualTo("../build/models");
        }

        @Test
        @Order(1)
        void testNoModelIsLoadedAtStartup() {
            // Order matters: earlier classes may transcribe in the same context, this test pins
            // that the context does not itself load anything.
            assertThat(manager.activeId()).isNull();
            assertThat(manager.inUse()).isFalse();
        }

        @Test
        void testNoFixedContextBeansExistAnymore() {
            assertThat(whisperNative).isNull();
            assertThat(whisperTranscriptionModel).isNull();
        }

        @Test
        void testManagerHandsOutAWorkingModel() throws Exception {
            FileSystemResource audioFile = new FileSystemResource("src/test/resources/audio/sample.wav");
            assertThat(audioFile.exists()).isTrue();

            try (ActiveModel lease = manager.acquire("ggml-tiny", "test", null)) {
                assertThat(lease.queueWaitMillis()).isZero();
                assertThat(manager.activeId()).isEqualTo("ggml-tiny");
                assertThat(manager.inUse()).isTrue();
                assertThat(manager.holder()).isEqualTo("test");

                WhisperTranscriptionModel model = new WhisperTranscriptionModel(waveService, lease.context());
                assertWithFile(model.transcribe(audioFile));
            }
            assertThat(manager.inUse()).isFalse();
            assertThat(manager.holder()).isNull();
            assertThat(manager.activeId()).isEqualTo("ggml-tiny");
        }

        @Test
        void testUnknownModelIdIsRejected() {
            assertThatThrownBy(() -> manager.acquire("does-not-exist", "test", null))
                    .isInstanceOf(ModelNotFoundException.class)
                    .hasMessageContaining("does-not-exist");
        }
    }

    /**
     * The legacy {@code whisper.model-path} still configures the manager: without a model
     * directory, the directory of that one file is scanned.
     */
    @Nested
    @SpringBootTest(
            classes = WhisperAutoConfigurationTest.TestApplicationWithoutModel.class,
            properties = {
                "whisper.model-path=../build/models/ggml-tiny.bin",
                "whisper.native-library-path=../build/native/lib"
            })
    class LegacyModelPath {

        @Autowired
        private ActiveModelManager manager;

        @Test
        void testModelDirectoryDefaultsToParentOfModelPath() throws Exception {
            assertThat(manager.listModels()).extracting(ModelDescriptor::id).contains("ggml-tiny");
            assertThat(manager.activeId()).isNull();
            try (ActiveModel lease = manager.acquire("ggml-tiny", "test", null)) {
                assertThat(lease.context()).isNotNull();
            }
        }
    }

    /**
     * A blank {@code whisper.model-dir} counts as no location at all, so an application that
     * clears the setting still starts - just without the manager bean.
     */
    @Nested
    @SpringBootTest(
            classes = WhisperAutoConfigurationTest.TestApplicationWithoutModel.class,
            properties = {"whisper.model-dir=", "whisper.native-library-path=../build/native/lib"})
    class BlankModelDir {

        @Autowired(required = false)
        private ActiveModelManager activeModelManager;

        @Autowired(required = false)
        private NativeLibrary nativeLibrary;

        @Test
        void testABlankModelDirMeansNoManagerBean() {
            assertThat(activeModelManager).isNull();
        }

        @Test
        void testTheNativeLibraryIsStillProvided() {
            assertThat(nativeLibrary).isNotNull();
        }
    }

    @SpringBootApplication
    static class TestApplicationWithoutModel {}

    @Nested
    @SpringBootTest(classes = WhisperAutoConfigurationTest.TestApplicationWithoutModel.class)
    class WithoutModel {

        @Autowired(required = false)
        private ActiveModelManager activeModelManager;

        @Autowired(required = false)
        private NativeLibrary nativeLibrary;

        @Autowired(required = false)
        private WhisperTranscriptionModel whisperTranscriptionModel;

        @Test
        void testManagerBeanIsNotCreated() {
            assertThat(activeModelManager).isNull();
        }

        @Test
        void testNativeLibraryBeanIsNotCreated() {
            assertThat(nativeLibrary).isNull();
        }

        @Test
        void testWhisperTranscriptionModelBeanIsNotCreated() {
            assertThat(whisperTranscriptionModel).isNull();
        }
    }
}
