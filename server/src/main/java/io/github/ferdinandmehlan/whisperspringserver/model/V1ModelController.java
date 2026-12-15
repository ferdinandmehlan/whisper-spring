package io.github.ferdinandmehlan.whisperspringserver.model;

import io.github.ferdinandmehlan.whisperspringserver.model.api.V1Model;
import io.github.ferdinandmehlan.whisperspringserver.model.api.V1ModelList;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing the catalog on OpenAI-compatible endpoints.
 *
 * <p>Strictness over convenience: an id that is not in the catalog is reported as
 * {@code model_not_found} rather than silently resolving to anything else.
 */
@RestController
public class V1ModelController {

    private final ModelService modelService;

    /**
     * Creates a new V1ModelController.
     *
     * @param modelService the service that knows the catalog
     */
    public V1ModelController(ModelService modelService) {
        this.modelService = modelService;
    }

    /**
     * Lists the models available to the server.
     *
     * @return the catalog in the OpenAI {@code list} shape
     */
    @GetMapping("/v1/models")
    public V1ModelList models() {
        return modelService.listV1();
    }

    /**
     * Returns one model from the catalog.
     *
     * @param id the model id, the file name without its extension
     * @return the model in the OpenAI shape
     */
    @GetMapping("/v1/models/{id}")
    public V1Model model(@PathVariable String id) {
        return modelService.getV1(id);
    }
}
