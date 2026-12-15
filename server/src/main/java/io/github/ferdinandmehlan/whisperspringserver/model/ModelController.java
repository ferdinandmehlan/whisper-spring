package io.github.ferdinandmehlan.whisperspringserver.model;

import io.github.ferdinandmehlan.whisperspringserver.model.api.ModelListResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing the models the server can transcribe with and the known ggml models it
 * can download.
 *
 * <p>The controller only answers requests; which models exist on the server and which one is
 * loaded is {@link ModelService} territory, and running a download is {@link ModelDownloadService}
 * territory. The OpenAI-compatible view of the same catalog lives in {@link V1ModelController}.
 */
@RestController
@RequestMapping("/api/models")
public class ModelController {

    private final ModelService modelService;
    private final ModelDownloadService downloads;

    /**
     * Creates a new ModelController.
     *
     * @param modelService the service that knows the catalog and the state of the active model
     * @param downloads the service that downloads known ggml models, one at a time
     */
    public ModelController(ModelService modelService, ModelDownloadService downloads) {
        this.modelService = modelService;
        this.downloads = downloads;
    }

    /**
     * Lists the models available to the server, the state of the active one, and the known
     * downloadable models.
     *
     * @return the catalog and the state of the active model
     */
    @GetMapping
    public ModelListResponse models() {
        return modelService.list();
    }

    /**
     * Starts downloading the given known ggml model into the model directory.
     *
     * <p>The transfer runs on a background thread; progress is reported by the {@code available}
     * list of {@link #models()} while the download is in flight.
     *
     * @param id the model id, the file name without the {@code .bin} extension
     * @return {@code 202 Accepted} when the download has started
     */
    @PostMapping("/{id}/download")
    public ResponseEntity<Void> download(@PathVariable String id) {
        downloads.start(id);
        return ResponseEntity.accepted().build();
    }

    /**
     * Cancels the download of the given model that is in flight.
     *
     * @param id the model id, the file name without the {@code .bin} extension
     * @return {@code 202 Accepted} when the cancel was registered
     */
    @PostMapping("/{id}/download/cancel")
    public ResponseEntity<Void> cancel(@PathVariable String id) {
        downloads.cancel(id);
        return ResponseEntity.accepted().build();
    }
}
