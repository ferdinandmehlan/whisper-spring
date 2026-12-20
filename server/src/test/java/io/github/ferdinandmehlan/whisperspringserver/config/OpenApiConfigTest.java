package io.github.ferdinandmehlan.whisperspringserver.config;

import io.github.ferdinandmehlan.whisperspringserver.BaseIntegrationTest;
import org.junit.jupiter.api.Test;

class OpenApiConfigTest extends BaseIntegrationTest {

    @Test
    void openApiSpec() {
        String openApiSpec = restTestClient
                .get()
                .uri("/v3/api-docs.yaml")
                .exchange()
                .returnResult(String.class)
                .getResponseBody();
        assertWithYamlFile(openApiSpec);
    }
}
