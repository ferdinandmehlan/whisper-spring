package io.github.ferdinandmehlan.whisperspringserver.model;

import io.github.ferdinandmehlan.whisperspringserver.model.api.ModelListResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing the models the server can transcribe with.
 *
 * <p>The controller only answers requests; which models exist on the server and which one is
 * loaded is {@link ModelService} territory. The OpenAI-compatible view of the same catalog
 * lives in {@link V1ModelController}.
 */
@RestController
@RequestMapping("/api/models")
public class ModelController {

    private final ModelService modelService;

    /**
     * Creates a new ModelController.
     *
     * @param modelService the service that knows the catalog and the state of the active model
     */
    public ModelController(ModelService modelService) {
        this.modelService = modelService;
    }

    /**
     * Lists the models available to the server and the state of the active one.
     *
     * @return the catalog and the state of the active model
     */
    @GetMapping
    public ModelListResponse models() {
        return modelService.list();
    }
}
