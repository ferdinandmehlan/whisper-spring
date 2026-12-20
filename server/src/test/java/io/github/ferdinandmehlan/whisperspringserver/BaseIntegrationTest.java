package io.github.ferdinandmehlan.whisperspringserver;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.ferdinandmehlan.whisperspringtestcommon.BaseTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

@ActiveProfiles("test")
@AutoConfigureRestTestClient
@SpringBootTest(
        classes = WhisperSpringServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class BaseIntegrationTest extends BaseTest {

    @LocalServerPort
    protected int port;

    @Autowired
    protected RestTestClient restTestClient;

    /**
     * Adapts a {@link RestTestClient} result to the {@link ResponseEntity} shape that the tests
     * assert on and that the validation-file assertions work with.
     *
     * @param result the result of a request exchange
     * @param <T> the response body type
     * @return the response as a {@link ResponseEntity}
     */
    protected static <T> ResponseEntity<T> toResponseEntity(EntityExchangeResult<T> result) {
        return ResponseEntity.status(result.getStatus())
                .headers(result.getResponseHeaders())
                .body(result.getResponseBody());
    }

    @Override
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }
}
