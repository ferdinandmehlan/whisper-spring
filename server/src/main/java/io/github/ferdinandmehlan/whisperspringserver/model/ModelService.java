package io.github.ferdinandmehlan.whisperspringserver.model;

import io.github.ferdinandmehlan.whisperspring.model.ActiveModelManager;
import io.github.ferdinandmehlan.whisperspring.model.ModelDescriptor;
import io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException;
import io.github.ferdinandmehlan.whisperspringserver.model.api.AvailableModel;
import io.github.ferdinandmehlan.whisperspringserver.model.api.DownloadProgress;
import io.github.ferdinandmehlan.whisperspringserver.model.api.ModelInfo;
import io.github.ferdinandmehlan.whisperspringserver.model.api.ModelListResponse;
import io.github.ferdinandmehlan.whisperspringserver.model.api.V1Model;
import io.github.ferdinandmehlan.whisperspringserver.model.api.V1ModelList;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Service that knows which models the server can transcribe with.
 *
 * <p>The catalog lives in the configured model directory and is rescanned for every call, so
 * files dropped in become usable without a restart. Exactly one model is resident at a time,
 * lazily loaded with the first request that asks for it; the service reports the current state
 * rather than holding a choice.
 */
@Service
public class ModelService {

    /** The owner reported for models on the OpenAI-compatible API. */
    private static final String OWNED_BY = "whisper-spring";

    private final ObjectProvider<ActiveModelManager> models;
    private final ModelDownloadService downloads;

    /**
     * Creates a new ModelService.
     *
     * @param models the manager that owns the models, absent when the server runs without a
     *     model location, in which case the catalog is empty
     * @param downloads the service that downloads known ggml models and reports their state
     */
    public ModelService(ObjectProvider<ActiveModelManager> models, ModelDownloadService downloads) {
        this.models = models;
        this.downloads = downloads;
    }

    /**
     * Lists the models available to the server, with the state of the active one.
     *
     * @return the catalog, the state of the active model, and the known downloadable models
     */
    public ModelListResponse list() {
        ActiveModelManager manager = models.getIfAvailable();
        if (manager == null) {
            return new ModelListResponse(null, false, null, List.of(), available(null));
        }
        List<ModelInfo> catalog =
                manager.listModels().stream().map(ModelService::toInfo).toList();
        return new ModelListResponse(
                manager.activeId(), manager.inUse(), manager.holder(), catalog, available(manager));
    }

    /**
     * Maps the fixed ggml catalog to its state on this server.
     *
     * @param manager the manager that owns the model directory, or {@code null} when the server
     *     runs without one, in which case nothing is installed
     * @return the known models, smallest first, with installed, in-flight and last-error state
     */
    private List<AvailableModel> available(ActiveModelManager manager) {
        ModelDownloadService.InFlight inFlight = downloads.inFlight().orElse(null);
        return KnownGgmlModels.catalog().stream()
                .map(known -> toAvailable(known, manager, inFlight))
                .toList();
    }

    private AvailableModel toAvailable(
            KnownGgmlModels known, ActiveModelManager manager, ModelDownloadService.InFlight inFlight) {
        boolean installed = manager != null && installed(known, manager);
        DownloadProgress progress = inFlight != null && inFlight.id().equals(known.id())
                ? new DownloadProgress(inFlight.bytesDone(), inFlight.bytesTotal())
                : null;
        return new AvailableModel(
                known.id(), known.sizeBytes(), installed, progress, downloads.lastErrorFor(known.id()));
    }

    /**
     * A model counts as installed when the scanner lists it, or - for helper models the scanner
     * excludes by design, like the Silero VAD net - when its file is on disk.
     */
    private static boolean installed(KnownGgmlModels known, ActiveModelManager manager) {
        if (manager.findModel(known.id()).isPresent()) {
            return true;
        }
        return Files.exists(manager.modelDirectory().resolve(known.id() + ".bin"));
    }

    /**
     * Lists the models in the OpenAI-compatible response shape.
     *
     * @return the catalog shaped as {@code GET /v1/models}
     */
    public V1ModelList listV1() {
        ActiveModelManager manager = models.getIfAvailable();
        if (manager == null) {
            return V1ModelList.of(List.of());
        }
        return V1ModelList.of(
                manager.listModels().stream().map(ModelService::toV1Model).toList());
    }

    /**
     * Returns one model in the OpenAI-compatible response shape.
     *
     * @param id the model id, the file name without its extension
     * @return the model
     * @throws io.github.ferdinandmehlan.whisperspring.model.ModelNotFoundException when no model
     *     with that id exists
     */
    public V1Model getV1(String id) {
        ActiveModelManager manager = models.getIfAvailable();
        if (manager == null) {
            throw new ModelNotFoundException(id);
        }
        return toV1Model(manager.requireModel(id));
    }

    private static ModelInfo toInfo(ModelDescriptor model) {
        return new ModelInfo(model.id(), model.sizeBytes());
    }

    private static V1Model toV1Model(ModelDescriptor model) {
        return new V1Model(model.id(), V1Model.OBJECT, created(model).orElse(null), OWNED_BY);
    }

    private static Optional<Long> created(ModelDescriptor model) {
        try {
            FileTime lastModifiedTime = Files.getLastModifiedTime(model.path());
            return Optional.of(lastModifiedTime.toInstant().getEpochSecond());
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
