package io.github.ferdinandmehlan.whisperspringserver.model;

import java.util.List;
import java.util.Optional;

/**
 * The ggml models the server can download.
 *
 * <p>The catalog is the fixed set of {@code ggml-*.bin} files published by the whisper.cpp project
 * on Hugging Face, including the quantized ({@code q5_0}/{@code q5_1}/{@code q8_0}) variants, plus
 * the Silero voice-activity-detection helper model that live transcription uses. Ids and sizes are
 * stable, so they are listed here rather than fetched from a remote index. The sizes are the
 * published file sizes, used for the storage display and as a lower bound for the free-space check
 * before a download starts.
 *
 * <p>Most entries download from the shared {@code whisper.model-download.base-url}; an entry may
 * carry an explicit URL when its file lives in a different repository - the Silero model does.
 *
 * @param id the model id, the file name without the {@code .bin} extension
 * @param sizeBytes the size of the published model file in bytes
 * @param url the explicit download URL, or {@code null} when the model lives in the shared base
 *     URL
 */
public record KnownGgmlModels(String id, long sizeBytes, String url) {

    /**
     * Creates a catalog entry that downloads from the shared base URL.
     *
     * @param id the model id
     * @param sizeBytes the size of the published model file in bytes
     */
    public KnownGgmlModels(String id, long sizeBytes) {
        this(id, sizeBytes, null);
    }

    private static final List<KnownGgmlModels> CATALOG = List.of(
            new KnownGgmlModels("ggml-tiny.en", 75_643_553L),
            new KnownGgmlModels("ggml-tiny.en-q5_1", 32_166_155L),
            new KnownGgmlModels("ggml-tiny.en-q8_0", 43_550_795L),
            new KnownGgmlModels("ggml-tiny", 75_643_649L),
            new KnownGgmlModels("ggml-tiny-q5_1", 32_152_673L),
            new KnownGgmlModels("ggml-tiny-q8_0", 43_537_433L),
            new KnownGgmlModels("ggml-base.en", 142_794_145L),
            new KnownGgmlModels("ggml-base.en-q5_1", 59_721_011L),
            new KnownGgmlModels("ggml-base.en-q8_0", 81_781_811L),
            new KnownGgmlModels("ggml-base", 142_181_601L),
            new KnownGgmlModels("ggml-base-q5_1", 59_707_625L),
            new KnownGgmlModels("ggml-base-q8_0", 81_768_585L),
            new KnownGgmlModels("ggml-small.en", 184_278_985L),
            new KnownGgmlModels("ggml-small.en-q5_1", 190_098_681L),
            new KnownGgmlModels("ggml-small.en-q8_0", 264_477_561L),
            new KnownGgmlModels("ggml-small", 466_165_497L),
            new KnownGgmlModels("ggml-small-q5_1", 190_085_487L),
            new KnownGgmlModels("ggml-small-q8_0", 264_464_607L),
            new KnownGgmlModels("ggml-medium.en", 773_635_217L),
            new KnownGgmlModels("ggml-medium.en-q5_0", 539_225_533L),
            new KnownGgmlModels("ggml-medium.en-q8_0", 823_382_461L),
            new KnownGgmlModels("ggml-medium", 1_476_679_425L),
            new KnownGgmlModels("ggml-medium-q5_0", 539_212_467L),
            new KnownGgmlModels("ggml-medium-q8_0", 823_369_779L),
            new KnownGgmlModels("ggml-large-v1", 2_935_714_585L),
            new KnownGgmlModels("ggml-large-v2", 2_935_729_241L),
            new KnownGgmlModels("ggml-large-v2-q5_0", 1_080_732_091L),
            new KnownGgmlModels("ggml-large-v2-q8_0", 1_656_129_691L),
            new KnownGgmlModels("ggml-large-v3", 2_935_731_129L),
            new KnownGgmlModels("ggml-large-v3-q5_0", 1_081_140_203L),
            new KnownGgmlModels("ggml-large-v3-turbo", 1_556_451_153L),
            new KnownGgmlModels("ggml-large-v3-turbo-q5_0", 574_041_195L),
            new KnownGgmlModels("ggml-large-v3-turbo-q8_0", 874_188_075L),
            new KnownGgmlModels(
                    "ggml-silero-v5.1.2",
                    885_098L,
                    "https://huggingface.co/ggml-org/silero-v5.1.2/resolve/main/ggml-silero-v5.1.2.bin"));

    /**
     * Lists the known models, smallest first.
     *
     * @return the known ggml models
     */
    public static List<KnownGgmlModels> catalog() {
        return CATALOG.stream()
                .sorted(java.util.Comparator.comparingLong(KnownGgmlModels::sizeBytes))
                .toList();
    }

    /**
     * Finds a known model by id.
     *
     * @param id the model id, the file name without the {@code .bin} extension
     * @return the known model, or empty when the id is not part of the ggml set
     */
    public static Optional<KnownGgmlModels> find(String id) {
        return CATALOG.stream().filter(model -> model.id().equals(id)).findFirst();
    }
}
