package io.github.ferdinandmehlan.whisperspring.model;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Scans a directory for model files and derives their ids.
 *
 * <p>Recognized files are those ending in {@code .bin} or {@code .gguf} (case-insensitive); the id
 * is the file name with that extension removed, verbatim - {@code ggml-tiny.bin} is the model
 * {@code ggml-tiny}, and no {@code ggml-} prefix or other naming convention is assumed. Files with
 * the {@code ggml-silero-} prefix are helper models - the live engine detects the VAD net itself -
 * and never appear in the catalog, so they cannot be selected as transcription models. The
 * directory is re-read on every call, so dropping a file in or out takes effect on the next scan
 * without restarting the server. A model maintains its identity only through its file name: two
 * files cannot share an id, but renaming one changes the id clients use.
 *
 * <p>The scanner is tolerant by design: a missing or unreadable directory yields an empty catalog
 * rather than a failure, because a server without any model yet should still start and answer.
 */
public class ModelDirectoryScanner {

    private static final Set<String> MODEL_FILE_EXTENSIONS = Set.of("bin", "gguf");
    /** The name prefix of the Silero VAD helper model, which the live engine detects itself. */
    private static final String VAD_MODEL_PREFIX = "ggml-silero-";

    private static final Comparator<ModelDescriptor> BY_FILE_NAME =
            Comparator.comparing(descriptor -> descriptor.path().getFileName().toString());

    private final Path directory;

    /**
     * Creates a scanner for the given directory.
     *
     * @param directory the directory that holds the model files
     */
    public ModelDirectoryScanner(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    /**
     * Returns the scanned directory.
     *
     * @return the directory this scanner reads
     */
    public Path directory() {
        return directory;
    }

    /**
     * Lists the models currently in the directory, sorted by file name for a stable catalog.
     *
     * @return the models in the directory, empty if it is missing or unreadable
     */
    public List<ModelDescriptor> scan() {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .map(ModelDirectoryScanner::toDescriptor)
                    .filter(Objects::nonNull)
                    .sorted(BY_FILE_NAME)
                    .toList();
        } catch (IOException | UncheckedIOException e) {
            return List.of();
        }
    }

    /**
     * Finds the model for the given id.
     *
     * @param id the model id, the file name without its extension
     * @return the model, or empty when no file in the directory matches
     */
    public Optional<ModelDescriptor> find(String id) {
        return scan().stream().filter(model -> model.id().equals(id)).findFirst();
    }

    /**
     * Derives the descriptor of a candidate file, or empty-handed when the file is not a model.
     *
     * @param file a regular file in the model directory
     * @return the descriptor, or {@code null} when the file is not a model file
     */
    private static ModelDescriptor toDescriptor(Path file) {
        String fileName = file.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        if (dot < 1) {
            return null;
        }
        String extension = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!MODEL_FILE_EXTENSIONS.contains(extension)) {
            return null;
        }
        String id = fileName.substring(0, dot);
        if (id.startsWith(VAD_MODEL_PREFIX)) {
            return null;
        }
        return new ModelDescriptor(id, file, size(file));
    }

    /**
     * Reads the file size, tolerating a file that disappears between listing and reading.
     *
     * @param file the model file
     * @return the size in bytes, or {@code null} if it cannot be read
     */
    private static Long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return null;
        }
    }
}
