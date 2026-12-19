package io.github.ferdinandmehlan.whisperspring.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelDirectoryScannerTest {

    @TempDir
    Path directory;

    private ModelDirectoryScanner scanner;

    @BeforeEach
    void createScanner() {
        scanner = new ModelDirectoryScanner(directory);
    }

    @Test
    void testScansModelFilesAndKeepsIdsVerbatim() throws IOException {
        Path tiny = Files.createFile(directory.resolve("ggml-tiny.bin"));
        Path own = Files.createFile(directory.resolve("my-own-model.gguf"));

        List<ModelDescriptor> models = scanner.scan();

        assertThat(models).hasSize(2);
        assertThat(models).extracting(ModelDescriptor::id).containsExactly("ggml-tiny", "my-own-model");
        assertThat(models.get(0).path()).isEqualTo(tiny);
        assertThat(models.get(1).path()).isEqualTo(own);
    }

    @Test
    void testRecognizesUppercaseExtensions() throws IOException {
        Files.createFile(directory.resolve("upper.BIN"));
        Files.createFile(directory.resolve("other.GgUf"));

        assertThat(scanner.scan()).extracting(ModelDescriptor::id).containsExactlyInAnyOrder("upper", "other");
    }

    @Test
    void testIgnoresNonModelFiles() throws IOException {
        Files.createFile(directory.resolve("notes.txt"));
        Files.createFile(directory.resolve("no-extension"));
        Files.createFile(directory.resolve(".hidden"));
        Path subdirectory = Files.createDirectory(directory.resolve("nested.bin"));
        assertThat(subdirectory).isDirectory();

        assertThat(scanner.scan()).isEmpty();
    }

    @Test
    void testExcludesTheSileroVadHelperModel() throws IOException {
        Files.createFile(directory.resolve("ggml-silero-v5.1.2.bin"));
        Files.createFile(directory.resolve("ggml-tiny.bin"));

        List<ModelDescriptor> models = scanner.scan();

        assertThat(models).extracting(ModelDescriptor::id).containsExactly("ggml-tiny");
        assertThat(scanner.find("ggml-silero-v5.1.2")).isEmpty();
    }

    @Test
    void testReportsTheFileSize() throws IOException {
        Path modelFile = Files.createFile(directory.resolve("size-model.bin"));
        Files.write(modelFile, new byte[42]);

        ModelDescriptor model = scanner.scan().getFirst();

        assertThat(model.sizeBytes()).isEqualTo(42);
    }

    @Test
    void testSortsByFileName() throws IOException {
        Files.createFile(directory.resolve("zzz.gguf"));
        Files.createFile(directory.resolve("bbb.bin"));
        Files.createFile(directory.resolve("aaa.gguf"));

        assertThat(scanner.scan())
                .extracting(model -> model.path().getFileName().toString())
                .containsExactly("aaa.gguf", "bbb.bin", "zzz.gguf");
    }

    @Test
    void testFindsModelById() throws IOException {
        Files.createFile(directory.resolve("ggml-tiny.bin"));

        Optional<ModelDescriptor> model = scanner.find("ggml-tiny");

        assertThat(model).isPresent();
        assertThat(model.orElseThrow().id()).isEqualTo("ggml-tiny");
        assertThat(scanner.find("tiny")).isEmpty();
        assertThat(scanner.find("")).isEmpty();
    }

    @Test
    void testSeesFilesAddedAfterCreation() throws IOException {
        assertThat(scanner.scan()).isEmpty();
        Files.createFile(directory.resolve("late.bin"));
        assertThat(scanner.scan()).hasSize(1);
    }

    @Test
    void testMissingDirectoryYieldsEmptyCatalog() {
        assertThat(new ModelDirectoryScanner(directory.resolve("does-not-exist")).scan())
                .isEmpty();
    }

    @Test
    void testDirectoryIsExposed() {
        assertThat(scanner.directory()).isEqualTo(directory);
    }
}
